# Keep Kotlinx Serialization & NewPipeExtractor classes intact
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.weload.app.**$$serializer { *; }
-keepclassmembers class com.weload.app.** { *** Companion; }
-keepclasseswithmembers class com.weload.app.** { kotlinx.serialization.KSerializer serializer(...); }
