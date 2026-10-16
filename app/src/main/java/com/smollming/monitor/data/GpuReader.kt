package com.smollming.monitor.data

import android.opengl.EGL14
import android.os.Build

/** Hasil bacaan GPU: LOAD persen, FREQ MHz, NONE kalau dua-duanya gagal. */
sealed interface GpuResult {
    data class Load(val pct: Float) : GpuResult
    data class Freq(val mhz: Int) : GpuResult
    object None : GpuResult
}

/** Parser angka sysfs yang toleran (pure, bisa diuji tanpa HP). */
object GpuParse {
    /** Satu angka, angka + `%`, dua angka (busy total), atau tiga angka (pakai yang pertama masuk akal). */
    fun number(raw: String): Float? {
        val nums = Regex("-?\\d+").findAll(raw).map { it.value.toLongOrNull() }.filterNotNull().toList()
        if (nums.isEmpty()) return null
        // Dua angka = "busy total". Tiga angka: yang kedua biasanya total (format /proc/mali).
        if (nums.size >= 2) {
            val busy = nums[0].toFloat(); val total = nums[1].toFloat()
            if (total > 0) return (busy / total * 100f).coerceIn(0f, 100f)
        }
        return nums[0].toFloat()
    }

    fun loadOk(v: Float) = v in 0f..100f

    fun hzToMhz(v: Long): Int = when {
        v >= 10_000_000L -> (v / 1_000_000L).toInt()
        v >= 10_000L -> (v / 1000L).toInt()
        else -> v.toInt()
    }

    /** Kelompok GPU dari nama renderer/vendor/hardware. Urutan penting: cek mediatek dulu. */
    fun familyOf(renderer: String, vendor: String, hardware: String, soc: String): String {
        val all = "$renderer $vendor $hardware $soc".lowercase()
        if ("dimensity" in all || "helio" in all || "mt6" in all || "mt8" in all) return "mediatek"
        if ("adreno" in all || "kgsl" in all || "qcom" in all || "sm8" in all || "sm6" in all) return "adreno"
        if ("mali" in all || "immortalis" in all || "exynos" in all || "tensor" in all || "kirin" in all) return "mali"
        if ("powervr" in all || "pvr" in all || "rogue" in all) return "powervr"
        if ("xclipse" in all) return "xclipse"
        return "other"
    }
}

/** Satu kandidat bacaan: path + cara parse ("pct", "busy", "freq"). */
data class GpuCand(val path: String, val kind: String)

