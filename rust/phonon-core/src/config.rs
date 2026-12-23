// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-21
// Purpose: Core configuration, built-in voice aliases, and quantization options (CLI-independent).

use std::fmt;
use std::path::PathBuf;
use std::str::FromStr;

use ptts::preprocess::Lang;
use ptts::synth::{DeviceKind, Quant};

pub const BUILTIN_VOICES: &[(&str, &str, &str)] = &[
    ("Tilly", "4rdlkbxRv4m3UQTW.ba7a5a45@300", "female"),
    ("Reuben", "CF0NgaMwHMMrHZn0.ba7a5a45@300", "male"),
    ("Sterling", "6MFfc37kq0sBjBjy.ba7a5a45@300", "male"),
    ("Russell", "_6Aslh2DxfmnRLmP.ba7a5a45@300", "male"),
    ("Toby", "dME3IWyZBvmh1n1q.ba7a5a45@300", "male"),
    ("Harper", "4SZHfMpw-p46Ywgs.ba7a5a45@300", "female"),
    ("Marlowe", "Bla6SbVMczYnOhfK.ba7a5a45@300", "female"),
    ("Brooklyn", "D6COLz20Hw7uh3UK.ba7a5a45@300", "female"),
    ("Freya", "GgfEkEJtxZR7gnpy.ba7a5a45@300", "female"),
];

pub const DEFAULT_WEIGHTS_DIR: &str = "weights";
pub const DEFAULT_VOICE: &str = "Tilly";

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum QuantMode {
    #[default]
    Q8,
    F32,
}

impl FromStr for QuantMode {
    type Err = String;

    fn from_str(s: &str) -> Result<Self, Self::Err> {
        match s.trim().to_ascii_lowercase().as_str() {
            "q8" | "q8_0" | "q80" => Ok(Self::Q8),
            "f32" | "fp32" => Ok(Self::F32),
            other => Err(format!(
                "unsupported quant mode '{other}'; expected 'q8' or 'f32'"
            )),
        }
    }
}

impl fmt::Display for QuantMode {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Q8 => write!(f, "q8"),
            Self::F32 => write!(f, "f32"),
        }
    }
}

impl From<QuantMode> for Quant {
    fn from(mode: QuantMode) -> Self {
        match mode {
            QuantMode::Q8 => Self::Q80,
            QuantMode::F32 => Self::F32,
        }
    }
}

#[derive(Clone, Debug)]
pub struct EngineConfig {
    pub model_source: PathBuf,
    pub quant: QuantMode,
    pub lang: Lang,
    pub device: DeviceKind,
    pub default_voice: Option<String>,
}

impl Default for EngineConfig {
    fn default() -> Self {
        Self {
            model_source: PathBuf::from(DEFAULT_WEIGHTS_DIR),
            quant: QuantMode::Q8,
            lang: Lang::En,
            device: DeviceKind::Cpu,
            default_voice: None,
        }
    }
}

#[must_use]
pub fn resolve_voice_name(input: &str) -> String {
    let trimmed = input.trim();
    for &(name, id, _) in BUILTIN_VOICES {
        if name.eq_ignore_ascii_case(trimmed) {
            return id.to_string();
        }
    }
    trimmed.to_string()
}

#[must_use]
pub fn builtin_voice_names() -> String {
    BUILTIN_VOICES
        .iter()
        .map(|&(name, _, _)| name)
        .collect::<Vec<_>>()
        .join(", ")
}

#[must_use]
pub fn is_builtin_voice(input: &str) -> bool {
    let trimmed = input.trim();
    BUILTIN_VOICES
        .iter()
        .any(|&(name, id, _)| name.eq_ignore_ascii_case(trimmed) || id == trimmed)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolves_builtin_voice_case_insensitively() {
        assert_eq!(
            resolve_voice_name("harper"),
            "4SZHfMpw-p46Ywgs.ba7a5a45@300"
        );
        assert_eq!(
            resolve_voice_name("  tilly "),
            "4rdlkbxRv4m3UQTW.ba7a5a45@300"
        );
    }

    #[test]
    fn parses_quant_mode() {
        assert_eq!("q8".parse::<QuantMode>(), Ok(QuantMode::Q8));
        assert_eq!("F32".parse::<QuantMode>(), Ok(QuantMode::F32));
        assert!("invalid".parse::<QuantMode>().is_err());
    }

    #[test]
    fn default_config_leaves_voice_unset() {
        assert!(EngineConfig::default().default_voice.is_none());
    }
}
