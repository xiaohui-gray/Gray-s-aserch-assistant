# JS 桥方法通过反射调用，混淆时必须保留
-keepclassmembers class com.hui.searchassistant.bridge.** {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.hui.searchassistant.**$$serializer { *; }
-keepclassmembers class com.hui.searchassistant.** { *** Companion; }
-keepclasseswithmembers class com.hui.searchassistant.** { kotlinx.serialization.KSerializer serializer(...); }
