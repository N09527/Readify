# Preserve OpenCC4J dictionary resources and classes
-keep class com.github.houbb.opencc4j.** { *; }
-dontwarn com.github.houbb.opencc4j.**

# Preserve PDFBox-Android & 7-Zip-JBinding JNI classes
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-keep class net.sf.sevenzipjbinding.** { *; }
-dontwarn net.sf.sevenzipjbinding.**

# Preserve Tachiyomi / Mihon Extension API classes for dynamic APK classloading
-keep class eu.kanade.tachiyomi.** { *; }
-keep class uy.kohesive.injekt.** { *; }
-keep class org.koin.** { *; }
-keep class okhttp3.** { *; }
-keep class com.squareup.zstd.** { *; }
-keep class okio.** { *; }
-keep class rx.** { *; }
-keep class org.jsoup.** { *; }
-keep class androidx.preference.** { *; }
-keep class com.google.android.material.** { *; }
-keep class app.cash.quickjs.** { *; }
-keep class kotlin.reflect.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep class nl.adaptivity.xmlutil.** { *; }
-dontwarn rx.**
-dontwarn com.google.android.material.**
