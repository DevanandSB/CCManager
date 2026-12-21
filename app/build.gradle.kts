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
            val ksFile = rootProject.file(storeFilePath)
            if (ksFile.isFile) {
                create("release") {
                    storeFile = ksFile
                    storePassword = storePass
                    keyAlias = alias
                    keyPassword = keyPass
                    enableV1Signing = true
                    enableV2Signing = true
                }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release")
            ndk { abiFilters += setOf("arm64-v8a", "x86_64", "armeabi-v7a", "x86") }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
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
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.google.android.play:integrity:1.4.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")
    implementation("net.zetetic:sqlcipher-android:4.6.1@aar")
    implementation("androidx.sqlite:sqlite-ktx:2.5.1")

    // v1.1 statement ingestion
    implementation("com.sun.mail:android-mail:1.6.7")
    implementation("com.sun.mail:android-activation:1.6.7")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // On-device camera and bundled ML Kit OCR model; recognition works without a Play Services download.
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.apache.pdfbox:pdfbox:2.0.27")
}
