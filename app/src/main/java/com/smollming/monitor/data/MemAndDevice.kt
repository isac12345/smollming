package com.smollming.monitor.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.view.WindowManager
import com.smollming.monitor.R
import com.smollming.monitor.access.Access
import com.smollming.monitor.access.Level
import com.smollming.monitor.core.parseSections

class MemData(
    val info: List<Pair<String, String>>,
    val swaps: List<List<String>>,
    val zramSize: Long?, val algo: String?, val orig: Long?, val compr: Long?,
    val vm: List<Pair<String, String>>,
    val swapIn: Long?, val swapOut: Long?
)

/** Reads memory details (swap, zram, vm settings). Read-only. */
object MemReader {
    fun read(): MemData {
        val sec = parseSections(Access.session().exec(Scripts.mem, 6000) ?: "")
        val info = sec["MI"].orEmpty().mapNotNull { l ->
            val i = l.indexOf(':'); if (i < 0) return@mapNotNull null
            val v = l.substring(i + 1).trim()
            val kb = if (v.endsWith("kB")) v.removeSuffix("kB").trim().toLongOrNull() else null
            l.substring(0, i) to (if (kb != null) "%.0f MB".format(kb / 1024.0) else v)
        }
        val swaps = sec["SWAPS"].orEmpty().drop(1).map { it.trim().split(Regex("\\s+")) }.filter { it.size >= 5 }
        var zs: Long? = null; var algo: String? = null; var orig: Long? = null; var compr: Long? = null
        for (l in sec["ZRAM"].orEmpty()) {
            val p = l.trim().split(Regex("\\s+"))
            when (p[0]) {
                "disksize" -> zs = p.getOrNull(1)?.toLongOrNull()
                "comp_algorithm" -> algo = Regex("\\[(.+?)]").find(l)?.groupValues?.get(1)
                "mm_stat" -> { orig = p.getOrNull(1)?.toLongOrNull(); compr = p.getOrNull(2)?.toLongOrNull() }
            }
        }
        val vm = sec["VM"].orEmpty().map { it.trim().split(" ") }.filter { it.size == 2 && it[1].isNotEmpty() }.map { it[0] to it[1] }
        var si: Long? = null; var so: Long? = null
        for (l in sec["VMSTAT"].orEmpty()) {
            val p = l.trim().split(" ")
            if (p.size < 2) continue
            if (p[0] == "pswpin") si = p[1].toLongOrNull()?.times(4096)
            if (p[0] == "pswpout") so = p[1].toLongOrNull()?.times(4096)
        }
        return MemData(info, swaps, zs, algo, orig, compr, vm, si, so)
    }
}

object DeviceInfo {
    /** (label resource, value) pairs for the "This phone" card. */
    @Suppress("DEPRECATION")
    fun basics(ctx: Context): List<Pair<Int, String>> {
        val chip = if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL.isNotBlank() && Build.SOC_MODEL != "unknown")
            "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
        val mo = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mo)
        val hz = try { (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.refreshRate } catch (_: Exception) { 0f }
        return listOf(
            R.string.dev_model to "${Build.MANUFACTURER} ${Build.MODEL}",
            R.string.dev_chip to chip,
            R.string.dev_android to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            R.string.dev_cores to Runtime.getRuntime().availableProcessors().toString(),
            R.string.dev_ram to "%.1f GB".format(mo.totalMem / 1073741824.0),
            R.string.dev_refresh to "%.0f Hz".format(hz),
            R.string.dev_kernel to (System.getProperty("os.version") ?: "--")
        )
    }

    /** (label resource, status) where status: 0 works, 1 needs Shizuku/Root, 2 not supported. */
    fun probe(ctx: Context): List<Pair<Int, Int>> {
        val ok = Sampler(ctx.applicationContext).probe()
        val basic = Access.level == Level.BASIC
        val local = setOf("ram", "power")
        fun st(k: String) = if (ok[k] == true) 0 else if (basic && k !in local) 1 else 2
        return listOf(
            R.string.cap_cpu_load to st("cpu_load"), R.string.cap_cpu_freq to st("cpu_freq"),
            R.string.cap_ram to st("ram"), R.string.cap_gpu_load to st("gpu_load"),
            R.string.cap_gpu_freq to st("gpu_freq"), R.string.cap_temp to st("temp"),
            R.string.cap_power to st("power"), R.string.cap_apps to st("apps"),
            R.string.cap_fps to st("fps"), R.string.cap_threads to st("threads")
        )
    }
}
