//! Thin JNI bridge. No logic lives here: every function forwards to `smollming-core`.
//!
//! To stay small and safe there is no `jni` crate. Scalar functions use no `JNIEnv` call at all.
//! The array functions use exactly four slots of the JNI function table, checked against the
//! real `jni.h` in CI (see `tools/check_jni_slots.sh`).

use smollming_core::{motion, stats};
use std::ffi::c_void;

/// JNI function table slots used here (JNI spec, `struct JNINativeInterface_`).
pub const SLOT_GET_ARRAY_LENGTH: usize = 171;
pub const SLOT_NEW_FLOAT_ARRAY: usize = 181;
pub const SLOT_GET_FLOAT_ARRAY_REGION: usize = 205;
pub const SLOT_SET_FLOAT_ARRAY_REGION: usize = 213;

type Env = *mut *const *const c_void;
type GetArrayLength = unsafe extern "system" fn(Env, *mut c_void) -> i32;
type GetFloatRegion = unsafe extern "system" fn(Env, *mut c_void, i32, i32, *mut f32);
type SetFloatRegion = unsafe extern "system" fn(Env, *mut c_void, i32, i32, *const f32);

/// Reads a whole `float[]` into a `Vec`.
///
/// # Safety
/// `env` must be a valid `JNIEnv*` and `arr` a valid `jfloatArray` (or null).
unsafe fn read_floats(env: Env, arr: *mut c_void) -> Vec<f32> {
    if env.is_null() || arr.is_null() {
        return Vec::new();
    }
    let table = *env;
    let len_fn: GetArrayLength = std::mem::transmute(*table.add(SLOT_GET_ARRAY_LENGTH));
    let get_fn: GetFloatRegion = std::mem::transmute(*table.add(SLOT_GET_FLOAT_ARRAY_REGION));
    let n = len_fn(env, arr);
    if n <= 0 {
        return Vec::new();
    }
    let mut v = vec![0.0f32; n as usize];
    get_fn(env, arr, 0, n, v.as_mut_ptr());
    v
}

/// Copies `src` into the start of a `float[]`, as far as it fits.
///
/// # Safety
/// `env` must be a valid `JNIEnv*` and `arr` a valid `jfloatArray` (or null).
unsafe fn write_floats(env: Env, arr: *mut c_void, src: &[f32]) {
    if env.is_null() || arr.is_null() {
        return;
    }
    let table = *env;
    let len_fn: GetArrayLength = std::mem::transmute(*table.add(SLOT_GET_ARRAY_LENGTH));
    let set_fn: SetFloatRegion = std::mem::transmute(*table.add(SLOT_SET_FLOAT_ARRAY_REGION));
    let cap = len_fn(env, arr).max(0) as usize;
    let n = cap.min(src.len());
    if n > 0 {
        set_fn(env, arr, 0, n as i32, src.as_ptr());
    }
}

/// `Native.token(id: Int): Float`. NaN for an unknown id.
///
/// # Safety
/// Called by the JVM with valid arguments.
#[no_mangle]
pub unsafe extern "system" fn Java_com_smollming_monitor_core_Native_token(
    _env: Env,
    _this: *mut c_void,
    id: i32,
) -> f32 {
    motion::token(id).unwrap_or(f32::NAN)
}

/// `Native.ease(curve: Int, t: Float): Float`.
///
/// # Safety
/// Called by the JVM with valid arguments.
#[no_mangle]
pub unsafe extern "system" fn Java_com_smollming_monitor_core_Native_ease(
    _env: Env,
    _this: *mut c_void,
    curve: i32,
    t: f32,
) -> f32 {
    motion::ease(curve, t)
}

/// `Native.progress(startNs: Long, nowNs: Long, durMs: Float): Float`.
///
/// # Safety
/// Called by the JVM with valid arguments.
#[no_mangle]
pub unsafe extern "system" fn Java_com_smollming_monitor_core_Native_progress(
    _env: Env,
    _this: *mut c_void,
    start_ns: i64,
    now_ns: i64,
    dur_ms: f32,
) -> f32 {
    motion::progress(start_ns.max(0) as u64, now_ns.max(0) as u64, dur_ms)
}

/// `Native.recordStats(fps: FloatArray, jank: FloatArray, out: FloatArray): Boolean`.
/// `out` receives avg, max, min, low1, low5, jank, stability, target, low01 (9 floats; low01 is NaN
/// when there are too few samples for a 0.1% low).
/// Returns false (and leaves `out` alone) when there is no usable sample.
///
/// # Safety
/// Called by the JVM with valid arguments.
#[no_mangle]
pub unsafe extern "system" fn Java_com_smollming_monitor_core_Native_recordStats(
    env: Env,
    _this: *mut c_void,
    fps: *mut c_void,
    jank: *mut c_void,
    out: *mut c_void,
) -> u8 {
    let f = read_floats(env, fps);
    let j = read_floats(env, jank);
    match stats::record_stats(&f, &j) {
        Some(s) => {
            let v = [
                s.avg,
                s.max,
                s.min,
                s.low1,
                s.low5,
                s.jank as f32,
                s.stability as f32,
                s.target,
                s.low01.unwrap_or(f32::NAN),
            ];
            write_floats(env, out, &v);
            1
        }
        None => 0,
    }
}

