//! FPS from real data only.
//!
//! Two sources, both from SurfaceFlinger:
//! 1. Per-layer present timestamps (`dumpsys SurfaceFlinger --latency <layer>`): real frame times,
//!    so average FPS, 1% low and 0.1% low are computed from actual frames.
//! 2. The global frame counter (`service call SurfaceFlinger 1013`): only a frame *rate*,
//!    so frame time and the lows are reported as unavailable (`None`), never invented.
//!
//! Limits: the latency dump holds at most 127 frames per call, so it must be polled at least
//! every ~1 s at 120 fps. A screen that draws nothing produces no frames; that is reported as
//! `idle`, not as 0 fps.

use crate::ring::Ring;
use crate::stats::{mean_of_worst, median};

/// Rates above this are treated as a bad reading.
pub const MAX_FPS: f32 = 480.0;
/// Two frames further apart than this are not one continuous run (the screen was idle).
pub const IDLE_GAP_NS: u64 = 500_000_000;
/// Percentiles need this many frames, otherwise they are `None`.
pub const MIN_FRAMES_LOW1: usize = 100;
pub const MIN_FRAMES_LOW01: usize = 1000;
/// SurfaceFlinger keeps 127 frames per layer; a dump this long may have lost older ones.
pub const FULL_DUMP: usize = 120;

#[derive(Debug, Clone, Copy, Default)]
struct Frame {
    ts: u64,
    /// Milliseconds since the previous frame of the same run; 0 for the first frame of a run.
    dt_ms: f32,
}

/// Result of a latency dump: present timestamps and the display refresh period.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct LatencyDump {
    pub refresh_ns: u64,
    pub present_ns: Vec<u64>,
}

/// Parses `dumpsys SurfaceFlinger --latency` output. The first line is the refresh period,
/// then one line per frame with three timestamps; the second one is the actual present time.
/// Unfinished frames print 0 or `i64::MAX` and are skipped.
pub fn parse_latency(out: &str) -> Option<LatencyDump> {
    let mut lines = out.lines();
    let refresh_ns = lines.next()?.trim().parse::<u64>().ok()?;
    let mut present_ns = Vec::with_capacity(128);
    for l in lines {
        let mut it = l.split_ascii_whitespace();
        let (Some(_), Some(p), Some(_)) = (it.next(), it.next(), it.next()) else {
            continue;
        };
        if let Ok(v) = p.parse::<u64>() {
            if v > 0 && v < i64::MAX as u64 {
                present_ns.push(v);
            }
        }
    }
    Some(LatencyDump {
        refresh_ns,
        present_ns,
    })
}

/// Display refresh rate in Hz from the refresh period, if it is sane.
pub fn refresh_hz(refresh_ns: u64) -> Option<f32> {
    if refresh_ns == 0 {
        return None;
    }
    let hz = 1e9 / refresh_ns as f32;
    (10.0..=500.0).contains(&hz).then_some(hz)
}

/// Picks the layer to measure from `dumpsys SurfaceFlinger --list` lines that mention the package.
pub fn pick_layer(list: &str) -> Option<&str> {
    let c: Vec<&str> = list
        .lines()
        .map(str::trim)
        .filter(|l| {
            !l.is_empty()
                && !l.starts_with("Background for")
                && !l.starts_with("Bounds for")
                && !l.starts_with("Dim ")
        })
        .collect();
    c.iter()
        .copied()
        .find(|l| l.contains("SurfaceView") && l.contains("BLAST"))
        .or_else(|| c.iter().copied().find(|l| l.starts_with("SurfaceView")))
        .or_else(|| c.iter().copied().find(|l| l.contains("BLAST")))
        .or_else(|| c.last().copied())
}

/// Only plain package characters are allowed anywhere a package name reaches a command line.
pub fn valid_package(pkg: &str) -> bool {
    !pkg.is_empty()
        && pkg.len() <= 255
        && pkg
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'_')
}

