//! Zero-dependency engine for Smollming: parsers, FPS math, statistics, ring buffer,
//! theme schema and motion tokens. All sampling and statistics logic lives here, not in Kotlin.

pub mod fps;
pub mod motion;
pub mod ring;
pub mod stats;
pub mod theme;

/// CPU delta snapshot for a single logical line (`cpu`, `cpu0`, ...).
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct CpuTimes {
    pub active: u64,
    pub total: u64,
}

impl CpuTimes {
    /// Parses one `/proc/stat` CPU line (e.g. `cpu0 123 45 67 890 ...`).
    /// Returns `(core_name, CpuTimes)` or `None` if malformed.
    pub fn parse_line(line: &str) -> Option<(&str, Self)> {
        let mut it = line.split_ascii_whitespace();
        let name = it.next()?;
        if !name.starts_with("cpu") {
            return None;
        }
        let mut vals = [0u64; 8];
        let mut count = 0usize;
        for s in it.take(8) {
            vals[count] = s.parse::<u64>().ok()?;
            count += 1;
        }
        if count < 4 {
            return None;
        }
        let total: u64 = vals[..count].iter().copied().sum();
        let idle = vals[3].saturating_add(if count > 4 { vals[4] } else { 0 });
        Some((
            name,
            Self {
                active: total.saturating_sub(idle),
                total,
            },
        ))
    }

    /// Computes CPU load percentage (0.0..=100.0) between `prev` and `self`.
    pub fn load_since(self, prev: Self) -> Option<f32> {
        let dt = self.total.checked_sub(prev.total)?;
        if dt == 0 {
            return None;
        }
        let da = self.active.saturating_sub(prev.active);
        Some(((da as f32) / (dt as f32) * 100.0).clamp(0.0, 100.0))
    }
}

/// Memory snapshot in KiB parsed from `/proc/meminfo`.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct MemInfo {
    pub mem_total_kb: u64,
    pub mem_free_kb: u64,
    pub mem_available_kb: u64,
    pub buffers_kb: u64,
    pub cached_kb: u64,
    pub swap_total_kb: u64,
    pub swap_free_kb: u64,
}

impl MemInfo {
    pub fn parse(content: &str) -> Self {
        let mut out = Self::default();
        for line in content.lines() {
            let mut it = line.split_ascii_whitespace();
            let Some(key) = it.next() else { continue };
            let Some(val_str) = it.next() else { continue };
            let Ok(val) = val_str.parse::<u64>() else {
                continue;
            };
            match key {
                "MemTotal:" => out.mem_total_kb = val,
                "MemFree:" => out.mem_free_kb = val,
                "MemAvailable:" => out.mem_available_kb = val,
                "Buffers:" => out.buffers_kb = val,
                "Cached:" => out.cached_kb = val,
                "SwapTotal:" => out.swap_total_kb = val,
                "SwapFree:" => out.swap_free_kb = val,
                _ => {}
            }
        }
        out
    }
}

/// Normalizes a GPU frequency reading (Hz, kHz, or MHz) to MHz.
pub fn normalize_gpu_mhz(raw: u64) -> u64 {
    if raw >= 10_000_000 {
        raw / 1_000_000
    } else if raw >= 10_000 {
        raw / 1_000
    } else {
        raw
    }
}

/// Returns `true` if a devfreq node name clearly belongs to non-GPU hardware.
pub fn is_bad_gpu_node(name: &str) -> bool {
    const BAD: &[&str] = &[
        "cpu", "ddr", "dram", "dmc", "bus", "mif", "int", "cam", "npu", "apu", "vpu", "dsu",
        "llcc", "cci", "memlat", "bw", "mmc", "ufs", "sdhci", "dpu", "isp", "mfc", "venc", "vdec",
        "noc", "fsys", "disp", "aud", "modem", "dsp",
    ];
    let lower = name.to_ascii_lowercase();
    BAD.iter().any(|k| lower.contains(k))
}

/// Returns `true` if a devfreq node name explicitly mentions GPU hardware.
pub fn is_gpu_node_name(name: &str) -> bool {
    const GOOD: &[&str] = &[
        "gpu", "mali", "kgsl", "g3d", "bifrost", "valhall", "sgpu", "powervr", "adreno", "xclipse",
        "mfg",
    ];
    let lower = name.to_ascii_lowercase();
    GOOD.iter().any(|k| lower.contains(k))
}

/// Returns `true` if a filename inside a GPU folder looks like a load/utilization node.
pub fn is_gpu_load_filename(file: &str) -> bool {
    let lower = file.to_ascii_lowercase();
    const SKIP: &[&str] = &[
        "thresh", "target", "max", "min", "limit", "policy", "boost", "freq",
    ];
    if SKIP.iter().any(|k| lower.contains(k)) {
        return false;
    }
    lower.contains("util")
        || lower.contains("busy")
        || lower == "load"
        || lower == "loading"
        || lower.contains("gpuload")
        || lower.contains("gpu_load")
}

/// Parses a thermal zone value into degrees Celsius.
pub fn parse_thermal_c(raw: &str) -> Option<f32> {
    let v = raw.trim().parse::<f32>().ok()?;
    if v.abs() > 1000.0 {
        Some(v / 1000.0)
    } else if v.abs() > 200.0 {
        Some(v / 10.0)
    } else {
        Some(v)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cpu_load_delta_works() {
        let (_, a) = CpuTimes::parse_line("cpu0 100 0 50 850 0 0 0 0").unwrap();
        let (_, b) = CpuTimes::parse_line("cpu0 150 0 50 900 0 0 0 0").unwrap();
        let load = b.load_since(a).unwrap();
        assert!((load - 50.0).abs() < 0.01, "expected 50%, got {load}");
    }

    #[test]
    fn meminfo_parses_selected_fields() {
        let raw = "MemTotal: 8000000 kB\nMemAvailable: 4000000 kB\nSwapTotal: 2000000 kB\n";
        let m = MemInfo::parse(raw);
        assert_eq!(m.mem_total_kb, 8_000_000);
        assert_eq!(m.mem_available_kb, 4_000_000);
        assert_eq!(m.swap_total_kb, 2_000_000);
    }

    #[test]
    fn gpu_helpers_match_shell_rules() {
        assert!(is_gpu_node_name("13000000.mali"));
        assert!(!is_gpu_node_name("soc:ddr"));
        assert!(is_bad_gpu_node("soc:qcom,memlat-cpu0"));
        assert!(is_gpu_load_filename("gpu_busy_percentage"));
        assert!(!is_gpu_load_filename("max_freq"));
        assert_eq!(normalize_gpu_mhz(850_000_000), 850);
        assert_eq!(normalize_gpu_mhz(850_000), 850);
        assert_eq!(normalize_gpu_mhz(850), 850);
    }

    #[test]
    fn thermal_scales_properly() {
        assert!((parse_thermal_c("42500").unwrap() - 42.5).abs() < 0.01);
        assert!((parse_thermal_c("425").unwrap() - 42.5).abs() < 0.01);
        assert!((parse_thermal_c("42").unwrap() - 42.0).abs() < 0.01);
    }
}
