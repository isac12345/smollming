package com.smollming.monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smollming.monitor.R
import com.smollming.monitor.data.BatteryData
import com.smollming.monitor.data.BatteryReader
import com.smollming.monitor.data.EngineStatus
import com.smollming.monitor.data.LastApp
import com.smollming.monitor.data.MemData
import com.smollming.monitor.data.MemReader
import com.smollming.monitor.data.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun DetailPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        TextButton(onClick = onBack) { Text("\u2039 " + stringResource(R.string.rec_back)) }
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Gap(8)
        content()
    }
}

private fun mb(b: Long?): String = if (b == null) "N/A" else "%.0f MB".format(b / 1048576.0)

@Composable
private fun Note(t: String) { Text(t, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp)) }

@Composable
private fun TechToggle(open: Boolean, onToggle: () -> Unit) {
    TextButton(onClick = onToggle) { Text(stringResource(R.string.det_tech), color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** Key memory numbers first. The long kernel list is hidden behind "Show all". */
@Composable
fun MemoryDetail(s: Snapshot, onBack: () -> Unit) {
    var d by remember { mutableStateOf<MemData?>(null) }
    var more by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            d = withContext(Dispatchers.IO) { MemReader.read() }
            delay(3000)
        }
    }
    val m = d
    val none = stringResource(R.string.mem_none)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    DetailPage(stringResource(R.string.home_memory), onBack) {
        KV(stringResource(R.string.mem_used), "%.1f GB".format(s.ramUsedMb / 1024f))
        KV(stringResource(R.string.mem_avail), "%.1f GB".format((s.ramTotalMb - s.ramUsedMb) / 1024f))
        KV(stringResource(R.string.mem_cache), m?.info?.firstOrNull { it.first == "Cached" }?.second ?: "N/A")
        KV(stringResource(R.string.home_swap), "%.1f / %.1f GB".format(s.swapUsedMb / 1024f, s.swapTotalMb / 1024f))
        if (m?.zramSize != null) {
            KV(stringResource(R.string.mem_algo), m.algo ?: "N/A")
            val ratio = if (m.orig != null && m.compr != null && m.compr > 0) "%.1fx".format(m.orig.toDouble() / m.compr) else "N/A"
            KV(stringResource(R.string.mem_ratio), ratio)
        }
        TextButton(onClick = { more = !more }) { Text(stringResource(if (more) R.string.more_hide else R.string.more_show)) }
        Appear(more) {
            Column {
                if (m == null || (m.swaps.isEmpty() && m.vm.isEmpty() && m.info.isEmpty())) Text(none, color = muted)
                m?.swaps?.forEach { sw ->
                    val size = sw[2].toLongOrNull()?.times(1024); val used = sw[3].toLongOrNull()?.times(1024)
                    KV(sw[0].substringAfterLast('/'), "${mb(used)} / ${mb(size)}")
                }
                m?.vm?.forEach { KV(it.first, it.second) }
                if (m != null) {
                    KV(stringResource(R.string.mem_read), mb(m.swapIn))
                    KV(stringResource(R.string.mem_written), mb(m.swapOut))
                }
                m?.info?.forEach { KV(it.first, it.second) }
            }
        }
        Note(stringResource(R.string.mem_readonly))
    }
}

/** One bar per CPU core, drawn in a single Canvas. */
@Composable
private fun CoreBars(loads: List<Float?>) {
    val fill = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (loads.isEmpty()) return
    Canvas(Modifier.fillMaxWidth().height(56.dp).padding(top = 4.dp)) {
        val gap = 6.dp.toPx()
        val w = (size.width - gap * (loads.size - 1)) / loads.size
        loads.forEachIndexed { i, v ->
            val x = i * (w + gap)
            drawRoundRect(track, Offset(x, 0f), Size(w, size.height), CornerRadius(3.dp.toPx()))
            val h = size.height * ((v ?: 0f) / 100f).coerceIn(0.04f, 1f)
            drawRoundRect(fill, Offset(x, size.height - h), Size(w, h), CornerRadius(3.dp.toPx()))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp)) {
        loads.indices.forEach { Text("$it", Modifier.weight(1f), fontSize = 11.sp, color = muted, textAlign = TextAlign.Center) }
    }
}

@Composable
fun CpuDetail(s: Snapshot, onBack: () -> Unit) {
    var tech by remember { mutableStateOf(false) }
    val warn = MaterialTheme.colorScheme.primary
    DetailPage(stringResource(R.string.home_cpu), onBack) {
        CoreBars(s.coreLoads)
        s.clusters.forEach { c ->
            KV(
                stringResource(R.string.det_cores, c.cores),
                (c.loadPct?.let { "%.0f%%".format(it) } ?: "N/A") + (c.freqMhz?.let { " \u00B7 $it MHz" } ?: "")
            )
        }
        if (s.cpuEstimated) Note(stringResource(R.string.home_cpu_est))
        TechToggle(tech) { tech = !tech }
        Appear(tech) {
            Column {
                s.caps.firstOrNull()?.governor?.let { KV(stringResource(R.string.det_gov), it) }
                s.caps.forEach { c ->
                    if (c.capMhz != null) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.det_cap) + " \u00B7 " + stringResource(R.string.det_cores, s.clusters.getOrNull(c.index)?.cores ?: ""),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(end = 12.dp))
                            val limited = c.hwMaxMhz != null && c.capMhz < c.hwMaxMhz
                            Text(c.capMhz.toString() + (c.hwMaxMhz?.let { " / $it MHz" } ?: " MHz"),
                                fontWeight = FontWeight.Medium, color = if (limited) warn else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GpuDetail(s: Snapshot, onBack: () -> Unit) {
    var tech by remember { mutableStateOf(false) }
    DetailPage(stringResource(R.string.home_gpu), onBack) {
        KV(stringResource(R.string.gpu_speed), s.gpuMhz?.let { "$it MHz" } ?: "N/A")
        KV(stringResource(R.string.gpu_load), s.gpuPct?.let { (if (s.gpuEstimated) "~" else "") + "%.0f%%".format(it) } ?: stringResource(R.string.home_gpu_na))
        if (s.gpuEstimated) TSub(stringResource(R.string.gpu_est_note))
        TechToggle(tech) { tech = !tech }
        Appear(tech) {
            Column {
                val mn = s.gpuMinMhz; val mx = s.gpuMaxMhz
                KV(stringResource(R.string.det_min_max), if (mn != null && mx != null) "$mn / $mx MHz" else "N/A")
            }
        }
    }
}

@Composable
fun BatteryDetail(s: Snapshot, onBack: () -> Unit) {
    DetailPage(stringResource(R.string.home_battery), onBack) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        var info by remember { mutableStateOf<BatteryData?>(null) }
        LaunchedEffect(Unit) { info = withContext(Dispatchers.IO) { BatteryReader.read(ctx) } }
        val na = "N/A"
        KV(stringResource(R.string.home_power), s.powerW?.let { "%.1f W".format(it) } ?: na)
        KV(stringResource(R.string.bat_current), s.battCurrentMa?.let { "%.0f mA".format(it) } ?: na)
        KV(stringResource(R.string.bat_voltage), s.battVoltageV?.let { "%.2f V".format(it) } ?: na)
        KV(stringResource(R.string.bat_status), stringResource(if (s.charging) R.string.home_charging else R.string.home_discharging))
        KV(stringResource(R.string.home_level), "${s.battPct}%")
        KV(stringResource(R.string.home_batt_temp), s.battTempC?.let { "%.1f \u00B0C".format(it) } ?: "N/A")
        s.socTempC?.let { KV(stringResource(R.string.home_soc_temp), "%.0f \u00B0C".format(it)) }
        val b = info
        if (b != null) {
            val h = when (b.health) {
                2 -> R.string.bat_h_good; 3 -> R.string.bat_h_hot; 4 -> R.string.bat_h_dead
                5 -> R.string.bat_h_volt; 6 -> R.string.bat_h_fail; 7 -> R.string.bat_h_cold; else -> null
            }
            KV(stringResource(R.string.bat_health), h?.let { stringResource(it) } ?: na)
            KV(stringResource(R.string.bat_tech), b.tech ?: na)
            KV(stringResource(R.string.bat_cycles), b.cycles?.toString() ?: na)
            KV(stringResource(R.string.bat_full), b.fullMah?.let { "$it mAh" } ?: na)
            KV(stringResource(R.string.bat_design), b.designMah?.let { "$it mAh" } ?: na)
        }
    }
}

/** Every thermal sensor the phone exposes, hottest first. Read-only. */
@Composable
fun TempDetail(s: Snapshot, onBack: () -> Unit) {
    DetailPage(stringResource(R.string.temp_title), onBack) {
        s.battTempC?.let { KV(stringResource(R.string.home_batt_temp), "%.1f \u00B0C".format(it)) }
        if (s.sensors.isEmpty()) {
            Text(stringResource(R.string.temp_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            s.sensors.forEach { KV(it.name, "%.1f \u00B0C".format(it.tempC)) }
        }
        Note(stringResource(R.string.temp_note))
    }
}

/** Last app in front plus the state of game boosters. Everything here is read-only. */
@Composable
fun GameDetail(last: LastApp?, engine: EngineStatus?, onBack: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    DetailPage(last?.label ?: stringResource(R.string.home_last_none), onBack) {
        if (last == null) {
            Text(stringResource(R.string.home_last_hint), color = muted)
        } else {
            KV(stringResource(R.string.game_fps), last.fps?.let { "%.0f".format(it) } ?: "N/A")
        }
        SectionLabel(stringResource(R.string.game_booster))
        if (engine == null) {
            Text(stringResource(R.string.mem_none), color = muted)
        } else {
            ListRow(
                "FAS-RS", stringResource(R.string.fas_desc), divider = false,
                value = stringResource(if (engine.fasActive) R.string.state_active else R.string.state_none),
                valueColor = if (engine.fasActive) MaterialTheme.colorScheme.secondary else androidx.compose.ui.graphics.Color.Unspecified
            )
            if (engine.fasActive && engine.fasMode != null) ListRow(stringResource(R.string.fas_mode), value = engine.fasMode)
            ListRow(
                "Uperf", stringResource(R.string.uperf_desc),
                value = stringResource(if (engine.uperf) R.string.state_installed else R.string.state_none),
                valueColor = if (engine.uperf) MaterialTheme.colorScheme.secondary else androidx.compose.ui.graphics.Color.Unspecified
            )
        }
        Note(stringResource(R.string.game_note))
    }
}
