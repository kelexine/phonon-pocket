# Phonon Pocket

On-device Phonon TTS, Moonshine STT, and hardened LLM voice assistant for Android (`arm64-v8a`).

## What is this?

Phonon Pocket is a multi-module Android app backed by a pure-Rust speech workspace (`phonon-core`, `phonon-ffi`, `phonon-cli`). It runs **Phonon 4.5M EN** text-to-speech (24 kHz, 9 built-in voices) and **Moonshine Streaming Tiny** speech-to-text locally on device over a panic-safe JNI bridge and Oboe low-latency audio, paired with a system `TextToSpeechService` and a push-to-talk voice chat UI.

## Features

- **On-device speech engine (Rust + Oboe):** `ptts` 0.9.0 Phonon TTS (`Q8`/`F32`) and Moonshine Streaming Tiny STT (`Q8`/`F32`) kept resident in memory via `EngineRegistry` with `trim_memory` eviction tiers.
- **Android System TTS Service:** exposes Phonon's 9 built-in English voices to TalkBack and other apps via `TextToSpeechService`.
- **Hardened LLM provider routing:** internal allowlisted providers only — no arbitrary URL egress:
  - **OpenAI:** `https://api.openai.com/v1/chat/completions` (default: `gpt-6-luna`)
  - **Anthropic:** `https://api.anthropic.com/v1/messages` (default: `claude-sonnet-5-6`)
  - **Gemini:** `https://generativelanguage.googleapis.com/v1beta/openai/chat/completions` (default: `gemini-4-hydrogen`)
  - **NVIDIA NIM:** `https://integrate.api.nvidia.com/v1/chat/completions` (default: `nvidia/nemotron-3-nano-30b-a3b`)
  - **Local (loopback only):** `127.0.0.1`, `localhost`, or `::1` — wildcard binds (`0.0.0.0`, `::`) and non-loopback hosts are rejected.
- **Encrypted secret storage:** API keys and the Hugging Face token are encrypted with a non-exportable Android Keystore `AES-256-GCM` key into `filesDir/secrets/`.
- **Real-device benchmark lab & A/B matrix:** measures TTS/STT cold load time, TTFA, RTF, and peak RSS; compares every installed Phonon TTS checkpoint sequentially with the same utterance and STT setup, and saves successful runs locally as regression history; JSON export tags every run with app version/commit, device model, and cold/warm engine state for safe cross-build and cross-device comparisons.

## Benchmarks

Full 5-paragraph essay round-trip run on Cubot P50 (ARM64) with **MediaTek Helio P22** (8× Cortex-A53, 154.00 s total audio):

| Run | Audio | TTS Load | STT Load | TTFA | TTS RTF | STT RTF | Peak VmHWM |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 9:26 (Para 1) | 35.44 s | 185 ms | 1563 ms | 165 ms | 0.367x (2.72×) | 0.411x (2.43×) | 592.4 MB |
| 9:29 (Para 2) | 33.12 s | 256 ms | 1583 ms | 160 ms | 0.421x (2.38×) | 0.442x (2.26×) | 592.4 MB |
| 9:33 (Para 3) | 34.24 s | 185 ms | 1648 ms | 213 ms | 0.537x (1.86×) | 0.464x (2.16×) | 592.4 MB |
| 9:35 (Para 4) | 31.20 s | 253 ms | 1858 ms | 154 ms | 0.479x (2.09×) | 0.402x (2.49×) | 592.4 MB |
| 9:38 (Para 5) | 20.00 s | 183 ms | 1325 ms | 174 ms | 0.401x (2.49×) | 0.447x (2.24×) | 592.4 MB |

- **Averages:** 173 ms TTFA, 0.441x TTS RTF (~2.3× real-time), 0.433x STT RTF (~2.3× real-time).
- **Memory:** flat 592.4 MB (606,608 KB) peak `VmHWM` across all 5 runs.
- **Accuracy:** 3 single-word slips (`shipper`, `supple`, `mishairs`) across 2 min 34 s of speech; 100% verbatim on Paragraph 5 (20.00 s).

## Installation

### Prerequisites

- JDK 17+ and Android SDK (compileSdk 37, minSdk 30, `arm64-v8a`)
- Rust toolchain with `aarch64-linux-android` target and `cargo-ndk`
- Android NDK (r30 tested)

### Quickstart with `just`