/// Layers worth measuring for a package: every line of the best tier, in listing order.
/// Tiers: `SurfaceView...(BLAST)` > `SurfaceView...` > `...(BLAST)` > anything else.
/// Helper layers (`Background for`, `Bounds for`, `Dim`, splash screens) are never candidates.
pub fn top_layers(list: &str) -> Vec<&str> {
    let c: Vec<&str> = list
        .lines()
        .map(str::trim)
        .filter(|l| {
            !l.is_empty()
                && !l.starts_with("Background for")
                && !l.starts_with("Bounds for")
                && !l.starts_with("Dim ")
                && !l.contains("Splash Screen")
        })
        .collect();
    let tier = |l: &str| -> u8 {
        if l.starts_with("SurfaceView") && l.contains("BLAST") {
            3
        } else if l.starts_with("SurfaceView") {
            2
        } else if l.contains("BLAST") {
            1
        } else {
            0
        }
    };
    let best = c.iter().map(|l| tier(l)).max().unwrap_or(0);
    c.into_iter().filter(|l| tier(l) == best).collect()
}

/// Among several candidate layers of the same app (multiple windows or surfaces), the one that is
/// really drawing: most present timestamps first, then the newest one. `None` when nobody drew.
pub fn most_active(dumps: &[&LatencyDump]) -> Option<usize> {
    dumps
        .iter()
        .enumerate()
        .filter(|(_, d)| !d.present_ns.is_empty())
        .max_by_key(|(_, d)| {
            (
                d.present_ns.len(),
                d.present_ns.iter().copied().max().unwrap_or(0),
            )
        })
        .map(|(i, _)| i)
}

/// Watches the SurfaceFlinger counter. Three failures in a row (the call errors or its reply cannot
/// be read, as on Android 14 where service 1013 does not exist) switch it off for good, so a dead
/// call is never spawned again.
#[derive(Debug, Default)]
pub struct CounterProbe {
    fails: u32,
    disabled: bool,
}

pub const COUNTER_MAX_FAILS: u32 = 3;

impl CounterProbe {
    pub fn usable(&self) -> bool {
        !self.disabled
    }

    pub fn disabled(&self) -> bool {
        self.disabled
    }

    pub fn record(&mut self, ok: bool) {
        if ok {
            self.fails = 0;
        } else {
            self.fails += 1;
            if self.fails >= COUNTER_MAX_FAILS {
                self.disabled = true;
            }
        }
    }
}

/// Which FPS source a poll should read.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Wanted {
    Auto,
    Light,
    Detail,
}

/// What to read this poll: `(counter, latency)`.
/// - auto: both (counter for the headline, frames for frame time and lows); counter dropped once dead.
/// - light: counter only; when the counter is dead (or just failed) the cheapest frame read replaces it.
/// - detail: frames only.
pub fn plan(mode: Wanted, counter_usable: bool, counter_failed_now: bool) -> (bool, bool) {
    match mode {
        Wanted::Auto => (counter_usable, true),
        Wanted::Light => (counter_usable, !counter_usable || counter_failed_now),
        Wanted::Detail => (false, true),
    }
}

/// Frames of one app, with statistics over a sliding window.
pub struct FrameTracker {
    frames: Ring<Frame>,
    last_ts: u64,
    last_poll_new: usize,
    polled: bool,
    missed_polls: u32,
    window_ns: u64,
    dts: Vec<f32>,
    scratch: Vec<f32>,
    session: Option<Session>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct FpsStats {
    /// Frame rate over the last second of frames.
    pub fps: Option<f32>,
    /// The newest frame time in milliseconds.
    pub frametime_ms: Option<f32>,
    /// Average FPS over the window (frames / time).
    pub avg_fps: Option<f32>,
    pub low1_fps: Option<f32>,
    pub low01_fps: Option<f32>,
    /// Frames in the window that took more than twice the median.
    pub jank: u32,
    pub frames: u32,
    /// The last poll brought no new frames.
    pub idle: bool,
    /// Polls so far that lost frames (poll too slow for the frame rate).
    pub missed: u32,
}

impl FrameTracker {
    /// `capacity` frames are kept; statistics use at most the last `window_s` seconds.
    pub fn new(capacity: usize, window_s: u32) -> Self {
        Self {
            frames: Ring::new(capacity),
            last_ts: 0,
            last_poll_new: 0,
            polled: false,
            missed_polls: 0,
            window_ns: window_s as u64 * 1_000_000_000,
            dts: Vec::with_capacity(capacity),
            scratch: Vec::with_capacity(capacity),
            session: None,
        }
    }

