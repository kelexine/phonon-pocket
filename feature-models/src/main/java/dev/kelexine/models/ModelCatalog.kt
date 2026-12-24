// Author: kelexine <https://github.com/kelexine>
// Purpose: Model catalog, file manifests, SHA-256 verification metadata, and full model/dependency license registry.

package dev.kelexine.models

/** Identifier for downloadable speech model bundles in Phonon Pocket. */
enum class ModelBundleId(val dirName: String, val isTts: Boolean = false) {
  PHONON_TTS_4_5M_Q8("phonon-4.5m-en-9voices", isTts = true),
  PHONON_TTS_13_3M_Q8("phonon-13.3m-en", isTts = true),
  PHONON_TTS_31M_Q8("phonon-31m-en", isTts = true),
  MOONSHINE_STT_TINY_Q8("moonshine-streaming-tiny", isTts = false),
}

/** One file within a Hugging Face model repository. */
data class ModelFileSpec(
  val filename: String,
  val expectedMinBytes: Long = 16L,
  val expectedSha256: String? = null,
  val isGgufWeights: Boolean = false,
  val isJsonConfig: Boolean = false,
)

/** Complete metadata for an on-device speech model bundle. */
data class ModelBundleSpec(
  val id: ModelBundleId,
  val displayName: String,
  val repoId: String,
  val role: String,
  val approxSizeBytes: Long,
  val requiresHfToken: Boolean,
  val licenseName: String,
  val licenseUrl: String,
  val attributionNotice: String,
  val nonCommercialOnly: Boolean,
  val files: List<ModelFileSpec>,
)

/** Open-source license entry for third-party libraries and model weights. */
data class LicenseAttribution(
  val component: String,
  val author: String,
  val license: String,
  val url: String,
  val notes: String,
)

object ModelCatalog {
  val phononTts = ModelBundleSpec(
    id = ModelBundleId.PHONON_TTS_4_5M_Q8,
    displayName = "Phonon 4.5M EN (9 Voices, Q8)",
    repoId = "gradium/phonon-4.5m-en-9voices",
    role = "On-Device TTS (24 kHz, 9 built-in voices)",
    approxSizeBytes = 14L * 1024L * 1024L,
    requiresHfToken = true,
    licenseName = "CC BY-NC 4.0",
    licenseUrl = "https://creativecommons.org/licenses/by-nc/4.0/",
    attributionNotice = "Weights, tokenizer, and 9 voices by Gradium AI (gradium/phonon-4.5m-en-9voices), licensed under CC BY-NC 4.0 (Non-Commercial use only).",
    nonCommercialOnly = true,
    files = listOf(
      ModelFileSpec("config.json", expectedMinBytes = 64L, isJsonConfig = true),
      ModelFileSpec("model.q8.gguf", expectedMinBytes = 1_000_000L, isGgufWeights = true),
      ModelFileSpec("tokenizer.json", expectedMinBytes = 512L, isJsonConfig = true),
      ModelFileSpec("tokenizer.model", expectedMinBytes = 512L),
    ),
  )

  val phononTts13M = ModelBundleSpec(
    id = ModelBundleId.PHONON_TTS_13_3M_Q8,
    displayName = "Phonon 13.3M EN (Q8)",
    repoId = "gradium/phonon-13.3m-en",
    role = "On-Device TTS (24 kHz, drifting flow, default voice)",
    approxSizeBytes = 23L * 1024L * 1024L,
    requiresHfToken = true,
    licenseName = "CC BY-NC 4.0",
    licenseUrl = "https://creativecommons.org/licenses/by-nc/4.0/",
    attributionNotice = "Weights and tokenizer by Gradium AI (gradium/phonon-13.3m-en), licensed under CC BY-NC 4.0 (Non-Commercial use only).",
    nonCommercialOnly = true,
    files = listOf(
      ModelFileSpec("config.json", expectedMinBytes = 64L, isJsonConfig = true),
      ModelFileSpec("model.q8.gguf", expectedMinBytes = 10_000_000L, isGgufWeights = true),
      ModelFileSpec("default-voice.safetensors", expectedMinBytes = 1_024L),
      ModelFileSpec("tokenizer.json", expectedMinBytes = 512L, isJsonConfig = true),
      ModelFileSpec("tokenizer.model", expectedMinBytes = 512L),
    ),
  )

  val phononTts31M = ModelBundleSpec(
    id = ModelBundleId.PHONON_TTS_31M_Q8,
    displayName = "Phonon 31M EN (Q8, Apache 2.0)",
    repoId = "gradium/phonon-31m-en",
    role = "On-Device TTS (24 kHz, highest quality, no token needed)",
    approxSizeBytes = 66L * 1024L * 1024L,
    requiresHfToken = false,
    licenseName = "Apache 2.0",
    licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
    attributionNotice = "Weights and tokenizer by Gradium AI (gradium/phonon-31m-en), licensed under Apache 2.0.",
    nonCommercialOnly = false,
    files = listOf(
      ModelFileSpec("config.json", expectedMinBytes = 64L, isJsonConfig = true),
      ModelFileSpec("model.q8.gguf", expectedMinBytes = 30_000_000L, isGgufWeights = true),
      ModelFileSpec("default-voice.safetensors", expectedMinBytes = 1_024L),
      ModelFileSpec("tokenizer.json", expectedMinBytes = 512L, isJsonConfig = true),
      ModelFileSpec("tokenizer.model", expectedMinBytes = 512L),
    ),
  )

