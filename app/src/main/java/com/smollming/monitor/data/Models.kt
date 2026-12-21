package com.smollming.monitor.data

data class ClusterLoad(val index: Int, val cores: String, val loadPct: Float?, val freqMhz: Int?)
data class ClusterCap(val index: Int, val governor: String?, val capMhz: Int?, val hwMaxMhz: Int?)
data class EngineStatus(val fasActive: Boolean = false, val fasMode: String? = null, val uperf: Boolean = false)
data class LastApp(val pkg: String, val label: String, val fps: Float?)
data class ProcLoad(val pid: Int, val name: String, val cpuPct: Float)
data class ThreadLoad(val tid: Int, val name: String, val cpuPct: Float, val core: Int)

/** Whole-recording numbers from real frame times, measured by the Rust daemon. Null fields = not enough frames. */
data class SessionLows(val avg: Float?, val low1: Float?, val low01: Float?, val frames: Int)

data class TempSensor(val name: String, val tempC: Float)
data class ThreadStat(val tid: Int, val name: String, val avgPct: Float, val maxPct: Float, val samples: Int)

data class Snapshot(
    val cpuPct: Float? = null,
    val cpuEstimated: Boolean = false,
    val clusters: List<ClusterLoad> = emptyList(),
    val ramUsedMb: Int = 0,
    val ramTotalMb: Int = 0,
    val swapUsedMb: Int = 0,
    val swapTotalMb: Int = 0,
    val gpuPct: Float? = null,
    val gpuMhz: Int? = null,
    val gpuEstimated: Boolean = false,
    val powerW: Float? = null,
    val charging: Boolean = false,
    val battPct: Int = 0,
    val battTempC: Float? = null,
    val socTempC: Float? = null,
    /** Every thermal zone that gave a sane reading, hottest first. Refreshed every 5th tick. */
    val sensors: List<TempSensor> = emptyList(),
    /** Battery current in mA (absolute value) and voltage in V; null when the phone does not report them. */
    val battCurrentMa: Float? = null,
    val battVoltageV: Float? = null,
    /** Network speed in bytes per second since the last tick; null when the phone does not count traffic. */
    val netRxBps: Long? = null,
    val netTxBps: Long? = null,
    val fps: Float? = null,
    val frameMs: Float? = null,
    val jank: Int? = null,
    /** Real-frame statistics, only present when per-frame times were measured. */
    val fpsAvg: Float? = null,
    val fpsLow1: Float? = null,
    val fpsLow01: Float? = null,
    /** Recording-long frame-time numbers; only filled while a recording runs. */
    val session: SessionLows? = null,
    val refreshHz: Float? = null,
    val frameGraph: List<Float> = emptyList(),
    val fpsGraph: List<Float> = emptyList(),
    /** counter | latency | none: where the headline FPS came from. */
    val fpsSource: String? = null,
    val fpsIdle: Boolean = false,
    val fgPackage: String? = null,
    val fgLabel: String? = null,
    val procs: List<ProcLoad> = emptyList(),
    val threads: List<ThreadLoad> = emptyList(),
    val coreLoads: List<Float?> = emptyList(),
    val caps: List<ClusterCap> = emptyList(),
    val gpuMinMhz: Int? = null,
    val gpuMaxMhz: Int? = null,
    val engine: EngineStatus? = null
)

data class Sample(
    val t: Float, val fps: Float, val frameMs: Float, val jank: Int,
    val cpu: Float, val cpuMhz: Int, val gpu: Float, val gpuMhz: Int,
    val power: Float, val batt: Int, val temp: Float
)

data class Record(
    val id: String, val pkg: String, val label: String,
    val startedAt: Long, val intervalMs: Int, val samples: List<Sample>,
    /** Busiest threads of the app while recording; empty when none were measured or for old recordings. */
    val threadStats: List<ThreadStat> = emptyList(),
    /** Frame-time based averages and lows of the whole recording; null when the phone gives no frame times. */
    val session: SessionLows? = null
)

data class RecState(val pkg: String, val label: String, val startMs: Long, val count: Int)

enum class Event { STARTED, SAVED, TOO_SHORT, NO_ACCESS, NO_TARGET }

class Needs(
    val procs: Boolean = false, val fps: Boolean = false, val threads: Boolean = false, val fg: Boolean = false,
    val engine: Boolean = false, val caps: Boolean = false, val threadPid: Int = 0
)
