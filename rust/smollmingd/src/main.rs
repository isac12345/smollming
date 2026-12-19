//! Lightweight persistent native sampling daemon for Smollming.
//!
//! Reads `/proc` and `/sys` directly using reusable buffers (no shell spawn, no regex),
//! targeting <10 ms per `FAST` tick on Android.

use std::fs::{self, File};
use std::io::{self, BufRead, Read, Write};
use std::path::{Path, PathBuf};
use smollming_core::{is_bad_gpu_node, is_gpu_load_filename, is_gpu_node_name, normalize_gpu_mhz};

const END_MARK: &str = "@@END\n";

struct CachedPaths {
    cpu_freqs: Vec<PathBuf>,
    gpu_freqs: Vec<PathBuf>,
    gpu_loads: Vec<PathBuf>,
    gpu_range: Option<(u64, u64)>,
    thermal_zones: Vec<(String, PathBuf)>,
    kgsl_busy: Option<PathBuf>,
}

impl CachedPaths {
    fn discover() -> Self {
        let mut cpu_freqs = Vec::new();
        if let Ok(entries) = fs::read_dir("/sys/devices/system/cpu") {
            for e in entries.flatten() {
                let name = e.file_name();
                let s = name.to_string_lossy();
                if let Some(rest) = s.strip_prefix("cpu") {
                    if !rest.is_empty() && rest.bytes().all(|b| b.is_ascii_digit()) {
                        let p = e.path().join("cpufreq/scaling_cur_freq");
                        if p.exists() {
                            cpu_freqs.push(p);
                        }
                    }
                }
            }
        }
        cpu_freqs.sort();

        let (gpu_freqs, gpu_loads, gpu_range) = discover_gpu();

        let mut thermal_zones = Vec::new();
        if let Ok(entries) = fs::read_dir("/sys/class/thermal") {
            let mut buf = String::new();
            for e in entries.flatten() {
                let name = e.file_name();
                if !name.to_string_lossy().starts_with("thermal_zone") {
                    continue;
                }
                let base = e.path();
                let temp_path = base.join("temp");
                if !temp_path.exists() {
                    continue;
                }
                let t = read_to_buf(&base.join("type"), &mut buf)
                    .map(|s| s.trim().to_string())
                    .unwrap_or_default();
                thermal_zones.push((t, temp_path));
            }
        }

        let kgsl = PathBuf::from("/sys/class/kgsl/kgsl-3d0/gpubusy");
        let kgsl_busy = if kgsl.exists() { Some(kgsl) } else { None };

        Self {
            cpu_freqs,
            gpu_freqs,
            gpu_loads,
            gpu_range,
            thermal_zones,
            kgsl_busy,
        }
    }
}

fn read_to_buf<'a>(path: &Path, buf: &'a mut String) -> Option<&'a str> {
    buf.clear();
    let mut f = File::open(path).ok()?;
    f.read_to_string(buf).ok()?;
    Some(buf.as_str())
}

fn parse_freq_range(dir: &Path, buf: &mut String) -> Option<(u64, u64)> {
    let mut lo = u64::MAX;
    let mut hi = 0u64;
    if let Some(s) = read_to_buf(&dir.join("available_frequencies"), buf) {
        for tok in s.split_ascii_whitespace() {
            if let Ok(v) = tok.parse::<u64>() {
                lo = lo.min(v);
                hi = hi.max(v);
            }
        }
    }
    if lo == u64::MAX {
        if let Some(s) = read_to_buf(&dir.join("min_freq"), buf) {
            if let Ok(v) = s.trim().parse::<u64>() {
                lo = v;
            }
        }
    }
    if hi == 0 {
        if let Some(s) = read_to_buf(&dir.join("max_freq"), buf) {
            if let Ok(v) = s.trim().parse::<u64>() {
                hi = v;
            }
        }
    }
    if lo != u64::MAX && hi > 0 {
        Some((lo, hi))
    } else {
        None
    }
}

fn collect_gpu_loads(dir: &Path, out: &mut Vec<PathBuf>) {
    if let Ok(entries) = fs::read_dir(dir) {
        for e in entries.flatten() {
            let p = e.path();
            if !p.is_file() {
                continue;
            }
            let fname = e.file_name();
            if is_gpu_load_filename(&fname.to_string_lossy()) && !out.contains(&p) {
                out.push(p);
            }
        }
    }
}

