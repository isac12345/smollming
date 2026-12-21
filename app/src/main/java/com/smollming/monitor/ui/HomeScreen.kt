package com.smollming.monitor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.R
import com.smollming.monitor.access.Access
import com.smollming.monitor.access.Level
import com.smollming.monitor.data.EngineStatus
import com.smollming.monitor.data.LastApp
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.Needs
import com.smollming.monitor.data.Snapshot

/**
 * Home reads only cheap numbers (no process list). Each tile gets plain values, so a tile whose
 * numbers did not change is skipped when the next sample arrives.
 */
@Composable
fun HomeScreen(onSetup: () -> Unit) {
    val s by Monitor.snapshot.collectAsStateWithLifecycle()
    val acc by Access.state.collectAsStateWithLifecycle()
    val last by Monitor.lastApp.collectAsStateWithLifecycle()
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(detail) {
        Monitor.need("home", Needs(engine = true, caps = detail == "cpu" || detail == "gpu"))
    }
    DisposableEffect(Unit) { onDispose { Monitor.need("home", null) } }
    ScreenSwitch(detail) { d ->
        val back = { detail = null }
        when (d) {
            null -> HomeMain(s, acc.level, last, { detail = it }, onSetup)
            "mem" -> MemoryDetail(s, back)
            "cpu" -> CpuDetail(s, back)
            "gpu" -> GpuDetail(s, back)
            "bat" -> BatteryDetail(s, back)
            "temp" -> TempDetail(s, back)
            "specs" -> DeviceScreen(back)
            "game" -> GameDetail(last, s.engine, back)
            else -> ProcessScreen(back)
        }
    }
}

@Composable
private fun HomeMain(s: Snapshot, level: Level, last: LastApp?, onOpen: (String) -> Unit, onSetup: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Banner(level)
        Gap(12)
        if (level == Level.BASIC) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.home_basic_body), fontSize = 12.sp, color = muted, modifier = Modifier.weight(1f))
                TextButton(onClick = onSetup) { Text(stringResource(R.string.home_setup)) }
            }
            Gap(4)
        }
        LastTile(last, s.engine) { onOpen("game") }
        Gap(10)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MemTile(s.ramUsedMb, s.ramTotalMb, s.swapUsedMb, Modifier.weight(1f)) { onOpen("mem") }
            CpuTile(s.cpuPct, s.clusters.mapNotNull { it.freqMhz }.minOrNull(), s.clusters.mapNotNull { it.freqMhz }.maxOrNull(), Modifier.weight(1f)) { onOpen("cpu") }
        }
        Gap(10)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GpuTile(s.gpuPct, s.gpuMhz, s.gpuEstimated, Modifier.weight(1f)) { onOpen("gpu") }
            BatTile(s.powerW, s.charging, s.battTempC, Modifier.weight(1f)) { onOpen("bat") }
        }
        SectionLabel(stringResource(R.string.home_more))
        ListRow(stringResource(R.string.proc_title), stringResource(R.string.proc_sub), divider = false,
            onClick = { onOpen("proc") }, trailing = { Text("\u203A", color = muted) })
        ListRow(stringResource(R.string.temp_title), stringResource(R.string.temp_sub), divider = true,
            onClick = { onOpen("temp") }, trailing = { Text("\u203A", color = muted) })
        ListRow(stringResource(R.string.specs_title), stringResource(R.string.specs_sub), divider = true,
            onClick = { onOpen("specs") }, trailing = { Text("\u203A", color = muted) })
    }
}

@Composable
private fun LastTile(last: LastApp?, engine: EngineStatus?, onClick: () -> Unit) {
    Tile(Modifier.fillMaxWidth(), onClick) {
        Row {
            Text(stringResource(R.string.home_last), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("\u203A", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(last?.label ?: stringResource(R.string.home_last_none), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                val sub = when {
                    last == null -> stringResource(R.string.home_last_hint)
                    engine == null -> ""
                    engine.fasActive || engine.uperf -> stringResource(R.string.booster_on)
                    else -> stringResource(R.string.booster_off)
                }
                if (sub.isNotEmpty()) TSub(sub)
            }
            last?.fps?.let { TValue(Math.round(it).toString(), "FPS") }
        }
    }
}

@Composable
private fun MemTile(used: Int, total: Int, swapUsed: Int, modifier: Modifier, onClick: () -> Unit) {
    Tile(modifier.heightIn(min = 112.dp), onClick) {
        TLabel(stringResource(R.string.home_memory))
        TValue("%.1f".format(used / 1024f), "GB")
        Meter(if (total > 0) used.toFloat() / total else 0f)
        TSub(stringResource(R.string.home_of) + " %.1f \u00B7 swap %.1f".format(total / 1024f, swapUsed / 1024f))
    }
}

@Composable
private fun CpuTile(pct: Float?, minMhz: Int?, maxMhz: Int?, modifier: Modifier, onClick: () -> Unit) {
    Tile(modifier.heightIn(min = 112.dp), onClick) {
        TLabel(stringResource(R.string.home_cpu))
        if (pct != null) TValue(Math.round(pct).toString(), "%") else TValue("N/A")
        TSub(if (minMhz == null || maxMhz == null) "" else "$minMhz \u2013 $maxMhz MHz")
    }
}

@Composable
private fun GpuTile(pct: Float?, mhz: Int?, estimated: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Tile(modifier.heightIn(min = 112.dp), onClick) {
        TLabel(stringResource(R.string.home_gpu))
        when {
            pct != null -> { TValue((if (estimated) "~" else "") + Math.round(pct).toString(), "%"); TSub(mhz?.let { "$it MHz" } ?: "") }
            mhz != null -> { TValue("$mhz", "MHz"); TSub(stringResource(R.string.home_gpu_load_na)) }
            else -> { TValue("N/A"); TSub(stringResource(R.string.home_gpu_na)) }
        }
    }
}

@Composable
private fun BatTile(power: Float?, charging: Boolean, temp: Float?, modifier: Modifier, onClick: () -> Unit) {
    Tile(modifier.heightIn(min = 112.dp), onClick) {
        TLabel(stringResource(R.string.home_battery))
        if (power != null) TValue(String.format(java.util.Locale.US, "%.1f", power), "W") else TValue("N/A")
        TSub(
            listOfNotNull(
                stringResource(if (charging) R.string.home_charging else R.string.home_discharging),
                temp?.let { "%.0f \u00B0C".format(it) }
            ).joinToString(" \u00B7 ")
        )
    }
}
