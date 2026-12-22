// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: On-device benchmark suite measuring model load time, TTS/STT RTF, TTFA, and peak RSS memory.

use std::fs;
use std::path::PathBuf;
use std::time::Instant;

use phonon_core::config::{EngineConfig, QuantMode};
use phonon_core::engine::{SynthesisRequest, TtsEngine};
use phonon_core::resample::LinearResampler;
use phonon_core::stt::{SttConfig, SttEngine, SttQuantMode};
use serde::Serialize;

#[derive(Clone, Debug, Serialize)]
pub struct BenchmarkReport {
    pub tts_load_ms: Option<u64>,
    pub stt_load_ms: Option<u64>,
    pub time_to_first_audio_ms: Option<u64>,
    pub tts_synth_ms: Option<u64>,
    pub tts_audio_duration_sec: Option<f64>,
    pub tts_rtf: Option<f64>,
    pub stt_transcribe_ms: Option<u64>,
    pub stt_audio_duration_sec: Option<f64>,
    pub stt_rtf: Option<f64>,
    pub transcript: Option<String>,
    pub peak_rss_kb: Option<u64>,
    /// `true` when the peak covers only this run, not the whole process lifetime.
    pub peak_rss_reset: bool,
    /// Resident memory before the benchmark loads its own engines.
    pub baseline_rss_kb: Option<u64>,
    pub current_rss_kb: Option<u64>,
    pub error: Option<String>,
}

#[must_use]
pub fn read_proc_memory_kb() -> (Option<u64>, Option<u64>) {
    let Ok(status) = fs::read_to_string("/proc/self/status") else {
        return (None, None);
    };
    let mut hwm = None;
    let mut rss = None;
    for line in status.lines() {
        if let Some(rest) = line.strip_prefix("VmHWM:") {
            hwm = parse_kb(rest);
        } else if let Some(rest) = line.strip_prefix("VmRSS:") {
            rss = parse_kb(rest);
        }
    }
    (hwm, rss)
}

fn parse_kb(raw: &str) -> Option<u64> {
    raw.split_whitespace().next()?.parse::<u64>().ok()
}

/// Reset the kernel's `VmHWM` high-water mark to the current RSS (Linux `clear_refs` code 5).
/// Returns `false` where the kernel or sandbox does not allow it.
fn reset_peak_rss() -> bool {
    fs::write("/proc/self/clear_refs", "5").is_ok()
}

