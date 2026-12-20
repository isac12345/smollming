package com.smollming.monitor.core

/**
 * Bridge to `libsmollming_jni.so` (Rust, crate `smollming-jni`). No logic lives here:
 * motion tokens, easing and statistics are all computed by `smollming-core`.
 */
object Native {
    init { System.loadLibrary("smollming_jni") }

    external fun token(id: Int): Float
    external fun ease(curve: Int, t: Float): Float
    external fun progress(startNs: Long, nowNs: Long, durMs: Float): Float
    /** out = avg, max, min, low1, low5, jank, stability, target. False when there is no sample. */
    external fun recordStats(fps: FloatArray, jank: FloatArray, out: FloatArray): Boolean
    /** out = (time, fps) pairs in time order; returns the pair count. */
    external fun slowestMoments(t: FloatArray, fps: FloatArray, n: Int, out: FloatArray): Int
}

/** Token ids, same numbers as `smollming_core::motion::id`. */
object Tok {
    const val TAP_MS = 0
    const val PRESS_SCALE = 1
    const val ENTER_MS = 2
    const val EXIT_MS = 3
    const val SCREEN_MS = 4
    const val PANEL_MS = 5
    const val SPLASH_MS = 6
    const val CROSSFADE_MS = 7
    const val LOADING_PERIOD_MS = 8
    const val STAGGER_MS = 9
    const val NOTIF_MS = 10
    const val METER_MS = 11
    const val RIPPLE_MS = 12
    const val ENTER_OFFSET_DP = 13
}

/** Curve ids, same numbers as `smollming_core::motion::curve`. */
object Curve {
    const val LINEAR = 0
    const val OUT_CUBIC = 1
    const val IN_OUT_CUBIC = 2
    const val OUT_BACK = 3
    const val OUT_QUINT = 4
}
