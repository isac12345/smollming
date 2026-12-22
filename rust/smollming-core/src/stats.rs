//! Statistics over frame times and recorded FPS samples.
//!
//! Definitions (also shown in the app, see README "FPS accuracy"):
//! - "1% low" / "0.1% low" = 1000 / (mean frame time of the slowest 1% / 0.1% of frames).
//! - Not enough frames for a percentile means `None`; we never print a made-up number.

/// Mean of the `frac` slowest values (largest numbers) in `values`.
/// Needs at least `min_len` values. `scratch` is reused between calls.
pub fn mean_of_worst(
    values: &[f32],
    frac: f32,
    min_len: usize,
    scratch: &mut Vec<f32>,
) -> Option<f32> {
    let n = values.len();
    if n == 0 || n < min_len {
        return None;
    }
    let k = ((n as f32 * frac).ceil() as usize).clamp(1, n);
    scratch.clear();
    scratch.extend_from_slice(values);
    let split = n - k;
    scratch.select_nth_unstable_by(split, |a, b| a.total_cmp(b));
    let sum: f32 = scratch[split..].iter().sum();
    Some(sum / k as f32)
}

/// Median of `values` (upper median for even counts). `scratch` is reused.
pub fn median(values: &[f32], scratch: &mut Vec<f32>) -> Option<f32> {
    if values.is_empty() {
        return None;
    }
    scratch.clear();
    scratch.extend_from_slice(values);
    let mid = scratch.len() / 2;
    scratch.select_nth_unstable_by(mid, |a, b| a.total_cmp(b));
    Some(scratch[mid])
}

/// Samples needed before a 0.1% low means anything (one in a thousand).
pub const LOW01_MIN_SAMPLES: usize = 1000;

/// Summary of a saved recording, computed from its per-sample FPS.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RecordStats {
    pub avg: f32,
    pub max: f32,
    pub min: f32,
    pub low1: f32,
    pub low5: f32,
    /// 0.1% low; only with at least [`LOW01_MIN_SAMPLES`] samples, otherwise it would just repeat the minimum.
    pub low01: Option<f32>,
    pub jank: u32,
    /// Percent of samples at or above 90% of the average.
    pub stability: u32,
    /// Closest common screen speed at or above the best frame rate.
    pub target: f32,
}

const TARGETS: [f32; 6] = [30.0, 45.0, 60.0, 90.0, 120.0, 144.0];

/// Same rules the app always used, now in one tested place.
/// `jank` may be empty or shorter than `fps`; when it has no positive entry the dips below
/// 80% of the average are counted instead (the light FPS method has no per-frame data).
pub fn record_stats(fps: &[f32], jank: &[f32]) -> Option<RecordStats> {
    let mut f: Vec<f32> = fps.iter().copied().filter(|v| v.is_finite()).collect();
    if f.is_empty() {
        return None;
    }
    f.sort_by(|a, b| a.total_cmp(b));
    let n = f.len();
    let avg = f.iter().sum::<f32>() / n as f32;
    let low = |p: f32| -> f32 {
        let k = ((n as f32 * p).ceil() as usize).clamp(1, n);
        f[..k].iter().sum::<f32>() / k as f32
    };
    let stable = f.iter().filter(|v| **v >= avg * 0.9).count() * 100 / n;
    let best = f[n - 1];
    let target = TARGETS
        .iter()
        .copied()
        .find(|t| *t >= best * 0.97)
        .unwrap_or(best);
    let jank_total: f32 = jank.iter().filter(|j| **j > 0.0).sum();
    let jank_n = if jank.iter().any(|j| *j > 0.0) {
        jank_total as u32
    } else {
        f.iter().filter(|v| **v < avg * 0.8).count() as u32
    };
    Some(RecordStats {
        avg,
        max: best,
        min: f[0],
        low1: low(0.01),
        low5: low(0.05),
        low01: (n >= LOW01_MIN_SAMPLES).then(|| low(0.001)),
        jank: jank_n,
        stability: stable as u32,
        target,
    })
}

/// The slowest moments as `(time, fps)`, at most `n`, in time order.
/// Only samples clearly below the average (under 90%) count.
pub fn slowest_moments(times: &[f32], fps: &[f32], n: usize) -> Vec<(f32, f32)> {
    let len = times.len().min(fps.len());
    if len == 0 || n == 0 {
        return Vec::new();
    }
    let avg = fps[..len].iter().sum::<f32>() / len as f32;
    let mut v: Vec<(f32, f32)> = (0..len)
        .filter(|i| fps[*i] < avg * 0.9)
        .map(|i| (times[i], fps[i]))
        .collect();
    v.sort_by(|a, b| a.1.total_cmp(&b.1));
    v.truncate(n);
    v.sort_by(|a, b| a.0.total_cmp(&b.0));
    v
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn worst_mean_picks_largest() {
        let mut s = Vec::new();
        let v: Vec<f32> = (1..=100).map(|x| x as f32).collect();
        // slowest 1% of 100 values is the single largest one
        assert_eq!(mean_of_worst(&v, 0.01, 100, &mut s), Some(100.0));
        // slowest 5% = 96..100, mean 98
        assert_eq!(mean_of_worst(&v, 0.05, 100, &mut s), Some(98.0));
    }

    #[test]
    fn worst_mean_needs_enough_frames() {
        let mut s = Vec::new();
        assert_eq!(mean_of_worst(&[16.0; 50], 0.01, 100, &mut s), None);
        assert_eq!(mean_of_worst(&[], 0.01, 0, &mut s), None);
    }

    #[test]
    fn median_works() {
        let mut s = Vec::new();
        assert_eq!(median(&[3.0, 1.0, 2.0], &mut s), Some(2.0));
        assert_eq!(median(&[], &mut s), None);
    }

    #[test]
    fn record_stats_matches_old_app_rules() {
        let fps = [60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 30.0, 60.0];
        let st = record_stats(&fps, &[]).unwrap();
        assert!((st.avg - 57.0).abs() < 0.001);
        assert_eq!(st.max, 60.0);
        assert_eq!(st.min, 30.0);
        assert_eq!(st.low1, 30.0);
        assert!((st.low5 - 30.0).abs() < 0.001);
        assert_eq!(st.stability, 90);
        assert_eq!(st.target, 60.0);
        // no per-frame jank data: samples under 80% of the average (45.6) count
        assert_eq!(st.jank, 1);
    }

    #[test]
    fn low01_needs_a_thousand_samples() {
        assert_eq!(record_stats(&[60.0; 999], &[]).unwrap().low01, None);
        let mut v = vec![60.0f32; 1000];
        v[7] = 12.0;
        let st = record_stats(&v, &[]).unwrap();
        assert_eq!(st.low01, Some(12.0));
        assert!(st.low1 <= 60.0);
    }

    #[test]
    fn record_stats_uses_reported_jank() {
        let st = record_stats(&[60.0, 60.0, 60.0], &[0.0, 2.0, 3.0]).unwrap();
        assert_eq!(st.jank, 5);
    }

    #[test]
    fn record_stats_empty_is_none() {
        assert!(record_stats(&[], &[]).is_none());
        assert!(record_stats(&[f32::NAN], &[]).is_none());
    }

    #[test]
    fn slowest_moments_are_time_ordered() {
        let t = [1.0, 2.0, 3.0, 4.0, 5.0];
        let f = [60.0, 20.0, 60.0, 30.0, 60.0];
        let d = slowest_moments(&t, &f, 4);
        assert_eq!(d, vec![(2.0, 20.0), (4.0, 30.0)]);
        assert!(slowest_moments(&t, &f, 0).is_empty());
    }
}
