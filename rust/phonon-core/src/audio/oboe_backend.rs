// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Android low-latency Oboe audio output & input backends implementing AudioOutputSink and AudioInputSource.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

use oboe::{
    AudioInputCallback, AudioInputStreamSafe, AudioOutputCallback, AudioOutputStreamSafe,
    AudioStream, AudioStreamAsync, AudioStreamBase, AudioStreamBuilder, ContentType,
    DataCallbackResult, Input, InputPreset, Mono, Output, PerformanceMode, SharingMode, Usage,
};

use crate::audio::ring_buffer::SampleRingBuffer;
use crate::audio::{AudioInputSource, AudioOutputSink};
use crate::error::{Error, Result};
use crate::resample::LinearResampler;

const MIN_SAMPLE_RATE: u32 = 8_000;
const MIN_OUTPUT_BUFFER_SAMPLES: usize = 4_096;
const OUTPUT_BUFFER_RATE_MULTIPLIER: usize = 2;
const PUSH_RETRY_INTERVAL: Duration = Duration::from_millis(1);
const PUSH_STALL_TIMEOUT: Duration = Duration::from_secs(5);
const DRAIN_MAX_POLLS: usize = 4_000;
const DRAIN_POLL_INTERVAL: Duration = Duration::from_millis(12);
const DRAIN_TAIL_DELAY: Duration = Duration::from_millis(45);

struct OboeOutCallback {
    ring: Arc<SampleRingBuffer>,
    stopped: Arc<AtomicBool>,
}

impl AudioOutputCallback for OboeOutCallback {
    type FrameType = (f32, Mono);

    fn on_audio_ready(
        &mut self,
        _stream: &mut dyn AudioOutputStreamSafe,
        frames: &mut [f32],
    ) -> DataCallbackResult {
        if self.stopped.load(Ordering::Acquire) {
            frames.fill(0.0);
            return DataCallbackResult::Stop;
        }
        self.ring.pop_into_zero_fill(frames);
        DataCallbackResult::Continue
    }
}

pub struct OboeAudioOutput {
    input_rate: u32,
    ring: Arc<SampleRingBuffer>,
    stopped: Arc<AtomicBool>,
    resampler: Mutex<LinearResampler>,
    resampler_reset: AtomicBool,
    stream: Mutex<AudioStreamAsync<Output, OboeOutCallback>>,
}

// SAFETY: `AudioStreamAsync` is only accessed through the `stream` mutex, so at most one
// thread at a time calls Oboe stream control methods (which Oboe guards internally). The
// audio callback never touches the stream handle and only uses the lock-free sample ring
// plus atomics, so sharing the wrapper across threads cannot cause data races.
unsafe impl Send for OboeAudioOutput {}
unsafe impl Sync for OboeAudioOutput {}

impl OboeAudioOutput {
    pub fn open(input_rate: u32) -> Result<Self> {
        let buffer_capacity = (input_rate as usize)
            .saturating_mul(OUTPUT_BUFFER_RATE_MULTIPLIER)
            .max(MIN_OUTPUT_BUFFER_SAMPLES);
        let ring = Arc::new(SampleRingBuffer::with_capacity(buffer_capacity));
        let stopped = Arc::new(AtomicBool::new(false));
        let cb = OboeOutCallback {
            ring: Arc::clone(&ring),
            stopped: Arc::clone(&stopped),
        };

        let mut stream = AudioStreamBuilder::default()
            .set_performance_mode(PerformanceMode::LowLatency)
            .set_sharing_mode(SharingMode::Shared)
            .set_usage(Usage::Assistant)
            .set_content_type(ContentType::Speech)
            .set_format::<f32>()
            .set_channel_count::<Mono>()
            .set_sample_rate(input_rate as i32)
            .set_callback(cb)
            .open_stream()
            .map_err(|e| Error::Playback(format!("failed to open Oboe output stream: {e:?}")))?;

        let actual_rate = stream.get_sample_rate().max(MIN_SAMPLE_RATE as i32) as u32;
        stream
            .start()
            .map_err(|e| Error::Playback(format!("failed to start Oboe output stream: {e:?}")))?;

        Ok(Self {
            input_rate,
            ring,
            stopped,
            resampler: Mutex::new(LinearResampler::new(input_rate, actual_rate)),
            resampler_reset: AtomicBool::new(false),
            stream: Mutex::new(stream),
        })
    }
}