  val moonshineStt = ModelBundleSpec(
    id = ModelBundleId.MOONSHINE_STT_TINY_Q8,
    displayName = "Moonshine Streaming Tiny (Q8_0)",
    repoId = "kelexine/moonshine-streaming-tiny-q8",
    role = "On-Device STT (16 kHz, 83.6 MB Q8_0 GGUF)",
    approxSizeBytes = 86L * 1024L * 1024L,
    requiresHfToken = false,
    licenseName = "MIT License",
    licenseUrl = "https://opensource.org/licenses/MIT",
    attributionNotice = "Moonshine Streaming Tiny by Moonshine AI, quantized to Q8_0 GGUF by kelexine (kelexine/moonshine-streaming-tiny-q8), MIT License.",
    nonCommercialOnly = false,
    files = listOf(
      ModelFileSpec("config.json", expectedMinBytes = 64L, isJsonConfig = true),
      ModelFileSpec("generation_config.json", expectedMinBytes = 16L, isJsonConfig = true),
      ModelFileSpec("moonshine-streaming-tiny-Q8_0.gguf", expectedMinBytes = 50_000_000L, isGgufWeights = true),
      ModelFileSpec("preprocessor_config.json", expectedMinBytes = 16L, isJsonConfig = true),
      ModelFileSpec("processor_config.json", expectedMinBytes = 16L, isJsonConfig = true),
      ModelFileSpec("special_tokens_map.json", expectedMinBytes = 16L, isJsonConfig = true),
      ModelFileSpec("tokenizer.json", expectedMinBytes = 1_024L, isJsonConfig = true),
      ModelFileSpec("tokenizer_config.json", expectedMinBytes = 16L, isJsonConfig = true),
    ),
  )

  val ttsBundles: List<ModelBundleSpec> = listOf(phononTts, phononTts13M, phononTts31M)

  val allBundles: List<ModelBundleSpec> = listOf(phononTts, phononTts13M, phononTts31M, moonshineStt)

  /** Single default voice used by checkpoints without a named built-in voice set. */
  const val DEFAULT_MODEL_VOICE = "default"

  /** Only the 4.5M 9-voices checkpoint ships multiple selectable built-in voices. */
  fun supportsBuiltinVoices(id: ModelBundleId): Boolean =
    id == ModelBundleId.PHONON_TTS_4_5M_Q8

  /** Effective synthesis voice for [requestedVoice], falling back to the model default. */
  fun effectiveVoiceFor(id: ModelBundleId, requestedVoice: String): String =
    if (supportsBuiltinVoices(id)) requestedVoice else DEFAULT_MODEL_VOICE

  fun findById(id: ModelBundleId): ModelBundleSpec =
    allBundles.first { it.id == id }

  /** Audited license registry covering models, Rust crates, Oboe, and Android libraries. */
  val licenseAttributions: List<LicenseAttribution> = listOf(
    LicenseAttribution(
      component = "Phonon 4.5M EN 9-Voices Weights",
      author = "Gradium AI",
      license = "CC BY-NC 4.0 (Non-Commercial)",
      url = "https://huggingface.co/gradium/phonon-4.5m-en-9voices",
      notes = "Non-commercial attribution required. Phonon Pocket is strictly non-commercial.",
    ),
    LicenseAttribution(
      component = "Phonon 13.3M EN Weights",
      author = "Gradium AI",
      license = "CC BY-NC 4.0 (Non-Commercial)",
      url = "https://huggingface.co/gradium/phonon-13.3m-en",
      notes = "Optional gated TTS upgrade using drifting flow and default voice embedding.",
    ),
    LicenseAttribution(
      component = "Phonon 31M EN Weights",
      author = "Gradium AI",
      license = "Apache-2.0",
      url = "https://huggingface.co/gradium/phonon-31m-en",
      notes = "Optional ungated high-quality English TTS model with default voice embedding.",
    ),
    LicenseAttribution(
      component = "Moonshine Streaming Tiny & Q8_0 GGUF",
      author = "Moonshine AI / kelexine",
      license = "MIT License",
      url = "https://huggingface.co/kelexine/moonshine-streaming-tiny-q8",
      notes = "On-device English ASR weights and tokenizer.",
    ),
    LicenseAttribution(
      component = "phonon-tts Core Pipeline",
      author = "kelexine",
      license = "MIT OR Apache-2.0",
      url = "https://github.com/kelexine/phonon-tts",
      notes = "Pure-Rust Moonshine STT runtime, Phonon TTS wrapper, VAD, chunker, and SSE parser.",
    ),
    LicenseAttribution(
      component = "ptts & xn Inference Runtime",
      author = "Gradium AI",
      license = "MIT OR Apache-2.0",
      url = "https://github.com/gradium-ai/xn-ptts",
      notes = "Pure-Rust tensor and Phonon speech synthesis engine.",
    ),
    LicenseAttribution(
      component = "Google Oboe & oboe-rs",
      author = "Google / oboe-rs contributors",
      license = "Apache-2.0",
      url = "https://github.com/google/oboe",
      notes = "Low-latency Android AAudio / OpenSL ES audio I/O behind AudioOutputSink/AudioInputSource traits.",
    ),
    LicenseAttribution(
      component = "Hugging Face tokenizers & symphonia",
      author = "Hugging Face / Symphonia contributors",
      license = "Apache-2.0 / MPL-2.0",
      url = "https://github.com/huggingface/tokenizers",
      notes = "Tokenizer decoding and multi-format audio decoding.",
    ),
    LicenseAttribution(
      component = "AndroidX, Jetpack Compose, OkHttp, Moshi",
      author = "Google / Square",
      license = "Apache-2.0",
      url = "https://www.apache.org/licenses/LICENSE-2.0",
      notes = "UI, navigation, preferences, and streaming HTTP client.",
    ),
  )
}
