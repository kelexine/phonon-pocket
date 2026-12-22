// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Audio capture, multi-format decoding, quiet-point splitting, and platform-independent VAD.

#[cfg(feature = "stt")]
pub mod audio_in;
#[cfg(feature = "playback")]
pub mod cpal_in;
pub mod split;
#[cfg(any(feature = "playback", test))]
mod stream_thread;
pub mod vad;
pub mod wav_in;

#[cfg(feature = "stt")]
pub use audio_in::{decode_audio_to_mono, load_audio_file};
#[cfg(feature = "playback")]
pub use cpal_in::MicCapture;
pub use split::{find_quietest_point, find_segment_split};
pub use vad::UtteranceSegmenter;
pub use wav_in::{decode_wav_to_mono, load_wav_file, resample_linear};
