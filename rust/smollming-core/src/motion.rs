//! Motion tokens and easing, shared by every screen and by the overlay.
//!
//! The app drives animations with its own frame clock (Choreographer / `withFrameNanos`), so they
//! keep running when the system "Animator duration scale" is 0. This module only holds the numbers
//! and the math: durations, press scale, easing curves.

/// Token ids, also used from Kotlin through JNI (`Native.token`).
pub mod id {
    pub const TAP_MS: i32 = 0;
    pub const PRESS_SCALE: i32 = 1;
    pub const ENTER_MS: i32 = 2;
    pub const EXIT_MS: i32 = 3;
    pub const SCREEN_MS: i32 = 4;
    pub const PANEL_MS: i32 = 5;
    pub const SPLASH_MS: i32 = 6;
    pub const CROSSFADE_MS: i32 = 7;
    pub const LOADING_PERIOD_MS: i32 = 8;
    pub const STAGGER_MS: i32 = 9;
    pub const NOTIF_MS: i32 = 10;
    pub const METER_MS: i32 = 11;
    pub const RIPPLE_MS: i32 = 12;
    pub const ENTER_OFFSET_DP: i32 = 13;
    pub const COUNT: i32 = 14;
}

/// Value of a token, or `None` for an unknown id.
pub fn token(id: i32) -> Option<f32> {
    Some(match id {
        id::TAP_MS => 110.0,
        id::PRESS_SCALE => 0.96,
        id::ENTER_MS => 280.0,
        id::EXIT_MS => 200.0,
        id::SCREEN_MS => 320.0,
        id::PANEL_MS => 240.0,
        id::SPLASH_MS => 1500.0,
        id::CROSSFADE_MS => 260.0,
        id::LOADING_PERIOD_MS => 1100.0,
        id::STAGGER_MS => 45.0,
        id::NOTIF_MS => 300.0,
        id::METER_MS => 450.0,
        id::RIPPLE_MS => 420.0,
        id::ENTER_OFFSET_DP => 16.0,
        _ => return None,
    })
}

/// Easing curve ids.
pub mod curve {
    pub const LINEAR: i32 = 0;
    pub const OUT_CUBIC: i32 = 1;
    pub const IN_OUT_CUBIC: i32 = 2;
    pub const OUT_BACK: i32 = 3;
    pub const OUT_QUINT: i32 = 4;
}

/// Eased value for progress `t` (clamped to 0..=1). Unknown curves are linear.
pub fn ease(kind: i32, t: f32) -> f32 {
    let t = if t.is_nan() { 0.0 } else { t.clamp(0.0, 1.0) };
    match kind {
        curve::OUT_CUBIC => 1.0 - (1.0 - t).powi(3),
        curve::IN_OUT_CUBIC => {
            if t < 0.5 {
                4.0 * t * t * t
            } else {
                1.0 - (-2.0 * t + 2.0).powi(3) / 2.0
            }
        }
        curve::OUT_BACK => {
            const C1: f32 = 1.70158;
            const C3: f32 = C1 + 1.0;
            1.0 + C3 * (t - 1.0).powi(3) + C1 * (t - 1.0).powi(2)
        }
        curve::OUT_QUINT => 1.0 - (1.0 - t).powi(5),
        _ => t,
    }
}

/// Progress 0..=1 of an animation that started at `start_ns` and lasts `dur_ms`, at time `now_ns`.
/// A zero duration is already finished.
pub fn progress(start_ns: u64, now_ns: u64, dur_ms: f32) -> f32 {
    if dur_ms <= 0.0 {
        return 1.0;
    }
    let el = now_ns.saturating_sub(start_ns) as f64 / 1e6;
    (el / dur_ms as f64).clamp(0.0, 1.0) as f32
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_token_has_a_value() {
        for i in 0..id::COUNT {
            assert!(token(i).is_some(), "token {i}");
        }
        assert_eq!(token(id::COUNT), None);
        assert_eq!(token(-1), None);
    }

    #[test]
    fn curves_hit_the_ends() {
        for k in [
            curve::LINEAR,
            curve::OUT_CUBIC,
            curve::IN_OUT_CUBIC,
            curve::OUT_BACK,
            curve::OUT_QUINT,
        ] {
            assert!(ease(k, 0.0).abs() < 1e-6, "curve {k} at 0");
            assert!((ease(k, 1.0) - 1.0).abs() < 1e-5, "curve {k} at 1");
        }
    }

    #[test]
    fn out_curves_lead_linear() {
        assert!(ease(curve::OUT_CUBIC, 0.3) > 0.3);
        assert!(ease(curve::OUT_BACK, 0.8) > 1.0, "back overshoots");
    }

    #[test]
    fn bad_input_is_clamped() {
        assert_eq!(ease(curve::LINEAR, -1.0), 0.0);
        assert_eq!(ease(curve::LINEAR, 2.0), 1.0);
        assert_eq!(ease(curve::LINEAR, f32::NAN), 0.0);
        assert_eq!(ease(99, 0.5), 0.5);
    }

    #[test]
    fn progress_follows_the_clock_not_the_system_scale() {
        assert_eq!(progress(0, 50_000_000, 100.0), 0.5);
        assert_eq!(progress(0, 500_000_000, 100.0), 1.0);
        assert_eq!(progress(10, 5, 100.0), 0.0);
        assert_eq!(progress(0, 1, 0.0), 1.0);
    }
}
