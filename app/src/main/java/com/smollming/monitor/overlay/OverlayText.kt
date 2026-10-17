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

/**
 * Rows of the info panel, shared by every panel style and by the preview in the Floating tab.
 * A row without any real data is left out instead of showing a placeholder.
 */
fun panelRows(ctx: Context, s: Snapshot): List<PRow> {
    val out = ArrayList<PRow>(5)
    if (Prefs.showCpu) {
        val mhz = s.clusters.maxOfOrNull { it.freqMhz ?: 0 }?.takeIf { it > 0 }
        val p = s.cpuPct
        val label = ctx.getString(R.string.ov_cpu)
        if (p != null) out.add(PRow("cpu", label, n0(p) + "%" + (mhz?.let { DOT + it + " MHz" } ?: ""), n0(p) + "%", p))
        else if (mhz != null) out.add(PRow("cpu", label, "$mhz MHz", mhz.toString(), -1f))
    }
    if (Prefs.showGpu) {
        val p = s.gpuPct
        val mhz = s.gpuMhz
        val label = ctx.getString(R.string.ov_gpu)
        val est = if (s.gpuEstimated) "~" else ""
        if (p != null) out.add(PRow("gpu", label, est + n0(p) + "%" + (mhz?.let { DOT + it + " MHz" } ?: ""), est + n0(p) + "%", p))
        else if (mhz != null) out.add(PRow("gpu", label, "$mhz MHz", mhz.toString(), -1f))
    }
    if (Prefs.showRam && s.ramTotalMb > 0) {
        val pct = (s.ramUsedMb * 100f / s.ramTotalMb).coerceIn(0f, 100f)
        out.add(PRow("ram", ctx.getString(R.string.ov_mem), n1(s.ramUsedMb / 1024f) + " GB", n1(s.ramUsedMb / 1024f), pct))
    }
    if (Prefs.showPower) {
        s.powerW?.let { out.add(PRow("pwr", ctx.getString(R.string.ov_power), n1(it) + " W", n1(it) + "W", (it / 8f * 100f).coerceIn(0f, 100f))) }
    }
    if (Prefs.showTemp) {
        (s.socTempC ?: s.battTempC)?.let {
            out.add(PRow("tmp", ctx.getString(R.string.ov_temp), n0(it) + " \u00B0C", n0(it) + "\u00B0", (it / 90f * 100f).coerceIn(0f, 100f)))
        }
    }
    return out
}

/** Busiest threads of the app in front. */
fun threadPanelText(ctx: Context, s: Snapshot): String {
    val sb = StringBuilder(ctx.getString(R.string.ov_threads))
    s.fgLabel?.let { sb.append(DOT).append(it) }
    val core = ctx.getString(R.string.ov_core)
    for (t in s.threads) sb.append('\n').append(String.format(Locale.US, "%-14s %3.0f%%  %s %d", t.name.take(14), t.cpuPct, core, t.core))
    return sb.toString()
}
