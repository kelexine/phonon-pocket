// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Desktop cpal audio sink implementing AudioOutputSink.

use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{SampleFormat, Stream, StreamConfig};

use crate::audio::AudioOutputSink;
use crate::error::{Error, Result};
use crate::resample::LinearResampler;

pub struct AudioPlayer {
    input_rate: u32,
    queue: Arc<Mutex<VecDeque<f32>>>,
    stopped: Arc<AtomicBool>,
    _stream: Stream,
    resampler: Mutex<LinearResampler>,
}

unsafe impl Send for AudioPlayer {}
unsafe impl Sync for AudioPlayer {}

impl AudioPlayer {
    pub fn open(input_rate: u32) -> Result<Self> {
        let host = cpal::default_host();
        let device = host
            .default_output_device()
            .ok_or_else(|| Error::Playback("no default audio output device found".into()))?;
        let (config, sample_format) = select_output_config(&device, input_rate)?;
        let output_rate = config.sample_rate.0;
        let channels = usize::from(config.channels);
        let queue = Arc::new(Mutex::new(VecDeque::<f32>::new()));
        let stopped = Arc::new(AtomicBool::new(false));
        let stream = build_output_stream(
            &device,
            &config,
            sample_format,
            channels,
            &queue,
            Arc::clone(&stopped),
        )?;
        stream
            .play()
            .map_err(|e| Error::Playback(format!("failed to start audio stream: {e}")))?;
        Ok(Self {
            input_rate,
            queue,
            stopped,
            _stream: stream,
            resampler: Mutex::new(LinearResampler::new(input_rate, output_rate)),
        })
    }

    pub fn push_samples(&self, samples: &[f32]) {
        let _ = AudioOutputSink::push_samples(self, samples);
    }
    pub fn drain(&self) {
        AudioOutputSink::drain(self);
    }
}

impl AudioOutputSink for AudioPlayer {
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
        if let Ok(mut guard) = self.queue.lock() {
            guard.extend(resampled);
        }
        Ok(())
    }
    fn flush(&self) -> Result<()> {
        if let Ok(mut guard) = self.queue.lock() {
            guard.clear();
        }
        if let Ok(mut rs) = self.resampler.lock() {
            rs.reset();
        }
        Ok(())
    }
    fn drain(&self) {
        loop {
            if self.stopped.load(Ordering::Relaxed) {
                return;
            }
            let empty = self.queue.lock().map(|q| q.is_empty()).unwrap_or(true);
            if empty {
                break;
            }
            thread::sleep(Duration::from_millis(15));
        }
        thread::sleep(Duration::from_millis(60));
    }
    fn stop(&self) {
        self.stopped.store(true, Ordering::Relaxed);
        let _ = self.flush();
    }
}

fn select_output_config(
    device: &cpal::Device,
    preferred_rate: u32,
) -> Result<(StreamConfig, SampleFormat)> {
    let supported = device
        .supported_output_configs()
        .map_err(|e| Error::Playback(format!("failed to query output configs: {e}")))?;
    for range in supported {
        if range.min_sample_rate().0 <= preferred_rate
            && range.max_sample_rate().0 >= preferred_rate
            && range.sample_format() == SampleFormat::F32
        {
            let cfg = range.with_sample_rate(cpal::SampleRate(preferred_rate));
            return Ok((cfg.into(), SampleFormat::F32));
        }
    }
    let default_cfg = device
        .default_output_config()
        .map_err(|e| Error::Playback(format!("failed to get default output config: {e}")))?;
    let format = default_cfg.sample_format();
    Ok((default_cfg.into(), format))
}

fn build_output_stream(
    device: &cpal::Device,
    config: &StreamConfig,
    format: SampleFormat,
    channels: usize,
    queue: &Arc<Mutex<VecDeque<f32>>>,
    stopped: Arc<AtomicBool>,
) -> Result<Stream> {
    let q = Arc::clone(queue);
    let err_fn = |err| tracing::error!(error = %err, "audio output stream error");
    let stream = match format {
        SampleFormat::F32 => device.build_output_stream(
            config,
            move |data: &mut [f32], _| {
                if stopped.load(Ordering::Relaxed) {
                    data.fill(0.0);
                    return;
                }
                fill_frames(data, channels, &q, |s| s);
            },
            err_fn,
            None,
        ),
        SampleFormat::I16 => device.build_output_stream(
            config,
            move |data: &mut [i16], _| {
                if stopped.load(Ordering::Relaxed) {
                    data.fill(0);
                    return;
                }
                fill_frames(data, channels, &q, |s| {
                    (s.clamp(-1.0, 1.0) * i16::MAX as f32).round() as i16
                });
            },
            err_fn,
            None,
        ),
        SampleFormat::U16 => device.build_output_stream(
            config,
            move |data: &mut [u16], _| {
                if stopped.load(Ordering::Relaxed) {
                    data.fill(32_768);
                    return;
                }
                fill_frames(data, channels, &q, |s| {
                    ((s.clamp(-1.0, 1.0) * 0.5 + 0.5) * u16::MAX as f32).round() as u16
                });
            },
            err_fn,
            None,
        ),
        other => {
            return Err(Error::Playback(format!(
                "unsupported audio sample format: {other:?}"
            )));
        }
    };
    stream.map_err(|e| Error::Playback(format!("failed to build output stream: {e}")))
}

fn fill_frames<T: Copy>(
    output: &mut [T],
    channels: usize,
    queue: &Arc<Mutex<VecDeque<f32>>>,
    convert: impl Fn(f32) -> T,
) {
    let mut guard = queue.lock().ok();
    for frame in output.chunks_mut(channels.max(1)) {
        let sample = guard.as_mut().and_then(|q| q.pop_front()).unwrap_or(0.0);
        let converted = convert(sample);
        for ch in frame {
            *ch = converted;
        }
    }
}
