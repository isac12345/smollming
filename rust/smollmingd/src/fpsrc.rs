//! FPS polling for the daemon. READ-ONLY: it only runs `service call SurfaceFlinger 1013`
//! (frame counter) and `dumpsys SurfaceFlinger --list/--latency` (per-layer frame times), each
//! started directly (no shell, package names are validated), with a hard timeout.
//!
//! Cost: one short process start per source per poll (about once a second, only while the
//! overlay or FPS screen asks for FPS). SurfaceFlinger has no file under /proc or /sys, and a
//! native binder client would add a lot of unsafe code, so this is the honest minimum.

use smollming_core::fps::{
    parse_latency, parse_sf_counter, pick_layer, refresh_hz, valid_package, CounterFps,
    CounterRead, FpsStats, FrameTracker, Hold,
};
use smollming_core::ring::Ring;
use std::io::{self, Read, Write};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

const EXEC_TIMEOUT: Duration = Duration::from_millis(1500);
const HOLD_POLLS: u32 = 4;
const LAYER_RETRY_POLLS: u32 = 5;
const GRAPH_POINTS: usize = 60;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Mode {
    /// Counter for the headline number, per-layer frame times for frame time and lows when found.
    Auto,
    /// Counter only: one cheap call, no frame times.
    Light,
    /// Per-layer frame times only, headline from real frames.
    Detail,
}

impl Mode {
    pub fn parse(s: &str) -> Option<Self> {
        match s {
            "auto" => Some(Self::Auto),
            "light" => Some(Self::Light),
            "detail" => Some(Self::Detail),
            _ => None,
        }
    }
}

/// Runs a program directly and returns its stdout, or `None` on failure or timeout.
pub fn run_capture(prog: &str, args: &[&str], timeout: Duration) -> Option<String> {
    let mut child = Command::new(prog)
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
        .ok()?;
    let start = Instant::now();
    loop {
        match child.try_wait() {
            Ok(Some(_)) => break,
            Ok(None) => {
                if start.elapsed() >= timeout {
                    let _ = child.kill();
                    let _ = child.wait();
                    return None;
                }
                std::thread::sleep(Duration::from_millis(4));
            }
            Err(_) => return None,
        }
    }
    let mut s = String::new();
    child.stdout.take()?.read_to_string(&mut s).ok()?;
    Some(s)
}

pub struct FpsEngine {
    pkg: String,
    layer: Option<String>,
    layer_try_poll: Option<u32>,
    polls: u32,
    tracker: FrameTracker,
    counter: CounterFps,
    hold: Hold,
    history: Ring<f32>,
    t0: Instant,
    counter_fail: u32,
    hz: Option<f32>,
    scratch: Vec<f32>,
    ts: Vec<u64>,
}

impl FpsEngine {
    pub fn new() -> Self {
        Self {
            pkg: String::new(),
            layer: None,
            layer_try_poll: None,
            polls: 0,
            tracker: FrameTracker::new(8192, 60),
            counter: CounterFps::default(),
            hold: Hold::new(HOLD_POLLS),
            history: Ring::new(120),
            t0: Instant::now(),
            counter_fail: 0,
            hz: None,
            scratch: Vec::with_capacity(GRAPH_POINTS),
            ts: Vec::with_capacity(160),
        }
    }

    fn reset_for(&mut self, pkg: &str) {
        self.pkg.clear();
        self.pkg.push_str(pkg);
        self.layer = None;
        self.layer_try_poll = None;
        self.polls = 0;
        self.tracker.reset();
        self.counter.reset();
        self.hold.reset();
        self.history.clear();
        self.counter_fail = 0;
        self.hz = None;
    }

    fn read_counter(&mut self) -> CounterRead {
        let Some(out) = run_capture("service", &["call", "SurfaceFlinger", "1013"], EXEC_TIMEOUT)
        else {
            self.counter_fail += 1;
            return CounterRead::Unavailable;
        };
        let Some(c) = parse_sf_counter(&out) else {
            self.counter_fail += 1;
            return CounterRead::Unavailable;
        };
        self.counter_fail = 0;
        let now = self.t0.elapsed().as_nanos() as u64;
        self.counter.update(c, now)
    }

    fn find_layer(&mut self) {
        if self.layer.is_some() {
            return;
        }
        if let Some(at) = self.layer_try_poll {
            if self.polls.saturating_sub(at) < LAYER_RETRY_POLLS {
                return;
            }
        }
        self.layer_try_poll = Some(self.polls);
        let Some(list) = run_capture("dumpsys", &["SurfaceFlinger", "--list"], EXEC_TIMEOUT) else {
            return;
        };
        let mine: String = list
            .lines()
            .filter(|l| l.contains(self.pkg.as_str()))
            .collect::<Vec<_>>()
            .join("\n");
        self.layer = pick_layer(&mine).map(str::to_string);
    }

    /// Returns true when the layer produced a usable dump.
    fn read_latency(&mut self) -> bool {
        self.find_layer();
        let Some(layer) = self.layer.clone() else {
            return false;
        };
        let Some(out) = run_capture(
            "dumpsys",
            &["SurfaceFlinger", "--latency", &layer],
            EXEC_TIMEOUT,
        ) else {
            self.layer = None;
            return false;
        };
        let Some(dump) = parse_latency(&out) else {
            // the layer is gone (app closed or recreated its surface): look it up again next time
            self.layer = None;
            return false;
        };
        if let Some(h) = refresh_hz(dump.refresh_ns) {
            self.hz = Some(h);
        }
        self.ts.clear();
        self.ts.extend_from_slice(&dump.present_ns);
        self.tracker.push_batch(&mut self.ts);
        true
    }

