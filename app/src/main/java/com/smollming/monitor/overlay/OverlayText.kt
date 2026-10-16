package com.smollming.monitor.overlay

import android.content.Context
import com.smollming.monitor.R
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.data.Snapshot

private fun f0(v: Float?) = v?.let { "%.0f".format(it) } ?: "--"
private const val DOT = " \u00B7 "

/** Text of the load panel. Plain words, no abbreviations. Also used by the preview card in the Floating tab. */
fun loadPanelText(ctx: Context, s: Snapshot, withFps: Boolean = true): String {
    val l = ArrayList<String>()
    if (withFps) l.add(ctx.getString(R.string.ov_fps) + " " + f0(s.fps))
    if (Prefs.showCpu) {
        val mhz = s.clusters.maxOfOrNull { it.freqMhz ?: 0 }?.takeIf { it > 0 }
        l.add(ctx.getString(R.string.ov_cpu) + " " + f0(s.cpuPct) + "%" + (mhz?.let { DOT + it + " MHz" } ?: ""))
    }
    if (Prefs.showGpu) {
        val v = if (s.gpuPct != null) f0(s.gpuPct) + "%" + (s.gpuMhz?.let { DOT + it + " MHz" } ?: "")
        else (s.gpuMhz?.let { "$it MHz" } ?: "--")
        l.add(ctx.getString(R.string.ov_gpu) + " " + v)
    }
    if (Prefs.showRam) l.add(ctx.getString(R.string.ov_mem) + " %.1f GB".format(s.ramUsedMb / 1024f))
    if (Prefs.showPower) l.add(ctx.getString(R.string.ov_power) + " " + (s.powerW?.let { "%.1f".format(it) } ?: "--") + " W")
    if (Prefs.showTemp) l.add(ctx.getString(R.string.ov_temp) + " " + f0(s.socTempC ?: s.battTempC) + "\u00B0C")
    return if (l.isEmpty()) "--" else l.joinToString("\n")
}

/**
 * Compact centered card: same numbers, two per line, first column padded so the
 * block looks straight. Used by the floating overlay (the long list stays for
 * the in-app preview card).
 */
fun loadPanelCompact(ctx: Context, s: Snapshot): String {
    val l = ArrayList<String>()
    val fps = s.fps?.let { "%.0f".format(it) } ?: "--"
    l.add(ctx.getString(R.string.ov_fps) + " " + fps)
    if (Prefs.showCpu) l.add(ctx.getString(R.string.ov_cpu) + " " + f0(s.cpuPct) + "%")
    if (Prefs.showGpu) l.add(ctx.getString(R.string.ov_gpu) + " " + (s.gpuPct?.let { f0(it) + "%" } ?: "--"))
    if (Prefs.showRam) l.add(ctx.getString(R.string.ov_mem) + " %.1f GB".format(s.ramUsedMb / 1024f))
    if (Prefs.showPower) l.add(ctx.getString(R.string.ov_power) + " " + (s.powerW?.let { "%.1f".format(it) } ?: "--") + " W")
    if (Prefs.showTemp) l.add(ctx.getString(R.string.ov_temp) + " " + f0(s.socTempC ?: s.battTempC) + "\u00B0C")
    if (l.isEmpty()) return "--"
    val w = l.maxOf { it.length }
    val sb = StringBuilder()
    var i = 0
    while (i < l.size) {
        val a = l[i].padEnd(w)
        val b = if (i + 1 < l.size) l[i + 1] else ""
        sb.append(a).append("   ").append(b).append('\n')
        i += 2
    }
    return sb.toString().trimEnd()
}

/** Busiest threads of the app in front. */
fun threadPanelText(ctx: Context, s: Snapshot): String {
    val sb = StringBuilder(ctx.getString(R.string.ov_threads)).append(DOT).append(s.fgLabel ?: "--")
    if (s.threads.isEmpty()) sb.append("\n--")
    val core = ctx.getString(R.string.ov_core)
    for (t in s.threads) sb.append('\n').append("%-14s %3.0f%%  %s %d".format(t.name.take(14), t.cpuPct, core, t.core))
    return sb.toString()
}
