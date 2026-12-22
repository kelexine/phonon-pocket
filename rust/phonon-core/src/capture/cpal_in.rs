// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Desktop cpal microphone capture implementing the AudioInputSource trait.

use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{SampleFormat, Stream, StreamConfig};

use crate::audio::AudioInputSource;
use crate::capture::stream_thread::StreamThread;
use crate::error::{Error, Result};
use crate::resample::LinearResampler;

pub struct MicCapture {
    sample_rate: u32,
    rx: Receiver<Vec<f32>>,
    stopped: Arc<AtomicBool>,
    /// `cpal::Stream` is `!Send`, so it lives on its own thread.
    stream: StreamThread,
}

impl MicCapture {
    pub fn open(target_rate: u32) -> Result<Self> {
        let (tx, rx) = mpsc::channel::<Vec<f32>>();
        let stopped = Arc::new(AtomicBool::new(false));
        let callback_stopped = Arc::clone(&stopped);
        let stream = StreamThread::spawn(move || open_stream(target_rate, tx, callback_stopped))?;
        Ok(Self {
            sample_rate: target_rate,
            rx,
            stopped,
            stream,
        })
    }

    pub fn recv(&self) -> Result<Vec<f32>> {
        AudioInputSource::recv(self)
    }
    pub fn drain_pending(&self) -> usize {
        AudioInputSource::drain_pending(self)
    }
}

impl AudioInputSource for MicCapture {
    fn sample_rate(&self) -> u32 {
        self.sample_rate
    }
    fn recv(&self) -> Result<Vec<f32>> {
        if self.stopped.load(Ordering::Relaxed) {
            return Err(Error::Playback("microphone stream stopped".into()));
        }
        self.rx
            .recv()
            .map_err(|_| Error::Playback("microphone stream closed".into()))
    }
    fn try_recv(&self) -> Option<Vec<f32>> {
        if self.stopped.load(Ordering::Relaxed) {
            None
        } else {
            self.rx.try_recv().ok()
        }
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
        // Releases the device and wakes any blocked `recv`.
        self.stream.shutdown();
    }
}

/// Open the default microphone and start capturing; runs on the stream's owner thread.
fn open_stream(
    target_rate: u32,
    tx: mpsc::Sender<Vec<f32>>,
    stopped: Arc<AtomicBool>,
) -> Result<Stream> {
    let host = cpal::default_host();
    let device = host
        .default_input_device()
        .ok_or_else(|| Error::Playback("no default audio input device found".into()))?;
    let default_cfg = device
        .default_input_config()
        .map_err(|e| Error::Playback(format!("failed to get default input config: {e}")))?;
    let format = default_cfg.sample_format();
    let config: StreamConfig = default_cfg.into();
    let in_rate = config.sample_rate.0;
    let channels = usize::from(config.channels).max(1);
    let stream = build_input_stream(
        &device,
        &config,
        format,
        channels,
        in_rate,
        target_rate,
        tx,
        stopped,
    )?;
    stream
        .play()
        .map_err(|e| Error::Playback(format!("failed to start mic stream: {e}")))?;
    Ok(stream)
}

#[allow(clippy::too_many_arguments)]
fn build_input_stream(
    device: &cpal::Device,
    config: &StreamConfig,
    format: SampleFormat,
    channels: usize,
    in_rate: u32,
    target_rate: u32,
    tx: mpsc::Sender<Vec<f32>>,
    stopped: Arc<AtomicBool>,
) -> Result<Stream> {
    let err_fn = |err| tracing::error!(error = %err, "microphone input stream error");
    let mut resampler = LinearResampler::new(in_rate, target_rate);
    let stream = match format {
        SampleFormat::F32 => device.build_input_stream(
            config,
            move |data: &[f32], _| {
                if !stopped.load(Ordering::Relaxed) {
                    emit_mono(data, channels, &mut resampler, &tx, |s| s);
                }
            },
            err_fn,
            None,
        ),
        SampleFormat::I16 => device.build_input_stream(
            config,
            move |data: &[i16], _| {
                if !stopped.load(Ordering::Relaxed) {
                    emit_mono(data, channels, &mut resampler, &tx, |s| {
                        f32::from(s) / f32::from(i16::MAX)
                    });
                }
            },
            err_fn,
            None,
        ),
        SampleFormat::U16 => device.build_input_stream(
            config,
            move |data: &[u16], _| {
                if !stopped.load(Ordering::Relaxed) {
                    emit_mono(data, channels, &mut resampler, &tx, |s| {
                        (f32::from(s) - 32_768.0) / 32_768.0
                    });
                }
            },
            err_fn,
            None,
        ),
        other => {
            return Err(Error::Playback(format!(
                "unsupported mic sample format: {other:?}"
            )));
        }
    };
    stream.map_err(|e| Error::Playback(format!("failed to build mic stream: {e}")))
}

fn emit_mono<T: Copy>(
    data: &[T],
    channels: usize,
    resampler: &mut LinearResampler,
    tx: &mpsc::Sender<Vec<f32>>,
    to_f32: impl Fn(T) -> f32,
) {
    let mut mono = Vec::with_capacity(data.len() / channels);
    for frame in data.chunks_exact(channels) {
        let sum: f32 = frame.iter().map(|&s| to_f32(s)).sum();
        mono.push(sum / channels as f32);
    }
    let mut resampled = Vec::with_capacity(mono.len());
    resampler.process(&mono, &mut resampled);
    if !resampled.is_empty() {
        let _ = tx.send(resampled);
    }
}
