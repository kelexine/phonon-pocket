# Author: kelexine <https://github.com/kelexine>
# Purpose: Unified build, test, and packaging commands for Phonon Pocket (Android + Rust workspace).

set shell := ["bash", "-euo", "pipefail", "-c"]

android_home := env_var_or_default("ANDROID_HOME", env_var("HOME") + "/Android/Sdk")
android_ndk := env_var_or_default("ANDROID_NDK_HOME", android_home + "/ndk/30.0.16248370")
abi := "arm64-v8a"
api_level := "30"
jni_out := "core-native/src/main/jniLibs"

# List available recipes
default:
    @just --list

# Build Android arm64-v8a JNI library (libphonon_pocket_jni.so)
jni:
    cd rust && \
        ANDROID_HOME="{{android_home}}" \
        ANDROID_NDK_HOME="{{android_ndk}}" \
        cargo ndk -t {{abi}} --platform {{api_level}} \
            -o "../{{jni_out}}" \
            build --profile release-mobile --package phonon-ffi

# Build release APK (uses apksign; pass KEYSTORE_FILE/KEYSTORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD to sign)
apk:
    #!/usr/bin/env bash
    set -euo pipefail
    export ANDROID_HOME="{{android_home}}"
    args=()
    for var in KEYSTORE_FILE KEYSTORE_PASSWORD KEY_ALIAS KEY_PASSWORD; do
        if [[ -n "${!var:-}" ]]; then
            args+=("-P${var}=${!var}")
        fi
    done
    ./gradlew :app:assembleRelease "${args[@]}"

# Build desktop phonon-tts CLI binary in release mode
cli:
    cargo build --manifest-path rust/Cargo.toml --release --package phonon-cli

# Build JNI lib, release APK, and desktop CLI binary
all: jni apk cli

# Run Rust core unit and integration tests
test-rust:
    cargo test --manifest-path rust/Cargo.toml --package phonon-core

# Run Android LLM provider/validator unit tests
test-android:
    ANDROID_HOME="{{android_home}}" ./gradlew :feature-llm:testDebugUnitTest

# Run all fast Rust and Android test suites
test: test-rust test-android

# Clean Gradle and Rust build artifacts
clean:
    ./gradlew clean
    cargo clean --manifest-path rust/Cargo.toml