fn discover_gpu() -> (Vec<PathBuf>, Vec<PathBuf>, Option<(u64, u64)>) {
    let mut freqs = Vec::new();
    let mut loads = Vec::new();
    let mut range = None;
    let mut buf = String::new();
    let mut found = false;

    let devfreq_dirs: Vec<PathBuf> = fs::read_dir("/sys/class/devfreq")
        .map(|it| it.flatten().map(|e| e.path()).filter(|p| p.is_dir()).collect())
        .unwrap_or_default();

    // Pass 1: explicitly named GPU devfreq nodes.
    for d in &devfreq_dirs {
        let base = d.file_name().and_then(|s| s.to_str()).unwrap_or("");
        let name = read_to_buf(&d.join("name"), &mut buf)
            .map(|s| s.trim())
            .unwrap_or("");
        let combined = format!("{base} {name}");
        if is_bad_gpu_node(&combined) || !is_gpu_node_name(&combined) {
            continue;
        }
        let cf = d.join("cur_freq");
        if cf.exists() {
            freqs.push(cf);
        }
        if range.is_none() {
            range = parse_freq_range(d, &mut buf);
        }
        collect_gpu_loads(d, &mut loads);
        collect_gpu_loads(&d.join("device"), &mut loads);
        found = true;
    }

    // Pass 2: numeric devfreq nodes whose max speed is in 250..=1900 MHz.
    if !found {
        for d in &devfreq_dirs {
            let cf = d.join("cur_freq");
            if !cf.exists() {
                continue;
            }
            let base = d.file_name().and_then(|s| s.to_str()).unwrap_or("");
            let name = read_to_buf(&d.join("name"), &mut buf)
                .map(|s| s.trim())
                .unwrap_or("");
            let combined = format!("{base} {name}");
            if is_bad_gpu_node(&combined) {
                continue;
            }
            if let Some((lo, hi)) = parse_freq_range(d, &mut buf) {
                let mhz = normalize_gpu_mhz(hi);
                if (250..=1900).contains(&mhz) {
                    freqs.push(cf);
                    range = Some((lo, hi));
                    collect_gpu_loads(d, &mut loads);
                    collect_gpu_loads(&d.join("device"), &mut loads);
                    break;
                }
            }
        }
    }

    for extra in [
        "/sys/class/kgsl/kgsl-3d0",
        "/sys/class/misc/mali0/device",
        "/sys/class/misc/mali0",
        "/sys/kernel/gpu",
        "/sys/kernel/ged/hal",
        "/sys/module/ged/parameters",
        "/proc/mali",
    ] {
        collect_gpu_loads(Path::new(extra), &mut loads);
    }

    (freqs, loads, range)
}

fn write_fast(paths: &CachedPaths, scratch: &mut String, out: &mut impl Write) -> io::Result<()> {
    out.write_all(b"@@STAT\n")?;
    if let Some(s) = read_to_buf(Path::new("/proc/stat"), scratch) {
        for line in s.lines() {
            if line.starts_with("cpu") {
                out.write_all(line.as_bytes())?;
                out.write_all(b"\n")?;
            } else {
                break;
            }
        }
    }

    out.write_all(b"@@FREQ\n")?;
    for p in &paths.cpu_freqs {
        if let Some(s) = read_to_buf(p, scratch) {
            let v = s.trim();
            if !v.is_empty() {
                out.write_all(p.to_string_lossy().as_bytes())?;
                out.write_all(b" ")?;
                out.write_all(v.as_bytes())?;
                out.write_all(b"\n")?;
            }
        }
    }

    out.write_all(b"@@MEM\n")?;
    if let Some(s) = read_to_buf(Path::new("/proc/meminfo"), scratch) {
        for line in s.lines() {
            let mut it = line.split_ascii_whitespace();
            let Some(k) = it.next() else { continue };
            let Some(v) = it.next() else { continue };
            if matches!(
                k,
                "MemTotal:"
                    | "MemFree:"
                    | "MemAvailable:"
                    | "Buffers:"
                    | "Cached:"
                    | "SwapTotal:"
                    | "SwapFree:"
            ) {
                out.write_all(k.as_bytes())?;
                out.write_all(b" ")?;
                out.write_all(v.as_bytes())?;
                out.write_all(b"\n")?;
            }
        }
    }

    out.write_all(b"@@GPU\n")?;
    for p in &paths.gpu_loads {
        if let Some(s) = read_to_buf(p, scratch) {
            let v = s.trim();
            if v.bytes().any(|b| b.is_ascii_digit()) {
                out.write_all(b"LOAD ")?;
                out.write_all(v.as_bytes())?;
                out.write_all(b"\n")?;
                break;
            }
        }
    }
    if let Some(ref p) = paths.kgsl_busy {
        if let Some(s) = read_to_buf(p, scratch) {
            let v = s.trim();
            if !v.is_empty() {
                out.write_all(b"BUSY ")?;
                out.write_all(v.as_bytes())?;
                out.write_all(b"\n")?;
            }
        }
    }
    for p in &paths.gpu_freqs {
        if let Some(s) = read_to_buf(p, scratch) {
            let v = s.trim();
            if !v.is_empty() && v != "0" && !v.starts_with("0 ") && v.bytes().any(|b| b.is_ascii_digit()) {
                out.write_all(b"FREQ ")?;
                out.write_all(v.as_bytes())?;
                out.write_all(b"\n")?;
                break;
            }
        }
    }

    out.write_all(END_MARK.as_bytes())?;
    out.flush()
}

