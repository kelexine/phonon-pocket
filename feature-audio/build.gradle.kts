// Author: kelexine <https://github.com/kelexine>
// Purpose: Gradle build configuration for :feature-audio (Oboe audio, AudioFocus, Bluetooth routing, capture/playback).

plugins {
  alias(libs.plugins.android.library)
}

android {
  namespace = "com.phonon.pocket.audio"
  compileSdk = 37

  defaultConfig {
    minSdk = 24
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  testOptions {
    unitTests { isIncludeAndroidResources = true }
  }
}

dependencies {
  implementation(project(":core-native"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.core)
}