    /// Starts (or stops) collecting every frame time into a [`Session`]. A new run of frames (`reset`) does not end it.
    pub fn session_on(&mut self, on: bool) {
        self.session = on.then(Session::default);
    }

    pub fn session(&self) -> Option<&Session> {
        self.session.as_ref()
    }

    pub fn reset(&mut self) {
        self.frames.clear();
        self.last_ts = 0;
        self.last_poll_new = 0;
        self.polled = false;
        self.missed_polls = 0;
    }

    /// Adds present timestamps (any order, repeats allowed). Returns how many were new frames.
    pub fn push_batch(&mut self, ts: &mut [u64]) -> usize {
        ts.sort_unstable();
        // A new layer can start its own timeline far below ours (surface recreated). Treat a whole
        // batch that is older than our newest frame by more than the idle gap as a new run, instead of
        // ignoring every frame as "old" forever.
        if self.last_ts != 0
            && ts
                .last()
                .is_some_and(|n| n.saturating_add(IDLE_GAP_NS) < self.last_ts)
        {
            self.frames.clear();
            self.last_ts = 0;
            self.missed_polls = 0;
        }
        // A full dump whose oldest frame is newer than our newest one means frames were lost
        // between two polls (very high frame rate, or a late poll). Those frames cannot be
        // timed, so the run restarts instead of showing one long fake frame.
        let lost = self.last_ts != 0
            && ts.len() >= FULL_DUMP
            && ts.first().is_some_and(|f| *f > self.last_ts);
        if lost {
            self.missed_polls += 1;
        }
        let mut added = 0;
        for &t in ts.iter() {
            if t == 0 || t <= self.last_ts {
                continue;
            }
            let dt_ms =
                if self.last_ts != 0 && !(lost && added == 0) && t - self.last_ts <= IDLE_GAP_NS {
                    (t - self.last_ts) as f32 / 1e6
                } else {
                    0.0
                };
            if dt_ms > 0.0 {
                if let Some(s) = self.session.as_mut() {
                    s.add(dt_ms);
                }
            }
            self.frames.push(Frame { ts: t, dt_ms });
            self.last_ts = t;
            added += 1;
        }
        self.last_poll_new = added;
        self.polled = true;
        added
    }

    /// The newest `n` frame times in milliseconds, oldest first, for a graph.
    pub fn recent_frametimes(&self, n: usize, out: &mut Vec<f32>) {
        out.clear();
        let len = self.frames.len();
        let skip = len.saturating_sub(n);
        out.extend(
            self.frames
                .iter()
                .skip(skip)
                .filter(|f| f.dt_ms > 0.0)
                .map(|f| f.dt_ms),
        );
    }

