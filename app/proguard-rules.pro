# Patch bundles are compiled against the patcher, smali and Kotlin and find them by name at run time
-dontobfuscate
-keep class app.morphe.patcher.** { *; }
-keep class com.android.tools.smali.** { *; }
-keep class com.google.common.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class org.w3c.dom.** { *; }
-keepnames class com.android.apksig.internal.** { *; }
-keepnames class org.xmlpull.** { *; }

# apksig fills its ASN.1 models by reflection
-keepclassmembers class com.android.apksig.internal.** {
    <init>();
    <fields>;
}
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }

# Started by app_process, by name
-keep class io.github.davidggjg.patchwork.engine.EngineHost { *; }

-dontwarn android.content.res.**
-dontwarn com.google.j2objc.annotations.*
-dontwarn java.awt.**
-dontwarn java.lang.management.**
-dontwarn javax.**
-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
