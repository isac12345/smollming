//! FPS polling for the daemon. READ-ONLY: it only runs `service call SurfaceFlinger 1013`
//! (frame counter) and `dumpsys SurfaceFlinger --list/--latency` (per-layer frame times), each
//! started directly (no shell, package names are validated), with a hard timeout.
//!
//! Cost: one short process start per source per poll (about once a second, only while the
//! overlay or FPS screen asks for FPS). SurfaceFlinger has no file under /proc or /sys, and a
//! native binder client would add a lot of unsafe code, so this is the honest minimum.

use smollming_core::fps::{
    most_active, parse_latency, parse_sf_counter, plan, refresh_hz, top_layers, valid_package,
    CounterFps, CounterProbe, CounterRead, FpsStats, FrameTracker, Hold, Wanted, MIN_FRAMES_LOW01,
    MIN_FRAMES_LOW1,
};
use smollming_core::ring::Ring;
use std::io::{self, Read, Write};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

const EXEC_TIMEOUT: Duration = Duration::from_millis(1500);
/// A reading that failed once may repeat the previous value for ONE poll; after that it is dropped.
const HOLD_POLLS: u32 = 1;
/// Polls without a new frame before the layer is looked up again (surface recreated, window changed).
const REBIND_IDLE_POLLS: u32 = 3;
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

/// Runs commands and tells the time. A trait so the engine can be tested without a phone.
pub trait Exec {
    fn run(&mut self, prog: &str, args: &[&str]) -> Option<String>;
    fn now_ns(&mut self) -> u64;
}

pub struct SysExec {
    t0: Instant,
}

impl SysExec {
    pub fn new() -> Self {
        Self { t0: Instant::now() }
    }
}

impl Default for SysExec {
    fn default() -> Self {
        Self::new()
    }
}

impl Exec for SysExec {
    fn run(&mut self, prog: &str, args: &[&str]) -> Option<String> {
        run_capture(prog, args, EXEC_TIMEOUT)
    }

    fn now_ns(&mut self) -> u64 {
        self.t0.elapsed().as_nanos() as u64
    }
}

pub struct FpsEngine<E: Exec = SysExec> {
    exec: E,
    pkg: String,
    layer: Option<String>,
    layer_try_poll: Option<u32>,
    polls: u32,
    idle_polls: u32,
    tracker: FrameTracker,
    counter: CounterFps,
    probe: CounterProbe,
    hold: Hold,
    history: Ring<f32>,
    hz: Option<f32>,
    scratch: Vec<f32>,
    ts: Vec<u64>,
}

impl FpsEngine<SysExec> {
    pub fn new() -> Self {
        Self::with_exec(SysExec::new())
    }
}

impl<E: Exec> FpsEngine<E> {
    pub fn with_exec(exec: E) -> Self {
        Self {
            exec,
            pkg: String::new(),
            layer: None,
            layer_try_poll: None,
            polls: 0,
            idle_polls: 0,
            tracker: FrameTracker::new(8192, 60),
            counter: CounterFps::default(),
            probe: CounterProbe::default(),
            hold: Hold::new(HOLD_POLLS),
            history: Ring::new(120),
            hz: None,
            scratch: Vec::with_capacity(GRAPH_POINTS),
            ts: Vec::with_capacity(160),
        }
    }

    /// New foreground app: nothing measured for the old one may leak into the new one.
    /// The counter probe is NOT reset: whether service 1013 exists is a property of the phone.
    /// Starts or stops the whole-recording frame time statistics.
    pub fn session_on(&mut self, on: bool) {
        self.tracker.session_on(on);
    }

    fn reset_for(&mut self, pkg: &str) {
        self.pkg.clear();
        self.pkg.push_str(pkg);
        self.layer = None;
        self.layer_try_poll = None;
        self.polls = 0;
        self.idle_polls = 0;
        self.tracker.reset();
        self.counter.reset();
        self.hold.reset();
        self.history.clear();
        self.hz = None;
    }

