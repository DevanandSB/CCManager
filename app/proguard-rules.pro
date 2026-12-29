# SQLCipher (net.zetetic:sqlcipher-android) ships its own consumer keep rules.
-dontwarn net.zetetic.**

# AndroidX Biometric (androidx.biometric:biometric) ships its own consumer keep rules.

# JavaMail loads IMAP providers and mailcap content handlers reflectively from META-INF (Gmail/IMAP sync).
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

# ML Kit / Firebase Components instantiate ComponentRegistrar subclasses reflectively via
# Class.forName().getDeclaredConstructor().newInstance(). firebase-components:16.1.0 only ships
# `-keep class * implements ComponentRegistrar` without `{ <init>(); }`, so R8 full mode strips
# the no-arg constructors — causing NullPointerException in BOTH Card Scanner and PDF OCR.
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
    java.util.List getComponents();
}

# Strip verbose/debug/info/warning logs in release builds.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static boolean isLoggable(java.lang.String, int);
}