pub fn run_device_benchmark(
    tts_dir: &str,
    stt_dir: &str,
    voice: &str,
    sample_text: &str,
) -> BenchmarkReport {
    let peak_rss_reset = reset_peak_rss();
    let (_, baseline_rss_kb) = read_proc_memory_kb();
    let mut report = BenchmarkReport {
        tts_load_ms: None,
        stt_load_ms: None,
        time_to_first_audio_ms: None,
        tts_synth_ms: None,
        tts_audio_duration_sec: None,
        tts_rtf: None,
        stt_transcribe_ms: None,
        stt_audio_duration_sec: None,
        stt_rtf: None,
        transcript: None,
        peak_rss_kb: None,
        peak_rss_reset,
        baseline_rss_kb,
        current_rss_kb: None,
        error: None,
    };

    let text = if sample_text.trim().is_empty() {
        "Phonon Pocket runs private, low-latency speech synthesis and recognition completely on device."
    } else {
        sample_text.trim()
    };

    let mut generated_pcm_24k: Option<(Vec<f32>, u32)> = None;

    if !tts_dir.trim().is_empty() {
        let t0 = Instant::now();
        let cfg = EngineConfig {
            model_source: PathBuf::from(tts_dir),
            quant: QuantMode::Q8,
            default_voice: Some(if voice.trim().is_empty() {
                "Tilly".to_string()
            } else {
                voice.trim().to_string()
            }),
            ..EngineConfig::default()
        };
        match TtsEngine::load(&cfg) {
            Ok(tts) => {
                report.tts_load_ms = Some(t0.elapsed().as_millis() as u64);
                let mut req = SynthesisRequest::new(text);
                if !voice.trim().is_empty() {
                    req = req.with_voice(voice.trim());
                }
                let synth_start = Instant::now();
                let mut first_audio_ms = None;
                let mut all_samples = Vec::new();
                match tts.stream(&req) {
                    Ok(stream) => {
                        for chunk_res in stream {
                            match chunk_res {
                                Ok(chunk) => {
                                    if first_audio_ms.is_none() && !chunk.is_empty() {
                                        first_audio_ms =
                                            Some(synth_start.elapsed().as_millis() as u64);
                                    }
                                    all_samples.extend_from_slice(&chunk);
                                }
                                Err(e) => {
                                    report.error = Some(format!("TTS stream chunk failed: {e}"));
                                    break;
                                }
                            }
                        }
                        let synth_ms = synth_start.elapsed().as_millis() as u64;
                        let audio_secs = all_samples.len() as f64 / f64::from(tts.sample_rate());
                        report.time_to_first_audio_ms = first_audio_ms;
                        report.tts_synth_ms = Some(synth_ms);
                        report.tts_audio_duration_sec = Some(audio_secs);
                        if audio_secs > 0.0 {
                            report.tts_rtf = Some((synth_ms as f64 / 1000.0) / audio_secs);
                        }
                        generated_pcm_24k = Some((all_samples, tts.sample_rate()));
                    }
                    Err(e) => report.error = Some(format!("TTS stream failed: {e}")),
                }
            }
            Err(e) => report.error = Some(format!("TTS load failed: {e}")),
        }
    }

    if !stt_dir.trim().is_empty() {
        let t0 = Instant::now();
        let cfg = SttConfig {
            model_dir: PathBuf::from(stt_dir),
            quant: SttQuantMode::Q8,
        };
        match SttEngine::load(&cfg) {
            Ok(stt) => {
                report.stt_load_ms = Some(t0.elapsed().as_millis() as u64);
                let pcm_16k = if let Some((pcm, sr)) = generated_pcm_24k {
                    LinearResampler::resample_once(&pcm, sr, stt.sample_rate())
                } else {
                    (0..32_000)
                        .map(|i| {
                            (i as f32 * 2.0 * std::f32::consts::PI * 220.0 / 16_000.0).sin() * 0.1
                        })
                        .collect()
                };
                let audio_secs = pcm_16k.len() as f64 / f64::from(stt.sample_rate());
                let stt_start = Instant::now();
                match stt.transcribe_pcm_16k(&pcm_16k) {
                    Ok(transcript) => {
                        let stt_ms = stt_start.elapsed().as_millis() as u64;
                        report.stt_transcribe_ms = Some(stt_ms);
                        report.stt_audio_duration_sec = Some(audio_secs);
                        if audio_secs > 0.0 {
                            report.stt_rtf = Some((stt_ms as f64 / 1000.0) / audio_secs);
                        }
                        report.transcript = Some(transcript);
                    }
                    Err(e) => report.error = Some(format!("STT transcribe failed: {e}")),
                }
            }
            Err(e) => {
                let prev = report.error.take();
                report.error = Some(match prev {
                    Some(p) => format!("{p}; STT load failed: {e}"),
                    None => format!("STT load failed: {e}"),
                });
            }
        }
    }

    let (hwm, rss) = read_proc_memory_kb();
    report.peak_rss_kb = hwm;
    report.current_rss_kb = rss;
    report
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_proc_memory_without_panicking() {
        let (hwm, rss) = read_proc_memory_kb();
        assert!(hwm.unwrap_or(1) > 0);
        assert!(rss.unwrap_or(1) > 0);
    }

    #[test]
    fn report_carries_baseline_and_reset_state() {
        let report = run_device_benchmark("", "", "", "Hi");
        let json = serde_json::to_value(&report).expect("report serializes");
        assert!(json["peak_rss_reset"].is_boolean());
        if cfg!(target_os = "linux") {
            assert!(report.baseline_rss_kb.is_some_and(|kb| kb > 0));
        }
    }

    #[test]
    fn handles_missing_directories_gracefully() {
        let report = run_device_benchmark("/nonexistent/tts", "/nonexistent/stt", "Tilly", "Hi");
        assert!(report.error.is_some());
    }
}
