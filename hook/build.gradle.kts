plugins {
    alias(libs.plugins.android.library)
}

// The code that ends up inside patched apps. Plain Java on purpose: it must not drag the Kotlin
// standard library, AndroidX or a single resource into an app we know nothing about.
android {
    namespace = "io.github.davidggjg.patchwork.hook"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 21 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
