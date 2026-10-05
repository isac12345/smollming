package com.smollming.monitor.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.R
import com.smollming.monitor.data.Record
import com.smollming.monitor.data.RecordStore
import com.smollming.monitor.data.stats
import java.text.DateFormat
import java.util.Date

private fun clock(sec: Float): String { val s = sec.toInt(); return "%d:%02d".format(s / 60, s % 60) }

@Composable
fun RecordsScreen() {
    val ctx = LocalContext.current
    val recs by RecordStore.records.collectAsStateWithLifecycle()
    var sel by rememberSaveable { mutableStateOf<String?>(null) }
    var metric by rememberSaveable { mutableStateOf("fps") }
    var pending by remember { mutableStateOf<Record?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val r = pending
        if (uri != null && r != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(RecordStore.csv(r).toByteArray()) }
                Toast.makeText(ctx, R.string.rec_exported, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
        }
    }
    val rec = recs.firstOrNull { it.id == sel }
    BackHandler(enabled = rec != null) { sel = null }
    val fmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

    Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
        if (rec == null) {
            Text(stringResource(R.string.rec_count, recs.size), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Gap(10)
            if (recs.isEmpty()) {
                Text(stringResource(R.string.rec_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            recs.forEach { r ->
                SCard(modifier = Modifier.clickable { sel = r.id }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.label, fontWeight = FontWeight.SemiBold)
                            Text(
                                fmt.format(Date(r.startedAt)) + " \u00B7 " + clock(r.samples.last().t),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text("%.0f FPS".format(r.stats().avg), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    }
                }
            }
        } else {
            val st = rec.stats()
            TextButton(onClick = { sel = null }) { Text("\u2039 " + stringResource(R.string.rec_back)) }
            SCard(rec.label) {
                Text(fmt.format(Date(rec.startedAt)), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Gap(6)
                Chips(
                    listOf(
                        "fps" to stringResource(R.string.m_fps), "cpu" to stringResource(R.string.m_cpu),
                        "gpu" to stringResource(R.string.m_gpu), "power" to stringResource(R.string.m_power),
                        "temp" to stringResource(R.string.m_temp)
                    ), metric
                ) { metric = it }
                Gap(8)
                LineChart(
                    when (metric) {
                        "cpu" -> rec.samples.map { it.cpu }
                        "gpu" -> rec.samples.map { it.gpu }
                        "power" -> rec.samples.map { it.power }
                        "temp" -> rec.samples.map { it.temp }
                        else -> rec.samples.map { it.fps }
                    }
                )
            }
            SCard {
                KV(stringResource(R.string.rec_avg), "%.1f FPS".format(st.avg))
                KV(stringResource(R.string.rec_max), "%.0f".format(st.max))
                KV(stringResource(R.string.rec_min), "%.0f".format(st.min))
                KV(stringResource(R.string.rec_low1), "%.1f".format(st.low1))
                KV(stringResource(R.string.rec_low5), "%.1f".format(st.low5))
                KV(stringResource(R.string.rec_jank), st.jank.toString())
                KV(stringResource(R.string.rec_duration), clock(st.seconds))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    pending = rec
                    export.launch("smollming_${rec.label.replace(Regex("[^A-Za-z0-9]+"), "_")}_${rec.startedAt / 1000}.csv")
                }) { Text(stringResource(R.string.rec_export)) }
                OutlinedButton(onClick = { RecordStore.delete(rec.id); sel = null }) { Text(stringResource(R.string.rec_delete)) }
            }
        }
    }
}
