package com.smollming.monitor.ui

import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.smollming.monitor.R
import com.smollming.monitor.data.MemData
import com.smollming.monitor.data.MemReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun mb(b: Long?): String = if (b == null) "--" else "%.0f MB".format(b / 1048576.0)

@Composable
fun MemoryScreen() {
    var d by remember { mutableStateOf<MemData?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            d = withContext(Dispatchers.IO) { MemReader.read() }
            delay(2000)
        }
    }
    val m = d
    val none = stringResource(R.string.mem_none)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
        Text(stringResource(R.string.mem_readonly), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(10)
        if (m == null) return@Column

        SCard(stringResource(R.string.mem_swap)) {
            if (m.swaps.isEmpty()) Text(none, color = MaterialTheme.colorScheme.onSurfaceVariant)
            m.swaps.forEach { s ->
                val size = s[2].toLongOrNull()?.times(1024); val used = s[3].toLongOrNull()?.times(1024)
                KV(s[0].substringAfterLast('/'), "${mb(used)} / ${mb(size)}")
            }
        }
        SCard(stringResource(R.string.mem_zram)) {
            if (m.zramSize == null) Text(none, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else {
                KV(stringResource(R.string.mem_algo), m.algo ?: "--")
                KV(stringResource(R.string.mem_size), mb(m.zramSize))
                KV(stringResource(R.string.mem_orig), mb(m.orig))
                KV(stringResource(R.string.mem_compr), mb(m.compr))
                val ratio = if (m.orig != null && m.compr != null && m.compr > 0) "%.1fx".format(m.orig.toDouble() / m.compr) else "--"
                KV(stringResource(R.string.mem_ratio), ratio)
            }
        }
        SCard(stringResource(R.string.mem_vm)) {
            if (m.vm.isEmpty()) Text(none, color = MaterialTheme.colorScheme.onSurfaceVariant)
            m.vm.forEach { KV(it.first, it.second) }
        }
        SCard(stringResource(R.string.mem_swapio)) {
            KV(stringResource(R.string.mem_read), mb(m.swapIn))
            KV(stringResource(R.string.mem_written), mb(m.swapOut))
        }
        SCard(stringResource(R.string.mem_info)) {
            if (m.info.isEmpty()) Text(none, color = MaterialTheme.colorScheme.onSurfaceVariant)
            m.info.forEach { KV(it.first, it.second) }
        }
    }
}
