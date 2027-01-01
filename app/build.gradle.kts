import java.io.File

plugins {
    id("com.android.application")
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
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.devanandsb.ccmanager"
        minSdk = 32
        targetSdk = 36
        versionCode = commitCount
        versionName = "1.0.0" // bump by hand for releases
        androidResources {
            localeFilters += "en"
            noCompress += listOf("tflite", "binarypb")
        }
        buildConfigField("boolean", "OFFLINE_BUILD", "false")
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
            (name.startsWith("assemble", ignoreCase = true) || name.startsWith("bundle", ignoreCase = true)) &&
                name.endsWith("Release", ignoreCase = true)
        }
        if (releaseTaskRequested) {
            validateReleaseSigning()
        }
        gradle.taskGraph.whenReady {
            val runningReleaseBuild = allTasks.any { task ->
                task.project == project && (
                    (task.name.startsWith("assemble") && task.name.endsWith("Release")) ||
                        (task.name.startsWith("bundle") && task.name.endsWith("Release")) ||
                        (task.name.startsWith("package") && task.name.endsWith("Release")) ||
                        (task.name.startsWith("sign") && task.name.endsWith("ReleaseBundle"))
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
                    enableV1Signing = false
                    enableV2Signing = true
                }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            // Target arm64-v8a (minSdk 32); avoids bundling duplicate x86/x86_64/armeabi-v7a native libs.
            ndk { abiFilters += "arm64-v8a" }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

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
            )
        }
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.fragment:fragment-ktx:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.biometric:biometric:1.4.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("net.zetetic:sqlcipher-android:4.22.0@aar")
    implementation("androidx.sqlite:sqlite-ktx:2.7.1")

    // Statement ingestion (offline PDF parsing + Gmail OAuth read-only API + TLS-only IMAP for other providers).
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("com.sun.mail:android-mail:1.6.8")
    implementation("com.sun.mail:android-activation:1.6.8")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Hybrid Post-Quantum Cryptography (FIPS 203 ML-KEM-768, FIPS 204 ML-DSA-65, Argon2id).
    // Uses jdk15to18 to stay binary-compatible with pdfbox-android (no duplicate BC classes);
    // called strictly via lightweight API — never register BouncyCastleProvider globally.
    implementation("org.bouncycastle:bcprov-jdk15to18:1.87")
    constraints {
        implementation("org.bouncycastle:bcpkix-jdk15to18:1.87") {
            because("Keep Bouncy Castle modules aligned with bcprov-jdk15to18:1.87")
        }
        implementation("org.bouncycastle:bcutil-jdk15to18:1.87") {
            because("Keep Bouncy Castle modules aligned with bcprov-jdk15to18:1.87")
        }
    }

    // On-device camera & bundled 100% offline ML Kit OCR (model ships inside the APK; zero Play Services IPC).
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.apache.pdfbox:pdfbox:3.0.8")
}
