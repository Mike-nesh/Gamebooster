pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.9.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository { maven { url = uri("https://jitpack.io") } }
            filter {
                includeGroup("com.github.topjohnwu.libsu")
                includeGroup("com.github.Flyfish233")
            }
        }
    }
}

rootProject.name = "Gamebooster"
include(":app")
include(":core", ":privileged")
// Disposable standalone network probe, not part of Gamebooster APK.
include(":vpnprobe")
