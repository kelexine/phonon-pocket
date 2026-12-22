// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Moonshine Streaming Tiny model configuration structs (CLI-independent).

use std::fmt;
use std::path::PathBuf;
use std::str::FromStr;

use serde::Deserialize;

pub const DEFAULT_STT_WEIGHTS_DIR: &str = "weights/moonshine-streaming-tiny";

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum SttQuantMode {
    F32,
    #[default]
    Q8,
}

impl FromStr for SttQuantMode {
    type Err = String;

    fn from_str(s: &str) -> Result<Self, Self::Err> {
        match s.trim().to_ascii_lowercase().as_str() {
            "q8" | "q8_0" | "q80" => Ok(Self::Q8),
            "f32" | "fp32" => Ok(Self::F32),
            other => Err(format!(
                "unsupported STT quant mode '{other}'; expected 'q8' or 'f32'"
            )),
        }
    }
}

impl fmt::Display for SttQuantMode {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Q8 => write!(f, "q8"),
            Self::F32 => write!(f, "f32"),
        }
    }
}

#[derive(Clone, Debug)]
pub struct SttConfig {
    pub model_dir: PathBuf,
    pub quant: SttQuantMode,
}

impl Default for SttConfig {
    fn default() -> Self {
        Self {
            model_dir: PathBuf::from(DEFAULT_STT_WEIGHTS_DIR),
            quant: SttQuantMode::Q8,
        }
    }
}

#[derive(Clone, Debug, Deserialize)]
pub struct MoonshineModelConfig {
    pub bos_token_id: u32,
    pub eos_token_id: u32,
    pub pad_token_id: u32,
    pub hidden_size: usize,
    pub intermediate_size: usize,
    pub num_hidden_layers: usize,
    pub num_attention_heads: usize,
    pub num_key_value_heads: usize,
    pub head_dim: usize,
    pub max_position_embeddings: usize,
    pub vocab_size: usize,
    pub rope_parameters: RopeConfig,
    pub encoder_config: MoonshineEncoderConfig,
}

#[derive(Clone, Debug, Deserialize)]
pub struct RopeConfig {
    pub partial_rotary_factor: f32,
    pub rope_theta: f32,
}

#[derive(Clone, Debug, Deserialize)]
pub struct MoonshineEncoderConfig {
    pub frame_ms: f32,
    pub sample_rate: u32,
    pub hidden_size: usize,
    pub intermediate_size: usize,
    pub num_hidden_layers: usize,
    pub num_attention_heads: usize,
    pub num_key_value_heads: usize,
    pub head_dim: usize,
    pub sliding_windows: Vec<[usize; 2]>,
}