    pub fn stats(&mut self) -> FpsStats {
        let mut st = FpsStats {
            idle: self.polled && self.last_poll_new == 0,
            missed: self.missed_polls,
            ..FpsStats::default()
        };
        let newest = match self.frames.last() {
            Some(f) => f.ts,
            None => return st,
        };
        let from = newest.saturating_sub(self.window_ns);
        self.dts.clear();
        let mut sum_1s = 0.0f32;
        let mut n_1s = 0u32;
        let mut frames_in_window = 0u32;
        for f in self.frames.iter() {
            if f.ts < from {
                continue;
            }
            frames_in_window += 1;
            if f.dt_ms > 0.0 {
                self.dts.push(f.dt_ms);
                if newest - f.ts <= 1_000_000_000 {
                    sum_1s += f.dt_ms;
                    n_1s += 1;
                }
            }
        }
        st.frames = frames_in_window;
        if let Some(last) = self.frames.last() {
            if last.dt_ms > 0.0 {
                st.frametime_ms = Some(last.dt_ms);
            }
        }
        if n_1s >= 2 && sum_1s > 0.0 {
            let f = n_1s as f32 * 1000.0 / sum_1s;
            if f.is_finite() && f <= MAX_FPS {
                st.fps = Some(f);
            }
        }
        if self.dts.is_empty() {
            return st;
        }
        let total: f32 = self.dts.iter().sum();
        if total > 0.0 {
            let a = self.dts.len() as f32 * 1000.0 / total;
            if a.is_finite() && a <= MAX_FPS {
                st.avg_fps = Some(a);
            }
        }
        st.low1_fps =
            mean_of_worst(&self.dts, 0.01, MIN_FRAMES_LOW1, &mut self.scratch).map(ms_to_fps);
        st.low01_fps =
            mean_of_worst(&self.dts, 0.001, MIN_FRAMES_LOW01, &mut self.scratch).map(ms_to_fps);
        if let Some(med) = median(&self.dts, &mut self.scratch) {
            st.jank = self.dts.iter().filter(|d| **d > med * 2.0).count() as u32;
        }
        st
    }
}

/// Frame times of a whole recording, kept as a histogram (0.25 ms buckets up to 250 ms), so the 1% / 0.1% low
/// of the entire session come from real frame times without keeping every frame.
#[derive(Debug, Clone)]
pub struct Session {
    buckets: Vec<u32>,
    count: u64,
    sum_ms: f64,
}

const SESSION_BUCKET_MS: f32 = 0.25;
const SESSION_BUCKETS: usize = 1000;

impl Default for Session {
    fn default() -> Self {
        Self {
            buckets: vec![0; SESSION_BUCKETS + 1],
            count: 0,
            sum_ms: 0.0,
        }
    }
}

impl Session {
    pub fn add(&mut self, dt_ms: f32) {
        if !dt_ms.is_finite() || dt_ms <= 0.0 {
            return;
        }
        let i = ((dt_ms / SESSION_BUCKET_MS) as usize).min(SESSION_BUCKETS);
        self.buckets[i] += 1;
        self.count += 1;
        self.sum_ms += dt_ms as f64;
    }

    pub fn frames(&self) -> u64 {
        self.count
    }

    pub fn avg_fps(&self) -> Option<f32> {
        (self.count > 0 && self.sum_ms > 0.0)
            .then(|| ms_to_fps((self.sum_ms / self.count as f64) as f32))
    }

    /// FPS of the slowest `frac` of all frames (mean of their frame times), or None with fewer than `min` frames.
    pub fn low_fps(&self, frac: f32, min: usize) -> Option<f32> {
        if (self.count as usize) < min {
            return None;
        }
        let want = ((self.count as f64 * frac as f64).ceil() as u64).max(1);
        let (mut left, mut sum) = (want, 0.0f64);
        for (i, &n) in self.buckets.iter().enumerate().rev() {
            if n == 0 {
                continue;
            }
            let take = left.min(n as u64);
            // bucket centre; the open last bucket counts at its lower edge
            let ms = if i == SESSION_BUCKETS {
                SESSION_BUCKETS as f64 * SESSION_BUCKET_MS as f64
            } else {
                (i as f64 + 0.5) * SESSION_BUCKET_MS as f64
            };
            sum += ms * take as f64;
            left -= take;
            if left == 0 {
                break;
            }
        }
        let mean = sum / want as f64;
        (mean > 0.0).then(|| ms_to_fps(mean as f32))
    }
}

fn ms_to_fps(ms: f32) -> f32 {
    if ms > 0.0 {
        (1000.0 / ms).min(MAX_FPS)
    } else {
        0.0
    }
}

/// Reading of the global SurfaceFlinger frame counter.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum CounterRead {
    Fps(f32),
    /// The counter did not move: nothing was drawn.
    Idle,
    /// No usable value (first sample, bad interval, wrap or implausible rate).
    Unavailable,
}

