# SQLCipher (net.zetetic:sqlcipher-android) ships its own consumer keep rules.
-dontwarn net.zetetic.**

# AndroidX Biometric (androidx.biometric:biometric) ships its own consumer keep rules.

# Google Play Integrity API (no bundled consumer rules in AAR).
-keep class com.google.android.play.core.integrity.** { *; }
-dontwarn com.google.android.play.core.integrity.**

# JavaMail loads IMAP providers and mailcap content handlers reflectively from META-INF.
-keep class com.sun.mail.imap.IMAPProvider { <init>(); }
-keep class com.sun.mail.imap.IMAPSSLProvider { <init>(); }
-keep class com.sun.mail.imap.IMAPStore { <init>(...); }
-keep class com.sun.mail.imap.IMAPSSLStore { <init>(...); }
-keep class com.sun.mail.handlers.** { *; }
-dontwarn java.awt.**
-dontwarn java.beans.**
-dontwarn javax.security.**
-dontwarn com.sun.mail.**
-dontwarn javax.activation.**
-dontwarn org.apache.harmony.**

# PDFBox ships its own consumer rules for SecurityHandler subclasses and documentinterchange.
# Keep the encryption package intact for reflective handler/policy lookup on locked PDFs.
-keep class com.tom_roush.pdfbox.pdmodel.encryption.** { *; }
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
