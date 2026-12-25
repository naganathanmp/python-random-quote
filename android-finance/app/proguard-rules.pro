# Open-source app: keep names readable (no obfuscation); only unused code is removed.
-dontobfuscate
-keep class com.kosh.app.data.** { *; }
-keep class com.kosh.app.core.** { *; }
-keepclassmembers enum * { *; }

# SQLCipher calls back into Java from native code.
-keep class net.zetetic.database.** { *; }
-dontwarn net.zetetic.database.**

# PDFBox loads fonts, filters and security handlers by name.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.tom_roush.**
-dontwarn com.gemalto.jp2.**

# JavaMail providers are found by name from META-INF.
-keep class com.sun.mail.** { *; }
-keep class javax.mail.** { *; }
-keep class javax.activation.** { *; }
-keep class myjava.awt.datatransfer.** { *; }
-dontwarn java.awt.**
-dontwarn javax.security.**
-dontwarn java.beans.**

# MASVS-STORAGE-2: release builds write no debug/info lines to logcat.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
