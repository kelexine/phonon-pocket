// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Thread-safe in-memory EngineRegistry keeping TTS/STT models and Oboe audio streams hot across Android calls.

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock, RwLock};
use std::time::Instant;

use phonon_core::audio::{AudioInputSource, AudioOutputSink};
use phonon_core::capture::UtteranceSegmenter;
use phonon_core::config::{EngineConfig, QuantMode};
use phonon_core::engine::TtsEngine;
use phonon_core::stt::{SttConfig, SttEngine, SttQuantMode};

struct OwnedOutputSink {
    owner_session: u64,
    sink: Arc<dyn AudioOutputSink>,
}

pub struct EngineRegistry {
    tts: RwLock<Option<Arc<TtsEngine>>>,
    stt: RwLock<Option<Arc<SttEngine>>>,
    next_tts_session_id: AtomicU64,
    tts_sessions: Mutex<HashMap<u64, Arc<AtomicBool>>>,
    vad: Mutex<UtteranceSegmenter>,
    output_sink: Mutex<Option<OwnedOutputSink>>,
    input_source: Mutex<Option<Box<dyn AudioInputSource>>>,
}

impl EngineRegistry {
    fn new() -> Self {
        Self {
            tts: RwLock::new(None),
            stt: RwLock::new(None),
            next_tts_session_id: AtomicU64::new(0),
            tts_sessions: Mutex::new(HashMap::new()),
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
        self.cancel_all_tts();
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

    pub fn create_tts_session(&self) -> u64 {
        let id = self
            .next_tts_session_id
            .fetch_add(1, Ordering::Relaxed)
            .wrapping_add(1);
        if let Ok(mut sessions) = self.tts_sessions.lock() {
            sessions.insert(id, Arc::new(AtomicBool::new(false)));
        }
        id
    }

    pub fn close_tts_session(&self, session_id: u64) {
        if let Ok(mut sessions) = self.tts_sessions.lock() {
            sessions.remove(&session_id);
        }
    }

    pub fn tts_session_token(&self, session_id: u64) -> Result<Arc<AtomicBool>, String> {
        let sessions = self
            .tts_sessions
            .lock()
            .map_err(|_| "TTS session registry lock poisoned".to_string())?;
        sessions
            .get(&session_id)
            .map(Arc::clone)
            .ok_or_else(|| format!("TTS session {session_id} is not active"))
    }

    pub fn cancel_tts_session(&self, session_id: u64) {
        let existed = if let Ok(sessions) = self.tts_sessions.lock() {
            match sessions.get(&session_id) {
                Some(token) => {
                    token.store(true, Ordering::SeqCst);
                    true
                }
                None => false,
            }
        } else {
            false
        };
        if existed {
            let _ = self.flush_output(session_id);
        }
    }

    pub fn cancel_all_tts(&self) {
        if let Ok(sessions) = self.tts_sessions.lock() {
            for token in sessions.values() {
                token.store(true, Ordering::SeqCst);
            }
        }
        let _ = self.flush_output(0);
    }

    pub fn vad_push(
        &self,
        samples: &[f32],
        min_threshold: f32,
    ) -> Result<Option<Vec<f32>>, String> {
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

    pub fn set_output_sink(&self, owner_session: u64, sink: Box<dyn AudioOutputSink>) {
        let previous = if let Ok(mut guard) = self.output_sink.lock() {
            guard.replace(OwnedOutputSink {
                owner_session,
                sink: Arc::from(sink),
            })
        } else {
            None
        };
        if let Some(prev) = previous {
            prev.sink.stop();
        }
    }

    pub fn clear_output_sink(&self, session_id: u64) {
        let removed = if let Ok(mut guard) = self.output_sink.lock() {
            let matches = guard
                .as_ref()
                .is_some_and(|entry| session_id == 0 || entry.owner_session == session_id);
            if matches { guard.take() } else { None }
        } else {
            None
        };
        if let Some(prev) = removed {
            prev.sink.stop();
        }
    }

    pub fn push_output(&self, session_id: u64, samples: &[f32]) -> Result<(), String> {
        let sink = {
            let guard = self
                .output_sink
                .lock()
                .map_err(|_| "output sink mutex poisoned".to_string())?;
            match guard.as_ref() {
                Some(entry) if session_id == 0 || entry.owner_session == session_id => {
                    Arc::clone(&entry.sink)
                }
                Some(_) => {
                    return Err(format!(
                        "audio output sink belongs to another session (requested {session_id})"
                    ));
                }
                None => return Err("no active audio output sink".to_string()),
            }
        };
        sink.push_samples(samples).map_err(|e| e.to_string())
    }

    pub fn flush_output(&self, session_id: u64) -> Result<(), String> {
        let sink = {
            let guard = self
                .output_sink
                .lock()
                .map_err(|_| "output sink mutex poisoned".to_string())?;
            match guard.as_ref() {
                Some(entry) if session_id == 0 || entry.owner_session == session_id => {
                    Arc::clone(&entry.sink)
                }
                _ => return Ok(()),
            }
        };
        sink.flush().map_err(|e| e.to_string())
    }

    pub fn drain_output(&self, session_id: u64) {
        let sink = if let Ok(guard) = self.output_sink.lock() {
            match guard.as_ref() {
                Some(entry) if session_id == 0 || entry.owner_session == session_id => {
                    Some(Arc::clone(&entry.sink))
                }
                _ => None,
            }
        } else {
            None
        };
        if let Some(sink) = sink {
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
            self.clear_output_sink(0);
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
    fn registry_manages_sessions_sink_cancel_and_trim_safely() {
        let reg = EngineRegistry::new();
        assert!(!reg.is_tts_loaded());
        assert!(!reg.is_stt_loaded());

        let first = reg.create_tts_session();
        let second = reg.create_tts_session();
        assert_ne!(first, second);
        let first_token = reg.tts_session_token(first).unwrap();
        let second_token = reg.tts_session_token(second).unwrap();

        let sink = MemoryAudioSink::new(24_000);
        let probe = sink.clone();
        reg.set_output_sink(first, Box::new(sink));
        reg.push_output(first, &[0.5, -0.5]).unwrap();
        assert_eq!(probe.snapshot(), vec![0.5, -0.5]);

        // Cancelling a different session must not stop the first session or flush its sink.
        reg.cancel_tts_session(second);
        assert!(second_token.load(Ordering::SeqCst));
        assert!(!first_token.load(Ordering::SeqCst));
        assert_eq!(probe.snapshot(), vec![0.5, -0.5]);
        assert!(reg.push_output(second, &[0.1]).is_err());

        reg.cancel_tts_session(first);
        assert!(first_token.load(Ordering::SeqCst));
        assert!(probe.snapshot().is_empty());

        reg.close_tts_session(first);
        assert!(reg.tts_session_token(first).is_err());
        reg.close_tts_session(second);

        reg.trim_memory(80);
        assert!(probe.is_stopped());
    }

    #[test]
    fn unload_tts_cancels_every_active_session() {
        let reg = EngineRegistry::new();
        let first = reg.create_tts_session();
        let second = reg.create_tts_session();
        let first_token = reg.tts_session_token(first).unwrap();
        let second_token = reg.tts_session_token(second).unwrap();

        reg.unload_tts();

        assert!(first_token.load(Ordering::SeqCst));
        assert!(second_token.load(Ordering::SeqCst));
    }
}
