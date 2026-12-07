# SQLCipher is called from native code via JNI.
-keep class net.zetetic.database.** { *; }
-dontwarn net.zetetic.**

# AndroidX BiometricPrompt & FragmentActivity CryptoObject callbacks
-keep class androidx.biometric.** { *; }
-keepclassmembers class androidx.biometric.** { *; }

# Google Play Integrity API
-keep class com.google.android.play.core.integrity.** { *; }
-dontwarn com.google.android.play.core.integrity.**

# Security & Keystore layer (preserve public contracts and DTOs under R8 full mode)
-keep class com.devanandsb.ccmanager.security.HardwareKeyManager { *; }
-keep class com.devanandsb.ccmanager.security.HardwareSecurityTier { *; }
-keep class com.devanandsb.ccmanager.security.HardwareSecurityException { *; }
-keep class com.devanandsb.ccmanager.security.TransactionSigner { *; }
-keep class com.devanandsb.ccmanager.security.SigningChallenge { *; }
-keep class com.devanandsb.ccmanager.security.SignedPayload { *; }
-keep class com.devanandsb.ccmanager.security.SignerResult { *; }
-keep class com.devanandsb.ccmanager.security.SecurityGuard { *; }
-keep class com.devanandsb.ccmanager.security.RuntimeIntegrityReport { *; }
-keep class com.devanandsb.ccmanager.security.IntegrityTokenResult { *; }
-keep class com.devanandsb.ccmanager.ui.SecureCardViewModel { *; }

# JavaMail loads providers and handlers by name from META-INF.
-keep class com.sun.mail.** { *; }
-keep class javax.mail.** { *; }
-keep class javax.activation.** { *; }
-keep class myjava.awt.datatransfer.** { *; }
-dontwarn java.awt.**
-dontwarn java.beans.**
-dontwarn javax.security.**
-dontwarn com.sun.mail.**
-dontwarn javax.activation.**
-dontwarn org.apache.harmony.**

# PDFBox resolves filters, fonts and security handlers reflectively.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.gemalto.jp2.**
-dontwarn com.tom_roush.**

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.devanandsb.ccmanager.statementparser.domain.model.**$$serializer { *; }
-keepclassmembers class com.devanandsb.ccmanager.statementparser.domain.model.** {
    *** Companion;
}

# Strip verbose/debug/info/warning logs in release builds.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static boolean isLoggable(java.lang.String, int);
}
