pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Only the two libraries the patcher itself builds on (its ARSCLib and smali forks)
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.MorpheApp")
                includeGroup("com.github.MorpheApp.smali")
            }
        }
    }
}

rootProject.name = "Patchwork"
include(":app", ":engine", ":hook", ":nag", ":e2e")
