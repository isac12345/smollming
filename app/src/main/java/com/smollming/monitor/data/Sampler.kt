package com.smollming.monitor.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.smollming.monitor.access.Access
import com.smollming.monitor.access.Level
import com.smollming.monitor.access.ShellSession
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.core.appLabel
import com.smollming.monitor.core.parseSections
import com.smollming.monitor.core.rangeStr
import kotlin.math.abs

private class Cluster(val cores: List<Int>, val maxKhz: Int)
private class FpsRes(val fps: Float, val frameMs: Float?, val jank: Int)
private class StatRec(val pid: Int, val comm: String, val ppid: Int, val ticks: Long, val core: Int)

/**
 * Reads one snapshot of the phone. Everything is READ-ONLY: files under /proc and /sys,
 * `dumpsys` output and battery APIs. Nothing is ever written.
 */
class Sampler(private val ctx: Context) {
    private val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    private var clusters: List<Cluster> = emptyList()
    private var topoLevel: Level? = null
    private var prevStat = HashMap<String, LongArray>()
    private var prevProc = HashMap<Int, Long>()
    private var prevProcNs = 0L
    private var prevThr = HashMap<Int, Long>()
    private var prevThrNs = 0L
    private var prevThrPid = -1
    private val nameCache = HashMap<Int, String>()
    private val labelCache = HashMap<String, String>()
    private var fgPkg: String? = null
    private var fgPid = -1
    private val layerCache = HashMap<String, String>()
    private val lastTs = HashMap<String, Long>()
    private val gfx = HashMap<String, LongArray>()
    private var lastSoc: Float? = null

