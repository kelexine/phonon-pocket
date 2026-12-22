// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Platform-independent audio I/O traits with cpal (desktop), Oboe (Android), and in-memory test backends.

#[cfg(all(target_os = "android", feature = "oboe-audio"))]
pub mod oboe_backend;
pub mod ring_buffer;

use std::collections::VecDeque;
use std::sync::{Arc, Mutex};

use crate::error::{Error, Result};

/// Live audio output sink accepting mono `f32` PCM samples in `[-1.0, 1.0]`.
pub trait AudioOutputSink: Send + Sync {
    fn sample_rate(&self) -> u32;
    fn push_samples(&self, samples: &[f32]) -> Result<()>;
    fn flush(&self) -> Result<()>;
    fn drain(&self);
    fn stop(&self);
}

/// Live audio input source producing mono `f32` PCM chunks at the target sample rate.
pub trait AudioInputSource: Send {
    fn sample_rate(&self) -> u32;
    fn recv(&self) -> Result<Vec<f32>>;
    fn try_recv(&self) -> Option<Vec<f32>>;
    fn drain_pending(&self) -> usize;
    fn stop(&self);
}

/// Deterministic in-memory [`AudioOutputSink`] used by unit and integration tests.
#[derive(Clone, Debug)]
pub struct MemoryAudioSink {
    sample_rate: u32,
    samples: Arc<Mutex<Vec<f32>>>,
    stopped: Arc<Mutex<bool>>,
}

impl MemoryAudioSink {
    #[must_use]
    pub fn new(sample_rate: u32) -> Self {
        Self {
            sample_rate,
            samples: Arc::new(Mutex::new(Vec::new())),
            stopped: Arc::new(Mutex::new(false)),
        }
    }

    #[must_use]
    pub fn snapshot(&self) -> Vec<f32> {
        self.samples.lock().map(|g| g.clone()).unwrap_or_default()
    }

    #[must_use]
    pub fn is_stopped(&self) -> bool {
        self.stopped.lock().map(|g| *g).unwrap_or(false)
    }
}

impl AudioOutputSink for MemoryAudioSink {
    fn sample_rate(&self) -> u32 {
        self.sample_rate
    }

    fn push_samples(&self, samples: &[f32]) -> Result<()> {
        if self.is_stopped() {
            return Err(Error::Playback("audio sink is stopped".into()));
        }
        let mut guard = self
            .samples
            .lock()
            .map_err(|_| Error::Playback("audio sink mutex poisoned".into()))?;
        guard.extend_from_slice(samples);
        Ok(())
    }

    fn flush(&self) -> Result<()> {
        let mut guard = self
            .samples
            .lock()
            .map_err(|_| Error::Playback("audio sink mutex poisoned".into()))?;
        guard.clear();
        Ok(())
    }

    fn drain(&self) {}

    fn stop(&self) {
        if let Ok(mut stopped) = self.stopped.lock() {
            *stopped = true;
        }
    }
}

/// Deterministic in-memory [`AudioInputSource`] used by unit and integration tests.
#[derive(Debug)]
pub struct MemoryAudioSource {
    sample_rate: u32,
    chunks: Mutex<VecDeque<Vec<f32>>>,
    stopped: Mutex<bool>,
}

impl MemoryAudioSource {
    #[must_use]
    pub fn new(sample_rate: u32, chunks: Vec<Vec<f32>>) -> Self {
        Self {
            sample_rate,
            chunks: Mutex::new(chunks.into_iter().collect()),
            stopped: Mutex::new(false),
        }
    }
}

impl AudioInputSource for MemoryAudioSource {
    fn sample_rate(&self) -> u32 {
        self.sample_rate
    }

    fn recv(&self) -> Result<Vec<f32>> {
        self.try_recv()
            .ok_or_else(|| Error::Playback("in-memory audio source exhausted".into()))
    }

    fn try_recv(&self) -> Option<Vec<f32>> {
        if self.stopped.lock().map(|g| *g).unwrap_or(true) {
            return None;
        }
        self.chunks.lock().ok()?.pop_front()
    }

    fn drain_pending(&self) -> usize {
        self.chunks
            .lock()
            .map(|mut q| {
                let n = q.len();
                q.clear();
                n
            })
            .unwrap_or(0)
    }

    fn stop(&self) {
        if let Ok(mut s) = self.stopped.lock() {
            *s = true;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn memory_sink_and_source_behave_deterministically() {
        let sink = MemoryAudioSink::new(24_000);
        sink.push_samples(&[0.25, -0.25, 0.5]).unwrap();
        assert_eq!(sink.snapshot(), vec![0.25, -0.25, 0.5]);
        sink.flush().unwrap();
        assert!(sink.snapshot().is_empty());
        sink.stop();
        assert!(sink.push_samples(&[0.1]).is_err());

        let src = MemoryAudioSource::new(16_000, vec![vec![0.1, 0.2], vec![0.3]]);
        assert_eq!(src.recv().unwrap(), vec![0.1, 0.2]);
        assert_eq!(src.drain_pending(), 1);
        assert!(src.try_recv().is_none());
    }
}
