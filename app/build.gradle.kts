import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

fun loadDotEnv(file: File): Map<String, String> {
    if (!file.exists()) return emptyMap()
    val map = LinkedHashMap<String, String>()
    file.readLines().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEach
        val cleaned = line.removePrefix("export ").trim()
        val eq = cleaned.indexOf('=')
        if (eq <= 0) return@forEach
        val k = cleaned.substring(0, eq).trim()
        var v = cleaned.substring(eq + 1).trim()
        if ((v.startsWith("\"") && v.endsWith("\"") && v.length >= 2) ||
            (v.startsWith("'") && v.endsWith("'") && v.length >= 2)
        ) {
            v = v.substring(1, v.length - 1)
        }
        if (k.isNotEmpty()) map[k] = v
    }
    return map
}

val dotEnv = loadDotEnv(rootProject.file(".env"))

fun secretProp(envKey: String): String? =
    dotEnv[envKey]?.takeIf { it.isNotBlank() }
        ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: (project.findProperty(envKey) as? String)?.takeIf { it.isNotBlank() }

fun isWeakSigningSecret(secret: String?): Boolean {
    if (secret.isNullOrBlank() || secret.length < 16) return true
    val lower = secret.trim().lowercase()
    return lower in setOf("password", "changeme", "123456", "12345678", "android", "secret", "keystore", "cardkeep", "ccmanager")
}

// versionCode counts commits, so every build from a newer commit installs as an update.
// CI checks out full history for this; without git it falls back to 1.
val commitCount: Int = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }.standardOutput.asText.get().trim().toInt()
}.getOrDefault(1)

android {
    namespace = "com.devanandsb.ccmanager"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.devanandsb.ccmanager"
        minSdk = 26
        targetSdk = 36
        versionCode = commitCount
        versionName = "1.0.0" // bump by hand for releases
        androidResources { localeFilters += "en" }
    }

    signingConfigs {
        val storeFilePath = secretProp("RELEASE_STORE_FILE")
        val storePass = secretProp("RELEASE_STORE_PASSWORD")
        val alias = secretProp("RELEASE_KEY_ALIAS")
        val keyPass = secretProp("RELEASE_KEY_PASSWORD")

        fun validateReleaseSigning() {
            if (storeFilePath == null || storePass == null || alias == null || keyPass == null) {
                throw GradleException(
                    "Release signing credentials missing: RELEASE_STORE_FILE, RELEASE_STORE_PASSWORD, " +
                        "RELEASE_KEY_ALIAS, and RELEASE_KEY_PASSWORD must be provided via environment or .env.",
                )
            }
            if (isWeakSigningSecret(storePass) || isWeakSigningSecret(keyPass)) {
                throw GradleException(
                    "Release signing password rejected: RELEASE_STORE_PASSWORD and RELEASE_KEY_PASSWORD " +
                        "must be at least 16 characters and must not use weak placeholder values.",
                )
            }
            val ksFile = rootProject.file(storeFilePath)
            if (!ksFile.isFile) {
                throw GradleException("Release keystore file not found at: ${ksFile.path}")
            }
        }

        val releaseTaskRequested = gradle.startParameter.taskNames.any { raw ->
            val name = raw.substringAfterLast(':')
            name.equals("assembleRelease", ignoreCase = true) ||
                name.equals("bundleRelease", ignoreCase = true)
        }
        if (releaseTaskRequested) {
            validateReleaseSigning()
        }
        gradle.taskGraph.whenReady {
            val runningReleaseBuild = allTasks.any { task ->
                task.project == project && (
                    task.name == "assembleRelease" ||
                        task.name == "bundleRelease" ||
                        task.name == "packageRelease" ||
                        task.name == "signReleaseBundle"
                    )
            }
            if (runningReleaseBuild) {
                validateReleaseSigning()
            }
        }

        if (storeFilePath != null && storePass != null && alias != null && keyPass != null &&
            !isWeakSigningSecret(storePass) && !isWeakSigningSecret(keyPass)
        ) {
            create("release") {
                storeFile = rootProject.file(storeFilePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            // Every phone from the last several years is arm64; this drops ~3 copies of SQLCipher.
            ndk { abiFilters += "arm64-v8a" }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

    lint {
        checkReleaseBuilds = true
        abortOnError = true
        warningsAsErrors = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "/kotlin/**", "/*.txt", "/DebugProbesKt.bin",
                "/META-INF/LICENSE.md", "/META-INF/NOTICE.md", "/META-INF/LICENSE", "/META-INF/NOTICE",
                // BouncyCastle's post-quantum tables (~3 MB); only PDFBox uses BC, for classic PDF encryption.
                "/org/bouncycastle/pqc/**",
            )
        }
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    // Installs the baseline profile (src/main/baseline-prof.txt) so startup and the stack are precompiled.
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.security.crypto)
    implementation(libs.play.integrity)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation("net.zetetic:sqlcipher-android:4.6.1@aar")
    implementation(libs.androidx.sqlite.ktx)

    // v1.1 statement ingestion
    implementation(libs.sun.android.mail)
    implementation(libs.sun.android.activation)
    implementation(libs.pdfbox.android)

    // On-device camera & unbundled offline ML Kit OCR (Play Services pre-fetches OCR model on install).
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.play.services.mlkit.text.recognition)

    testImplementation(libs.junit)
    // Desktop PDFBox (same 2.0.27 base as the Android port) so StatementProbe can read real PDFs on the JVM.
    testImplementation(libs.pdfbox.desktop)
}
