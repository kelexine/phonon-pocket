// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Thread-safe in-memory EngineRegistry keeping TTS/STT models and Oboe audio streams hot across Android calls.

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock, RwLock};
use std::time::Instant;

use phonon_core::audio::{AudioInputSource, AudioOutputSink};
use phonon_core::capture::UtteranceSegmenter;
use phonon_core::config::{EngineConfig, QuantMode};
use phonon_core::engine::TtsEngine;
use phonon_core::stt::{SttConfig, SttEngine, SttQuantMode};

pub struct EngineRegistry {
    tts: RwLock<Option<Arc<TtsEngine>>>,
    stt: RwLock<Option<Arc<SttEngine>>>,
    tts_cancelled: AtomicBool,
    vad: Mutex<UtteranceSegmenter>,
    output_sink: Mutex<Option<Box<dyn AudioOutputSink>>>,
    input_source: Mutex<Option<Box<dyn AudioInputSource>>>,
}

impl EngineRegistry {
    fn new() -> Self {
        Self {
            tts: RwLock::new(None),
            stt: RwLock::new(None),
            tts_cancelled: AtomicBool::new(false),
            vad: Mutex::new(UtteranceSegmenter::new(16_000)),
            output_sink: Mutex::new(None),
            input_source: Mutex::new(None),
        }
    }

