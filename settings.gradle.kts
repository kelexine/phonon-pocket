// Author: kelexine <https://github.com/kelexine>
// Purpose: Gradle settings wiring Phonon Pocket multi-module Android architecture.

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

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "Phonon Pocket"

include(
  ":app",
  ":core-native",
  ":feature-audio",
  ":feature-models",
  ":feature-llm",
  ":feature-tts-service",
)
