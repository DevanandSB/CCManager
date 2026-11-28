# SQLCipher is called from native code via JNI.
-keep class net.zetetic.database.** { *; }
-dontwarn net.zetetic.**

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
