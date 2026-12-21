package com.smollming.monitor.overlay

import android.content.Context
import com.smollming.monitor.R
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.data.Snapshot
import java.util.Locale

private const val DOT = " \u00B7 "

private fun n0(v: Float): String = Math.round(v).toString()
private fun n1(v: Float): String = String.format(Locale.US, "%.1f", v)

/** FPS text for the panel. Null when there is no real reading, so the panel never shows a made-up number. */
fun fpsText(s: Snapshot): String? = s.fps?.takeIf { it.isFinite() && it >= 0f }?.let { n0(it) }

/** Default order of the info panel groups. "fps" is the group of frame time, lows and average. */
val PANEL_KEYS = listOf("fps", "cpu", "gpu", "ram", "pwr", "tmp", "batt", "cur", "volt", "net", "hz")

/** The saved order with every known key present exactly once (keys added by a newer version go last). */
fun panelOrder(): List<String> {
    val saved = Prefs.ovOrder.split(',').map { it.trim() }.filter { it in PANEL_KEYS }.distinct()
    return saved + PANEL_KEYS.filter { it !in saved }
}

fun panelKeyOn(k: String): Boolean = when (k) {
    "fps" -> Prefs.showFps; "cpu" -> Prefs.showCpu; "gpu" -> Prefs.showGpu; "ram" -> Prefs.showRam
    "pwr" -> Prefs.showPower; "tmp" -> Prefs.showTemp; "batt" -> Prefs.showBatt; "cur" -> Prefs.showCurrent
    "volt" -> Prefs.showVoltage; "net" -> Prefs.showNet; "hz" -> Prefs.showHz; else -> false
}

fun setPanelKey(k: String, on: Boolean) {
    when (k) {
        "fps" -> Prefs.showFps = on; "cpu" -> Prefs.showCpu = on; "gpu" -> Prefs.showGpu = on; "ram" -> Prefs.showRam = on
        "pwr" -> Prefs.showPower = on; "tmp" -> Prefs.showTemp = on; "batt" -> Prefs.showBatt = on; "cur" -> Prefs.showCurrent = on
        "volt" -> Prefs.showVoltage = on; "net" -> Prefs.showNet = on; "hz" -> Prefs.showHz = on
    }
}

/** Accent colours of the panel. */
fun accentColor(name: String): Int = when (name) {
    "blue" -> 0xFF4C9AFF.toInt(); "green" -> 0xFF3DDC97.toInt(); "amber" -> 0xFFFFB020.toInt()
    "cyan" -> 0xFF22D3EE.toInt(); "purple" -> 0xFFA78BFA.toInt(); else -> 0xFFEF6A7E.toInt()
}

private fun rate(bps: Long): String = when {
    bps >= 1_048_576L -> String.format(Locale.US, "%.1fM", bps / 1_048_576f)
    bps >= 1024L -> String.format(Locale.US, "%dK", bps / 1024L)
    else -> "${bps}B"
}

/**
 * Rows of the info panel, shared by every panel style and by the preview in the Floating tab, in the
 * order the user chose. A row without any real data is left out instead of showing a placeholder.
 */
