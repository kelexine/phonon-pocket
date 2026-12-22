// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Android low-latency Oboe audio output & input backends implementing AudioOutputSink and AudioInputSource.

use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;

use oboe::{
    AudioInputCallback, AudioInputStreamSafe, AudioOutputCallback, AudioOutputStreamSafe,
    AudioStream, AudioStreamAsync, AudioStreamBase, AudioStreamBuilder, ContentType,
    DataCallbackResult, Input, InputPreset, Mono, Output, PerformanceMode, SharingMode, Usage,
};

use crate::audio::{AudioInputSource, AudioOutputSink};
use crate::error::{Error, Result};
use crate::resample::LinearResampler;

struct OboeOutCallback {
    queue: Arc<Mutex<VecDeque<f32>>>,
    stopped: Arc<AtomicBool>,
}

impl AudioOutputCallback for OboeOutCallback {
    type FrameType = (f32, Mono);

    fn on_audio_ready(
        &mut self,
        _stream: &mut dyn AudioOutputStreamSafe,
        frames: &mut [f32],
    ) -> DataCallbackResult {
        if self.stopped.load(Ordering::Relaxed) {
            frames.fill(0.0);
            return DataCallbackResult::Stop;
        }
        if let Ok(mut q) = self.queue.try_lock() {
            for sample in frames.iter_mut() {
                *sample = q.pop_front().unwrap_or(0.0);
            }
        } else {
            frames.fill(0.0);
        }
        DataCallbackResult::Continue
    }
}

pub struct OboeAudioOutput {
    input_rate: u32,
    queue: Arc<Mutex<VecDeque<f32>>>,
    stopped: Arc<AtomicBool>,
    resampler: Mutex<LinearResampler>,
    stream: Mutex<AudioStreamAsync<Output, OboeOutCallback>>,
}

unsafe impl Send for OboeAudioOutput {}
unsafe impl Sync for OboeAudioOutput {}

impl OboeAudioOutput {
    pub fn open(input_rate: u32) -> Result<Self> {
        let queue = Arc::new(Mutex::new(VecDeque::<f32>::with_capacity(
            input_rate as usize,
        )));
        let stopped = Arc::new(AtomicBool::new(false));
        let cb = OboeOutCallback {
            queue: Arc::clone(&queue),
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

        let actual_rate = stream.get_sample_rate().max(8_000) as u32;
        stream
            .start()
            .map_err(|e| Error::Playback(format!("failed to start Oboe output stream: {e:?}")))?;

        Ok(Self {
            input_rate,
            queue,
            stopped,
            resampler: Mutex::new(LinearResampler::new(input_rate, actual_rate)),
            stream: Mutex::new(stream),
        })
    }
}

impl AudioOutputSink for OboeAudioOutput {
    fn sample_rate(&self) -> u32 {
        self.input_rate
    }

    fn push_samples(&self, samples: &[f32]) -> Result<()> {
        if samples.is_empty() || self.stopped.load(Ordering::Relaxed) {
            return Ok(());
        }
        let mut resampled = Vec::with_capacity(samples.len() * 2);
        if let Ok(mut rs) = self.resampler.lock() {
            rs.process(samples, &mut resampled);
        }
        if let Ok(mut q) = self.queue.lock() {
            q.extend(resampled);
        }
        Ok(())
    }

    fn flush(&self) -> Result<()> {
        if let Ok(mut q) = self.queue.lock() {
            q.clear();
        }
        if let Ok(mut rs) = self.resampler.lock() {
            rs.reset();
        }
        Ok(())
    }

    fn drain(&self) {
        for _ in 0..4_000 {
            if self.stopped.load(Ordering::Relaxed) {
                return;
            }
            let empty = self.queue.lock().map(|q| q.is_empty()).unwrap_or(true);
            if empty {
                break;
            }
            thread::sleep(Duration::from_millis(12));
        }
        thread::sleep(Duration::from_millis(45));
    }

    fn stop(&self) {
        self.stopped.store(true, Ordering::Relaxed);
        let _ = self.flush();
        if let Ok(mut stream) = self.stream.lock() {
            let _ = stream.stop();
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

        let actual_rate = stream.get_sample_rate().max(8_000) as u32;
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
        self.stopped.store(true, Ordering::Relaxed);
        if let Ok(mut stream) = self.stream.lock() {
            let _ = stream.stop();
        }
    }
}
