package com.smollming.monitor.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.R
import com.smollming.monitor.access.Access
import com.smollming.monitor.access.Level
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.Needs

private fun pct(v: Float?) = v?.let { "%.0f%%".format(it) } ?: "--"

@Composable
fun HomeScreen(onSetup: () -> Unit) {
    val s by Monitor.snapshot.collectAsStateWithLifecycle()
    val acc by Access.state.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        Monitor.need("home", Needs(procs = true))
        onDispose { Monitor.need("home", null) }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
        Banner(acc.level)

        if (acc.level == Level.BASIC) {
            SCard(stringResource(R.string.home_basic_title)) {
                Text(stringResource(R.string.home_basic_body), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onSetup) { Text(stringResource(R.string.home_setup)) }
            }
        }

        SCard(stringResource(R.string.home_memory)) {
            Big("%.1f".format(s.ramUsedMb / 1024f), "/ %.1f GB".format(s.ramTotalMb / 1024f))
            Gap(6)
            Meter(if (s.ramTotalMb > 0) s.ramUsedMb.toFloat() / s.ramTotalMb else 0f, Color(0xFFD9890B))
            KV(stringResource(R.string.home_swap), "%.1f / %.1f GB".format(s.swapUsedMb / 1024f, s.swapTotalMb / 1024f))
        }

        SCard(stringResource(R.string.home_cpu)) {
            Big(pct(s.cpuPct), if (s.cpuEstimated) stringResource(R.string.home_cpu_est) else "")
            Gap(4)
            s.clusters.forEach { c ->
                KV(
                    stringResource(R.string.home_cluster, c.index + 1, c.cores),
                    pct(c.loadPct) + (c.freqMhz?.let { " \u00B7 $it MHz" } ?: "")
                )
            }
        }

        SCard(stringResource(R.string.home_gpu)) {
            if (s.gpuPct == null && s.gpuMhz == null) {
                Text(stringResource(R.string.home_gpu_na), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Big(pct(s.gpuPct), s.gpuMhz?.let { "$it MHz" } ?: "")
                Gap(6)
                Meter((s.gpuPct ?: 0f) / 100f, Color(0xFF0E9F8E))
            }
        }

        SCard(stringResource(R.string.home_battery)) {
            val state = stringResource(if (s.charging) R.string.home_charging else R.string.home_discharging)
            KV(stringResource(R.string.home_power), (s.powerW?.let { "%.1f W".format(it) } ?: "--") + " ($state)")
            KV(stringResource(R.string.home_level), "${s.battPct}%")
            KV(stringResource(R.string.home_batt_temp), s.battTempC?.let { "%.1f \u00B0C".format(it) } ?: "--")
            s.socTempC?.let { KV(stringResource(R.string.home_soc_temp), "%.0f \u00B0C".format(it)) }
        }

        SCard(stringResource(R.string.home_top_apps)) {
            if (s.procs.isEmpty()) {
                Text(stringResource(R.string.home_no_apps), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                s.procs.forEach { KV(it.name, "%.0f%%".format(it.cpuPct)) }
            }
        }
    }
}
