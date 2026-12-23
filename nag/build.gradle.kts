plugins {
    alias(libs.plugins.android.library)
}

// What some patches bring along: code that greets the user with dialogs nobody asked for. Only the
// tests patch it into an app, to see that Patchwork keeps it quiet.
android {
    namespace = "io.github.davidggjg.patchwork.nag"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 21 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