/// Frames per second from the 32-bit SurfaceFlinger counter.
#[derive(Debug, Default)]
pub struct CounterFps {
    prev: Option<(u32, u64)>,
}

impl CounterFps {
    pub fn reset(&mut self) {
        self.prev = None;
    }

    pub fn update(&mut self, count: u32, now_ns: u64) -> CounterRead {
        let Some((pc, pn)) = self.prev else {
            self.prev = Some((count, now_ns));
            return CounterRead::Unavailable;
        };
        let dt = now_ns.saturating_sub(pn);
        if dt < 200_000_000 {
            return CounterRead::Unavailable;
        }
        self.prev = Some((count, now_ns));
        let delta = count.wrapping_sub(pc);
        if delta == 0 {
            return CounterRead::Idle;
        }
        let fps = delta as f64 * 1e9 / dt as f64;
        if fps.is_finite() && fps <= MAX_FPS as f64 {
            CounterRead::Fps(fps as f32)
        } else {
            CounterRead::Unavailable
        }
    }
}

/// Reads the counter out of `service call SurfaceFlinger 1013`:
/// `Result: Parcel(00000000 0000007b   '....{...')` = status word, then the count.
pub fn parse_sf_counter(reply: &str) -> Option<u32> {
    let start = reply.find("Parcel(")? + "Parcel(".len();
    let body = &reply[start..];
    let end = body.find(['\'', ')']).unwrap_or(body.len());
    let mut words = body[..end].split_ascii_whitespace();
    let status = u32::from_str_radix(words.next()?, 16).ok()?;
    if status != 0 {
        return None;
    }
    u32::from_str_radix(words.next()?, 16).ok()
}

/// Keeps the last good rate for a few samples so a single missed reading does not blank the display.
/// After that the value is dropped; nothing is made up.
#[derive(Debug)]
pub struct Hold {
    last: Option<f32>,
    age: u32,
    max_age: u32,
}

impl Hold {
    pub fn new(max_age: u32) -> Self {
        Self {
            last: None,
            age: 0,
            max_age,
        }
    }

    pub fn reset(&mut self) {
        self.last = None;
        self.age = 0;
    }

