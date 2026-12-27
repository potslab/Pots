rootProject.name = "Pots"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        // piper-phonemize (the Piper TTS text frontend) is published via JitPack only.
        maven("https://jitpack.io")
    }
}

include(":composeApp")
include(":androidApp")
include(":screenshotTests")
// Headless Pots Device Agent: the same agent sources as the desktop app, packaged as a tiny
// standalone JVM distribution with a bundled runtime (scripts in device-agent/packaging).
include(":device-agent")