fn write_therm(paths: &CachedPaths, scratch: &mut String, out: &mut impl Write) -> io::Result<()> {
    out.write_all(b"@@THERM\n")?;
    for (t, p) in &paths.thermal_zones {
        if let Some(s) = read_to_buf(p, scratch) {
            out.write_all(t.as_bytes())?;
            out.write_all(b" ")?;
            out.write_all(s.trim().as_bytes())?;
            out.write_all(b"\n")?;
        }
    }
    out.write_all(END_MARK.as_bytes())?;
    out.flush()
}

fn write_fg(scratch: &mut String, cmd_buf: &mut String, out: &mut impl Write) -> io::Result<()> {
    out.write_all(b"@@FG\n")?;
    let mut got = false;
    for cgroup in [
        "/dev/cpuset/top-app/cgroup.procs",
        "/dev/cpuctl/top-app/cgroup.procs",
        "/dev/stune/top-app/cgroup.procs",
    ] {
        let Some(procs) = read_to_buf(Path::new(cgroup), scratch) else {
            continue;
        };
        let pids: Vec<String> = procs
            .lines()
            .map(|l| l.trim().to_string())
            .filter(|l| !l.is_empty())
            .collect();
        for pid in pids {
            let oom_path = format!("/proc/{pid}/oom_score_adj");
            if let Some(adj) = read_to_buf(Path::new(&oom_path), cmd_buf) {
                if adj.trim() == "0" {
                    let cmd_path = format!("/proc/{pid}/cmdline");
                    let name = read_to_buf(Path::new(&cmd_path), cmd_buf)
                        .map(|s| s.replace('\0', " ").trim().to_string())
                        .unwrap_or_default();
                    out.write_all(b"FG ")?;
                    out.write_all(pid.as_bytes())?;
                    out.write_all(b" 1 ")?;
                    out.write_all(name.as_bytes())?;
                    out.write_all(b"\n")?;
                    got = true;
                }
            }
        }
        break;
    }

    // Fallback when top-app cgroup.procs is unreadable: scan /proc/[0-9]* like fg.sh.
    if !got {
        if let Ok(entries) = fs::read_dir("/proc") {
            for e in entries.flatten() {
                let name = e.file_name();
                let pid = name.to_string_lossy();
                if pid.is_empty() || !pid.bytes().all(|b| b.is_ascii_digit()) {
                    continue;
                }
                let dir = e.path();
                let Some(adj) = read_to_buf(&dir.join("oom_score_adj"), cmd_buf) else {
                    continue;
                };
                if adj.trim() != "0" {
                    continue;
                }
                let in_top = read_to_buf(&dir.join("cgroup"), scratch)
                    .map(|s| s.contains("top-app"))
                    .unwrap_or(false);
                let cmdline = read_to_buf(&dir.join("cmdline"), cmd_buf)
                    .map(|s| s.replace('\0', " ").trim().to_string())
                    .unwrap_or_default();
                out.write_all(b"FG ")?;
                out.write_all(pid.as_bytes())?;
                out.write_all(if in_top { b" 1 " } else { b" 0 " })?;
                out.write_all(cmdline.as_bytes())?;
                out.write_all(b"\n")?;
            }
        }
    }

    out.write_all(END_MARK.as_bytes())?;
    out.flush()
}

