import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { alias(libs.plugins.android.test) }

// Drives the app that users get, shrunk and all, from the outside: ./gradlew :e2e:connectedReleaseAndroidTest -PdebugSigned
android {
    namespace = "io.github.davidggjg.patchwork.e2e"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        create("release") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    targetProjectPath = ":app"
    // A process of its own, so reinstalling an app does not take the test with it
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(libs.test.runner)
    implementation(libs.test.ext)
    implementation(libs.uiautomator)
    implementation(libs.junit)
}
