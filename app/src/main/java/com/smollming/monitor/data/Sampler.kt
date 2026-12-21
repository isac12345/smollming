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
private class FpsRes(
    val fps: Float, val frameMs: Float?, val jank: Int,
    val avg: Float? = null, val low1: Float? = null, val low01: Float? = null, val hz: Float? = null,
    val graph: List<Float> = emptyList(), val hist: List<Float> = emptyList(),
    val source: String? = null, val idle: Boolean = false, val session: SessionLows? = null
)
private class StatRec(val pid: Int, val comm: String, val ppid: Int, val ticks: Long, val core: Int)

/**
 * Reads one snapshot of the phone. READ-ONLY: files under /proc and /sys, a little dumpsys for FPS,
 * and battery APIs. Each tick is ONE shell round trip made of shell builtins (no extra processes).
 * Heavier items run less often: chip temperature every 5 ticks, app list every 3, front app every 3.
 */
class Sampler(private val ctx: Context) {
    private val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val myPid = android.os.Process.myPid()

    private var clusters: List<Cluster> = emptyList()
    private var setupLevel: Level? = null
    private var baseScript = ""
    private var seq = 0
    private var prevStat = HashMap<String, LongArray>()
    private var prevProc = HashMap<Int, Long>()
    private var prevProcNs = 0L
    private var lastProcs: List<ProcLoad> = emptyList()
    private var prevThr = HashMap<Int, Long>()
    private var prevThrNs = 0L
    private var prevThrPid = -1
    private val nameCache = HashMap<Int, String>()
    private val labelCache = HashMap<String, String>()
    private var fgPkg: String? = null
    private var fgPid = -1
    private var fgMiss = 0
    private val layerCache = HashMap<String, String>()
    private val layerTry = HashMap<String, Int>()
    private val lastTs = HashMap<String, Long>()
    private var lastSoc: Float? = null
    /** Set by Monitor while a recording runs. */
    @Volatile var recSession = false
    private var sessSent = false
    private var lastPower: Float? = null
    private var lastCurrent: Float? = null
    private var lastVolt: Float? = null
    private var lastSensors: List<TempSensor> = emptyList()
    private var prevRx = -1L
    private var prevTx = -1L
    private var prevNetNs = 0L
    private var netRx: Long? = null
    private var netTx: Long? = null
    private var gpuFreqList = ""
    private var lastEngine: EngineStatus? = null
    private var fpsPkg: String? = null
    private var prevCnt = -1L
    private var prevCntNs = 0L
    private var counterFail = 0
    private var zeroRun = 0
    private var heldFps: FpsRes? = null
    private var heldSeq = 0
    private var heldPkg: String? = null
    private var gpuLo = 0
    private var gpuHi = 0
    private var lastGpuMhz: Int? = null
    private var gpuMiss = 0

