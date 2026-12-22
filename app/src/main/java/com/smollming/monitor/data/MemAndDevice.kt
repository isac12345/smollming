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

class BatteryData(
    val health: Int?, val tech: String?, val cycles: Int?, val fullMah: Int?, val designMah: Int?
)

/** Battery details that do not change every second. Read-only; every field is null when the phone does not say. */
object BatteryReader {
    /** A phone that reports more charge cycles than this is not telling the truth (one phone said 153746): shown as N/A. */
    private const val SANE_CYCLES = 5000

    fun read(ctx: Context): BatteryData {
        val bi = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val health = bi?.getIntExtra(android.os.BatteryManager.EXTRA_HEALTH, 0)?.takeIf { it > 1 }
        val tech = bi?.getStringExtra(android.os.BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() }
        var cycles: Int? = null
        if (Build.VERSION.SDK_INT >= 34) {
            cycles = bi?.getIntExtra(android.os.BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it in 0..SANE_CYCLES }
        }
        val sec = parseSections(Access.session().exec(Scripts.battery, 3000) ?: "")
        val kv = sec["BATT"].orEmpty().mapNotNull { l ->
            val p = l.trim().split(' ')
            if (p.size == 2) p[0] to p[1] else null
        }.toMap()
        if (cycles == null) cycles = kv["cycle_count"]?.toIntOrNull()?.takeIf { it in 0..SANE_CYCLES }
        // The kernel reports micro-amp-hours; a few phones already give milli-amp-hours.
        fun mah(k: String): Int? = kv[k]?.toLongOrNull()?.takeIf { it > 0 }?.let { if (it >= 100_000) (it / 1000).toInt() else it.toInt() }
        return BatteryData(health, tech, cycles, mah("charge_full"), mah("charge_full_design"))
    }
}

object DeviceInfo {
    /** More facts about this phone, for the "Phone specs" screen. A fact the phone does not give is left out. */
    @Suppress("DEPRECATION")
    fun specs(ctx: Context): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        out.add(R.string.specs_device to Build.DEVICE)
        out.add(R.string.specs_board to Build.BOARD)
        out.add(R.string.specs_abi to (Build.SUPPORTED_ABIS.firstOrNull() ?: "N/A"))
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SECURITY_PATCH.isNotBlank()) out.add(R.string.specs_security to Build.VERSION.SECURITY_PATCH)
        try {
            val st = android.os.StatFs(android.os.Environment.getDataDirectory().path)
            out.add(R.string.specs_storage to "%.0f / %.0f GB".format((st.totalBytes - st.availableBytes) / 1e9, st.totalBytes / 1e9))
        } catch (_: Exception) {}
        try {
            val d = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
            val m = android.util.DisplayMetrics(); d.getRealMetrics(m)
            out.add(R.string.specs_resolution to "${m.widthPixels} x ${m.heightPixels}")
            out.add(R.string.specs_density to "${m.densityDpi} dpi")
            val modes = d.supportedModes.map { Math.round(it.refreshRate) }.distinct().sortedDescending()
            if (modes.isNotEmpty()) out.add(R.string.specs_modes to modes.joinToString(" / ") { "$it Hz" })
        } catch (_: Exception) {}
        return out
    }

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
            R.string.dev_kernel to (System.getProperty("os.version") ?: "N/A")
        )
    }

    /** (label resource, status) where status: 0 works, 1 needs Shizuku/Root, 2 not supported, 3 speed only. */
    fun probe(ctx: Context): List<Pair<Int, Int>> {
        val ok = Sampler(ctx.applicationContext).probe()
        val basic = Access.level == Level.BASIC
        fun st(k: String, local: Boolean = false) = if (ok[k] == true) 0 else if (basic && !local) 1 else 2
        val gpu = when {
            ok["gpu_load"] == true && ok["gpu_freq"] == true -> 0
            ok["gpu_freq"] == true -> 3
            else -> st("gpu_freq")
        }
        return listOf(
            R.string.cap_mem_batt to st("mem", true), R.string.cap_cpu to st("cpu"),
            R.string.cap_gpu to gpu, R.string.cap_temp to st("temp"),
            R.string.cap_apps to st("apps"), R.string.cap_fps to st("fps"),
            R.string.cap_sensors to st("sensors"), R.string.cap_batt_detail to st("batt_detail", true),
            R.string.cap_net to st("net", true), R.string.cap_refresh to st("refresh", true)
        )
    }
}
