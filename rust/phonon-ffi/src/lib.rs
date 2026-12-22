// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Thin, panic-safe JNI bindings bridging phonon-core and Oboe audio to Android Kotlin.

pub mod benchmark;
pub mod registry;

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::Path;
use std::sync::atomic::Ordering;

use jni::JNIEnv;
use jni::objects::{JClass, JFloatArray, JObject, JObjectArray, JShortArray, JString, JValue};
use jni::sys::{jboolean, jfloat, jint, jlong, jobjectArray, jshortArray, jstring};
use phonon_core::config::BUILTIN_VOICES;
use phonon_core::engine::{
    SynthesisRequest, TextChunker, has_speakable_content, pcm_f32_to_i16_le, rewrite_for_speech,
};
use phonon_core::stt::validate_gguf_header;
use serde::Serialize;

use crate::benchmark::run_device_benchmark;
use crate::registry::EngineRegistry;

#[derive(Serialize)]
struct VoiceInfo<'a> {
    name: &'a str,
    id: &'a str,
    gender: &'a str,
}

fn jni_guard<T, F>(env: &mut JNIEnv<'_>, fallback: T, f: F) -> T
where
    F: FnOnce(&mut JNIEnv<'_>) -> Result<T, String>,
{
    match catch_unwind(AssertUnwindSafe(|| f(env))) {
        Ok(Ok(val)) => val,
        Ok(Err(err_msg)) => {
            throw_runtime(env, &err_msg);
            fallback
        }
        Err(payload) => {
            let panic_msg = if let Some(s) = payload.downcast_ref::<&str>() {
                (*s).to_string()
            } else if let Some(s) = payload.downcast_ref::<String>() {
                s.clone()
            } else {
                "unknown Rust panic caught at JNI boundary".to_string()
            };
            throw_runtime(env, &format!("native panic: {panic_msg}"));
            fallback
        }
    }
}

fn throw_runtime(env: &mut JNIEnv<'_>, message: &str) {
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new("java/lang/RuntimeException", message);
    }
}

fn read_jstring(env: &mut JNIEnv<'_>, s: JString<'_>) -> Result<String, String> {
    if s.is_null() {
        return Ok(String::new());
    }
    env.get_string(&s)
        .map(|js| js.into())
        .map_err(|e| format!("invalid JNI string: {e}"))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeInitLogging(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    jni_guard(&mut env, (), |_env| {
        #[cfg(target_os = "android")]
        {
            use android_logger::Config;
            use log::LevelFilter;
            android_logger::init_once(
                Config::default()
                    .with_max_level(LevelFilter::Info)
                    .with_tag("PhononNative"),
            );
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeLoadTts(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    model_dir: JString<'_>,
    quant: JString<'_>,
    default_voice: JString<'_>,
) -> jlong {
    jni_guard(&mut env, -1, |env| {
        let dir = read_jstring(env, model_dir)?;
        let quant_str = read_jstring(env, quant)?;
        let voice = read_jstring(env, default_voice)?;
        let ms = EngineRegistry::global().load_tts(
            &dir,
            if quant_str.is_empty() {
                "q8"
            } else {
                &quant_str
            },
            if voice.is_empty() { None } else { Some(&voice) },
        )?;
        Ok(ms as jlong)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeUnloadTts(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().unload_tts();
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeIsTtsLoaded(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jboolean {
    jni_guard(&mut env, 0, |_env| {
        Ok(u8::from(EngineRegistry::global().is_tts_loaded()))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeTtsSampleRate(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    jni_guard(&mut env, 24_000, |_env| {
        let sr = EngineRegistry::global()
            .get_tts()
            .map(|e| e.sample_rate())
            .unwrap_or(24_000);
        Ok(sr as jint)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeGetBuiltinVoicesJson(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    jni_guard(&mut env, std::ptr::null_mut(), |env| {
        let voices: Vec<VoiceInfo<'_>> = BUILTIN_VOICES
            .iter()
            .map(|&(name, id, gender)| VoiceInfo { name, id, gender })
            .collect();
        let json = serde_json::to_string(&voices).map_err(|e| e.to_string())?;
        let jstr = env.new_string(json).map_err(|e| e.to_string())?;
        Ok(jstr.into_raw())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeCreateTtsSession(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    jni_guard(&mut env, 0_i64, |_env| {
        Ok(EngineRegistry::global().create_tts_session() as jlong)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeCloseTtsSession(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().close_tts_session(session_id as u64);
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeSynthesizePcm16(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
    text: JString<'_>,
    voice: JString<'_>,
    temperature: jfloat,
    seed: jlong,
) -> jshortArray {
    jni_guard(&mut env, std::ptr::null_mut(), |env| {
        let raw_text = read_jstring(env, text)?;
        let voice_str = read_jstring(env, voice)?;
        if !has_speakable_content(&raw_text) {
            let empty = env.new_short_array(0).map_err(|e| e.to_string())?;
            return Ok(empty.into_raw());
        }
        let reg = EngineRegistry::global();
        let session = reg.tts_session_token(session_id as u64)?;
        let tts = reg.get_tts()?;

        let mut chunker = TextChunker::default();
        let mut phrases = chunker.push(&raw_text);
        phrases.extend(chunker.finish());

        let mut pcm_i16 = Vec::<i16>::new();
        for phrase in phrases {
            if session.load(Ordering::SeqCst) {
                break;
            }
            if !has_speakable_content(&phrase) {
                continue;
            }
            let req = build_request(&phrase, &voice_str, temperature, seed);
            let samples = tts.synthesize(&req).map_err(|e| e.to_string())?;
            for s in samples {
                pcm_i16.push((s.clamp(-1.0, 1.0) * i16::MAX as f32).round() as i16);
            }
        }

        let arr: JShortArray<'_> = env
            .new_short_array(pcm_i16.len() as i32)
            .map_err(|e| e.to_string())?;
        if !pcm_i16.is_empty() {
            env.set_short_array_region(&arr, 0, &pcm_i16)
                .map_err(|e| e.to_string())?;
        }
        Ok(arr.into_raw())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeSynthesizeStream(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
    text: JString<'_>,
    voice: JString<'_>,
    temperature: jfloat,
    seed: jlong,
    callback: JObject<'_>,
) -> jint {
    jni_guard(&mut env, -1, |env| {
        let raw_text = read_jstring(env, text)?;
        let voice_str = read_jstring(env, voice)?;
        if !has_speakable_content(&raw_text) {
            return Ok(0);
        }
        let reg = EngineRegistry::global();
        let session = reg.tts_session_token(session_id as u64)?;
        let tts = reg.get_tts()?;
        let sample_rate = tts.sample_rate() as jint;

        let mut chunker = TextChunker::default();
        let mut phrases = chunker.push(&raw_text);
        phrases.extend(chunker.finish());

        let mut total_samples: i64 = 0;
        'outer: for phrase in phrases {
            if session.load(Ordering::SeqCst) {
                break;
            }
            if !has_speakable_content(&phrase) {
                continue;
            }
            let req = build_request(&phrase, &voice_str, temperature, seed);
            let stream = tts.stream(&req).map_err(|e| e.to_string())?;
            for chunk_res in stream {
                if session.load(Ordering::SeqCst) {
                    break 'outer;
                }
                let samples = chunk_res.map_err(|e| e.to_string())?;
                if samples.is_empty() {
                    continue;
                }
                total_samples += samples.len() as i64;
                if !callback.is_null() {
                    let bytes = pcm_f32_to_i16_le(&samples);
                    let jbytes = env
                        .byte_array_from_slice(&bytes)
                        .map_err(|e| e.to_string())?;
                    let keep_going = env
                        .call_method(
                            &callback,
                            "onAudioChunk",
                            "([BI)Z",
                            &[JValue::Object(&jbytes), JValue::Int(sample_rate)],
                        )
                        .map_err(|e| format!("audio callback failed: {e}"))?
                        .z()
                        .map_err(|e| format!("audio callback return type mismatch: {e}"))?;
                    let _ = env.delete_local_ref(jbytes);
                    if !keep_going {
                        break 'outer;
                    }
                }
            }
        }
        Ok(total_samples.min(i64::from(i32::MAX)) as jint)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeCancelTts(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().cancel_tts_session(session_id as u64);
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeLoadStt(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    model_dir: JString<'_>,
    quant: JString<'_>,
) -> jlong {
    jni_guard(&mut env, -1, |env| {
        let dir = read_jstring(env, model_dir)?;
        let quant_str = read_jstring(env, quant)?;
        let ms = EngineRegistry::global().load_stt(
            &dir,
            if quant_str.is_empty() {
                "q8"
            } else {
                &quant_str
            },
        )?;
        Ok(ms as jlong)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeUnloadStt(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().unload_stt();
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeIsSttLoaded(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jboolean {
    jni_guard(&mut env, 0, |_env| {
        Ok(u8::from(EngineRegistry::global().is_stt_loaded()))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeTranscribePcm16k(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    samples: JFloatArray<'_>,
) -> jstring {
    jni_guard(&mut env, std::ptr::null_mut(), |env| {
        if samples.is_null() {
            return env
                .new_string("")
                .map(|s| s.into_raw())
                .map_err(|e| e.to_string());
        }
        let len = env.get_array_length(&samples).map_err(|e| e.to_string())? as usize;
        if len == 0 {
            return env
                .new_string("")
                .map(|s| s.into_raw())
                .map_err(|e| e.to_string());
        }
        let mut buf = vec![0.0_f32; len];
        env.get_float_array_region(&samples, 0, &mut buf)
            .map_err(|e| e.to_string())?;
        let stt = EngineRegistry::global().get_stt()?;
        let transcript = stt.transcribe_pcm_16k(&buf).map_err(|e| e.to_string())?;
        env.new_string(transcript)
            .map(|s| s.into_raw())
            .map_err(|e| e.to_string())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeValidateGgufHeader(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    path: JString<'_>,
) -> jint {
    jni_guard(&mut env, -1, |env| {
        let p = read_jstring(env, path)?;
        match validate_gguf_header(Path::new(&p)) {
            Ok(count) => Ok(count as jint),
            Err(_) => Ok(-1),
        }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeChunkText(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    text: JString<'_>,
    max_chars: jint,
) -> jobjectArray {
    jni_guard(&mut env, std::ptr::null_mut(), |env| {
        let raw = read_jstring(env, text)?;
        let cap = if max_chars > 0 {
            max_chars as usize
        } else {
            200
        };
        let mut chunker = TextChunker::default().with_max_chars(cap);
        let mut phrases = chunker.push(&raw);
        phrases.extend(chunker.finish());

        let str_cls = env
            .find_class("java/lang/String")
            .map_err(|e| e.to_string())?;
        let arr: JObjectArray<'_> = env
            .new_object_array(phrases.len() as i32, str_cls, JObject::null())
            .map_err(|e| e.to_string())?;
        for (i, phrase) in phrases.iter().enumerate() {
            let js = env.new_string(phrase).map_err(|e| e.to_string())?;
            env.set_object_array_element(&arr, i as i32, js)
                .map_err(|e| e.to_string())?;
        }
        Ok(arr.into_raw())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeRewriteForSpeech(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    text: JString<'_>,
) -> jstring {
    jni_guard(&mut env, std::ptr::null_mut(), |env| {
        let raw = read_jstring(env, text)?;
        let rewritten = rewrite_for_speech(&raw);
        env.new_string(rewritten)
            .map(|s| s.into_raw())
            .map_err(|e| e.to_string())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeVadPush(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    samples: JFloatArray<'_>,
    min_threshold: jfloat,
) -> jni::sys::jfloatArray {
    jni_guard(&mut env, std::ptr::null_mut(), |env| {
        if samples.is_null() {
            return Ok(std::ptr::null_mut());
        }
        let len = env.get_array_length(&samples).map_err(|e| e.to_string())? as usize;
        if len == 0 {
            return Ok(std::ptr::null_mut());
        }
        let mut buf = vec![0.0_f32; len];
        env.get_float_array_region(&samples, 0, &mut buf)
            .map_err(|e| e.to_string())?;
        match EngineRegistry::global().vad_push(&buf, min_threshold)? {
            Some(utterance) => {
                let out = env
                    .new_float_array(utterance.len() as i32)
                    .map_err(|e| e.to_string())?;
                env.set_float_array_region(&out, 0, &utterance)
                    .map_err(|e| e.to_string())?;
                Ok(out.into_raw())
            }
            None => Ok(std::ptr::null_mut()),
        }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeVadReset(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().vad_reset();
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboeStartPlayback(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
    sample_rate: jint,
) -> jboolean {
    jni_guard(&mut env, 0, |_env| {
        #[cfg(all(target_os = "android", feature = "oboe-audio"))]
        {
            let rate = sample_rate.max(8_000) as u32;
            let sink = phonon_core::audio::oboe_backend::OboeAudioOutput::open(rate)
                .map_err(|e| e.to_string())?;
            EngineRegistry::global().set_output_sink(session_id as u64, Box::new(sink));
            Ok(1)
        }
        #[cfg(not(all(target_os = "android", feature = "oboe-audio")))]
        {
            let _ = (session_id, sample_rate);
            Ok(0)
        }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboePushSamples(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
    samples: JFloatArray<'_>,
) -> jboolean {
    jni_guard(&mut env, 0, |env| {
        if samples.is_null() {
            return Ok(1);
        }
        let len = env.get_array_length(&samples).map_err(|e| e.to_string())? as usize;
        if len == 0 {
            return Ok(1);
        }
        let mut buf = vec![0.0_f32; len];
        env.get_float_array_region(&samples, 0, &mut buf)
            .map_err(|e| e.to_string())?;
        EngineRegistry::global().push_output(session_id as u64, &buf)?;
        Ok(1)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboeFlushPlayback(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
) -> jboolean {
    jni_guard(&mut env, 0, |_env| {
        EngineRegistry::global().flush_output(session_id as u64)?;
        Ok(1)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboeDrainPlayback(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().drain_output(session_id as u64);
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboeStopPlayback(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    session_id: jlong,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().clear_output_sink(session_id as u64);
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboeStartCapture(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    sample_rate: jint,
) -> jboolean {
    jni_guard(&mut env, 0, |_env| {
        #[cfg(all(target_os = "android", feature = "oboe-audio"))]
        {
            let rate = sample_rate.max(8_000) as u32;
            let src = phonon_core::audio::oboe_backend::OboeAudioInput::open(rate)
                .map_err(|e| e.to_string())?;
            EngineRegistry::global().set_input_source(Some(Box::new(src)));
            Ok(1)
        }
        #[cfg(not(all(target_os = "android", feature = "oboe-audio")))]
        {
            let _ = sample_rate;
            Ok(0)
        }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboePollCapture(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    max_chunks: jint,
) -> jni::sys::jfloatArray {
    jni_guard(&mut env, std::ptr::null_mut(), |env| {
        let pcm = EngineRegistry::global().poll_input(max_chunks.max(1) as usize);
        let out = env
            .new_float_array(pcm.len() as i32)
            .map_err(|e| e.to_string())?;
        if !pcm.is_empty() {
            env.set_float_array_region(&out, 0, &pcm)
                .map_err(|e| e.to_string())?;
        }
        Ok(out.into_raw())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboeDrainCapture(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    jni_guard(&mut env, 0, |_env| {
        Ok(EngineRegistry::global().drain_input() as jint)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeOboeStopCapture(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().set_input_source(None);
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeTrimMemory(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    level: jint,
) {
    jni_guard(&mut env, (), |_env| {
        EngineRegistry::global().trim_memory(level);
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_kelexine_nativebridge_PhononNativeBridge_nativeRunBenchmark(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    tts_dir: JString<'_>,
    stt_dir: JString<'_>,
    voice: JString<'_>,
    sample_text: JString<'_>,
) -> jstring {
    jni_guard(&mut env, std::ptr::null_mut(), |env| {
        let tts = read_jstring(env, tts_dir)?;
        let stt = read_jstring(env, stt_dir)?;
        let v = read_jstring(env, voice)?;
        let txt = read_jstring(env, sample_text)?;
        let report = run_device_benchmark(&tts, &stt, &v, &txt);
        let json = serde_json::to_string(&report).map_err(|e| e.to_string())?;
        env.new_string(json)
            .map(|s| s.into_raw())
            .map_err(|e| e.to_string())
    })
}

fn build_request(text: &str, voice: &str, temperature: f32, seed: i64) -> SynthesisRequest {
    let mut req = SynthesisRequest::new(text);
    if !voice.trim().is_empty() {
        req = req.with_voice(voice.trim());
    }
    if temperature.is_finite() && temperature > 0.0 {
        req.temperature = Some(temperature);
    }
    if seed >= 0 {
        req.seed = Some(seed as u64);
    }
    req
}
