# SQLCipher (net.zetetic:sqlcipher-android) ships its own consumer keep rules.
-dontwarn net.zetetic.**

# AndroidX Biometric (androidx.biometric:biometric) ships its own consumer keep rules.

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