    pub fn global() -> &'static Self {
        static REGISTRY: OnceLock<EngineRegistry> = OnceLock::new();
        REGISTRY.get_or_init(Self::new)
    }

    pub fn load_tts(
        &self,
        model_dir: &str,
        quant_str: &str,
        default_voice: Option<&str>,
    ) -> Result<u64, String> {
        let start = Instant::now();
        let quant: QuantMode = quant_str.parse()?;
        let cfg = EngineConfig {
            model_source: PathBuf::from(model_dir),
            quant,
            default_voice: default_voice
                .filter(|v| !v.trim().is_empty())
                .map(ToOwned::to_owned)
                .or_else(|| Some("Tilly".to_string())),
            ..EngineConfig::default()
        };
        let engine = TtsEngine::load(&cfg).map_err(|e| e.to_string())?;
        let mut guard = self
            .tts
            .write()
            .map_err(|_| "TTS registry lock poisoned".to_string())?;
        *guard = Some(Arc::new(engine));
        Ok(start.elapsed().as_millis() as u64)
    }

    pub fn get_tts(&self) -> Result<Arc<TtsEngine>, String> {
        let guard = self
            .tts
            .read()
            .map_err(|_| "TTS registry lock poisoned".to_string())?;
        guard
            .as_ref()
            .map(Arc::clone)
            .ok_or_else(|| "TTS engine is not loaded".to_string())
    }

    pub fn is_tts_loaded(&self) -> bool {
        self.tts.read().map(|g| g.is_some()).unwrap_or(false)
    }

    pub fn unload_tts(&self) {
        self.cancel_tts();
        if let Ok(mut guard) = self.tts.write() {
            *guard = None;
        }
    }

    pub fn load_stt(&self, model_dir: &str, quant_str: &str) -> Result<u64, String> {
        let start = Instant::now();
        let quant: SttQuantMode = quant_str.parse()?;
        let cfg = SttConfig {
            model_dir: PathBuf::from(model_dir),
            quant,
        };
        let engine = SttEngine::load(&cfg).map_err(|e| e.to_string())?;
        let mut guard = self
            .stt
            .write()
            .map_err(|_| "STT registry lock poisoned".to_string())?;
        *guard = Some(Arc::new(engine));
        Ok(start.elapsed().as_millis() as u64)
    }

    pub fn get_stt(&self) -> Result<Arc<SttEngine>, String> {
        let guard = self
            .stt
            .read()
            .map_err(|_| "STT registry lock poisoned".to_string())?;
        guard
            .as_ref()
            .map(Arc::clone)
            .ok_or_else(|| "STT engine is not loaded".to_string())
    }

    pub fn is_stt_loaded(&self) -> bool {
        self.stt.read().map(|g| g.is_some()).unwrap_or(false)
    }

    pub fn unload_stt(&self) {
        if let Ok(mut guard) = self.stt.write() {
            *guard = None;
        }
    }

    pub fn cancel_tts(&self) {
        self.tts_cancelled.store(true, Ordering::SeqCst);
        let _ = self.flush_output();
    }

    pub fn reset_tts_cancel(&self) {
        self.tts_cancelled.store(false, Ordering::SeqCst);
    }

    pub fn is_tts_cancelled(&self) -> bool {
        self.tts_cancelled.load(Ordering::SeqCst)
    }

    pub fn vad_push(&self, samples: &[f32], min_threshold: f32) -> Result<Option<Vec<f32>>, String> {
        let mut guard = self
            .vad
            .lock()
            .map_err(|_| "VAD mutex poisoned".to_string())?;
        if min_threshold.is_finite() && min_threshold > 0.0 {
            let current = std::mem::replace(&mut *guard, UtteranceSegmenter::new(16_000));
            *guard = current.with_min_threshold(min_threshold);
        }
        Ok(guard.push(samples))
    }

    pub fn vad_reset(&self) {
        if let Ok(mut guard) = self.vad.lock() {
            guard.reset();
        }
    }

    pub fn set_output_sink(&self, sink: Option<Box<dyn AudioOutputSink>>) {
        if let Ok(mut guard) = self.output_sink.lock() {
            if let Some(prev) = guard.take() {
                prev.stop();
            }
            *guard = sink;
        }
    }

    pub fn push_output(&self, samples: &[f32]) -> Result<(), String> {
        let guard = self
            .output_sink
            .lock()
            .map_err(|_| "output sink mutex poisoned".to_string())?;
        match guard.as_ref() {
            Some(sink) => sink.push_samples(samples).map_err(|e| e.to_string()),
            None => Err("no active audio output sink".to_string()),
        }
    }

    pub fn flush_output(&self) -> Result<(), String> {
        let guard = self
            .output_sink
            .lock()
            .map_err(|_| "output sink mutex poisoned".to_string())?;
        if let Some(sink) = guard.as_ref() {
            sink.flush().map_err(|e| e.to_string())?;
        }
        Ok(())
    }

    pub fn drain_output(&self) {
        if let Ok(guard) = self.output_sink.lock()
            && let Some(sink) = guard.as_ref()
        {
            sink.drain();
        }
    }

    pub fn set_input_source(&self, source: Option<Box<dyn AudioInputSource>>) {
        if let Ok(mut guard) = self.input_source.lock() {
            if let Some(prev) = guard.take() {
                prev.stop();
            }
            *guard = source;
        }
    }

    pub fn poll_input(&self, max_chunks: usize) -> Vec<f32> {
        let mut out = Vec::new();
        if let Ok(guard) = self.input_source.lock()
            && let Some(src) = guard.as_ref()
        {
            for _ in 0..max_chunks.max(1) {
                match src.try_recv() {
                    Some(chunk) => out.extend_from_slice(&chunk),
                    None => break,
                }
            }
        }
        out
    }

    pub fn drain_input(&self) -> usize {
        if let Ok(guard) = self.input_source.lock()
            && let Some(src) = guard.as_ref()
        {
            return src.drain_pending();
        }
        0
    }

    pub fn trim_memory(&self, level: i32) {
        if level >= 80 {
            self.set_output_sink(None);
            self.set_input_source(None);
            self.unload_stt();
            self.unload_tts();
        } else if level >= 15 {
            self.unload_stt();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use phonon_core::audio::MemoryAudioSink;

    #[test]
    fn registry_manages_sink_cancel_and_trim_safely() {
        let reg = EngineRegistry::new();
        assert!(!reg.is_tts_loaded());
        assert!(!reg.is_stt_loaded());

        let sink = MemoryAudioSink::new(24_000);
        let probe = sink.clone();
        reg.set_output_sink(Some(Box::new(sink)));
        reg.push_output(&[0.5, -0.5]).unwrap();
        assert_eq!(probe.snapshot(), vec![0.5, -0.5]);

        reg.cancel_tts();
        assert!(reg.is_tts_cancelled());
        assert!(probe.snapshot().is_empty());

        reg.reset_tts_cancel();
        assert!(!reg.is_tts_cancelled());

        reg.trim_memory(80);
        assert!(probe.is_stopped());
    }
}