    /// Returns the reading and whether the call itself failed (error reply, no reply, unreadable reply).
    fn read_counter(&mut self) -> (CounterRead, bool) {
        let parsed = self
            .exec
            .run("service", &["call", "SurfaceFlinger", "1013"])
            .and_then(|out| parse_sf_counter(&out));
        self.probe.record(parsed.is_some());
        match parsed {
            Some(c) => {
                let now = self.exec.now_ns();
                (self.counter.update(c, now), false)
            }
            None => (CounterRead::Unavailable, true),
        }
    }

    fn dump(&mut self, layer: &str) -> Option<smollming_core::fps::LatencyDump> {
        let out = self
            .exec
            .run("dumpsys", &["SurfaceFlinger", "--latency", layer])?;
        parse_latency(&out)
    }

    /// Looks the layer up when there is none, or when the current one has drawn nothing for a while
    /// (surface recreated, another window of the same app took over). At most once per
    /// `LAYER_RETRY_POLLS` polls, so a missing layer costs one `--list` call now and then.
    fn find_layer(&mut self) {
        let lost = self.layer.is_none() || self.idle_polls >= REBIND_IDLE_POLLS;
        if !lost {
            return;
        }
        if let Some(at) = self.layer_try_poll {
            if self.polls.saturating_sub(at) < LAYER_RETRY_POLLS {
                return;
            }
        }
        self.layer_try_poll = Some(self.polls);
        let Some(list) = self.exec.run("dumpsys", &["SurfaceFlinger", "--list"]) else {
            return;
        };
        let mine: String = list
            .lines()
            .filter(|l| l.contains(self.pkg.as_str()))
            .collect::<Vec<_>>()
            .join("\n");
        let cands: Vec<String> = top_layers(&mine).into_iter().map(str::to_string).collect();
        let pick = match cands.len() {
            0 => None,
            1 => Some(cands[0].clone()),
            _ => {
                // Several windows of the same app: take the one that is really drawing.
                let dumps: Vec<_> = cands.iter().map(|c| self.dump(c)).collect();
                let refs: Vec<_> = dumps.iter().flatten().collect();
                let idx = most_active(&refs).and_then(|k| {
                    // `refs` skips failed dumps: map back to the candidate index
                    let mut seen = 0;
                    dumps.iter().position(|d| {
                        if d.is_some() {
                            seen += 1;
                            seen == k + 1
                        } else {
                            false
                        }
                    })
                });
                Some(cands[idx.unwrap_or(0)].clone())
            }
        };
        if pick != self.layer {
            self.tracker.reset();
            self.idle_polls = 0;
            self.layer = pick;
        }
    }

