package com.smollming.monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smollming.monitor.R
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

private fun mb(b: Long?): String = if (b == null) "--" else "%.0f MB".format(b / 1048576.0)

/** Key memory numbers first. The long kernel list is hidden behind "Show all". */
@Composable
fun MemoryDetail(s: Snapshot, onBack: () -> Unit) {
    var d by remember { mutableStateOf<MemData?>(null) }
    var more by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            d = withContext(Dispatchers.IO) { MemReader.read() }
            delay(2500)
        }
    }
    val m = d
    val none = stringResource(R.string.mem_none)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    DetailPage(stringResource(R.string.home_memory), onBack) {
        KV(stringResource(R.string.mem_used), "%.1f GB".format(s.ramUsedMb / 1024f))
        KV(stringResource(R.string.mem_avail), "%.1f GB".format((s.ramTotalMb - s.ramUsedMb) / 1024f))
        KV(stringResource(R.string.mem_cache), m?.info?.firstOrNull { it.first == "Cached" }?.second ?: "--")
        KV(stringResource(R.string.home_swap), "%.1f / %.1f GB".format(s.swapUsedMb / 1024f, s.swapTotalMb / 1024f))
        if (m?.zramSize != null) {
            KV(stringResource(R.string.mem_algo), m.algo ?: "--")
            val ratio = if (m.orig != null && m.compr != null && m.compr > 0) "%.1fx".format(m.orig.toDouble() / m.compr) else "--"
            KV(stringResource(R.string.mem_ratio), ratio)
        }
        TextButton(onClick = { more = !more }) {
            Text(stringResource(if (more) R.string.more_hide else R.string.more_show))
        }
        AnimatedVisibility(more) {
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
        Gap(6)
        Text(stringResource(R.string.mem_readonly), fontSize = 12.sp, color = muted)
    }
}

@Composable
fun CpuDetail(s: Snapshot, onBack: () -> Unit) {
    DetailPage(stringResource(R.string.home_cpu), onBack) {
        KV(stringResource(R.string.home_cpu), s.cpuPct?.let { "%.0f%%".format(it) } ?: "--")
        s.clusters.forEach { c ->
            KV(
                stringResource(R.string.home_cluster, c.index + 1, c.cores),
                (c.loadPct?.let { "%.0f%%".format(it) } ?: "--") + (c.freqMhz?.let { " \u00B7 $it MHz" } ?: "")
            )
        }
        if (s.cpuEstimated) Text(stringResource(R.string.home_cpu_est), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