impl AudioOutputSink for OboeAudioOutput {
    fn sample_rate(&self) -> u32 {
        self.input_rate
    }

    fn push_samples(&self, samples: &[f32]) -> Result<()> {
        if samples.is_empty() {
            return Ok(());
        }
        if self.stopped.load(Ordering::Acquire) {
            return Err(Error::Playback("audio output sink is stopped".into()));
        }

        // Read before resampling so a flush during it cancels this chunk.
        let epoch = self.ring.flush_epoch();
        let mut resampler = self
            .resampler
            .lock()
            .map_err(|_| Error::Playback("audio resampler mutex poisoned".into()))?;
        if self.resampler_reset.swap(false, Ordering::AcqRel) {
            resampler.reset();
        }
        let mut resampled = Vec::with_capacity(samples.len() * 2);
        resampler.process(samples, &mut resampled);
        if resampled.is_empty() {
            return Ok(());
        }

        let mut offset = 0usize;
        let mut stall_deadline = Instant::now() + PUSH_STALL_TIMEOUT;
        while offset < resampled.len() {
            if self.stopped.load(Ordering::Acquire) {
                return Err(Error::Playback("audio output sink is stopped".into()));
            }
            let (pushed, aborted) = self.ring.push_slice_until(&resampled[offset..], epoch);
            offset += pushed;
            if aborted {
                return Ok(());
            }
            if offset >= resampled.len() {
                break;
            }
            if pushed > 0 {
                stall_deadline = Instant::now() + PUSH_STALL_TIMEOUT;
            }
            if Instant::now() >= stall_deadline {
                return Err(Error::Playback(
                    "audio output buffer is full; stream is not consuming samples".into(),
                ));
            }
            thread::sleep(PUSH_RETRY_INTERVAL);
        }
        Ok(())
    }

    fn flush(&self) -> Result<()> {
        self.ring.flush();
        self.resampler_reset.store(true, Ordering::Release);
        Ok(())
    }

    fn drain(&self) {
        for _ in 0..DRAIN_MAX_POLLS {
            if self.stopped.load(Ordering::Acquire) {
                return;
            }
            if self.ring.is_empty() {
                break;
            }
            thread::sleep(DRAIN_POLL_INTERVAL);
        }
        thread::sleep(DRAIN_TAIL_DELAY);
    }

    fn stop(&self) {
        self.stopped.store(true, Ordering::Release);
        let _ = self.flush();
        match self.stream.lock() {
            Ok(mut stream) => {
                if let Err(err) = stream.stop() {
                    tracing::warn!(error = ?err, "failed to stop Oboe output stream");
                }
            }
            Err(_) => tracing::warn!("Oboe output stream mutex poisoned while stopping"),
        }
    }
}

struct OboeInCallback {
    tx: mpsc::Sender<Vec<f32>>,
    resampler: LinearResampler,
    stopped: Arc<AtomicBool>,
}

impl AudioInputCallback for OboeInCallback {
    type FrameType = (f32, Mono);

    fn on_audio_ready(
        &mut self,
        _stream: &mut dyn AudioInputStreamSafe,
        frames: &[f32],
    ) -> DataCallbackResult {
        if self.stopped.load(Ordering::Relaxed) {
            return DataCallbackResult::Stop;
        }
        let mut out = Vec::with_capacity(frames.len());
        self.resampler.process(frames, &mut out);
        if !out.is_empty() {
            let _ = self.tx.send(out);
        }
        DataCallbackResult::Continue
    }
}

pub struct OboeAudioInput {
    target_rate: u32,
    rx: Receiver<Vec<f32>>,
    stopped: Arc<AtomicBool>,
    stream: Mutex<AudioStreamAsync<Input, OboeInCallback>>,
}