    fun sample(n: Needs, tick: Int): Snapshot {
        seq++
        val ses = Access.session()
        val lvl = Access.level
        if (clusters.isEmpty() || setupLevel != lvl) discover(ses, lvl)
        val nowNs = System.nanoTime()
        val priv = lvl != Level.BASIC

        val wantProcs = n.procs
        val wantFg = priv && (n.fps || n.threads || n.fg) && (tick % 3 == 0 || fgPkg == null)
        val wantEngine = priv && n.engine && tick % 5 == 0
        val wantTherm = tick % 5 == 0

        val daemon = Access.daemon()
        val fastOut = daemon?.query("FAST", 500)
        val raw = if (fastOut != null) {
            val sb = StringBuilder(fastOut)
            if (wantTherm) daemon.query("THERM", 500)?.let { sb.append(it) }
            if (wantFg) daemon.query("FG", 500)?.let { sb.append(it) }
            if (wantProcs || wantEngine || n.caps) {
                val extra = StringBuilder()
                if (wantProcs) extra.append('\n').append(Scripts.procs)
                if (wantEngine) extra.append('\n').append(Scripts.engine)
                if (n.caps) extra.append('\n').append(Scripts.caps.replace("@GPUFREQ@", gpuFreqList))
                ses.exec(extra.toString(), 6000)?.let { sb.append(it) }
            }
            sb.toString()
        } else {
            val script = StringBuilder(baseScript)
            if (wantTherm) script.append('\n').append(Scripts.therm)
            if (wantProcs) script.append('\n').append(Scripts.procs)
            if (wantFg) script.append('\n').append(Scripts.fg)
            if (wantEngine) script.append('\n').append(Scripts.engine)
            if (n.caps) script.append('\n').append(Scripts.caps.replace("@GPUFREQ@", gpuFreqList))
            ses.exec(script.toString(), 6000) ?: ""
        }
        val sec = parseSections(raw)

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
        val nCores = (clusters.flatMap { it.cores }.maxOrNull() ?: -1) + 1
        val coreLoads = (0 until nCores).map { load("cpu$it") }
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

        // ---- GPU (nodes were discovered once; load is optional, speed is shown alone when load is missing)
        var gpuPct: Float? = null; var gpuMhz: Int? = null; var busy: Float? = null
        for (l in sec["GPU"].orEmpty()) {
            val sp = l.indexOf(' '); if (sp <= 0) continue
            val rest = l.substring(sp + 1)
            when (l.substring(0, sp)) {
                "LOAD" -> if (gpuPct == null) { val v = ints(rest).firstOrNull(); if (v != null && v in 0L..100L) gpuPct = v.toFloat() }
                "FREQ" -> if (gpuMhz == null) gpuMhz = ints(rest).map { hzToMhz(it) }.firstOrNull { it in 50..3600 }
                "BUSY" -> { val q = ints(rest); if (q.size >= 2 && q[1] > 0L) busy = (q[0].toFloat() / q[1] * 100f).coerceIn(0f, 100f) }
            }
        }
        if (gpuPct == null) gpuPct = busy
        // GPU asleep for a moment: keep the last speed for a few ticks instead of flashing empty.
        val gm0 = gpuMhz
        if (gm0 != null) { lastGpuMhz = gm0; gpuMiss = 0 }
        else if (lastGpuMhz != null && ++gpuMiss <= 3) gpuMhz = lastGpuMhz
        // No load file on this phone: estimate the load from where the speed sits between min and max.
        var gpuEst = false
        val gm = gpuMhz
        if (gpuPct == null && gm != null && gpuHi > gpuLo) {
            gpuPct = ((gm - gpuLo).toFloat() / (gpuHi - gpuLo) * 100f).coerceIn(0f, 100f); gpuEst = true
        }

        if (tick % 5 == 0) {
            val th = sec["THERM"].orEmpty()
            parseTherm(th)?.let { lastSoc = it }
            parseThermAll(th).takeIf { it.isNotEmpty() }?.let { lastSensors = it }
        }

        // ---- Battery
        val bi = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val scale = (bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val pct = (bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0) * 100 / scale
        val bt = bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val battTemp = if (bt == null || bt == Int.MIN_VALUE) null else bt / 10f
        val status = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (tick % 2 == 0) power(bi)?.let { lastPower = it }
        sampleNet(nowNs)

        // ---- Front app (from the shell snapshot), FPS, threads: Shizuku or Root only
        if (wantFg) parseFg(sec["FG"].orEmpty())
        var fps: Float? = null; var frameMs: Float? = null; var jank: Int? = null
        var fx: FpsRes? = null
        var threads: List<ThreadLoad> = emptyList()
        val pkg = fgPkg
        if (priv && pkg != null && pkg != ctx.packageName) {
            if (n.fps) {
                // A recording asks the daemon to keep every frame time (REC 1) and stops that when it ends (REC 0).
                if (daemon != null && recSession != sessSent) {
                    if (daemon.query("REC ${if (recSession) 1 else 0}", 1500) != null) sessSent = recSession
                }
                val dq = if (daemon != null && pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' })
                    daemon.query("FPS ${Prefs.fpsMethod} $pkg", 4500) else null
                if (dq != null) {
                    // The Rust daemon did all the math (counter, frame times, 1% / 0.1% low, hold on hiccups).
                    fx = parseFpsSection(parseSections(dq)["FPS"].orEmpty())
                    // Idle (nothing drawn) is reported as such, never as a stale or made-up number.
                    fx?.let { fps = if (it.idle) null else it.fps; frameMs = it.frameMs; jank = it.jank }
                } else {
                    // Fallback without the daemon: same shell commands as before, transparent to the user.
                    val r = sampleFps(ses, pkg, nowNs)
                    val good = r != null && r.fps > 0.5f
                    if (r != null && good) { heldFps = r; heldSeq = seq; heldPkg = pkg }
                    val keep = heldFps?.takeIf { heldPkg == pkg && seq - heldSeq <= FPS_HOLD }
                    val use = if (good) r else (keep ?: r)
                    use?.let { fps = it.fps; frameMs = it.frameMs; jank = it.jank }
                }
            }
            if (n.threads && fgPid > 0) threads = sampleThreads(ses, fgPid, nowNs)
        }
        if (priv && n.threadPid > 0) threads = sampleThreads(ses, n.threadPid, nowNs)
        if (wantEngine) parseEngine(sec["ENG"].orEmpty())
        var caps: List<ClusterCap> = emptyList(); var gMin: Int? = null; var gMax: Int? = null
        if (n.caps) {
            val r = parseCaps(sec["CAPS"].orEmpty()); caps = r.first; gMin = r.second; gMax = r.third
        }
        if (wantProcs) lastProcs = parseProcs(sec["PROCS"].orEmpty(), nowNs, ses)

        return Snapshot(
            cpuPct = cpuTotal, cpuEstimated = est, clusters = cl,
            ramUsedMb = used.toInt(), ramTotalMb = tot.toInt(), swapUsedMb = swapUsed.toInt(), swapTotalMb = swapTot.toInt(),
            gpuPct = gpuPct, gpuMhz = gpuMhz, gpuEstimated = gpuEst,
            powerW = lastPower, charging = charging, battPct = pct, battTempC = battTemp, socTempC = lastSoc,
            sensors = lastSensors, battCurrentMa = lastCurrent, battVoltageV = lastVolt, netRxBps = netRx, netTxBps = netTx,
            fps = fps, frameMs = frameMs, jank = jank,
            fpsAvg = fx?.avg, fpsLow1 = fx?.low1, fpsLow01 = fx?.low01, session = fx?.session, refreshHz = fx?.hz ?: displayHz(),
            frameGraph = fx?.graph.orEmpty(), fpsGraph = fx?.hist.orEmpty(), fpsSource = fx?.source, fpsIdle = fx?.idle == true,
            fgPackage = if (priv) fgPkg else null, fgLabel = if (priv) fgPkg?.let { labelFor(it) } else null,
            procs = if (n.procs) lastProcs else emptyList(), threads = threads,
            coreLoads = coreLoads, caps = caps, gpuMinMhz = gMin, gpuMaxMhz = gMax, engine = lastEngine
        )
    }

    /** Which features work on this phone, used by the "This phone" screen. */
    fun probe(): Map<String, Boolean> {
        val ses = Access.session()
        sample(Needs(procs = true, fg = true), 0)
        Thread.sleep(700)
        val b = sample(Needs(procs = true, fg = true), 3)
        val priv = Access.level != Level.BASIC
        val sf = priv && (ses.exec("dumpsys SurfaceFlinger --list | head -n 2") ?: "").isNotBlank()
        return mapOf(
            "mem" to (b.ramTotalMb > 0 && b.powerW != null),
            "cpu" to (b.cpuPct != null && !b.cpuEstimated && b.clusters.any { it.freqMhz != null }),
            "gpu_load" to (b.gpuPct != null && !b.gpuEstimated),
            "gpu_freq" to (b.gpuMhz != null),
            "temp" to (b.socTempC != null),
            "sensors" to b.sensors.isNotEmpty(),
            "batt_detail" to (b.battCurrentMa != null),
            "net" to (b.netRxBps != null || b.netTxBps != null),
            "refresh" to (b.refreshHz != null),
            "apps" to b.procs.isNotEmpty(),
            "fps" to (fgPkg != null && fgPid > 0 && sf)
        )
    }

    // ------------------------------------------------------------------ helpers

    /** Runs once per access level: CPU clusters and GPU nodes (any GPU, not only Mali). */
    private fun discover(ses: ShellSession, lvl: Level) {
        val rows = ArrayList<Pair<Int, Int>>()
        for (l in (ses.exec(Scripts.topo) ?: "").lineSequence()) {
            val p = l.trim().split(WS)
            val id = p.getOrNull(0)?.removePrefix("cpu")?.toIntOrNull() ?: continue
            rows.add(id to (p.getOrNull(1)?.toIntOrNull() ?: 0))
        }
        clusters = if (rows.isEmpty()) {
            listOf(Cluster((0 until Runtime.getRuntime().availableProcessors()).toList(), 0))
        } else {
            rows.groupBy({ it.second }, { it.first }).entries.sortedBy { it.key }.map { Cluster(it.value.sorted(), it.key) }
        }
        val loads = ArrayList<String>(); val freqs = ArrayList<String>()
        gpuLo = 0; gpuHi = 0
        for (l in (ses.exec(Scripts.gpu) ?: "").lineSequence()) {
            val t = l.trim()
            if (t.startsWith("DF ")) freqs.add(t.substring(3).trim())
            else if (t.startsWith("LN ")) loads.add(t.substring(3).trim())
            else if (t.startsWith("GR ") && gpuHi == 0) {
                val q = ints(t.substring(3))
                if (q.size >= 2) { gpuLo = hzToMhz(q[0]); gpuHi = hzToMhz(q[1]) }
            }
        }
        loads.addAll(DEFAULT_LOAD); freqs.addAll(DEFAULT_FREQ)
        gpuFreqList = freqs.distinct().take(12).joinToString(" ")
        baseScript = Scripts.base
            .replace("@GPULOAD@", loads.distinct().take(12).joinToString(" "))
            .replace("@GPUFREQ@", freqs.distinct().take(12).joinToString(" "))
        setupLevel = lvl
    }

    /** All whole numbers in a text, in order. Lets one parser read "35", "35 %", "1 0 800000" and similar. */
    private fun ints(s: String): List<Long> = INT_RE.findAll(s).mapNotNull { it.value.toLongOrNull() }.toList()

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

    /** Every thermal zone with a sane reading, hottest first. Duplicate zone names get a number. Read-only. */
    private fun parseThermAll(lines: List<String>): List<TempSensor> {
        val seen = HashMap<String, Int>()
        val out = ArrayList<TempSensor>()
        for (l in lines) {
            val i = l.lastIndexOf(' '); if (i <= 0) continue
            val raw = l.substring(i + 1).toLongOrNull() ?: continue
            val c = if (abs(raw) >= 1000) raw / 1000f else raw.toFloat()
            if (c !in 1f..150f) continue
            val base = l.substring(0, i).trim()
            val k = (seen[base] ?: 0) + 1
            seen[base] = k
            out.add(TempSensor(if (k == 1) base else "$base $k", c))
        }
        return out.sortedByDescending { it.tempC }
    }

    /** Network speed from the kernel's traffic counters (no permission needed). Needs two ticks to give a number. */
    private fun sampleNet(nowNs: Long) {
        val rx = android.net.TrafficStats.getTotalRxBytes()
        val tx = android.net.TrafficStats.getTotalTxBytes()
        if (rx == android.net.TrafficStats.UNSUPPORTED.toLong() && tx == android.net.TrafficStats.UNSUPPORTED.toLong()) {
            netRx = null; netTx = null; return
        }
        val dt = (nowNs - prevNetNs) / 1e9
        if (prevRx >= 0 && dt > 0.2) {
            netRx = if (rx >= 0 && rx >= prevRx) ((rx - prevRx) / dt).toLong() else null
            netTx = if (tx >= 0 && tx >= prevTx) ((tx - prevTx) / dt).toLong() else null
        }
        prevRx = rx; prevTx = tx; prevNetNs = nowNs
    }

    private fun displayHz(): Float? {
        val hz = try { (ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.refreshRate } catch (_: Exception) { 0f }
        return hz.takeIf { it > 0f }
    }

    private fun power(bi: Intent?): Float? {
        val raw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (raw == Int.MIN_VALUE) return null
        val mv = bi?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        if (mv <= 0) return null
        lastVolt = mv / 1000f
        val micro = when (Prefs.calUnit) {
            "ma" -> raw * 1000L
            "ua" -> raw.toLong()
            else -> if (abs(raw) < 20000) raw * 1000L else raw.toLong()
        }
        lastCurrent = (abs(micro) / 1000.0 * (Prefs.calMult / 100.0)).toFloat()
        return (abs(micro) / 1e6 * (mv / 1000.0) * (Prefs.calMult / 100.0) * (if (Prefs.calDual) 2 else 1)).toFloat()
    }

    private fun labelFor(pkg: String): String = labelCache.getOrPut(pkg) { appLabel(ctx, pkg) }

    /** The app in front is the process with oom_score_adj 0 that sits in the top-app group. No dumpsys needed. */
    private fun parseFg(lines: List<String>) {
        var best: Triple<Int, Boolean, String>? = null
        for (l in lines) {
            val p = l.trim().split(WS, 4)
            if (p.size < 4 || p[0] != "FG") continue
            val pid = p[1].toIntOrNull() ?: continue
            val top = p[2] == "1"
            val name = p[3].trim().substringBefore(' ')
            if (!PKG_RE.matches(name)) continue
            val pkg = name.substringBefore(':')
            if (pkg == "com.android.systemui") continue
            if (best == null || (top && !best.second)) best = Triple(pid, top, pkg)
        }
        if (best != null) {
            fgMiss = 0
            if (best.third != fgPkg || best.first != fgPid) { fgPkg = best.third; fgPid = best.first }
        } else if (++fgMiss >= 2) {
            fgPkg = null; fgPid = -1
        }
    }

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

    // Lines look like "pid (comm) ppid utime stime" (already trimmed by cut in the shell).
    private fun parseProcs(lines: List<String>, nowNs: Long, ses: ShellSession): List<ProcLoad> {
        val cur = HashMap<Int, Long>(); val comm = HashMap<Int, String>()
        for (l in lines) {
            val t = l.split(' ')
            if (t.size != 5 || !t[1].endsWith(")")) continue
            val pid = t[0].toIntOrNull() ?: continue
            val ppid = t[2].toIntOrNull() ?: continue
            if (ppid == 2 || pid == 2 || pid == myPid) continue   // kernel threads and ourselves
            val ut = t[3].toLongOrNull() ?: continue
            val st = t[4].toLongOrNull() ?: continue
            cur[pid] = ut + st; comm[pid] = t[1].removePrefix("(").removeSuffix(")")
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
        val top = out.sortedByDescending { it.cpuPct }.take(10)
        resolveNames(top.map { it.pid }, ses)
        return top.map { it.copy(name = nameCache[it.pid] ?: it.name) }
            .filter { it.name !in IGNORE_PROC }.take(8)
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

    /**
     * FPS. "light"/"auto" use the SurfaceFlinger frame counter (one tiny call, no parsing of big dumps).
     * "detail" (or auto when the counter does not work) reads per-frame times of the app's layer.
     */
    private fun sampleFps(ses: ShellSession, pkg: String, nowNs: Long): FpsRes? {
        if (pkg != fpsPkg) { fpsPkg = pkg; prevCnt = -1L; zeroRun = 0 }
        val m = Prefs.fpsMethod
        if (m == "detail" || (m == "auto" && counterFail >= 3)) return sampleLayer(ses, pkg)
        val r = sampleCounter(ses, nowNs)
        if (m == "auto" && r != null) {
            // A counter that never moves may simply be unsupported: check once with the layer method.
            zeroRun = if (r.fps == 0f) zeroRun + 1 else 0
            if (zeroRun >= 3) {
                val l = sampleLayer(ses, pkg)
                if (l != null && l.fps > 0f) counterFail = 3
                zeroRun = 0
                return l ?: r
            }
        }
        return r
    }

    /** Reads the `@@FPS` section written by smollmingd. Missing keys stay null: nothing is invented. */
    private fun parseFpsSection(lines: List<String>): FpsRes? {
        val kv = HashMap<String, String>()
        for (l in lines) { val i = l.indexOf(' '); if (i > 0) kv[l.substring(0, i)] = l.substring(i + 1) else if (l.isNotBlank()) kv[l.trim()] = "" }
        if (kv.containsKey("ERR") || kv.containsKey("OFF")) return null
        fun f(k: String) = kv[k]?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
        fun series(k: String) = kv[k]?.trim()?.split(' ')?.mapNotNull { it.toFloatOrNull() }.orEmpty()
        val idle = kv.containsKey("IDLE")
        val fps = f("FPS") ?: (if (idle) 0f else return null)
        return FpsRes(
            fps, f("FT"), (kv["JANK"]?.trim()?.toIntOrNull() ?: 0),
            avg = f("AVG"), low1 = f("L1"), low01 = f("L01"), hz = f("HZ"),
            graph = series("GRAPH"), hist = series("HIST"), source = kv["SRC"]?.trim(), idle = idle,
            session = kv["RFRAMES"]?.trim()?.toIntOrNull()?.let { SessionLows(f("RAVG"), f("RL1"), f("RL01"), it) }
        )
    }

    private fun sampleCounter(ses: ShellSession, nowNs: Long): FpsRes? {
        val out = ses.exec("service call SurfaceFlinger 1013", 3000)
        val m = out?.let { CNT_RE.find(it) }
        if (m == null || m.groupValues[1].toLong(16) != 0L) { counterFail++; return null }
        counterFail = 0
        val c = m.groupValues[2].toLong(16)
        val p = prevCnt; val pn = prevCntNs
        prevCnt = c; prevCntNs = nowNs
        if (p < 0 || nowNs - pn < 200_000_000L || c < p) return null
        val fps = ((c - p) * 1e9 / (nowNs - pn)).toFloat()
        if (!fps.isFinite() || fps > 480f) return null
        return FpsRes(fps, if (fps > 0f) 1000f / fps else null, 0)
    }

    private fun parseEngine(lines: List<String>) {
        var fas = false; var mode: String? = null; var uperf = false
        for (l in lines) {
            val t = l.trim()
            if (t.startsWith("FAS")) { fas = true; mode = t.removePrefix("FAS").trim().ifEmpty { null } }
            else if (t.startsWith("UPERF")) uperf = true
        }
        lastEngine = EngineStatus(fas, mode, uperf)
    }

    /** CPU governor and speed limit per cluster, plus GPU lowest/highest allowed speed. */
    private fun parseCaps(lines: List<String>): Triple<List<ClusterCap>, Int?, Int?> {
        val gov = HashMap<Int, String>(); val cap = HashMap<Int, Int>()
        var gMin: Int? = null; var gMax: Int? = null
        for (l in lines) {
            val p = l.trim().split(WS)
            if (p.isEmpty()) continue
            if (p[0] == "GCAP") {
                gMin = p.getOrNull(1)?.toLongOrNull()?.let { hzToMhz(it) }
                gMax = p.getOrNull(2)?.toLongOrNull()?.let { hzToMhz(it) }
                continue
            }
            val id = p[0].removePrefix("cpu").toIntOrNull() ?: continue
            if (p.size >= 3) { gov[id] = p[1]; p[2].toIntOrNull()?.let { cap[id] = it } }
            else if (p.size == 2) p[1].toIntOrNull()?.let { cap[id] = it }
        }
        val out = clusters.mapIndexed { i, c ->
            ClusterCap(
                i, c.cores.firstNotNullOfOrNull { gov[it] },
                c.cores.mapNotNull { cap[it] }.maxOrNull()?.div(1000), if (c.maxKhz > 0) c.maxKhz / 1000 else null
            )
        }
        return Triple(out, gMin, gMax)
    }

    private fun sampleLayer(ses: ShellSession, pkg: String): FpsRes? {
        var layer = layerCache[pkg]
        if (layer == null) {
            val at = layerTry[pkg] ?: -100
            if (seq - at < 5) return null          // do not list layers more than once per 5 samples
            layerTry[pkg] = seq
            // Nama paket dari fg.sh (/proc) tidak dipercaya: validasi dulu, jangan sisipkan
            // ke shell kalau mengandung karakter aneh (injeksi perintah sebagai root/Shizuku).
            if (pkg.isEmpty() || pkg.any { c -> !(c.isLetterOrDigit() || c == '.' || c == '_') }) return null
            layer = pickLayer((ses.exec("dumpsys SurfaceFlinger --list | grep -F '$pkg'") ?: "").lines()) ?: return null
            layerCache[pkg] = layer
        }
        val out = ses.exec("dumpsys SurfaceFlinger --latency '${layer.replace("'", "'\\''")}'")
        val r = out?.let { parseLatency(pkg, it) }
        if (r == null) layerCache.remove(pkg)
        return r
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
        val f = ((win.size - 1) * 1e9 / span).toFloat()
        if (!f.isFinite() || f > 480f) return null
        return FpsRes(f, (d.average() / 1e6).toFloat(), d.count { it > med * 2 })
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
        private const val FPS_HOLD = 4
        private val INT_RE = Regex("\\d+")
        private val WS = Regex("\\s+")
        private val CNT_RE = Regex("Parcel\\(\\s*([0-9a-fA-F]{8})\\s+([0-9a-fA-F]{8})")
        private val FREQ_RE = Regex("cpu(\\d+)/")
        private val PKG_RE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+(:[A-Za-z0-9_.]+)?")
        private val HOT = listOf("cpu", "soc", "tsens", "cluster", "big", "little", "gold", "silver", "prime")
        private val IGNORE_PROC = setOf("sh", "su", "cat", "cut", "toybox", "mksh")
        private val DEFAULT_LOAD = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "/sys/class/misc/mali0/device/utilization",
            "/sys/kernel/ged/hal/gpu_utilization", "/sys/kernel/gpu/gpu_busy", "/sys/module/ged/parameters/gpu_loading",
            "/sys/class/misc/mali0/device/gpu_utilization", "/proc/mali/utilization"
        )
        private val DEFAULT_FREQ = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpuclk", "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", "/sys/kernel/gpu/gpu_clock",
            "/sys/kernel/ged/hal/current_freqency", "/sys/class/misc/mali0/device/clock", "/sys/class/misc/mali0/device/cur_freq"
        )
    }
}
