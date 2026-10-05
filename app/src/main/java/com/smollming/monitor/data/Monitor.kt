package com.smollming.monitor.data

import android.content.Context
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

/**
 * Shared sampling loop. Screens and the floating service register what they need
 * with [need]; the loop runs only while somebody needs data.
 */
object Monitor {
    val snapshot = MutableStateFlow(Snapshot())
    val recording = MutableStateFlow<RecState?>(null)
    val events = MutableSharedFlow<Event>(extraBufferCapacity = 8)

    private lateinit var app: Context
    private lateinit var sampler: Sampler
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val needs = ConcurrentHashMap<String, Needs>()
    private var job: Job? = null
    private val recSamples = ArrayList<Sample>()
    private var recPkg = ""
    private var recLabel = ""
    private var recStart = 0L
    private var recIv = 1000

    fun init(ctx: Context) {
        app = ctx.applicationContext
        sampler = Sampler(app)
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
            val t0 = SystemClock.elapsedRealtime()
            val vals = needs.values
            val n = Needs(
                procs = vals.any { it.procs },
                fps = vals.any { it.fps } || recording.value != null,
                threads = vals.any { it.threads }
            )
            try {
                val s = withContext(Dispatchers.IO) { sampler.sample(n, tick) }
                snapshot.value = s
                onSample(s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
            tick++
            delay(maxOf(100L, Prefs.intervalMs - (SystemClock.elapsedRealtime() - t0)))
        }
    }

    @Synchronized
    private fun onSample(s: Snapshot) {
        val r = recording.value ?: return
        val fg = s.fgPackage
        if (fg != null && fg != recPkg) { finish(); return }   // the app in front changed
        val t = (SystemClock.elapsedRealtime() - recStart) / 1000f
        recSamples.add(Sample(
            t, s.fps ?: 0f, s.frameMs ?: 0f, s.jank ?: 0, s.cpuPct ?: 0f,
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
        recSamples.clear()
        recPkg = fg; recLabel = appLabel(app, fg); recIv = Prefs.intervalMs
        recStart = SystemClock.elapsedRealtime()
        recording.value = RecState(fg, recLabel, recStart, 0)
        events.tryEmit(Event.STARTED)
    }

    @Synchronized
    fun finish() {
        if (recording.value == null) return
        recording.value = null
        val samples = ArrayList(recSamples)
        recSamples.clear()
        if (samples.size < 3) { events.tryEmit(Event.TOO_SHORT); return }
        RecordStore.add(Record(UUID.randomUUID().toString(), recPkg, recLabel, System.currentTimeMillis(), recIv, samples))
        events.tryEmit(Event.SAVED)
    }
}
