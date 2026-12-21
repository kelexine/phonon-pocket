// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Desktop live audio playback exports (cpal backend implementing AudioOutputSink).

pub mod cpal_out;
pub use cpal_out::AudioPlayer;
