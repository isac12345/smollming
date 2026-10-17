package com.smollming.monitor.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.ceil

class Stats(
    val avg: Float, val max: Float, val min: Float, val low1: Float, val low5: Float, val jank: Int, val seconds: Float,
    val stability: Int, val target: Float
)

fun Record.stats(): Stats {
    val f = samples.map { it.fps }.filter { it.isFinite() }.sorted()
    if (f.isEmpty()) return Stats(0f, 0f, 0f, 0f, 0f, 0, samples.lastOrNull()?.t ?: 0f, 100, 60f)
    fun low(p: Double): Float {
        val k = maxOf(1, ceil(f.size * p).toInt())
        return f.take(k).average().toFloat()
    }
    val avg = f.average().toFloat()
    val stable = f.count { it >= avg * 0.9f } * 100 / f.size
    // Closest common screen speed above the best frame rate, so the ring shows how close the game got to it.
    val target = listOf(30f, 45f, 60f, 90f, 120f, 144f).firstOrNull { it >= f.last() * 0.97f } ?: f.last()
    // The light FPS method has no per-frame data, so count seconds that dipped well below the average.
    val jank = if (samples.any { it.jank > 0 }) samples.sumOf { it.jank } else f.count { it < avg * 0.8f }
    return Stats(avg, f.last(), f.first(), low(0.01), low(0.05), jank, samples.last().t, stable, target)
}

/** The slowest moments (time, fps), at most [n], in time order. Only samples clearly below the average count. */
fun Record.dips(n: Int = 4): List<Pair<Float, Float>> {
    if (samples.isEmpty()) return emptyList()
    val avg = samples.map { it.fps }.average().toFloat()
    return samples.filter { it.fps < avg * 0.9f }.sortedBy { it.fps }.take(n).sortedBy { it.t }.map { it.t to it.fps }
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
        return Record(o.getString("id"), o.getString("pkg"), o.getString("label"), o.getLong("start"), o.getInt("iv"), list)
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
