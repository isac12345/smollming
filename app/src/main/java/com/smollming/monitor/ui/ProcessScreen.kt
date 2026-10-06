package com.smollming.monitor.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.R
import com.smollming.monitor.access.Access
import com.smollming.monitor.access.Level
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.Needs
import com.smollming.monitor.data.ProcLoad

/** Processes and their threads. Data is read only while this page is open. */
@Composable
fun ProcessScreen(onBack: () -> Unit) {
    val s by Monitor.snapshot.collectAsStateWithLifecycle()
    val acc by Access.state.collectAsStateWithLifecycle()
    var sel by remember { mutableStateOf<ProcLoad?>(null) }
    LaunchedEffect(sel) { Monitor.need("proc", Needs(procs = true, threadPid = sel?.pid ?: 0)) }
    DisposableEffect(Unit) { onDispose { Monitor.need("proc", null) } }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val cur = sel
    if (cur == null) {
        DetailPage(stringResource(R.string.proc_title), onBack) {
            if (acc.level == Level.BASIC) Text(stringResource(R.string.home_basic_body), fontSize = 12.sp, color = muted)
            else Text(stringResource(R.string.proc_tap), fontSize = 12.sp, color = muted)
            Gap(4)
            if (s.procs.isEmpty()) Text(stringResource(R.string.home_no_apps), color = muted)
            s.procs.forEachIndexed { i, p ->
                ListRow(p.name, value = "%.0f%%".format(p.cpuPct), divider = i > 0, onClick = { sel = p })
            }
        }
    } else {
        DetailPage(cur.name, { sel = null }) {
            if (s.threads.isEmpty()) Text(stringResource(R.string.home_no_apps), color = muted)
            s.threads.forEachIndexed { i, t ->
                ListRow(t.name, value = "%.0f%% \u00B7 %s %d".format(t.cpuPct, stringResource(R.string.ov_core), t.core), divider = i > 0)
            }
        }
    }
}
