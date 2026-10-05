package com.smollming.monitor.overlay

import com.smollming.monitor.core.Prefs
import com.smollming.monitor.data.Snapshot

private fun f0(v: Float?) = v?.let { "%.0f".format(it) } ?: "--"

/** Text of the load panel. Also used by the preview card in the Floating tab. */
fun loadPanelText(s: Snapshot): String {
    val l = ArrayList<String>()
    if (Prefs.showFps) l.add("FPS " + f0(s.fps) + (s.frameMs?.let { " (%.1f ms)".format(it) } ?: ""))
    if (Prefs.showCpu) {
        val mhz = s.clusters.maxOfOrNull { it.freqMhz ?: 0 }?.takeIf { it > 0 }
        l.add("CPU " + f0(s.cpuPct) + "%" + (mhz?.let { " $it MHz" } ?: ""))
    }
    if (Prefs.showGpu) {
        l.add(if (s.gpuPct != null) "GPU " + f0(s.gpuPct) + "%" + (s.gpuMhz?.let { " $it MHz" } ?: "")
        else "GPU " + (s.gpuMhz?.let { "$it MHz" } ?: "--"))
    }
    if (Prefs.showRam) l.add("RAM %.1f/%.1f GB".format(s.ramUsedMb / 1024f, s.ramTotalMb / 1024f))
    if (Prefs.showPower) l.add("PWR " + (s.powerW?.let { "%.1f".format(it) } ?: "--") + " W")
    if (Prefs.showTemp) l.add("TEMP " + f0(s.socTempC ?: s.battTempC) + " C")
    return if (l.isEmpty()) "--" else l.joinToString("\n")
}