private val CAND_ADRENO = listOf(
    GpuCand("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "pct"),
    GpuCand("/sys/class/kgsl/kgsl-3d0/gpubusy", "busy"),
    GpuCand("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", "freq"),
    GpuCand("/sys/class/kgsl/kgsl-3d0/gpuclk", "freq")
)
private val CAND_MALI = listOf(
    GpuCand("/sys/kernel/gpu/gpu_busy", "pct"),
    GpuCand("/sys/class/devfreq/mali/utilization", "pct"),
    GpuCand("/sys/class/devfreq/gpu/utilization", "pct"),
    GpuCand("/sys/class/devfreq/gpufreq/cur_freq", "freq"),
    GpuCand("/sys/class/devfreq/mali/cur_freq", "freq")
)
private val CAND_MEDIATEK = listOf(
    GpuCand("/sys/kernel/ged/hal/gpu_utilization", "pct"),
    GpuCand("/proc/mali/utilization", "pct"),
    GpuCand("/sys/kernel/ged/hal/current_freqency", "freq"),
    GpuCand("/proc/gpufreq/gpufreq_var_dump", "freq")
)
private val CAND_PVR = listOf(
    GpuCand("/sys/kernel/gpu/gpu_busy", "pct"),
    GpuCand("/sys/kernel/debug/pvr/status", "pct")
)
/** Direktori yang selalu dipindai dinamis. */
private val SCAN_DIRS = listOf("/sys/kernel/gpu", "/sys/kernel/ged", "/proc/mali", "/proc/gpufreq")
private val SCAN_NAME = listOf("gpu", "mali", "kgsl", "g3d", "pvr", "ged")
private val SCAN_LOAD_FILES = listOf("utilization", "gpu_busy", "gpu_load", "load", "gpu_busy_percentage", "gpubusy")

/**
 * Probe GPU sekali saat start, lalu pakai path pemenang terus.
 * `read`: baca isi file (langsung atau lewat su). `dirs`: daftar isi direktori.
 * Semua I/O lewat dua fungsi ini supaya bisa diuji dengan sysfs palsu.
 */
class GpuProbe(
    private val read: (String) -> String?,
    private val dirs: (String) -> List<String>,
    private val sleepMs: (Long) -> Unit = { Thread.sleep(it) }
) {
    data class Win(val path: String, val kind: String, val sample: String)
    val diag = ArrayList<String>()
    private var win: Win? = null
    private var fails = 0

    fun winner(): Win? = win

    private fun note(s: String) { if (diag.size < 200) diag.add(s) }

    private fun candidates(family: String): ArrayList<GpuCand> {
        val out = ArrayList<GpuCand>()
        when (family) {
            "adreno" -> out.addAll(CAND_ADRENO)
            "mali" -> out.addAll(CAND_MALI)
            "mediatek" -> out.addAll(CAND_MEDIATEK)
            "powervr", "xclipse" -> out.addAll(CAND_PVR)
        }
        // pindai dinamis: /sys/class/devfreq/*
        try {
            for (d in dirs("/sys/class/devfreq")) {
                val low = d.lowercase()
                if (SCAN_NAME.none { it in low }) continue
                for (f in SCAN_LOAD_FILES) {
                    val p = "/sys/class/devfreq/$d/$f"
                    if (p !in out.map { it.path }) out.add(GpuCand(p, if (f == "cur_freq") "freq" else "pct"))
                }
                val cf = "/sys/class/devfreq/$d/cur_freq"
                if (cf !in out.map { it.path }) out.add(GpuCand(cf, "freq"))
            }
        } catch (_: Exception) {}
        // pindai /sys/devices/platform/*
        try {
            for (d in dirs("/sys/devices/platform")) {
                val low = d.lowercase()
                if (SCAN_NAME.none { it in low }) continue
                for (f in SCAN_LOAD_FILES) out.add(GpuCand("/sys/devices/platform/$d/$f", "pct"))
            }
        } catch (_: Exception) {}
        for (d in SCAN_DIRS) {
            try {
                for (f in dirs(d)) {
                    val low = f.lowercase()
                    if (SCAN_NAME.any { it in low } || f in SCAN_LOAD_FILES)
                        out.add(GpuCand("$d/$f", if ("freq" in low || "clock" in low) "freq" else "pct"))
                }
            } catch (_: Exception) {}
        }
        if (family == "other" || family == "xclipse") { out.addAll(CAND_ADRENO); out.addAll(CAND_MALI) }
        return out
    }

    private fun tryLoad(c: GpuCand): Float? {
        val raw = try { read(c.path) } catch (_: Exception) { null }
        if (raw == null) { note("${c.path}: tidak ada / tidak bisa dibaca"); return null }
        val v = GpuParse.number(raw.trim())
        if (v == null || !GpuParse.loadOk(v)) { note("${c.path}: mentah='$raw' tidak masuk akal"); return null }
        sleepMs(500)
        val raw2 = try { read(c.path) } catch (_: Exception) { null }
        val v2 = raw2?.let { GpuParse.number(it.trim()) }
        if (v2 == null || !GpuParse.loadOk(v2)) { note("${c.path}: sampel ke-2 gagal"); return null }
        note("${c.path}: MENANG beban=$v2%")
        return v2
    }

    private fun tryFreq(c: GpuCand): Int? {
        val raw = try { read(c.path) } catch (_: Exception) { null } ?: return null
        val nums = Regex("\\d+").findAll(raw).mapNotNull { it.value.toLongOrNull() }.toList()
        for (n in nums) {
            // frekuensi GPU wajar: 50 MHz .. 3 GHz
            val mhz = GpuParse.hzToMhz(n)
            if (mhz in 50..3000) { note("${c.path}: MENANG frekuensi=$mhz MHz"); return mhz }
        }
        return null
    }

    /** Probe semua kandidat sesuai keluarga GPU. Panggil sekali (berat: ada jeda 500ms). */
    fun probe(family: String): Win? {
        diag.clear()
        note("keluarga=$family")
        for (c in candidates(family)) {
            if (c.kind == "freq") continue
            val v = tryLoad(c)
            if (v != null) { win = Win(c.path, "pct", v.toString()); return win }
        }
        for (c in candidates(family)) {
            if (c.kind != "freq") continue
            val v = tryFreq(c)
            if (v != null) { win = Win(c.path, "freq", v.toString()); return win }
        }
        note("tidak ada pemenang")
        win = null
        return null
    }

    /** Baca cepat lewat path pemenang. Gagal 3x beruntun = probe ulang. */
    fun read(): GpuResult {
        val w = win ?: return GpuResult.None
        val raw = try { read(w.path) } catch (_: Exception) { null }
        val v = raw?.let { GpuParse.number(it.trim()) }
        if (v == null || (w.kind == "pct" && !GpuParse.loadOk(v))) {
            if (++fails >= 3) { fails = 0; win = null }
            return GpuResult.None
        }
        fails = 0
        return if (w.kind == "pct") GpuResult.Load(v)
        else {
            val mhz = GpuParse.hzToMhz(v.toLong())
            if (mhz in 50..3000) GpuResult.Freq(mhz) else GpuResult.None
        }
    }
}

/** Baca GL_RENDERER/VENDOR lewat EGL offscreen kecil. Berat: panggil sekali lalu cache. */
object GpuGl {
    var cache: Pair<String, String>? = null
        private set

    fun renderer(): Pair<String, String>? {
        cache?.let { return it }
        return try {
            val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (dpy == EGL14.EGL_NO_DISPLAY) return null
            val ver = IntArray(2)
            if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) return null
            val cfgAttr = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 4 /* EGL_OPENGL_ES2_BIT */,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val cfg = arrayOfNulls<android.opengl.EGLConfig>(1)
            val n = IntArray(1)
            if (!EGL14.eglChooseConfig(dpy, cfgAttr, 0, cfg, 0, 1, n, 0) || n[0] <= 0) {
                EGL14.eglTerminate(dpy); return null
            }
            val surf = EGL14.eglCreatePbufferSurface(dpy, cfg[0],
                intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE), 0)
            val ectx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (surf == null || ectx == null) { EGL14.eglTerminate(dpy); return null }
            EGL14.eglMakeCurrent(dpy, surf, surf, ectx)
            val r = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER) ?: ""
            val ve = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_VENDOR) ?: ""
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(dpy, surf)
            EGL14.eglDestroyContext(dpy, ectx)
            EGL14.eglTerminate(dpy)
            if (r.isEmpty()) null else Pair(r, ve).also { cache = it }
        } catch (_: Throwable) { null }
    }

    fun family(): String {
        val (r, v) = renderer() ?: Pair("", "")
        val hw = try { Build.HARDWARE ?: "" } catch (_: Throwable) { "" }
        val soc = try { if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL ?: "" else "" } catch (_: Throwable) { "" }
        return GpuParse.familyOf(r, v, hw, soc)
    }
}
