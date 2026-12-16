# Plowmap driver app R8 rules. Libraries ship their own consumer rules; these cover what is
# specific to this app plus a few well-known gaps.

# kotlinx.serialization: keep generated serializers and companions of our DTOs.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.plowmap.driver.**$$serializer { *; }
-keepclassmembers class app.plowmap.driver.** {
    *** Companion;
}
-keepclasseswithmembers class app.plowmap.driver.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class app.plowmap.driver.data.** { *; }

# MapLibre uses JNI and reflection from native code.
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**
-dontwarn com.google.auto.value.**

# OkHttp optional TLS providers.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