```bash
just all      # Build arm64-v8a JNI library, release APK, and desktop phonon-tts CLI
just jni      # Build only arm64-v8a libphonon_pocket_jni.so
just apk      # Build only app-release.apk (passes KEYSTORE_*/KEY_* env vars to apksign)
just cli      # Build only desktop phonon-tts release binary
just test     # Run phonon-core and feature-llm tests
```

GitHub Actions builds and tests on `main` (`.github/workflows/ci.yml`), and publishes tagged `v*` releases (`.github/workflows/release.yml`) with the signed `arm64-v8a` APK, `arm64-v8a` JNI tarball, `x86_64` and `aarch64` Linux CLI tarballs, and `SHA256SUMS.txt`.

## Usage

1. Open **Models** and download:
   - **Phonon 4.5M EN (9 Voices, Q8)** from `gradium/phonon-4.5m-en-9voices` (gated repo — requires accepting terms on Hugging Face and saving an `hf_…` access token).
   - **Moonshine Streaming Tiny (Q8)** (no token required).
2. Open **Settings** → **LLM Configuration**, choose an LLM provider (`OpenAI`, `Anthropic`, `Gemini`, `NVIDIA NIM`, or loopback-only `Local`), set your model ID, and save your API key.
3. Open **Voice Chat** for push-to-talk streaming conversations with `<think>...</think>` reasoning separation and barge-in interruption, or **Voices & TTS** to preview voices and configure Phonon as your system TTS engine (9 built-in voices on Phonon 4.5M EN; single model-default voice on Phonon 13.3M / 31M EN).
4. Use **Lab** for real-device speech benchmarks: run a single benchmark, compare all installed TTS checkpoints in the A/B matrix, review saved history with previous/baseline regression deltas, and share the versioned JSON export. Use **Settings** for **Open-Source Licenses** and **About** (tap the version number to check for updates manually).

### Desktop CLI (`phonon-cli`)

The Rust workspace also includes a desktop binary (`phonon-tts`):

```bash
cargo run --manifest-path rust/Cargo.toml --bin phonon-tts -- --help
```

### Tests

```bash
# App Robolectric tests, including Lab benchmark history and A/B matrix UI
./gradlew :app:testDebugUnitTest

# LLM provider allowlist, loopback validation, and SSE parser tests
./gradlew :feature-llm:testDebugUnitTest

# Rust core unit and integration tests
cargo test --manifest-path rust/Cargo.toml -p phonon-core
```

## Architecture

```text
phonon-pocket/
├── app/                     # Jetpack Compose UI, ViewModel, Keystore SecureSecretStore, DataStore settings
├── core-native/             # JNI bridge (PhononNativeBridge), EngineManager, arm64-v8a jniLibs
├── feature-audio/           # AudioFocus & Bluetooth/wired route handling, PCM I/O
├── feature-llm/             # Internal LLM providers, LlmEndpointValidator, OpenAI/Anthropic SSE parsers
├── feature-models/          # Model catalog, SHA-256/GGUF integrity validator, resumable downloads
├── feature-tts-service/     # Android system TextToSpeechService streaming 24 kHz mono PCM
└── rust/
    ├── phonon-core/         # Pure Rust TTS (ptts), Moonshine STT, adaptive VAD, chunker, SSE, audio traits
    ├── phonon-ffi/          # Panic-safe JNI layer (catch_unwind) and OnceLock<EngineRegistry>
    └── phonon-cli/          # Desktop CLI and Axum OpenAI/WebSocket server
```

## Contributing

1. Fork and branch from `main` using `<type>/<short-slug>`.
2. Follow [Conventional Commits](https://www.conventionalcommits.org/) with a single scope and sign-off (`git commit -s`).
3. Ensure `./gradlew :feature-llm:testDebugUnitTest` and `cargo test --manifest-path rust/Cargo.toml -p phonon-core` pass before opening a pull request.
4. Keep `phonon-core` free of CLI/Android UI dependencies and guard every JNI entry point with `jni_guard`.

## License

- **Code:** `MIT OR Apache-2.0` (see package metadata in `rust/*/Cargo.toml`).
- **Model weights:** `gradium/phonon-4.5m-en-9voices` is licensed under **CC BY-NC 4.0** (non-commercial use only). See [rust/MODEL_CARD.md](rust/MODEL_CARD.md) and the in-app license registry in `ModelCatalog.kt`.