    /// One poll. Writes an `@@FPS` section (without the end marker).
    pub fn poll(&mut self, mode: Mode, pkg: &str, out: &mut impl Write) -> io::Result<()> {
        out.write_all(b"@@FPS\n")?;
        if !valid_package(pkg) {
            return out.write_all(b"ERR package\n");
        }
        if pkg != self.pkg {
            self.reset_for(pkg);
        }
        self.polls += 1;

        let counter = if mode == Mode::Detail {
            CounterRead::Unavailable
        } else {
            self.read_counter()
        };
        let have_latency = if mode == Mode::Light {
            false
        } else {
            self.read_latency()
        };
        let st = if have_latency {
            self.tracker.stats()
        } else {
            FpsStats::default()
        };

        let (headline, src, idle) = match (counter, mode) {
            (CounterRead::Fps(f), _) if mode != Mode::Detail => (Some(f), "counter", false),
            (CounterRead::Idle, _) if mode != Mode::Detail => (None, "counter", true),
            _ if have_latency => (st.fps, "latency", st.idle),
            _ => (None, "none", false),
        };
        let shown = self.hold.feed(headline);
        if let Some(f) = shown {
            self.history.push(f);
        }

        out.write_all(format!("SRC {src}\n").as_bytes())?;
        if let Some(f) = shown {
            out.write_all(format!("FPS {f:.1}\n").as_bytes())?;
        } else if idle {
            out.write_all(b"IDLE 1\n")?;
        }
        if let CounterRead::Fps(c) = counter {
            out.write_all(format!("CNT {c:.1}\n").as_bytes())?;
        }
        if have_latency {
            put_opt(out, "LFPS", st.fps)?;
            put_opt(out, "AVG", st.avg_fps)?;
            put_opt(out, "FT", st.frametime_ms)?;
            put_opt(out, "L1", st.low1_fps)?;
            put_opt(out, "L01", st.low01_fps)?;
            out.write_all(format!("JANK {}\nFRAMES {}\n", st.jank, st.frames).as_bytes())?;
            if st.missed > 0 {
                out.write_all(format!("MISSED {}\n", st.missed).as_bytes())?;
            }
            self.tracker
                .recent_frametimes(GRAPH_POINTS, &mut self.scratch);
            write_series(out, "GRAPH", self.scratch.iter().copied())?;
        }
        put_opt(out, "HZ", self.hz)?;
        let skip = self.history.len().saturating_sub(GRAPH_POINTS);
        write_series(out, "HIST", self.history.iter().skip(skip))?;
        if mode == Mode::Auto && !have_latency {
            out.write_all(b"NOTE no-frame-times\n")?;
        }
        Ok(())
    }
}

fn put_opt(out: &mut impl Write, key: &str, v: Option<f32>) -> io::Result<()> {
    match v {
        Some(x) if x.is_finite() => out.write_all(format!("{key} {x:.2}\n").as_bytes()),
        _ => Ok(()),
    }
}

fn write_series(
    out: &mut impl Write,
    key: &str,
    vals: impl Iterator<Item = f32>,
) -> io::Result<()> {
    let mut any = false;
    for v in vals {
        if !any {
            out.write_all(key.as_bytes())?;
            any = true;
        }
        out.write_all(format!(" {v:.1}").as_bytes())?;
    }
    if any {
        out.write_all(b"\n")?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mode_parses() {
        assert_eq!(Mode::parse("auto"), Some(Mode::Auto));
        assert_eq!(Mode::parse("light"), Some(Mode::Light));
        assert_eq!(Mode::parse("detail"), Some(Mode::Detail));
        assert_eq!(Mode::parse("x"), None);
    }

    #[test]
    fn rejects_unsafe_package_without_running_anything() {
        let mut e = FpsEngine::new();
        let mut out = Vec::new();
        e.poll(Mode::Auto, "a;rm -rf /", &mut out).unwrap();
        assert_eq!(out, b"@@FPS\nERR package\n");
    }

    #[test]
    fn series_and_optionals_are_omitted_when_empty() {
        let mut out = Vec::new();
        put_opt(&mut out, "AVG", None).unwrap();
        put_opt(&mut out, "AVG", Some(f32::NAN)).unwrap();
        write_series(&mut out, "GRAPH", std::iter::empty()).unwrap();
        assert!(out.is_empty(), "nothing is printed for missing data");
        put_opt(&mut out, "AVG", Some(59.994)).unwrap();
        write_series(&mut out, "GRAPH", [16.66_f32, 16.7].into_iter()).unwrap();
        assert_eq!(
            String::from_utf8(out).unwrap(),
            "AVG 59.99\nGRAPH 16.7 16.7\n"
        );
    }

    #[test]
    fn run_capture_times_out_and_reads_output() {
        let out = run_capture("echo", &["hi"], Duration::from_secs(2)).unwrap();
        assert_eq!(out.trim(), "hi");
        assert!(run_capture("sleep", &["5"], Duration::from_millis(60)).is_none());
        assert!(run_capture("/no/such/binary", &[], Duration::from_millis(60)).is_none());
    }
}
