// Author: kelexine <https://github.com/kelexine>
// Purpose: App module Gradle configuration wiring feature modules, Compose UI, DataStore, and signing configs.

import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
  alias(libs.plugins.lsplugin.apksign)
}

fun gitOutput(vararg args: String): String =
  providers.exec {
    commandLine("git", *args)
    isIgnoreExitValue = true
  }.standardOutput.asText.get().trim()

val gitVersionCode: Int =
  gitOutput("rev-list", "--count", "HEAD").toIntOrNull()?.coerceAtLeast(1) ?: 1

val gitCommitShort: String = gitOutput("rev-parse", "--short", "HEAD").ifEmpty { "unknown" }

val gitVersionName: String = run {
  // CI passes the tag it publishes, so versionName always matches the release it ships in.
  val latestTag = providers.gradleProperty("RELEASE_TAG").orNull?.trim()?.ifEmpty { null }
    ?: gitOutput("describe", "--tags", "--abbrev=0", "--match", "v*")
      .ifEmpty { "v3.0.0" }
  "$latestTag+$gitCommitShort"
}

android {
  namespace = "dev.kelexine"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    applicationId = "dev.kelexine.aistts"
    minSdk = 30
    targetSdk = 37
    versionCode = gitVersionCode
    versionName = gitVersionName
    buildConfigField("String", "GIT_COMMIT", "\"$gitCommitShort\"")

    ndk {
      abiFilters += "arm64-v8a"
    }

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
    debug {
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  testOptions {
    unitTests { isIncludeAndroidResources = true }
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

apksign {
  storeFileProperty = "KEYSTORE_FILE"
  storePasswordProperty = "KEYSTORE_PASSWORD"
  keyAliasProperty = "KEY_ALIAS"
  keyPasswordProperty = "KEY_PASSWORD"
}

dependencies {
  implementation(project(":core-native"))
  implementation(project(":feature-audio"))
  implementation(project(":feature-models"))
  implementation(project(":feature-llm"))
  implementation(project(":feature-tts-service"))

  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.okhttp)

  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
}
