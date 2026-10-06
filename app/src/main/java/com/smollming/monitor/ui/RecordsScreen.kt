package com.smollming.monitor.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
    var more by remember { mutableStateOf(false) }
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
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        if (rec == null) {
            Text(stringResource(R.string.tab_fps), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.rec_count, recs.size), fontSize = 12.sp, color = muted)
            Gap(8)
            if (recs.isEmpty()) Text(stringResource(R.string.rec_empty), color = muted)
            recs.forEachIndexed { i, r ->
                ListRow(
                    r.label, fmt.format(Date(r.startedAt)) + " \u00B7 " + clock(r.samples.last().t),
                    divider = i > 0, onClick = { sel = r.id; more = false },
                    trailing = {
                        Text("%.0f".format(r.stats().avg), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(" fps", color = muted)
                    }
                )
            }
        } else {
            val st = rec.stats()
            TextButton(onClick = { sel = null }) { Text("\u2039 " + stringResource(R.string.rec_back)) }
            Text(rec.label + " \u00B7 " + fmt.format(Date(rec.startedAt)), fontSize = 12.sp, color = muted)
            Row(verticalAlignment = Alignment.Bottom) {
                Text("%.1f".format(st.avg), fontSize = 44.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1.3).sp)
                Text(stringResource(R.string.rec_avg_unit), color = muted, modifier = Modifier.padding(start = 6.dp, bottom = 9.dp))
            }
            Gap(6)
            TextTabs(
                listOfNotNull(
                    "fps" to stringResource(R.string.m_fps), "ft" to stringResource(R.string.m_ft),
                    "cpu" to stringResource(R.string.m_cpu),
                    if (rec.samples.any { it.gpu > 0f }) "gpu" to stringResource(R.string.m_gpu) else null,
                    "power" to stringResource(R.string.m_power), "temp" to stringResource(R.string.m_temp)
                ), metric
            ) { metric = it }
            Gap(8)
            LineChart(
                when (metric) {
                    "ft" -> rec.samples.map { if (it.fps > 0f) 1000f / it.fps else 0f }
                    "cpu" -> rec.samples.map { it.cpu }
                    "gpu" -> rec.samples.map { it.gpu }
                    "power" -> rec.samples.map { it.power }
                    "temp" -> rec.samples.map { it.temp }
                    else -> rec.samples.map { it.fps }
                }
            )
            Gap(6)
            JankStrip(rec.samples.map { it.fps })
            Text(stringResource(R.string.rec_jank_hint), fontSize = 12.sp, color = muted)
            Gap(8)
            ListRow(stringResource(R.string.rec_low1), value = "%.1f".format(st.low1), divider = false)
            ListRow(stringResource(R.string.rec_jank), value = stringResource(R.string.rec_times, st.jank))
            ListRow(stringResource(R.string.rec_duration), value = clock(st.seconds))
            AnimatedVisibility(more) {
                Column {
                    ListRow(stringResource(R.string.rec_low5), value = "%.1f".format(st.low5))
                    ListRow(stringResource(R.string.rec_max), value = "%.0f".format(st.max))
                    ListRow(stringResource(R.string.rec_min), value = "%.0f".format(st.min))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { more = !more }) {
                    Text(stringResource(if (more) R.string.more_hide else R.string.more_show), color = muted)
                }
                TextButton(onClick = {
                    pending = rec
                    export.launch("smollming_${rec.label.replace(Regex("[^A-Za-z0-9]+"), "_")}_${rec.startedAt / 1000}.csv")
                }) { Text(stringResource(R.string.rec_export)) }
                TextButton(onClick = { RecordStore.delete(rec.id); sel = null }) {
                    Text(stringResource(R.string.rec_delete), color = muted)
                }
            }
        }
    }
}
