package com.smollming.monitor.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.R
import com.smollming.monitor.data.Record
import com.smollming.monitor.data.RecordStore
import com.smollming.monitor.data.Stats
import com.smollming.monitor.data.dips
import com.smollming.monitor.data.stats
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun clock(sec: Float): String { val s = sec.toInt(); return "%d:%02d".format(s / 60, s % 60) }

private fun fmtMetric(metric: String, v: Float): String = when (metric) {
    "ft" -> String.format(Locale.US, "%.1f ms", v)
    "cpu", "gpu" -> String.format(Locale.US, "%.0f%%", v)
    "power" -> String.format(Locale.US, "%.2f W", v)
    "temp" -> String.format(Locale.US, "%.1f \u00B0C", v)
    else -> String.format(Locale.US, "%.0f fps", v)
}

@Composable
private fun Avatar(label: String) {
    val c = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.2f)),
        contentAlignment = Alignment.Center
    ) {
        Text(label.firstOrNull()?.uppercaseChar()?.toString() ?: "?", color = c, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

@Composable
private fun StabilityBadge(st: Stats) {
    val ok = st.stability >= 90
    val c = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    val word = stringResource(if (ok) R.string.rec_stable else R.string.rec_unstable)
    Text(
        "$word \u00B7 ${st.stability}%", fontSize = 11.sp, color = c, maxLines = 1,
        modifier = Modifier.background(c.copy(alpha = 0.16f), RoundedCornerShape(99.dp)).padding(horizontal = 9.dp, vertical = 3.dp)
    )
}

@Composable
fun RecordsScreen() {
    val ctx = LocalContext.current
    val recs by RecordStore.records.collectAsStateWithLifecycle()
    var sel by rememberSaveable { mutableStateOf<String?>(null) }
    var metric by rememberSaveable { mutableStateOf("fps") }
    var filter by rememberSaveable { mutableStateOf("") }
    var pending by remember { mutableStateOf<Record?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val r = pending
        if (uri != null && r != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(RecordStore.csv(r).toByteArray()) }
                Notice.show(ctx.getString(R.string.rec_exported))
            } catch (_: Exception) {}
        }
    }
    val statMap = remember(recs) { recs.associate { it.id to it.stats() } }
    val rec = recs.firstOrNull { it.id == sel }
    BackHandler(enabled = rec != null) { sel = null }
    val fmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    val cs = MaterialTheme.colorScheme
    val muted = cs.onSurfaceVariant

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        if (rec == null) {
            Text(stringResource(R.string.tab_fps), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Gap(10)
            if (recs.isEmpty()) {
                Text(stringResource(R.string.rec_empty), color = muted)
            } else {
                val avgAll = statMap.values.map { it.avg }.average().toFloat()
                val top = statMap.values.maxOfOrNull { it.avg } ?: 0f
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile(stringResource(R.string.rec_sum_count), recs.size.toString(), Modifier.weight(1f))
                    StatTile(stringResource(R.string.rec_avg), Math.round(avgAll).toString(), Modifier.weight(1f))
                    StatTile(stringResource(R.string.rec_sum_top), Math.round(top).toString(), Modifier.weight(1f))
                }
                Gap(12)
                val labels = recs.map { it.label }.distinct()
                val f = if (filter in labels) filter else ""
                if (labels.size > 1) {
                    Chips(listOf("" to stringResource(R.string.rec_all)) + labels.map { it to it }, f) { filter = it }
                }
                recs.filter { f.isEmpty() || it.label == f }.forEach { r ->
                    val st = statMap[r.id] ?: r.stats()
                    Tile(Modifier.fillMaxWidth().padding(top = 10.dp), onClick = { sel = r.id }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(r.label)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(r.label, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(fmt.format(Date(r.startedAt)) + " \u00B7 " + clock(st.seconds), fontSize = 12.sp, color = muted, maxLines = 1)
                            }
                            FpsRing(st.avg, st.target, 48.dp)
                        }
                        HorizontalDivider(Modifier.padding(top = 12.dp), color = cs.outlineVariant)
                        Row(
                            Modifier.fillMaxWidth().padding(top = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                        ) {
                            StabilityBadge(st)
                            MiniLine(r.samples.map { it.fps }, Modifier.width(96.dp).height(26.dp))
                        }
                    }
                }
            }
        } else {
            val st = statMap[rec.id] ?: rec.stats()
            TextButton(onClick = { sel = null }) { Text("\u2039 " + stringResource(R.string.rec_back)) }
            Tile(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(rec.label)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(rec.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(fmt.format(Date(rec.startedAt)), fontSize = 12.sp, color = muted)
                    }
                }
                Gap(14)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    FpsRing(st.avg, st.target, 92.dp, big = true)
                    Column {
                        TLabel(stringResource(R.string.rec_avg_label))
                        Text(String.format(Locale.US, "%.1f", st.avg), fontSize = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)
                        Gap(6)
                        StabilityBadge(st)
                    }
                }
            }
            Gap(10)
            Tile(Modifier.fillMaxWidth()) {
                TextTabs(
                    listOfNotNull(
                        "fps" to stringResource(R.string.m_fps), "ft" to stringResource(R.string.m_ft),
                        "cpu" to stringResource(R.string.m_cpu),
                        if (rec.samples.any { it.gpu > 0f }) "gpu" to stringResource(R.string.m_gpu) else null,
                        "power" to stringResource(R.string.m_power), "temp" to stringResource(R.string.m_temp)
                    ), metric
                ) { metric = it }
                Gap(6)
                ScrubChart(
                    values = when (metric) {
                        "ft" -> rec.samples.map { if (it.fps > 0f) 1000f / it.fps else 0f }
                        "cpu" -> rec.samples.map { it.cpu }
                        "gpu" -> rec.samples.map { it.gpu }
                        "power" -> rec.samples.map { it.power }
                        "temp" -> rec.samples.map { it.temp }
                        else -> rec.samples.map { it.fps }
                    },
                    times = rec.samples.map { it.t },
                    unit = { v -> fmtMetric(metric, v) },
                    hint = stringResource(R.string.rec_touch)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("0:00", fontSize = 12.sp, color = muted)
                    Text(clock(st.seconds), fontSize = 12.sp, color = muted)
                }
                Gap(8)
                JankStrip(rec.samples.map { it.fps })
                Text(stringResource(R.string.rec_jank_hint), fontSize = 12.sp, color = muted)
            }
            Gap(10)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(stringResource(R.string.rec_low1), String.format(Locale.US, "%.1f", rec.session?.low1 ?: st.low1), Modifier.weight(1f))
                StatTile(stringResource(R.string.rec_low01), (rec.session?.low01 ?: st.low01)?.let { String.format(Locale.US, "%.1f", it) } ?: "N/A", Modifier.weight(1f))
                StatTile(stringResource(R.string.rec_low5), String.format(Locale.US, "%.1f", st.low5), Modifier.weight(1f))
                StatTile(stringResource(R.string.rec_jank), st.jank.toString() + "x", Modifier.weight(1f))
            }
            Gap(8)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(stringResource(R.string.rec_max), Math.round(st.max).toString(), Modifier.weight(1f))
                StatTile(stringResource(R.string.rec_min), Math.round(st.min).toString(), Modifier.weight(1f))
                StatTile(stringResource(R.string.rec_duration), clock(st.seconds), Modifier.weight(1f))
            }
            val dips = rec.dips()
            if (dips.isNotEmpty()) {
                SectionLabel(stringResource(R.string.rec_moments))
                dips.forEachIndexed { i, d ->
                    ListRow(clock(d.first), value = String.format(Locale.US, "%.0f fps", d.second), divider = i > 0)
                }
            }
            // Warnings come straight from the recorded peaks. The saved temperature is the chip's, or the battery's
            // when the chip does not report one, so the text only says "temperature".
            val maxTemp = rec.samples.maxOfOrNull { it.temp } ?: 0f
            val maxGpu = rec.samples.maxOfOrNull { it.gpu } ?: 0f
            val warns = ArrayList<String>()
            if (maxTemp >= 80f) warns.add(stringResource(R.string.rec_warn_temp, Math.round(maxTemp)))
            if (maxGpu >= 95f) warns.add(stringResource(R.string.rec_warn_gpu, Math.round(maxGpu)))
            if (warns.isNotEmpty()) {
                SectionLabel(stringResource(R.string.rec_warnings))
                warns.forEach { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 3.dp)) }
            }
            if (rec.threadStats.isNotEmpty()) {
                SectionLabel(stringResource(R.string.rec_threads))
                rec.threadStats.forEachIndexed { i, t ->
                    ListRow(t.name, value = String.format(Locale.US, "%.0f%% / %.0f%%", t.avgPct, t.maxPct), divider = i > 0)
                }
                Text(stringResource(R.string.rec_threads_hint), fontSize = 12.sp, color = muted)
            }
            Gap(16)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        pending = rec
                        export.launch("smollming_${rec.label.replace(Regex("[^A-Za-z0-9]+"), "_")}_${rec.startedAt / 1000}.csv")
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.rec_export)) }
                OutlinedButton(onClick = { RecordStore.delete(rec.id); sel = null }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.rec_delete))
                }
            }
            Gap(8)
        }
    }
}