    fun sample(n: Needs, tick: Int): Snapshot {
        val ses = Access.session()
        val lvl = Access.level
        if (clusters.isEmpty() || topoLevel != lvl) loadTopology(ses, lvl)
        val nowNs = System.nanoTime()

        val script = StringBuilder(Scripts.base)
        if (tick % 3 == 0) script.append('\n').append(Scripts.therm)
        if (n.procs) script.append('\n').append(Scripts.procs)
        val sec = parseSections(ses.exec(script.toString(), 6000) ?: "")

        // ---- CPU load (needs /proc/stat) and speed
        val cur = HashMap<String, LongArray>()
        for (l in sec["STAT"].orEmpty()) {
            val p = l.trim().split(WS)
            if (p.size < 5 || !p[0].startsWith("cpu")) continue
            val v = p.drop(1).mapNotNull { it.toLongOrNull() }
            if (v.size < 4) continue
            val total = v.take(8).sum()
            val idle = v[3] + (v.getOrNull(4) ?: 0L)
            cur[p[0]] = longArrayOf(total - idle, total)
        }
        fun load(k: String): Float? {
            val a = cur[k] ?: return null
            val b = prevStat[k] ?: return null
            val dt = a[1] - b[1]
            return if (dt <= 0) null else ((a[0] - b[0]).toFloat() / dt * 100f).coerceIn(0f, 100f)
        }
        val statOk = cur.isNotEmpty()
        val freqs = HashMap<Int, Int>()
        for (l in sec["FREQ"].orEmpty()) {
            val m = FREQ_RE.find(l) ?: continue
            val v = l.trim().substringAfterLast(' ').toIntOrNull() ?: continue
            freqs[m.groupValues[1].toInt()] = v
        }
        var est = false
        val cl = clusters.mapIndexed { i, c ->
            val fk = c.cores.mapNotNull { freqs[it] }
            var ld: Float? = null
            if (statOk) {
                ld = c.cores.mapNotNull { load("cpu$it") }.takeIf { it.isNotEmpty() }?.average()?.toFloat()
            } else if (fk.isNotEmpty() && c.maxKhz > 0) {
                ld = (fk.average() / c.maxKhz * 100).toFloat().coerceIn(0f, 100f); est = true
            }
            ClusterLoad(i, rangeStr(c.cores), ld, fk.maxOrNull()?.div(1000))
        }
        val cpuTotal: Float? = if (statOk) load("cpu") else {
            val l = cl.mapNotNull { it.loadPct }
            if (l.isEmpty()) null else l.average().toFloat()
        }
        prevStat = cur

        // ---- Memory
        val mi = HashMap<String, Long>()
        for (l in sec["MEM"].orEmpty()) {
            val i = l.indexOf(':'); if (i < 0) continue
            mi[l.substring(0, i)] = l.substring(i + 1).trim().substringBefore(' ').toLongOrNull() ?: 0L
        }
        var tot = (mi["MemTotal"] ?: 0L) / 1024
        val avail = mi["MemAvailable"] ?: ((mi["MemFree"] ?: 0L) + (mi["Cached"] ?: 0L) + (mi["Buffers"] ?: 0L))
        var used = tot - avail / 1024
        if (tot <= 0L) {
            val mo = ActivityManager.MemoryInfo(); am.getMemoryInfo(mo)
            tot = mo.totalMem / 1048576; used = tot - mo.availMem / 1048576
        }
        val swapTot = (mi["SwapTotal"] ?: 0L) / 1024
        val swapUsed = swapTot - (mi["SwapFree"] ?: 0L) / 1024

        // ---- GPU
        var gpuPct: Float? = null; var gpuMhz: Int? = null; var busy: Float? = null
        for (l in sec["GPU"].orEmpty()) {
            val p = l.trim().split(WS)
            if (p.size < 2) continue
            val v = p[1].toLongOrNull() ?: continue
            when (p[0]) {
                "LOAD" -> if (gpuPct == null) gpuPct = v.toFloat().coerceIn(0f, 100f)
                "FREQ" -> if (gpuMhz == null) gpuMhz = hzToMhz(v)
                "BUSY" -> { val t = p.getOrNull(2)?.toLongOrNull() ?: 0L; if (t > 0) busy = (v.toFloat() / t * 100f).coerceIn(0f, 100f) }
            }
        }
        if (gpuPct == null) gpuPct = busy

        // ---- Temperature
        if (tick % 3 == 0) lastSoc = parseTherm(sec["THERM"].orEmpty())

        // ---- Battery
        val bi = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val scale = (bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val pct = (bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0) * 100 / scale
        val bt = bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val battTemp = if (bt == null || bt == Int.MIN_VALUE) null else bt / 10f
        val status = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        // ---- Front app, FPS, threads (need Shizuku or Root)
        var fps: Float? = null; var frameMs: Float? = null; var jank: Int? = null
        var threads: List<ThreadLoad> = emptyList()
        if ((n.fps || n.threads) && lvl != Level.BASIC) {
            if (tick % 10 == 0) fgPid = -1
            if (tick % 2 == 0 || fgPkg == null) detectFg(ses)
            val pkg = fgPkg
            if (n.fps && pkg != null && pkg != ctx.packageName) {
                sampleFps(ses, pkg, nowNs)?.let { fps = it.fps; frameMs = it.frameMs; jank = it.jank }
            }
            if (n.threads && pkg != null && pkg != ctx.packageName && fgPid > 0) {
                threads = sampleThreads(ses, fgPid, nowNs)
            }
        }
        val procs = if (n.procs) parseProcs(sec["PROCS"].orEmpty(), nowNs, ses) else emptyList()
        val fg = if (lvl != Level.BASIC) fgPkg else null

        return Snapshot(
            cpuPct = cpuTotal, cpuEstimated = est, clusters = cl,
            ramUsedMb = used.toInt(), ramTotalMb = tot.toInt(), swapUsedMb = swapUsed.toInt(), swapTotalMb = swapTot.toInt(),
            gpuPct = gpuPct, gpuMhz = gpuMhz,
            powerW = power(bi), charging = charging, battPct = pct, battTempC = battTemp, socTempC = lastSoc,
            fps = fps, frameMs = frameMs, jank = jank, fgPackage = fg, fgLabel = fg?.let { labelFor(it) },
            procs = procs, threads = threads
        )
    }

    /** Which features work on this phone, used by the "This phone" screen. */
    fun probe(): Map<String, Boolean> {
        val ses = Access.session()
        sample(Needs(procs = true), 0)
        Thread.sleep(700)
        val b = sample(Needs(procs = true), 3)
        if (Access.level != Level.BASIC) detectFg(ses)
        val sf = Access.level != Level.BASIC && (ses.exec("dumpsys SurfaceFlinger --list | head -n 2") ?: "").isNotBlank()
        return mapOf(
            "cpu_load" to (b.cpuPct != null && !b.cpuEstimated),
            "cpu_freq" to b.clusters.any { it.freqMhz != null },
            "ram" to (b.ramTotalMb > 0),
            "gpu_load" to (b.gpuPct != null),
            "gpu_freq" to (b.gpuMhz != null),
            "temp" to (b.socTempC != null),
            "power" to (b.powerW != null),
            "apps" to b.procs.isNotEmpty(),
            "fps" to (fgPkg != null && sf),
            "threads" to (fgPkg != null && fgPid > 0)
        )
    }

    // ------------------------------------------------------------------ helpers

    private fun loadTopology(ses: ShellSession, lvl: Level) {
        val rows = ArrayList<Pair<Int, Int>>()
        for (l in (ses.exec(Scripts.topo) ?: "").lineSequence()) {
            val p = l.trim().split(WS)
            val id = p.getOrNull(0)?.removePrefix("cpu")?.toIntOrNull() ?: continue
            rows.add(id to (p.getOrNull(1)?.toIntOrNull() ?: 0))
        }
        if (rows.isEmpty()) {
            val n = Runtime.getRuntime().availableProcessors()
            clusters = listOf(Cluster((0 until n).toList(), 0))
        } else {
            clusters = rows.groupBy({ it.second }, { it.first }).entries
                .sortedBy { it.key }.map { Cluster(it.value.sorted(), it.key) }
        }
        topoLevel = lvl
    }

    private fun hzToMhz(v: Long): Int = when {
        v >= 10_000_000L -> (v / 1_000_000L).toInt()
        v >= 10_000L -> (v / 1000L).toInt()
        else -> v.toInt()
    }

    private fun parseTherm(lines: List<String>): Float? {
        var best: Float? = null
        for (l in lines) {
            val i = l.lastIndexOf(' '); if (i <= 0) continue
            val type = l.substring(0, i).lowercase()
            val raw = l.substring(i + 1).toLongOrNull() ?: continue
            if (!HOT.any { type.contains(it) }) continue
            val c = if (abs(raw) >= 1000) raw / 1000f else raw.toFloat()
            if (c in 15f..120f && (best == null || c > best)) best = c
        }
        return best
    }

    private fun power(bi: Intent?): Float? {
        val raw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (raw == Int.MIN_VALUE) return null
        val mv = bi?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        if (mv <= 0) return null
        val micro = when (Prefs.calUnit) {
            "ma" -> raw * 1000L
            "ua" -> raw.toLong()
            else -> if (abs(raw) < 20000) raw * 1000L else raw.toLong()
        }
        return (abs(micro) / 1e6 * (mv / 1000.0) * (Prefs.calMult / 100.0) * (if (Prefs.calDual) 2 else 1)).toFloat()
    }

    private fun labelFor(pkg: String): String = labelCache.getOrPut(pkg) { appLabel(ctx, pkg) }

    private fun statLine(l: String): StatRec? {
        val i = l.lastIndexOf(") "); val j = l.indexOf(" (")
        if (i < 0 || j < 0) return null
        val pid = l.substring(0, j).toIntOrNull() ?: return null
        val t = l.substring(i + 2).split(' ')
        if (t.size < 37) return null
        return StatRec(
            pid, l.substring(j + 2, i), t[1].toIntOrNull() ?: 0,
            (t[11].toLongOrNull() ?: 0L) + (t[12].toLongOrNull() ?: 0L), t[36].toIntOrNull() ?: -1
        )
    }

    private fun parseProcs(lines: List<String>, nowNs: Long, ses: ShellSession): List<ProcLoad> {
        val cur = HashMap<Int, Long>(); val comm = HashMap<Int, String>()
        for (l in lines) {
            val r = statLine(l) ?: continue
            if (r.ppid == 2 || r.pid == 2) continue   // skip kernel threads
            cur[r.pid] = r.ticks; comm[r.pid] = r.comm
        }
        val dt = (nowNs - prevProcNs) / 1e9
        val out = ArrayList<ProcLoad>()
        if (prevProcNs > 0 && dt > 0.2) {
            for ((pid, t) in cur) {
                val p = prevProc[pid] ?: continue
                val d = t - p
                if (d > 0) out.add(ProcLoad(pid, comm[pid] ?: "", (d / dt).toFloat()))
            }
        }
        prevProc = cur; prevProcNs = nowNs
        val top = out.sortedByDescending { it.cpuPct }.take(5)
        resolveNames(top.map { it.pid }, ses)
        return top.map { it.copy(name = nameCache[it.pid] ?: it.name) }
    }

    private fun resolveNames(pids: List<Int>, ses: ShellSession) {
        val need = pids.filter { it !in nameCache }
        if (need.isEmpty()) return
        val out = ses.exec(Scripts.cmdline.replace("@PIDS@", need.joinToString(" "))) ?: return
        for (l in out.lineSequence()) {
            val sp = l.indexOf(' '); if (sp < 0) continue
            val pid = l.substring(0, sp).toIntOrNull() ?: continue
            val raw = l.substring(sp + 1).trim().substringBefore(' ').substringAfterLast('/')
            if (raw.isNotEmpty()) nameCache[pid] = appLabel(ctx, raw.substringBefore(':'))
        }
        if (nameCache.size > 600) nameCache.clear()
    }

    private fun detectFg(ses: ShellSession) {
        val out = ses.exec("dumpsys activity activities | grep -m1 -E 'topResumedActivity=|mResumedActivity:|ResumedActivity:'") ?: return
        val pkg = FG_RE.find(out)?.groupValues?.get(1)
        if (pkg != fgPkg) { fgPkg = pkg; fgPid = -1 }
        if (pkg != null && fgPid < 0) fgPid = ses.exec("pidof -s $pkg")?.trim()?.toIntOrNull() ?: -1
    }

    private fun sampleFps(ses: ShellSession, pkg: String, nowNs: Long): FpsRes? {
        var layer = layerCache[pkg]
        if (layer == null) {
            layer = pickLayer((ses.exec("dumpsys SurfaceFlinger --list | grep -F '$pkg'") ?: "").lines())
            if (layer != null) layerCache[pkg] = layer
        }
        if (layer != null) {
            val out = ses.exec("dumpsys SurfaceFlinger --latency '${layer.replace("'", "'\\''")}'")
            val r = out?.let { parseLatency(pkg, it) }
            if (r != null) return r
            layerCache.remove(pkg)
        }
        return gfxFps(ses, pkg, nowNs)
    }

    private fun pickLayer(lines: List<String>): String? {
        val c = lines.map { it.trim() }.filter {
            it.isNotEmpty() && !it.startsWith("Background for") && !it.startsWith("Bounds for") && !it.startsWith("Dim ")
        }
        return c.firstOrNull { it.contains("SurfaceView") && it.contains("BLAST") }
            ?: c.firstOrNull { it.startsWith("SurfaceView") }
            ?: c.firstOrNull { it.contains("BLAST") }
            ?: c.lastOrNull()
    }

    private fun parseLatency(pkg: String, out: String): FpsRes? {
        val ts = out.lineSequence().drop(1).mapNotNull {
            val p = it.trim().split(WS)
            if (p.size >= 3) p[1].toLongOrNull() else null
        }.filter { it > 0 && it != Long.MAX_VALUE }.sorted().toList()
        if (ts.size < 3) return null
        val last = ts.last()
        val same = lastTs[pkg] == last
        lastTs[pkg] = last
        if (same) return FpsRes(0f, null, 0)
        val win = ts.filter { it >= last - 1_000_000_000L }
        if (win.size < 2) return null
        val span = (win.last() - win.first()).toDouble()
        if (span <= 0) return null
        val d = win.zipWithNext { a, b -> b - a }
        val med = d.sorted()[d.size / 2]
        return FpsRes(((win.size - 1) * 1e9 / span).toFloat(), (d.average() / 1e6).toFloat(), d.count { it > med * 2 })
    }

    // Fallback for normal (HWUI) apps: count rendered frames reported by gfxinfo.
    private fun gfxFps(ses: ShellSession, pkg: String, nowNs: Long): FpsRes? {
        val out = ses.exec("dumpsys gfxinfo $pkg | grep -E 'Total frames rendered|Janky frames'") ?: return null
        val frames = Regex("Total frames rendered:\\s*(\\d+)").find(out)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val jk = Regex("Janky frames:\\s*(\\d+)").find(out)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val p = gfx[pkg]
        gfx[pkg] = longArrayOf(frames, jk, nowNs)
        if (p == null) return null
        val dt = (nowNs - p[2]) / 1e9
        if (dt <= 0.2) return null
        val f = ((frames - p[0]) / dt).toFloat().coerceAtLeast(0f)
        return FpsRes(f, if (f > 0) 1000f / f else null, (jk - p[1]).toInt().coerceAtLeast(0))
    }

    private fun sampleThreads(ses: ShellSession, pid: Int, nowNs: Long): List<ThreadLoad> {
        val out = ses.exec("cat /proc/$pid/task/[0-9]*/stat") ?: return emptyList()
        val cur = HashMap<Int, Long>(); val info = HashMap<Int, StatRec>()
        for (l in out.lineSequence()) { val r = statLine(l) ?: continue; cur[r.pid] = r.ticks; info[r.pid] = r }
        val dt = (nowNs - prevThrNs) / 1e9
        val res = ArrayList<ThreadLoad>()
        if (prevThrPid == pid && dt > 0.2) {
            for ((tid, t) in cur) {
                val p = prevThr[tid] ?: continue
                val r = info[tid] ?: continue
                if (t - p >= 0) res.add(ThreadLoad(tid, r.comm, ((t - p) / dt).toFloat(), r.core))
            }
        }
        prevThr = cur; prevThrNs = nowNs; prevThrPid = pid
        return res.sortedByDescending { it.cpuPct }.take(6)
    }

    companion object {
        private val WS = Regex("\\s+")
        private val FREQ_RE = Regex("cpu(\\d+)/")
        private val FG_RE = Regex("u\\d+\\s+([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/")
        private val HOT = listOf("cpu", "soc", "tsens", "cluster", "big", "little", "gold", "silver", "prime")
    }
}
