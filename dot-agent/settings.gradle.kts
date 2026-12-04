// Standalone Gradle project: "Dot" — an on-device AI agent that can drive the
// phone UI (Accessibility) on top of any OpenAI-compatible / Anthropic / Gemini
// provider you configure yourself.
//
// It is intentionally NOT part of the root MonoScan3D build: it is a separate
// app with its own dependency set, so the scanner and the agent never block
// each other. Open this folder in Android Studio, or build it from CLI:
//
//   cd dot-agent && ./gradlew :app:assembleDebug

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

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "DotAgent"
include(":app")