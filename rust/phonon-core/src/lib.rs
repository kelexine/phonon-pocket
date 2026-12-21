// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Pure library root exporting Phonon TTS, Moonshine STT, audio traits, VAD, chunker, and SSE helpers.

pub mod audio;
pub mod capture;
pub mod config;
pub mod engine;
pub mod error;
pub mod llm;
#[cfg(feature = "playback")]
pub mod playback;
pub mod resample;
#[cfg(feature = "stt")]
pub mod stt;

pub use audio::{AudioInputSource, AudioOutputSink, MemoryAudioSink, MemoryAudioSource};
pub use capture::vad::UtteranceSegmenter;
pub use config::{BUILTIN_VOICES, EngineConfig, QuantMode, resolve_voice_name};
pub use engine::{SynthesisRequest, TextChunker, TtsEngine};
pub use error::{Error, Result};
#[cfg(feature = "stt")]
pub use stt::{SttConfig, SttEngine, SttQuantMode};
