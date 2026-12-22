package com.smollming.monitor.data

import com.smollming.monitor.ui.Themes
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.smollming.monitor.access.Access
import com.smollming.monitor.access.Level
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.core.appLabel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Shared sampling loop. Screens and the floating service register what they need
 * with [need]; the loop runs only while somebody needs data.
 */
object Monitor {
    val snapshot = MutableStateFlow(Snapshot())
    val recording = MutableStateFlow<RecState?>(null)
    /** Last app seen in front that is not Smollming itself, with its latest FPS. */
    val lastApp = MutableStateFlow<LastApp?>(null)
    val events = MutableSharedFlow<Event>(extraBufferCapacity = 8)

    private lateinit var app: Context
    private lateinit var sampler: Sampler
    private lateinit var pm: PowerManager
    // One background-priority thread does all sampling, so it never fights with a game for CPU.
    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "smollming-sampler")
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    @Volatile private var screenOn = true
    private val needs = ConcurrentHashMap<String, Needs>()
    private var job: Job? = null
    private val recSamples = ArrayList<Sample>()
    private var recPkg = ""
    private var recLabel = ""
    private var recStart = 0L
    private var recIv = 1000
    private var recLastFps = -1f
    // Busiest threads while recording: per thread name the sum and peak of its CPU share. Only collected
    // while recording, every second tick, so recording stays light (and Home never samples threads).
    private class Acc(var sum: Float = 0f, var max: Float = 0f, var n: Int = 0)
    private val recThreads = HashMap<String, Acc>()
    private var recThreadTicks = 0
    private var recSess: SessionLows? = null

    /** Sampling pauses while the screen is off. */
    fun setScreen(on: Boolean) { screenOn = on }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        sampler = Sampler(app)
        pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
    }

    @Synchronized
    fun need(owner: String, n: Needs?) {
        if (n == null) needs.remove(owner) else needs[owner] = n
        if (needs.isEmpty()) {
            job?.cancel(); job = null
            finish()
        } else if (job?.isActive != true) {
            job = scope.launch { loop() }
        }
    }

    private suspend fun loop() {
        var tick = 0
        while (currentCoroutineContext().isActive && needs.isNotEmpty()) {
            if (!screenOn) {
                // The "screen on" broadcast can be missed (ROM, freezer). Never stay paused while the screen is on.
                if (pm.isInteractive) screenOn = true else { delay(2000); continue }
            }
            val t0 = SystemClock.elapsedRealtime()
            val vals = needs.values.toList()
            val rec = recording.value != null
            val n = Needs(
                procs = vals.any { it.procs },
                fps = vals.any { it.fps } || rec,
                threads = vals.any { it.threads } || (rec && tick % 2 == 0),
                fg = vals.any { it.fg } || rec,
                engine = vals.any { it.engine },
                caps = vals.any { it.caps },
                threadPid = vals.maxOfOrNull { it.threadPid } ?: 0
            )
            try {
                val s = sampler.sample(n, tick)
                snapshot.value = s
                trackApp(s)
                onSample(s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
            tick++
            delay(maxOf(200L, (if (rec || n.fps) 1000 else Prefs.intervalMs.coerceIn(1000, 3000)) - (SystemClock.elapsedRealtime() - t0)))
        }
    }

    private fun trackApp(s: Snapshot) {
        val fg = s.fgPackage ?: return
        if (fg == app.packageName) return
        val prev = lastApp.value
        lastApp.value = LastApp(fg, s.fgLabel ?: fg, s.fps ?: (if (prev?.pkg == fg) prev.fps else null))
    }

    @Synchronized
    private fun onSample(s: Snapshot) {
        val r = recording.value ?: return
        val fg = s.fgPackage
        if (fg != null && fg != recPkg) { finish(); return }   // the app in front changed
        val t = (SystemClock.elapsedRealtime() - recStart) / 1000f
        // Never write a made-up zero: reuse the last real FPS, and wait for the first real one before saving.
        // The daemon's explicit idle signal (no frames drawn) is the one real zero: it is recorded as 0, not as a stale rate.
        val f = if (s.fpsIdle && recLastFps >= 0f) 0f else s.fps
        if (f != null && f.isFinite()) recLastFps = f
        if (recLastFps < 0f) {
            val lim0 = Prefs.recordSec
            if (lim0 > 0 && t >= lim0) finish()
            return
        }
        val fpsNow = recLastFps
        s.session?.let { recSess = it }
        if (s.threads.isNotEmpty()) {
            recThreadTicks++
            for (t in s.threads) {
                val a = recThreads.getOrPut(t.name) { Acc() }
                a.sum += t.cpuPct; a.n++
                if (t.cpuPct > a.max) a.max = t.cpuPct
            }
        }
        recSamples.add(Sample(
            t, fpsNow, s.frameMs ?: (if (fpsNow > 0f) 1000f / fpsNow else 0f), s.jank ?: 0, s.cpuPct ?: 0f,
            s.clusters.maxOfOrNull { it.freqMhz ?: 0 } ?: 0, s.gpuPct ?: 0f, s.gpuMhz ?: 0,
            s.powerW ?: 0f, s.battPct, s.socTempC ?: s.battTempC ?: 0f
        ))
        recording.value = r.copy(count = recSamples.size)
        val lim = Prefs.recordSec
        if (lim > 0 && t >= lim) finish()
    }

    /** Called by the floating record button. */
    @Synchronized
    fun toggleRecord() {
        if (recording.value != null) { finish(); return }
        if (Access.level == Level.BASIC) { events.tryEmit(Event.NO_ACCESS); return }
        val fg = snapshot.value.fgPackage
        if (fg == null || fg == app.packageName) { events.tryEmit(Event.NO_TARGET); return }
        recSamples.clear(); recLastFps = -1f
        recThreads.clear(); recThreadTicks = 0; recSess = null
        sampler.recSession = true
        recPkg = fg; recLabel = appLabel(app, fg); recIv = Prefs.intervalMs
        recStart = SystemClock.elapsedRealtime()
        recording.value = RecState(fg, recLabel, recStart, 0)
        events.tryEmit(Event.STARTED)
        Themes.playSfx(app, "record_start")
    }

    @Synchronized
    fun finish() {
        if (recording.value == null) return
        recording.value = null
        sampler.recSession = false
        val sess = recSess?.takeIf { it.frames > 0 }
        Themes.playSfx(app, "record_stop")
        val samples = ArrayList(recSamples)
        recSamples.clear()
        // A thread that was not in the busiest list at a tick counts as 0 for that tick, so the average is not inflated.
        val threadStats = if (recThreadTicks == 0) emptyList() else recThreads.map { (name, a) ->
            ThreadStat(0, name, a.sum / recThreadTicks, a.max, a.n)
        }.sortedByDescending { it.avgPct }.take(6)
        recThreads.clear(); recThreadTicks = 0
        if (samples.size < 3) { events.tryEmit(Event.TOO_SHORT); return }
        RecordStore.add(Record(UUID.randomUUID().toString(), recPkg, recLabel, System.currentTimeMillis(), recIv, samples, threadStats, sess))
        events.tryEmit(Event.SAVED)
    }
}
