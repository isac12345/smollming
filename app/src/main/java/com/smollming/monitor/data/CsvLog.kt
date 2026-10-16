package com.smollming.monitor.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/**
 * Log FPS per detik ke CSV, terpisah dari rekam JSON.
 * Kolom: waktu_ms,fps,cpu_persen,gpu_persen,suhu_c (kosong kalau tidak ada).
 * File di folder khusus app di penyimpanan eksternal (bisa dibuka user tanpa izin).
 */
object CsvLog {
    val active = MutableStateFlow(false)
    private var file: File? = null
    private var t0 = 0L
    private var lastSec = -1L

    @Synchronized
    fun toggle(ctx: Context): Pair<Boolean, String> {
        if (active.value) {
            active.value = false
            val f = file; file = null
            return Pair(false, f?.name ?: "")
        }
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val f = File(dir, "fps-log-${System.currentTimeMillis()}.csv")
        return try {
            f.writeText("waktu_ms,fps,cpu_persen,gpu_persen,suhu_c\n")
            file = f; t0 = android.os.SystemClock.elapsedRealtime(); lastSec = -1L
            active.value = true
            Pair(true, f.name)
        } catch (_: Exception) {
            Pair(false, "")
        }
    }

    @Synchronized
    fun tick(s: Snapshot) {
        val f = file ?: return
        val sec = (android.os.SystemClock.elapsedRealtime() - t0) / 1000
        if (sec == lastSec) return
        lastSec = sec
        fun num(v: Any?): String = when (v) {
            null -> ""
            is Float -> if (v.isNaN()) "" else trimNum(v)
            else -> v.toString()
        }
        try {
            f.appendText("$sec,${num(s.fps)},${num(s.cpuPct)},${num(s.gpuPct)},${num(s.socTempC ?: s.battTempC)}\n")
        } catch (_: Exception) {
        }
    }

    private fun trimNum(v: Float): String {
        val s = "%.1f".format(v)
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }

    @Synchronized
    fun stop() { active.value = false; file = null }
}