fn write_disc(paths: &CachedPaths, out: &mut impl Write) -> io::Result<()> {
    out.write_all(b"@@GPUDISC\n")?;
    for f in &paths.gpu_freqs {
        out.write_all(b"DF ")?;
        out.write_all(f.to_string_lossy().as_bytes())?;
        out.write_all(b"\n")?;
    }
    if let Some((lo, hi)) = paths.gpu_range {
        out.write_all(format!("GR {lo} {hi}\n").as_bytes())?;
    }
    for l in &paths.gpu_loads {
        out.write_all(b"LN ")?;
        out.write_all(l.to_string_lossy().as_bytes())?;
        out.write_all(b"\n")?;
    }
    out.write_all(END_MARK.as_bytes())?;
    out.flush()
}

fn handle_cmd(
    cmd: &str,
    paths: &mut CachedPaths,
    scratch: &mut String,
    cmd_buf: &mut String,
    out: &mut impl Write,
) -> io::Result<bool> {
    match cmd.trim() {
        "PING" => {
            out.write_all(b"PONG\n")?;
            out.flush()?;
        }
        "FAST" => write_fast(paths, scratch, out)?,
        "THERM" => write_therm(paths, scratch, out)?,
        "FG" => write_fg(scratch, cmd_buf, out)?,
        "DISC" => write_disc(paths, out)?,
        "REFRESH" => {
            *paths = CachedPaths::discover();
            write_disc(paths, out)?;
        }
        "QUIT" => return Ok(false),
        _ => {
            out.write_all(b"ERR unknown\n")?;
            out.write_all(END_MARK.as_bytes())?;
            out.flush()?;
        }
    }
    Ok(true)
}

fn main() -> io::Result<()> {
    let mut paths = CachedPaths::discover();
    let mut scratch = String::with_capacity(4096);
    let mut cmd_buf = String::with_capacity(512);
    let stdout = io::stdout();
    let mut out = io::BufWriter::with_capacity(8192, stdout.lock());

    if std::env::args().any(|a| a == "--oneshot") {
        write_fast(&paths, &mut scratch, &mut out)?;
        return Ok(());
    }

    let stdin = io::stdin();
    let mut line = String::with_capacity(64);
    let mut reader = stdin.lock();
    loop {
        line.clear();
        if reader.read_line(&mut line)? == 0 {
            break;
        }
        if !handle_cmd(&line, &mut paths, &mut scratch, &mut cmd_buf, &mut out)? {
            break;
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ping_and_quit_protocol() {
        let mut paths = CachedPaths {
            cpu_freqs: vec![],
            gpu_freqs: vec![],
            gpu_loads: vec![],
            gpu_range: None,
            thermal_zones: vec![],
            kgsl_busy: None,
        };
        let mut scratch = String::new();
        let mut cmd_buf = String::new();
        let mut out = Vec::new();
        assert!(handle_cmd("PING\n", &mut paths, &mut scratch, &mut cmd_buf, &mut out).unwrap());
        assert_eq!(out, b"PONG\n");

        out.clear();
        assert!(handle_cmd("UNKNOWN\n", &mut paths, &mut scratch, &mut cmd_buf, &mut out).unwrap());
        assert_eq!(out, b"ERR unknown\n@@END\n");

        out.clear();
        assert!(!handle_cmd("QUIT\n", &mut paths, &mut scratch, &mut cmd_buf, &mut out).unwrap());
    }

    #[test]
    fn disc_and_therm_emit_end_marker() {
        let mut paths = CachedPaths {
            cpu_freqs: vec![],
            gpu_freqs: vec![PathBuf::from("/fake/cur_freq")],
            gpu_loads: vec![],
            gpu_range: Some((100, 900)),
            thermal_zones: vec![],
            kgsl_busy: None,
        };
        let mut scratch = String::new();
        let mut cmd_buf = String::new();
        let mut out = Vec::new();
        handle_cmd("DISC\n", &mut paths, &mut scratch, &mut cmd_buf, &mut out).unwrap();
        let s = String::from_utf8(out).unwrap();
        assert!(s.contains("@@GPUDISC\n"));
        assert!(s.contains("DF /fake/cur_freq\n"));
        assert!(s.contains("GR 100 900\n"));
        assert!(s.ends_with("@@END\n"));
    }
}