// SAFETY: the Oboe input stream is only accessed through the `stream` mutex (Oboe guards
// stream control calls internally), and the capture callback never touches the stream handle.
// Shared state is limited to atomics and an `mpsc` channel, so moving the wrapper is safe.
unsafe impl Send for OboeAudioInput {}

impl OboeAudioInput {
    pub fn open(target_rate: u32) -> Result<Self> {
        let (tx, rx) = mpsc::channel::<Vec<f32>>();
        let stopped = Arc::new(AtomicBool::new(false));
        let cb = OboeInCallback {
            tx,
            resampler: LinearResampler::new(target_rate, target_rate),
            stopped: Arc::clone(&stopped),
        };

        let mut stream = AudioStreamBuilder::default()
            .set_input()
            .set_performance_mode(PerformanceMode::LowLatency)
            .set_sharing_mode(SharingMode::Shared)
            .set_input_preset(InputPreset::VoiceRecognition)
            .set_format::<f32>()
            .set_channel_count::<Mono>()
            .set_sample_rate(target_rate as i32)
            .set_callback(cb)
            .open_stream()
            .map_err(|e| Error::Playback(format!("failed to open Oboe input stream: {e:?}")))?;

        let actual_rate = stream.get_sample_rate().max(MIN_SAMPLE_RATE as i32) as u32;
        if actual_rate != target_rate {
            drop(stream);
            let (tx2, rx2) = mpsc::channel::<Vec<f32>>();
            let cb2 = OboeInCallback {
                tx: tx2,
                resampler: LinearResampler::new(actual_rate, target_rate),
                stopped: Arc::clone(&stopped),
            };
            let mut stream2 = AudioStreamBuilder::default()
                .set_input()
                .set_performance_mode(PerformanceMode::LowLatency)
                .set_sharing_mode(SharingMode::Shared)
                .set_input_preset(InputPreset::VoiceRecognition)
                .set_format::<f32>()
                .set_channel_count::<Mono>()
                .set_sample_rate(actual_rate as i32)
                .set_callback(cb2)
                .open_stream()
                .map_err(|e| {
                    Error::Playback(format!("failed to reopen Oboe input stream: {e:?}"))
                })?;
            stream2.start().map_err(|e| {
                Error::Playback(format!("failed to start Oboe input stream: {e:?}"))
            })?;
            return Ok(Self {
                target_rate,
                rx: rx2,
                stopped,
                stream: Mutex::new(stream2),
            });
        }

        stream
            .start()
            .map_err(|e| Error::Playback(format!("failed to start Oboe input stream: {e:?}")))?;

        Ok(Self {
            target_rate,
            rx,
            stopped,
            stream: Mutex::new(stream),
        })
    }
}

impl AudioInputSource for OboeAudioInput {
    fn sample_rate(&self) -> u32 {
        self.target_rate
    }

    fn recv(&self) -> Result<Vec<f32>> {
        if self.stopped.load(Ordering::Relaxed) {
            return Err(Error::Playback("Oboe input stream stopped".into()));
        }
        self.rx
            .recv()
            .map_err(|_| Error::Playback("Oboe input stream closed".into()))
    }

    fn try_recv(&self) -> Option<Vec<f32>> {
        if self.stopped.load(Ordering::Relaxed) {
            return None;
        }
        self.rx.try_recv().ok()
    }

    fn drain_pending(&self) -> usize {
        let mut dropped = 0;
        while self.rx.try_recv().is_ok() {
            dropped += 1;
        }
        dropped
    }

    fn stop(&self) {
        self.stopped.store(true, Ordering::Release);
        match self.stream.lock() {
            Ok(mut stream) => {
                if let Err(err) = stream.stop() {
                    tracing::warn!(error = ?err, "failed to stop Oboe input stream");
                }
            }
            Err(_) => tracing::warn!("Oboe input stream mutex poisoned while stopping"),
        }
    }
}