    /// Returns true when the layer answered (it may have drawn nothing).
    fn read_latency(&mut self) -> bool {
        self.find_layer();
        let Some(layer) = self.layer.clone() else {
            return false;
        };
        let Some(dump) = self.dump(&layer) else {
            // the layer is gone: forget it and its frames, look it up again later
            self.layer = None;
            self.tracker.reset();
            return false;
        };
        if let Some(h) = refresh_hz(dump.refresh_ns) {
            self.hz = Some(h);
        }
        self.ts.clear();
        self.ts.extend_from_slice(&dump.present_ns);
        let added = self.tracker.push_batch(&mut self.ts);
        self.idle_polls = if added == 0 { self.idle_polls + 1 } else { 0 };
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

        let wanted = match mode {
            Mode::Auto => Wanted::Auto,
            Mode::Light => Wanted::Light,
            Mode::Detail => Wanted::Detail,
        };
        let (want_counter, _) = plan(wanted, self.probe.usable(), false);
        let (counter, failed) = if want_counter {
            self.read_counter()
        } else {
            (CounterRead::Unavailable, false)
        };
        // decided after the counter read: a counter that just failed (or died) changes what light mode reads
        let (_, want_latency) = plan(wanted, self.probe.usable(), failed);
        let have_latency = want_latency && self.read_latency();
        let st = if have_latency {
            self.tracker.stats()
        } else {
            FpsStats::default()
        };

        let counter_used =
            want_counter && matches!(counter, CounterRead::Fps(_) | CounterRead::Idle);
        let (headline, src, idle) = match counter {
            CounterRead::Fps(f) if counter_used => (Some(f), "counter", false),
            CounterRead::Idle if counter_used => (None, "counter", true),
            _ if have_latency => (st.fps, "latency", st.idle),
            _ => (None, "none", false),
        };
        // No frames means idle: report it at once, never keep showing the last rate.
        let shown = if idle {
            self.hold.reset();
            None
        } else {
            self.hold.feed(headline)
        };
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
            if !st.idle {
                put_opt(out, "LFPS", st.fps)?;
                put_opt(out, "FT", st.frametime_ms)?;
            }
            put_opt(out, "AVG", st.avg_fps)?;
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
        if let Some(s) = self.tracker.session() {
            put_opt(out, "RAVG", s.avg_fps())?;
            put_opt(out, "RL1", s.low_fps(0.01, MIN_FRAMES_LOW1))?;
            put_opt(out, "RL01", s.low_fps(0.001, MIN_FRAMES_LOW01))?;
            out.write_all(format!("RFRAMES {}\n", s.frames()).as_bytes())?;
        }
        put_opt(out, "HZ", self.hz)?;
        let skip = self.history.len().saturating_sub(GRAPH_POINTS);
        write_series(out, "HIST", self.history.iter().skip(skip))?;
        if self.probe.disabled() {
            out.write_all(b"NOTE counter-unavailable\n")?;
            if mode == Mode::Light {
                out.write_all(b"NOTE light-fallback\n")?;
            }
        }
        if !have_latency && mode != Mode::Detail && !counter_used {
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

    // ------------------------------------------------------------------ engine scenarios (fake phone)

    use std::collections::HashMap;

    const SEC: u64 = 1_000_000_000;
    const PKG: &str = "com.demo.game";
    const LAYER_A: &str = "SurfaceView[com.demo.game/com.demo.game.A](BLAST)#0";
    const LAYER_B: &str = "SurfaceView[com.demo.game/com.demo.game.B](BLAST)#0";

    /// A layer that draws `fps` frames per second between `from` and `until` (ns on the fake clock).
    #[derive(Clone)]
    struct Stream {
        fps: f64,
        from: u64,
        until: u64,
    }

    struct Fake {
        now: u64,
        counter_dead: bool,
        counter_fps: f64,
        counter: u64,
        list: String,
        layers: HashMap<String, Stream>,
        /// `dumpsys --latency` fails (no output) for these layers.
        broken: Vec<String>,
        calls: Vec<String>,
    }

    impl Fake {
        fn new() -> Self {
            Self {
                now: 10 * SEC,
                counter_dead: true,
                counter_fps: 60.0,
                counter: 5000,
                list: LAYER_A.to_string(),
                layers: HashMap::from([(
                    LAYER_A.to_string(),
                    Stream {
                        fps: 60.0,
                        from: 0,
                        until: u64::MAX,
                    },
                )]),
                broken: vec![],
                calls: vec![],
            }
        }

        fn step(&mut self) {
            self.now += SEC;
            self.counter += self.counter_fps as u64;
        }

        fn count(&self, needle: &str) -> usize {
            self.calls.iter().filter(|c| c.contains(needle)).count()
        }

        fn dump(&self, layer: &str) -> Option<String> {
            if self.broken.iter().any(|b| b == layer) {
                return None;
            }
            let mut out = String::from("16666666\n");
            if let Some(s) = self.layers.get(layer) {
                let dt = (1e9 / s.fps) as u64;
                let end = self.now.min(s.until);
                let mut frames: Vec<u64> = Vec::new();
                let mut t = s.from.max(dt);
                while t <= end {
                    frames.push(t);
                    t += dt;
                }
                let skip = frames.len().saturating_sub(127);
                for f in &frames[skip..] {
                    out.push_str(&format!("{} {} {}\n", f - 1000, f, f + 1000));
                }
            }
            Some(out)
        }
    }

    impl Exec for Fake {
        fn run(&mut self, prog: &str, args: &[&str]) -> Option<String> {
            self.calls.push(format!("{prog} {}", args.join(" ")));
            match args {
                ["call", "SurfaceFlinger", "1013"] => Some(if self.counter_dead {
                    "Result: Parcel(Error: 0xfffffffffffffffe \"No such file or directory\")".into()
                } else {
                    format!(
                        "Result: Parcel(00000000 {:08x}   '....')",
                        self.counter as u32
                    )
                }),
                ["SurfaceFlinger", "--list"] => Some(self.list.clone()),
                ["SurfaceFlinger", "--latency", layer] => self.dump(layer),
                _ => None,
            }
        }

        fn now_ns(&mut self) -> u64 {
            self.now
        }
    }

    fn poll_once(e: &mut FpsEngine<Fake>, mode: Mode) -> String {
        e.exec.step();
        let mut out = Vec::new();
        e.poll(mode, PKG, &mut out).unwrap();
        String::from_utf8(out).unwrap()
    }

    fn field(out: &str, key: &str) -> Option<f32> {
        out.lines()
            .find_map(|l| l.strip_prefix(key).and_then(|r| r.strip_prefix(' ')))
            .and_then(|v| v.split_whitespace().next())
            .and_then(|v| v.parse().ok())
    }

    #[test]
    fn android14_auto_never_respawns_the_dead_counter() {
        let mut e = FpsEngine::with_exec(Fake::new());
        let mut last = String::new();
        for _ in 0..12 {
            last = poll_once(&mut e, Mode::Auto);
        }
        assert_eq!(
            e.exec.count("1013"),
            3,
            "probe three times, then never again"
        );
        assert!(last.contains("SRC latency"), "{last}");
        assert!((field(&last, "FPS").unwrap() - 60.0).abs() < 1.0, "{last}");
        assert!(last.contains("NOTE counter-unavailable"));
        // one layer lookup, then one latency read per poll: no extra process per poll
        assert_eq!(e.exec.count("--list"), 1);
        assert_eq!(e.exec.count("--latency"), 12);
    }

    #[test]
    fn light_mode_falls_back_to_frames_when_the_counter_is_dead() {
        let mut e = FpsEngine::with_exec(Fake::new());
        let first = poll_once(&mut e, Mode::Light);
        // even the very first poll shows a real number: the failed counter read triggers the fallback
        assert!(
            (field(&first, "FPS").unwrap() - 60.0).abs() < 1.0,
            "{first}"
        );
        let mut last = first;
        for _ in 0..8 {
            last = poll_once(&mut e, Mode::Light);
        }
        assert_eq!(e.exec.count("1013"), 3);
        assert!(
            last.contains("SRC latency") && last.contains("NOTE light-fallback"),
            "{last}"
        );
        assert!((field(&last, "FPS").unwrap() - 60.0).abs() < 1.0);
    }

    #[test]
    fn light_mode_with_a_working_counter_reads_the_counter_only() {
        let mut f = Fake::new();
        f.counter_dead = false;
        let mut e = FpsEngine::with_exec(f);
        let mut last = String::new();
        for _ in 0..5 {
            last = poll_once(&mut e, Mode::Light);
        }
        assert!(last.contains("SRC counter"), "{last}");
        assert!((field(&last, "FPS").unwrap() - 60.0).abs() < 0.5, "{last}");
        assert_eq!(
            e.exec.count("dumpsys"),
            0,
            "light must not dump frames while the counter works"
        );
        assert!(!last.contains("NOTE light-fallback"));
    }

    #[test]
    fn auto_with_a_working_counter_uses_it_for_the_headline() {
        let mut f = Fake::new();
        f.counter_dead = false;
        f.counter_fps = 30.0;
        f.layers.get_mut(LAYER_A).unwrap().fps = 30.0;
        let mut e = FpsEngine::with_exec(f);
        let mut last = String::new();
        for _ in 0..4 {
            last = poll_once(&mut e, Mode::Auto);
        }
        assert!(last.contains("SRC counter"), "{last}");
        assert!((field(&last, "FPS").unwrap() - 30.0).abs() < 0.5);
        assert!(
            (field(&last, "FT").unwrap() - 33.3).abs() < 0.5,
            "frame times still come from frames"
        );
        assert_eq!(e.exec.count("1013"), 4);
    }

    #[test]
    fn detail_mode_never_touches_the_counter() {
        let mut f = Fake::new();
        f.counter_dead = false;
        let mut e = FpsEngine::with_exec(f);
        for _ in 0..4 {
            poll_once(&mut e, Mode::Detail);
        }
        assert_eq!(e.exec.count("1013"), 0);
    }

    #[test]
    fn synthetic_rates_30_60_120_through_the_engine() {
        for fps in [30.0_f64, 60.0, 120.0] {
            let mut f = Fake::new();
            f.layers.get_mut(LAYER_A).unwrap().fps = fps;
            let mut e = FpsEngine::with_exec(f);
            let mut last = String::new();
            for _ in 0..5 {
                last = poll_once(&mut e, Mode::Detail);
            }
            let got = field(&last, "FPS").unwrap();
            assert!((got as f64 - fps).abs() < fps * 0.02, "{fps}: {last}");
            assert!(
                (field(&last, "FT").unwrap() as f64 - 1000.0 / fps).abs() < 0.3,
                "{fps}: {last}"
            );
            assert!(
                field(&last, "L1").is_some(),
                "{fps}: 1% low from real frames"
            );
        }
    }

    #[test]
    fn stale_value_is_never_shown_when_frames_stop() {
        let mut f = Fake::new();
        // draws until t = 14.5 s, then nothing, then resumes at 20 s
        f.layers.insert(
            LAYER_A.into(),
            Stream {
                fps: 60.0,
                from: 0,
                until: 14 * SEC + SEC / 2,
            },
        );
        let mut e = FpsEngine::with_exec(f);
        let mut outs = Vec::new();
        for _ in 0..8 {
            outs.push(poll_once(&mut e, Mode::Detail)); // t = 11 .. 18
        }
        assert!(
            field(&outs[3], "FPS").is_some(),
            "t=14 still has frames: {}",
            outs[3]
        );
        // t=15 still sees the last frames (14.0 - 14.5 s): one poll of data that is half a second old
        assert!(field(&outs[4], "FPS").is_some(), "{}", outs[4]);
        for o in &outs[5..] {
            assert!(
                field(o, "FPS").is_none() && o.contains("IDLE 1"),
                "frames stopped: {o}"
            );
            assert!(field(o, "FT").is_none(), "no stale frame time either: {o}");
        }
        // the game comes back
        e.exec.layers.insert(
            LAYER_A.into(),
            Stream {
                fps: 60.0,
                from: 0,
                until: u64::MAX,
            },
        );
        let back = poll_once(&mut e, Mode::Detail);
        assert!(
            (field(&back, "FPS").unwrap() - 60.0).abs() < 1.5,
            "recovers at the first poll: {back}"
        );
    }

    #[test]
    fn counter_idle_is_reported_at_once() {
        let mut f = Fake::new();
        f.counter_dead = false;
        let mut e = FpsEngine::with_exec(f);
        for _ in 0..3 {
            poll_once(&mut e, Mode::Light);
        }
        e.exec.counter_fps = 0.0; // screen stopped drawing
        let o = poll_once(&mut e, Mode::Light);
        assert!(o.contains("IDLE 1") && field(&o, "FPS").is_none(), "{o}");
    }

    #[test]
    fn vanished_layer_holds_one_poll_then_drops() {
        let mut e = FpsEngine::with_exec(Fake::new());
        for _ in 0..4 {
            poll_once(&mut e, Mode::Detail);
        }
        e.exec.broken.push(LAYER_A.into());
        let one = poll_once(&mut e, Mode::Detail);
        assert!(
            field(&one, "FPS").is_some(),
            "one stale poll is allowed: {one}"
        );
        let two = poll_once(&mut e, Mode::Detail);
        assert!(
            field(&two, "FPS").is_none(),
            "no stale number after that: {two}"
        );
        let three = poll_once(&mut e, Mode::Detail);
        assert!(field(&three, "FPS").is_none());
    }

    #[test]
    fn foreground_change_drops_the_old_numbers() {
        let mut e = FpsEngine::with_exec(Fake::new());
        for _ in 0..4 {
            poll_once(&mut e, Mode::Detail);
        }
        e.exec.step();
        let mut out = Vec::new();
        e.poll(Mode::Detail, "com.other.app", &mut out).unwrap();
        let o = String::from_utf8(out).unwrap();
        assert!(
            field(&o, "FPS").is_none() && field(&o, "AVG").is_none(),
            "{o}"
        );
        assert!(o.contains("SRC none"));
    }

    #[test]
    fn several_windows_of_one_app_pick_the_one_that_draws() {
        let mut f = Fake::new();
        f.list = format!("{LAYER_A}\n{LAYER_B}\n");
        f.layers.insert(
            LAYER_A.into(),
            Stream {
                fps: 60.0,
                from: 0,
                until: 5 * SEC,
            },
        ); // dead long ago
        f.layers.insert(
            LAYER_B.into(),
            Stream {
                fps: 30.0,
                from: 0,
                until: u64::MAX,
            },
        );
        let mut e = FpsEngine::with_exec(f);
        let mut last = String::new();
        for _ in 0..4 {
            last = poll_once(&mut e, Mode::Detail);
        }
        assert!((field(&last, "FPS").unwrap() - 30.0).abs() < 1.0, "{last}");
        assert_eq!(e.layer.as_deref(), Some(LAYER_B));
    }

    #[test]
    fn recreated_surface_is_found_again() {
        let mut e = FpsEngine::with_exec(Fake::new());
        for _ in 0..4 {
            poll_once(&mut e, Mode::Detail);
        }
        // the app recreates its surface: new layer name, the old one stops drawing
        let now = e.exec.now;
        e.exec.layers.insert(
            LAYER_A.into(),
            Stream {
                fps: 60.0,
                from: 0,
                until: now,
            },
        );
        e.exec.layers.insert(
            LAYER_B.into(),
            Stream {
                fps: 60.0,
                from: now,
                until: u64::MAX,
            },
        );
        e.exec.list = LAYER_B.to_string();
        let mut back = None;
        for n in 1..=10 {
            let o = poll_once(&mut e, Mode::Detail);
            if field(&o, "FPS").is_some_and(|f| (f - 60.0).abs() < 2.0) {
                back = Some(n);
                break;
            }
        }
        assert!(
            back.is_some_and(|n| n <= 9),
            "recovers within a few polls: {back:?}"
        );
        assert_eq!(e.layer.as_deref(), Some(LAYER_B));
    }

    #[test]
    fn no_layer_means_no_number_and_a_rare_lookup() {
        let mut f = Fake::new();
        f.list = String::new();
        let mut e = FpsEngine::with_exec(f);
        let mut last = String::new();
        for _ in 0..10 {
            last = poll_once(&mut e, Mode::Detail);
        }
        assert!(
            field(&last, "FPS").is_none() && last.contains("SRC none"),
            "{last}"
        );
        assert_eq!(
            e.exec.count("--list"),
            2,
            "retried every 5 polls, not every poll"
        );
    }
}
