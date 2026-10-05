package com.smollming.monitor.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.R
import com.smollming.monitor.access.Access
import com.smollming.monitor.access.AccessState
import com.smollming.monitor.access.Level
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.Needs
import com.smollming.monitor.data.Snapshot

@Composable
fun HomeScreen(onSetup: () -> Unit) {
    val s by Monitor.snapshot.collectAsStateWithLifecycle()
    val acc by Access.state.collectAsStateWithLifecycle()
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    val cpuHist = remember { mutableStateListOf<Float>() }
    val pwHist = remember { mutableStateListOf<Float>() }
    DisposableEffect(Unit) {
        Monitor.need("home", Needs(procs = true))
        onDispose { Monitor.need("home", null) }
    }
    LaunchedEffect(s) {
        s.cpuPct?.let { cpuHist.add(it); if (cpuHist.size > 40) cpuHist.removeAt(0) }
        s.powerW?.let { pwHist.add(it); if (pwHist.size > 40) pwHist.removeAt(0) }
    }
    AnimatedContent(
        targetState = detail,
        transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
        label = "home"
    ) { d ->
        when (d) {
            null -> HomeMain(s, acc, cpuHist, pwHist, { detail = it }, onSetup)
            "mem" -> MemoryDetail(s) { detail = null }
            else -> CpuDetail(s) { detail = null }
        }
    }
}

@Composable
private fun HomeMain(
    s: Snapshot, acc: AccessState, cpuHist: List<Float>, pwHist: List<Float>,
    onOpen: (String) -> Unit, onSetup: () -> Unit
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Banner(acc.level)
        Gap(12)
        if (acc.level == Level.BASIC) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.home_basic_body), fontSize = 12.sp, color = muted, modifier = Modifier.weight(1f))
                TextButton(onClick = onSetup) { Text(stringResource(R.string.home_setup)) }
            }
            Gap(4)
        }

        Tile(Modifier.fillMaxWidth(), { onOpen("mem") }) {
            TLabel(stringResource(R.string.home_memory))
            TValue("%.1f".format(s.ramUsedMb / 1024f), "GB / %.1f".format(s.ramTotalMb / 1024f))
            Meter(if (s.ramTotalMb > 0) s.ramUsedMb.toFloat() / s.ramTotalMb else 0f)
            TSub(stringResource(R.string.home_swap) + " %.1f / %.1f GB".format(s.swapUsedMb / 1024f, s.swapTotalMb / 1024f))
        }
        Gap(10)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile(Modifier.weight(1f), { onOpen("cpu") }) {
                TLabel(stringResource(R.string.home_cpu))
                TValue(s.cpuPct?.let { "%.0f".format(it) } ?: "--", "%")
                val f = s.clusters.mapNotNull { it.freqMhz }
                TSub(if (f.isEmpty()) "--" else "${f.min()} \u2013 ${f.max()} MHz")
                Gap(8)
                Sparkline(cpuHist)
            }
            Tile(Modifier.weight(1f)) {
                TLabel(stringResource(R.string.home_gpu))
                when {
                    s.gpuPct != null -> {
                        TValue("%.0f".format(s.gpuPct), "%")
                        TSub(s.gpuMhz?.let { "$it MHz" } ?: "")
                    }
                    s.gpuMhz != null -> {
                        TValue("${s.gpuMhz}", "MHz")
                        TSub(stringResource(R.string.home_gpu_load_na))
                    }
                    else -> {
                        TValue("--")
                        TSub(stringResource(R.string.home_gpu_na))
                    }
                }
            }
        }
        Gap(10)
        Tile(Modifier.fillMaxWidth()) {
            TLabel(stringResource(R.string.home_battery))
            TValue(s.powerW?.let { "%.1f".format(it) } ?: "--", "W")
            TSub(
                listOfNotNull(
                    stringResource(if (s.charging) R.string.home_charging else R.string.home_discharging),
                    s.battTempC?.let { "%.0f \u00B0C".format(it) },
                    s.socTempC?.let { stringResource(R.string.home_soc_temp) + " %.0f \u00B0C".format(it) },
                    "${s.battPct}%"
                ).joinToString(" \u00B7 ")
            )
            Gap(8)
            Sparkline(pwHist)
        }

        SectionLabel(stringResource(R.string.home_top_apps))
        if (s.procs.isEmpty()) {
            Text(stringResource(R.string.home_no_apps), color = muted, modifier = Modifier.padding(vertical = 10.dp))
        }
        s.procs.forEachIndexed { i, p -> ListRow(p.name, value = "%.0f%%".format(p.cpuPct), divider = i > 0) }
    }
}