/// `Native.slowestMoments(t: FloatArray, fps: FloatArray, n: Int, out: FloatArray): Int`.
/// `out` receives (time, fps) pairs in time order; the result is the number of pairs.
///
/// # Safety
/// Called by the JVM with valid arguments.
#[no_mangle]
pub unsafe extern "system" fn Java_com_smollming_monitor_core_Native_slowestMoments(
    env: Env,
    _this: *mut c_void,
    t: *mut c_void,
    fps: *mut c_void,
    n: i32,
    out: *mut c_void,
) -> i32 {
    let times = read_floats(env, t);
    let vals = read_floats(env, fps);
    let moments = stats::slowest_moments(&times, &vals, n.max(0) as usize);
    let flat: Vec<f32> = moments.iter().flat_map(|(a, b)| [*a, *b]).collect();
    write_floats(env, out, &flat);
    moments.len() as i32
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    // A fake JNI environment: one "array" slot-compatible implementation backed by a Vec.
    static ARRAYS: Mutex<Vec<Vec<f32>>> = Mutex::new(Vec::new());

    unsafe extern "system" fn fake_len(_: Env, a: *mut c_void) -> i32 {
        ARRAYS.lock().unwrap()[a as usize - 1].len() as i32
    }
    unsafe extern "system" fn fake_get(_: Env, a: *mut c_void, s: i32, n: i32, buf: *mut f32) {
        let g = ARRAYS.lock().unwrap();
        let src = &g[a as usize - 1];
        std::ptr::copy_nonoverlapping(src.as_ptr().add(s as usize), buf, n as usize);
    }
    unsafe extern "system" fn fake_set(_: Env, a: *mut c_void, s: i32, n: i32, buf: *const f32) {
        let mut g = ARRAYS.lock().unwrap();
        let dst = &mut g[a as usize - 1];
        std::ptr::copy_nonoverlapping(buf, dst.as_mut_ptr().add(s as usize), n as usize);
    }

    fn new_array(v: Vec<f32>) -> *mut c_void {
        let mut g = ARRAYS.lock().unwrap();
        g.push(v);
        g.len() as *mut c_void
    }

    fn table() -> Vec<*const c_void> {
        let mut t: Vec<*const c_void> = vec![std::ptr::null(); 300];
        t[SLOT_GET_ARRAY_LENGTH] = fake_len as *const c_void;
        t[SLOT_GET_FLOAT_ARRAY_REGION] = fake_get as *const c_void;
        t[SLOT_SET_FLOAT_ARRAY_REGION] = fake_set as *const c_void;
        t
    }

    #[test]
    fn scalars_forward_to_core() {
        unsafe {
            let n = std::ptr::null_mut();
            assert_eq!(
                Java_com_smollming_monitor_core_Native_token(n, n.cast(), 0),
                110.0
            );
            assert!(Java_com_smollming_monitor_core_Native_token(n, n.cast(), 999).is_nan());
            assert_eq!(
                Java_com_smollming_monitor_core_Native_ease(n, n.cast(), 0, 0.25),
                0.25
            );
            assert_eq!(
                Java_com_smollming_monitor_core_Native_progress(n, n.cast(), 0, 50_000_000, 100.0),
                0.5
            );
        }
    }

    #[test]
    fn record_stats_round_trip_through_the_table() {
        let t = table();
        let tp: *const *const c_void = t.as_ptr();
        let mut envp: *const *const c_void = tp;
        let env: Env = &mut envp;
        let fps = new_array(vec![
            60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 30.0, 60.0,
        ]);
        let jank = new_array(vec![]);
        let out = new_array(vec![0.0; 9]);
        unsafe {
            let ok = Java_com_smollming_monitor_core_Native_recordStats(
                env,
                std::ptr::null_mut(),
                fps,
                jank,
                out,
            );
            assert_eq!(ok, 1);
            let got = ARRAYS.lock().unwrap()[out as usize - 1].clone();
            assert!((got[0] - 57.0).abs() < 0.001, "avg");
            assert_eq!(got[3], 30.0, "low1");
            assert_eq!(got[6], 90.0, "stability");
            assert_eq!(got[7], 60.0, "target");
            assert!(got[8].is_nan(), "10 samples: no 0.1% low");

            let empty = new_array(vec![]);
            assert_eq!(
                Java_com_smollming_monitor_core_Native_recordStats(
                    env,
                    std::ptr::null_mut(),
                    empty,
                    jank,
                    out
                ),
                0
            );
        }
    }

    #[test]
    fn slowest_moments_round_trip() {
        let t = table();
        let mut envp: *const *const c_void = t.as_ptr();
        let env: Env = &mut envp;
        let times = new_array(vec![1.0, 2.0, 3.0, 4.0, 5.0]);
        let fps = new_array(vec![60.0, 20.0, 60.0, 30.0, 60.0]);
        let out = new_array(vec![0.0; 8]);
        unsafe {
            let n = Java_com_smollming_monitor_core_Native_slowestMoments(
                env,
                std::ptr::null_mut(),
                times,
                fps,
                4,
                out,
            );
            assert_eq!(n, 2);
            let got = ARRAYS.lock().unwrap()[out as usize - 1].clone();
            assert_eq!(&got[..4], &[2.0, 20.0, 4.0, 30.0]);
        }
    }

    #[test]
    fn null_arguments_are_safe() {
        unsafe {
            let n = std::ptr::null_mut();
            assert_eq!(
                Java_com_smollming_monitor_core_Native_recordStats(
                    n,
                    n.cast(),
                    n.cast(),
                    n.cast(),
                    n.cast()
                ),
                0
            );
        }
    }
}
