import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

// CI counts its runs, so every build on GitHub is newer than the one before it
val buildNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").map { it.toInt() }.getOrElse(0)
val releaseKeystore = providers.environmentVariable("PATCHWORK_KEYSTORE").orNull?.let(::file)
val releasePassword = providers.environmentVariable("PATCHWORK_KEYSTORE_PASSWORD").orNull

android {
    namespace = "io.github.davidggjg.patchwork"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.davidggjg.patchwork"
        minSdk = 26
        targetSdk = 36
        versionCode = 1000 + buildNumber
        versionName = "1.0.$buildNumber"
        buildConfigField("String", "REPOSITORY", "\"davidggjg/APKPatching\"")
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = releaseKeystore
            storePassword = releasePassword
            keyAlias = "patchwork"
            keyPassword = releasePassword
        }
    }

    buildTypes {
        debug {
            // Installs next to the real app, as it is signed with another key
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
                // For running the shrunk app on a test device, never for publishing it
                ?: if (project.hasProperty("debugSigned")) signingConfigs.getByName("debug") else null
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    sourceSets["main"].assets.srcDir(rootProject.file("catalog"))
    androidResources {
        generateLocaleConfig = false
        ignoreAssetsPatterns += "exclude.txt"
    }

    packaging {
        // The linker preloads the heap override from a file, so it has to be unpacked
        jniLibs.useLegacyPackaging = true
        resources.excludes += listOf(
            "META-INF/{AL2.0,LGPL2.1,LICENSE*,NOTICE*,DEPENDENCIES,INDEX.LIST,versions/**}",
            "META-INF/*.kotlin_module", "smali.properties", "baksmali.properties"
        )
    }

    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.maxHeapSize = "3g"
            // The screens are drawn into build/screenshots, to look at rather than to compare
            it.systemProperty("roborazzi.test.record", "true")
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            it.outputs.dir(layout.buildDirectory.dir("screenshots"))
        }
    }

    lint { disable += listOf("MissingTranslation", "QueryAllPackagesPermission") }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":engine"))
    implementation(project(":hook"))

    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.splash)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testImplementation(libs.test.ext)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