    pub fn feed(&mut self, v: Option<f32>) -> Option<f32> {
        match v {
            Some(x) if x.is_finite() && x > 0.5 => {
                self.last = Some(x);
                self.age = 0;
                Some(x)
            }
            _ => {
                self.age += 1;
                if self.age <= self.max_age {
                    self.last
                } else {
                    None
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(fps: f64, n: usize, start: u64) -> Vec<u64> {
        let dt = (1e9 / fps) as u64;
        (0..n as u64).map(|i| start + i * dt).collect()
    }

    #[test]
    fn steady_60fps() {
        let mut t = FrameTracker::new(4096, 60);
        let mut ts = run(60.0, 120, 1_000_000_000);
        assert_eq!(t.push_batch(&mut ts), 120);
        let s = t.stats();
        assert!((s.fps.unwrap() - 60.0).abs() < 0.5, "{:?}", s.fps);
        assert!((s.avg_fps.unwrap() - 60.0).abs() < 0.5);
        assert!((s.frametime_ms.unwrap() - 16.67).abs() < 0.05);
        assert!((s.low1_fps.unwrap() - 60.0).abs() < 0.5);
        assert_eq!(s.low01_fps, None, "120 frames are not enough for 0.1% low");
        assert_eq!(s.jank, 0);
        assert!(!s.idle);
    }

    #[test]
    fn duplicates_and_old_frames_are_ignored() {
        let mut t = FrameTracker::new(256, 60);
        let mut a = run(60.0, 10, 1_000_000_000);
        assert_eq!(t.push_batch(&mut a), 10);
        let mut b = a.clone();
        assert_eq!(t.push_batch(&mut b), 0);
        assert!(t.stats().idle);
        // out of order and overlapping: only newer frames count
        let mut c = run(60.0, 15, 1_000_000_000);
        c.reverse();
        assert_eq!(t.push_batch(&mut c), 5);
    }

    #[test]
    fn stutter_pulls_lows_down() {
        let mut t = FrameTracker::new(8192, 60);
        // 2000 frames at 60 fps with one 100 ms hitch per 100 frames
        let mut ts = Vec::new();
        let mut now = 1_000_000_000u64;
        for i in 0..2000 {
            now += if i % 100 == 99 {
                100_000_000
            } else {
                16_666_667
            };
            ts.push(now);
        }
        t.push_batch(&mut ts);
        let s = t.stats();
        let low1 = s.low1_fps.unwrap();
        let low01 = s.low01_fps.unwrap();
        assert!(low1 < 12.0, "1% low should show the hitches, got {low1}");
        assert!(low01 <= low1 + 0.01);
        assert!(s.avg_fps.unwrap() > 50.0);
        assert!(s.jank >= 19);
    }

    #[test]
    fn lost_frames_restart_the_run() {
        let mut t = FrameTracker::new(1024, 60);
        let mut a = run(144.0, 127, 1_000_000_000);
        t.push_batch(&mut a);
        // the next dump starts well after our newest frame: frames in between are gone
        let mut b = run(144.0, 127, 3_000_000_000);
        t.push_batch(&mut b);
        let s = t.stats();
        assert_eq!(s.missed, 1);
        assert!(s.avg_fps.unwrap() > 140.0, "{:?}", s.avg_fps);
        let mut v = Vec::new();
        t.recent_frametimes(1000, &mut v);
        assert!(v.iter().all(|d| *d < 10.0), "no fake long frame");
    }

    #[test]
    fn idle_gap_breaks_the_run() {
        let mut t = FrameTracker::new(256, 60);
        let mut ts = run(60.0, 30, 1_000_000_000);
        let mut later = run(60.0, 30, 10_000_000_000);
        ts.append(&mut later);
        t.push_batch(&mut ts);
        let s = t.stats();
        // the 8 s pause must not appear as a frame time
        assert!(s.avg_fps.unwrap() > 55.0);
        let mut v = Vec::new();
        t.recent_frametimes(100, &mut v);
        assert!(v.iter().all(|d| *d < 20.0));
    }

    #[test]
    fn no_frames_means_no_numbers() {
        let mut t = FrameTracker::new(16, 60);
        let s = t.stats();
        assert_eq!(s.fps, None);
        assert_eq!(s.avg_fps, None);
        assert!(!s.idle);
    }

    #[test]
    fn parses_latency_dump() {
        let out = "16666666\n\
                   100 1000000000 110\n\
                   120 1016666666 130\n\
                   0 9223372036854775807 0\n\
                   140 0 150\n\
                   garbage\n";
        let d = parse_latency(out).unwrap();
        assert_eq!(d.refresh_ns, 16_666_666);
        assert_eq!(d.present_ns, vec![1_000_000_000, 1_016_666_666]);
        assert!((refresh_hz(d.refresh_ns).unwrap() - 60.0).abs() < 0.01);
        assert!(parse_latency("").is_none());
        assert!(parse_latency("abc\n").is_none());
        assert_eq!(refresh_hz(0), None);
    }

    #[test]
    fn picks_the_surface_view_layer() {
        let list = "Background for SurfaceView[com.x/com.x.Main]\n\
                    com.x/com.x.Main#0\n\
                    SurfaceView[com.x/com.x.Main](BLAST)#0\n";
        assert_eq!(
            pick_layer(list),
            Some("SurfaceView[com.x/com.x.Main](BLAST)#0")
        );
        assert_eq!(pick_layer("a#0\nb#0"), Some("b#0"));
        assert_eq!(pick_layer(""), None);
    }

    #[test]
    fn package_validation() {
        assert!(valid_package("com.tencent.ig"));
        assert!(!valid_package(""));
        assert!(!valid_package("a;rm -rf /"));
        assert!(!valid_package("a b"));
        assert!(!valid_package("a'b"));
    }

    #[test]
    fn counter_fps_and_idle_and_wrap() {
        let mut c = CounterFps::default();
        assert_eq!(c.update(1000, 0), CounterRead::Unavailable);
        assert_eq!(
            c.update(1010, 100_000_000),
            CounterRead::Unavailable,
            "too soon"
        );
        match c.update(1060, 1_000_000_000) {
            CounterRead::Fps(f) => assert!((f - 60.0).abs() < 0.01),
            other => panic!("{other:?}"),
        }
        assert_eq!(c.update(1060, 2_000_000_000), CounterRead::Idle);
        // 32-bit wrap
        let mut w = CounterFps::default();
        w.update(u32::MAX - 9, 0);
        match w.update(50, 1_000_000_000) {
            CounterRead::Fps(f) => assert!((f - 60.0).abs() < 0.01),
            other => panic!("{other:?}"),
        }
        // absurd jump is rejected
        assert_eq!(c.update(900_000, 3_000_000_000), CounterRead::Unavailable);
    }

    #[test]
    fn parses_counter_reply() {
        let r = "Result: Parcel(00000000 0000007b   '....{...')";
        assert_eq!(parse_sf_counter(r), Some(0x7b));
        assert_eq!(
            parse_sf_counter("Result: Parcel(ffffffff 0000007b   '....')"),
            None
        );
        assert_eq!(parse_sf_counter("Error"), None);
    }

    #[test]
    fn synthetic_30_60_120_streams() {
        for fps in [30.0_f64, 60.0, 120.0] {
            let mut t = FrameTracker::new(8192, 60);
            let mut ts = run(fps, 127, 1_000_000_000);
            t.push_batch(&mut ts);
            let s = t.stats();
            let want = fps as f32;
            assert!(
                (s.fps.unwrap() - want).abs() < want * 0.01,
                "{fps}: {:?}",
                s.fps
            );
            assert!((s.avg_fps.unwrap() - want).abs() < want * 0.01);
            assert!((s.frametime_ms.unwrap() - 1000.0 / want).abs() < 0.1);
            assert_eq!(s.jank, 0);
            assert!(s.low1_fps.is_some(), "127 frames are enough for 1% low");
        }
    }

    #[test]
    fn layer_recreate_with_a_lower_clock_recovers() {
        let mut t = FrameTracker::new(1024, 60);
        let mut a = run(60.0, 60, 50_000_000_000);
        t.push_batch(&mut a);
        // surface recreated: its timeline restarts near zero
        let mut b = run(60.0, 60, 1_000_000_000);
        assert_eq!(t.push_batch(&mut b), 60);
        let s = t.stats();
        assert!((s.fps.unwrap() - 60.0).abs() < 1.0);
        assert!(!s.idle);
    }

    #[test]
    fn top_layers_keeps_every_window_of_the_best_tier() {
        let list = "Background for SurfaceView[com.x/A](BLAST)#0\n\
                    com.x/com.x.A#0\n\
                    SurfaceView[com.x/com.x.A](BLAST)#0\n\
                    SurfaceView[com.x/com.x.B](BLAST)#0\n\
                    Splash Screen com.x#0\n\
                    Bounds for - com.x/com.x.A#0\n";
        assert_eq!(
            top_layers(list),
            vec![
                "SurfaceView[com.x/com.x.A](BLAST)#0",
                "SurfaceView[com.x/com.x.B](BLAST)#0"
            ]
        );
        assert_eq!(top_layers("a#0\nb(BLAST)#0"), vec!["b(BLAST)#0"]);
        assert_eq!(top_layers("a#0\nb#0"), vec!["a#0", "b#0"]);
        assert!(top_layers("Dim x#0\n").is_empty());
        assert!(top_layers("").is_empty());
    }

    #[test]
    fn most_active_prefers_the_layer_that_draws() {
        let quiet = LatencyDump {
            refresh_ns: 16_666_666,
            present_ns: vec![],
        };
        let few = LatencyDump {
            refresh_ns: 16_666_666,
            present_ns: vec![5, 6],
        };
        let many = LatencyDump {
            refresh_ns: 16_666_666,
            present_ns: vec![1, 2, 3, 4],
        };
        assert_eq!(most_active(&[&quiet, &few, &many]), Some(2));
        assert_eq!(most_active(&[&quiet]), None);
        assert_eq!(most_active(&[]), None);
        let a = LatencyDump {
            refresh_ns: 1,
            present_ns: vec![1, 2],
        };
        let b = LatencyDump {
            refresh_ns: 1,
            present_ns: vec![8, 9],
        };
        assert_eq!(most_active(&[&a, &b]), Some(1), "same count: newest wins");
    }

    #[test]
    fn counter_probe_gives_up_after_three_failures() {
        let mut p = CounterProbe::default();
        assert!(p.usable());
        p.record(false);
        p.record(false);
        p.record(true); // a good read resets the streak
        p.record(false);
        p.record(false);
        assert!(p.usable());
        p.record(false);
        assert!(p.disabled() && !p.usable());
        p.record(true); // never comes back for this daemon lifetime
        assert!(!p.usable());
    }

    #[test]
    fn plan_per_mode() {
        use Wanted::*;
        assert_eq!(plan(Auto, true, false), (true, true));
        assert_eq!(
            plan(Auto, false, false),
            (false, true),
            "no dead call in auto"
        );
        assert_eq!(
            plan(Light, true, false),
            (true, false),
            "light = counter only"
        );
        assert_eq!(
            plan(Light, true, true),
            (true, true),
            "light reads frames when the counter just failed"
        );
        assert_eq!(
            plan(Light, false, false),
            (false, true),
            "light falls back to frames on a dead counter"
        );
        assert_eq!(plan(Detail, true, false), (false, true));
    }

    #[test]
    fn hold_expires() {
        let mut h = Hold::new(2);
        assert_eq!(h.feed(Some(60.0)), Some(60.0));
        assert_eq!(h.feed(None), Some(60.0));
        assert_eq!(h.feed(Some(0.0)), Some(60.0));
        assert_eq!(h.feed(None), None);
        assert_eq!(h.feed(Some(30.0)), Some(30.0));
    }

    #[test]
    fn session_lows_cover_the_whole_recording() {
        let mut t = FrameTracker::new(128, 5);
        t.session_on(true);
        // 20 s at 60 fps with one 100 ms hitch every 2 s, fed in 1 s polls.
        let mut ts = 1_000_000_000u64;
        for sec in 0..20 {
            let mut batch = Vec::new();
            for k in 0..60 {
                ts += if sec % 2 == 1 && k == 30 {
                    100_000_000
                } else {
                    16_666_667
                };
                batch.push(ts);
            }
            t.push_batch(&mut batch);
        }
        let s = t.session().unwrap();
        assert!(s.frames() > 1000);
        let avg = s.avg_fps().unwrap();
        assert!((avg - 57.0).abs() < 3.0, "avg {avg}");
        // 10 hitches of 100 ms in ~1200 frames: the worst 1% is mostly hitches
        let l1 = s.low_fps(0.01, MIN_FRAMES_LOW1).unwrap();
        assert!(l1 < 15.0, "1% low {l1}");
        // 0.1% low needs 1000 frames; present here
        assert!(s.low_fps(0.001, MIN_FRAMES_LOW01).unwrap() < 15.0);
        // a reset (new surface) must not end the session
        t.reset();
        assert!(t.session().is_some());
        t.session_on(false);
        assert!(t.session().is_none());
    }

    #[test]
    fn session_needs_enough_frames() {
        let mut s = Session::default();
        for _ in 0..999 {
            s.add(16.7);
        }
        assert_eq!(s.low_fps(0.001, MIN_FRAMES_LOW01), None);
        s.add(16.7);
        assert!(s.low_fps(0.001, MIN_FRAMES_LOW01).is_some());
        s.add(0.0);
        s.add(f32::NAN);
        assert_eq!(s.frames(), 1000);
    }
}
