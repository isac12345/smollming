package com.smollming.monitor.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.smollming.monitor.core.Native

class Stats(
    val avg: Float, val max: Float, val min: Float, val low1: Float, val low5: Float, val jank: Int, val seconds: Float,
    val stability: Int, val target: Float,
    /** 0.1% low; null with fewer than 1000 samples (decided in Rust). */
    val low01: Float? = null
)

fun Record.stats(): Stats {
    val secs = samples.lastOrNull()?.t ?: 0f
    val out = FloatArray(9)
    val ok = Native.recordStats(
        FloatArray(samples.size) { samples[it].fps }, FloatArray(samples.size) { samples[it].jank.toFloat() }, out
    )
    if (!ok) return Stats(0f, 0f, 0f, 0f, 0f, 0, secs, 100, 60f)
    return Stats(out[0], out[1], out[2], out[3], out[4], out[5].toInt(), secs, out[6].toInt(), out[7], out[8].takeIf { it.isFinite() })
}

/** The slowest moments (time, fps), at most [n], in time order. Computed in Rust. */
fun Record.dips(n: Int = 4): List<Pair<Float, Float>> {
    if (samples.isEmpty() || n <= 0) return emptyList()
    val out = FloatArray(n * 2)
    val k = Native.slowestMoments(
        FloatArray(samples.size) { samples[it].t }, FloatArray(samples.size) { samples[it].fps }, n, out
    )
    return (0 until k).map { out[it * 2] to out[it * 2 + 1] }
}

/** FPS recordings are saved as small JSON files in the app's private folder. */
object RecordStore {
    private lateinit var dir: File
    val records = MutableStateFlow<List<Record>>(emptyList())

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "records").apply { mkdirs() }
        Thread { records.value = loadAll() }.start()
    }

    private fun loadAll(): List<Record> =
        (dir.listFiles() ?: emptyArray()).mapNotNull {
            try { parse(it.readText()) } catch (e: Exception) { null }
        }.sortedByDescending { it.startedAt }

    fun add(r: Record) {
        records.value = listOf(r) + records.value
        Thread { try { File(dir, "${r.id}.json").writeText(toJson(r).toString()) } catch (_: Exception) {} }.start()
    }

    fun delete(id: String) {
        records.value = records.value.filter { it.id != id }
        try { File(dir, "$id.json").delete() } catch (_: Exception) {}
    }

    private fun toJson(r: Record): JSONObject {
        val arr = JSONArray()
        for (s in r.samples) {
            arr.put(JSONArray(listOf(
                s.t.toDouble(), s.fps.toDouble(), s.frameMs.toDouble(), s.jank.toDouble(), s.cpu.toDouble(), s.cpuMhz.toDouble(),
                s.gpu.toDouble(), s.gpuMhz.toDouble(), s.power.toDouble(), s.batt.toDouble(), s.temp.toDouble()
            )))
        }
        return JSONObject().put("id", r.id).put("pkg", r.pkg).put("label", r.label)
            .put("start", r.startedAt).put("iv", r.intervalMs).put("samples", arr)
            .put("sess", r.session?.let { x -> JSONObject().put("f", x.frames).also { j ->
                x.avg?.let { j.put("a", it.toDouble()) }; x.low1?.let { j.put("l1", it.toDouble()) }; x.low01?.let { j.put("l01", it.toDouble()) }
            } } ?: JSONObject.NULL)
            .put("threads", JSONArray().also { ta ->
                for (t in r.threadStats) ta.put(JSONObject().put("n", t.name).put("a", t.avgPct.toDouble()).put("m", t.maxPct.toDouble()).put("c", t.samples))
            })
    }

    private fun parse(s: String): Record {
        val o = JSONObject(s)
        val a = o.getJSONArray("samples")
        val list = ArrayList<Sample>()
        for (i in 0 until a.length()) {
            val x = a.getJSONArray(i)
            fun d(j: Int) = x.getDouble(j).toFloat()
            list.add(Sample(d(0), d(1), d(2), d(3).toInt(), d(4), d(5).toInt(), d(6), d(7).toInt(), d(8), d(9).toInt(), d(10)))
        }
        // Older recordings have no "threads" entry.
        val ts = ArrayList<ThreadStat>()
        o.optJSONArray("threads")?.let { ta ->
            for (i in 0 until ta.length()) {
                val t = ta.getJSONObject(i)
                ts.add(ThreadStat(0, t.optString("n"), t.optDouble("a").toFloat(), t.optDouble("m").toFloat(), t.optInt("c")))
            }
        }
        val sess = o.optJSONObject("sess")?.let { j ->
            fun f(k: String) = if (j.has(k)) j.optDouble(k).toFloat() else null
            SessionLows(f("a"), f("l1"), f("l01"), j.optInt("f"))
        }
        return Record(o.getString("id"), o.getString("pkg"), o.getString("label"), o.getLong("start"), o.getInt("iv"), list, ts, sess)
    }

    fun csv(r: Record): String {
        val sb = StringBuilder("time_s,fps,frame_ms,jank,cpu_pct,cpu_mhz,gpu_pct,gpu_mhz,power_w,battery_pct,temp_c\n")
        for (s in r.samples) {
            sb.append("%.1f,%.1f,%.1f,%d,%.0f,%d,%.0f,%d,%.2f,%d,%.1f\n".format(
                java.util.Locale.US, s.t, s.fps, s.frameMs, s.jank, s.cpu, s.cpuMhz, s.gpu, s.gpuMhz, s.power, s.batt, s.temp))
        }
        return sb.toString()
    }
}
