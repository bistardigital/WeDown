# Keep Kotlinx Serialization, NewPipeExtractor & WebView JavascriptInterface bridges intact
-keepattributes *Annotation*, InnerClasses, JavascriptInterface
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.weload.app.**$$serializer { *; }
-keepclassmembers class com.weload.app.** { *** Companion; }
-keepclasseswithmembers class com.weload.app.** { kotlinx.serialization.KSerializer serializer(...); }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