fun panelRows(ctx: Context, s: Snapshot): List<PRow> {
    val out = ArrayList<PRow>(12)
    for (k in panelOrder()) {
        if (!panelKeyOn(k)) continue
        when (k) {
            // Real-frame numbers from the Rust daemon. A value that was not measured is left out, never shown as 0.
            "fps" -> {
                s.frameMs?.takeIf { it > 0f && it.isFinite() }?.let {
                    out.add(PRow("ft", ctx.getString(R.string.ov_frametime), n1(it) + " ms", n1(it), (it / 33.3f * 100f).coerceIn(0f, 100f)))
                }
                s.fpsLow1?.let { out.add(PRow("l1", ctx.getString(R.string.ov_low1), n0(it) + " FPS", n0(it), (it / 120f * 100f).coerceIn(0f, 100f))) }
                s.fpsLow01?.let { out.add(PRow("l01", ctx.getString(R.string.ov_low01), n0(it) + " FPS", n0(it), (it / 120f * 100f).coerceIn(0f, 100f))) }
                s.fpsAvg?.let { out.add(PRow("avg", ctx.getString(R.string.ov_avg), n0(it) + " FPS", n0(it), (it / 120f * 100f).coerceIn(0f, 100f))) }
            }
            "hz" -> s.refreshHz?.let { out.add(PRow("hz", ctx.getString(R.string.ov_hz), n0(it) + " Hz", n0(it), -1f)) }
            "cpu" -> {
                val mhz = s.clusters.maxOfOrNull { it.freqMhz ?: 0 }?.takeIf { it > 0 }
                val p = s.cpuPct
                val label = ctx.getString(R.string.ov_cpu)
                if (p != null) out.add(PRow("cpu", label, n0(p) + "%" + (mhz?.let { DOT + it + " MHz" } ?: ""), n0(p) + "%", p))
                else if (mhz != null) out.add(PRow("cpu", label, "$mhz MHz", mhz.toString(), -1f))
            }
            "gpu" -> {
                val p = s.gpuPct
                val mhz = s.gpuMhz
                val label = ctx.getString(R.string.ov_gpu)
                val est = if (s.gpuEstimated) "~" else ""
                if (p != null) out.add(PRow("gpu", label, est + n0(p) + "%" + (mhz?.let { DOT + it + " MHz" } ?: ""), est + n0(p) + "%", p))
                else if (mhz != null) out.add(PRow("gpu", label, "$mhz MHz", mhz.toString(), -1f))
            }
            "ram" -> if (s.ramTotalMb > 0) {
                val pct = (s.ramUsedMb * 100f / s.ramTotalMb).coerceIn(0f, 100f)
                out.add(PRow("ram", ctx.getString(R.string.ov_mem), n1(s.ramUsedMb / 1024f) + " GB", n1(s.ramUsedMb / 1024f), pct))
            }
            "pwr" -> s.powerW?.let { out.add(PRow("pwr", ctx.getString(R.string.ov_power), n1(it) + " W", n1(it) + "W", (it / 8f * 100f).coerceIn(0f, 100f))) }
            "tmp" -> (s.socTempC ?: s.battTempC)?.let {
                out.add(PRow("tmp", ctx.getString(R.string.ov_temp), n0(it) + " \u00B0C", n0(it) + "\u00B0", (it / 90f * 100f).coerceIn(0f, 100f)))
            }
            "batt" -> out.add(PRow("batt", ctx.getString(R.string.ov_batt), s.battPct.toString() + "%", s.battPct.toString() + "%", s.battPct.toFloat()))
            "cur" -> s.battCurrentMa?.let { out.add(PRow("cur", ctx.getString(R.string.ov_current), n0(it) + " mA", n0(it), -1f)) }
            "volt" -> s.battVoltageV?.let { out.add(PRow("volt", ctx.getString(R.string.ov_voltage), String.format(Locale.US, "%.2f V", it), String.format(Locale.US, "%.2f", it), -1f)) }
            "net" -> {
                val d = s.netRxBps; val u = s.netTxBps
                val t = listOfNotNull(d?.let { "D " + rate(it) }, u?.let { "U " + rate(it) }).joinToString(" ")
                if (t.isNotEmpty()) out.add(PRow("net", ctx.getString(R.string.ov_net), t, t, -1f))
            }
        }
    }
    return out
}

/** Every temperature sensor, hottest first. The panel keeps to the first [max] lines. */
fun tempPanelText(ctx: Context, s: Snapshot, max: Int = 10): String {
    val sb = StringBuilder(ctx.getString(R.string.temp_title))
    for (t in s.sensors.take(max)) sb.append('\n').append(String.format(Locale.US, "%-16s %5.1f C", t.name.take(16), t.tempC))
    return sb.toString()
}

/** Busiest apps, from the process list. Only read while this panel is on. */
fun procPanelText(ctx: Context, s: Snapshot, max: Int = 6): String {
    val sb = StringBuilder(ctx.getString(R.string.ov_procs))
    for (p in s.procs.take(max)) sb.append('\n').append(String.format(Locale.US, "%-16s %3.0f%%", p.name.take(16), p.cpuPct))
    return sb.toString()
}

/** Busiest threads of the app in front. */
fun threadPanelText(ctx: Context, s: Snapshot): String {
    val sb = StringBuilder(ctx.getString(R.string.ov_threads))
    s.fgLabel?.let { sb.append(DOT).append(it) }
    val core = ctx.getString(R.string.ov_core)
    for (t in s.threads) sb.append('\n').append(String.format(Locale.US, "%-14s %3.0f%%  %s %d", t.name.take(14), t.cpuPct, core, t.core))
    return sb.toString()
}
