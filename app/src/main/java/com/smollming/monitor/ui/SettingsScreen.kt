package com.smollming.monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.BuildConfig
import com.smollming.monitor.R
import com.smollming.monitor.access.Access
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.core.UiState
import com.smollming.monitor.core.findActivity
import com.smollming.monitor.data.DeviceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Choose and check Shizuku / Root / Basic. Shared by onboarding and settings. */
@Composable
fun AccessCard() {
    val ctx = LocalContext.current
    val st by Access.state.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(Prefs.accessMode) }
    SCard(stringResource(R.string.st_access)) {
        Text(stringResource(R.string.st_access_desc), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(8)
        Chips(
            listOf(
                "basic" to stringResource(R.string.mode_basic),
                "shizuku" to stringResource(R.string.mode_shizuku),
                "root" to stringResource(R.string.mode_root)
            ), mode
        ) { mode = it; Prefs.accessMode = it; Access.refresh() }
        Gap(8)
        KV(stringResource(R.string.acc_active), stringResource(levelRes(st.level)))
        when (mode) {
            "shizuku" -> {
                Text(stringResource(when {
                    !st.shizukuInstalled -> R.string.acc_shizuku_missing
                    !st.shizukuRunning -> R.string.acc_shizuku_stopped
                    !st.shizukuGranted -> R.string.acc_shizuku_need_perm
                    else -> R.string.acc_shizuku_ok
                }))
                Gap(6)
                if (!st.shizukuInstalled) {
                    Button(onClick = { Access.openShizuku(ctx) }) { Text(stringResource(R.string.btn_get_shizuku)) }
                } else if (!st.shizukuRunning) {
                    Button(onClick = { Access.openShizuku(ctx) }) { Text(stringResource(R.string.btn_open_shizuku)) }
                } else if (!st.shizukuGranted) {
                    Button(onClick = { Access.requestShizuku() }) { Text(stringResource(R.string.btn_allow_shizuku)) }
                }
            }
            "root" -> {
                Text(stringResource(when (st.rootOk) {
                    null -> R.string.acc_root_unknown
                    true -> R.string.acc_root_ok
                    false -> R.string.acc_root_no
                }))
                Gap(6)
                Button(onClick = { Access.refresh() }) { Text(stringResource(R.string.btn_check_root)) }
            }
            else -> Text(stringResource(R.string.acc_basic))
        }
    }
}

@Composable
fun SettingsScreen() {
    var device by rememberSaveable { mutableStateOf(false) }
    if (device) DeviceScreen { device = false } else SettingsMain { device = true }
}

@Composable
private fun SettingsMain(onDevice: () -> Unit) {
    val ctx = LocalContext.current
    var lang by remember { mutableStateOf(Prefs.language) }
    var theme by remember { mutableStateOf(Prefs.theme) }
    var wall by remember { mutableStateOf(Prefs.wallpaper) }
    var iv by remember { mutableStateOf(Prefs.intervalMs.toString()) }
    var mult by remember { mutableStateOf(Prefs.calMult) }
    var dual by remember { mutableStateOf(Prefs.calDual) }
    var unit by remember { mutableStateOf(Prefs.calUnit) }
    var boot by remember { mutableStateOf(Prefs.bootStart) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
        AccessCard()
        SCard(stringResource(R.string.st_permissions)) { PermissionRows() }

        SCard(stringResource(R.string.st_phone)) {
            Button(onClick = onDevice) { Text(stringResource(R.string.st_check)) }
        }

        SCard(stringResource(R.string.st_display)) {
            Text(stringResource(R.string.st_language)); Gap(4)
            Chips(
                listOf("system" to stringResource(R.string.lang_system), "en" to "English", "in" to "Bahasa Indonesia"), lang
            ) { lang = it; Prefs.language = it; ctx.findActivity()?.recreate() }
            Gap(10)
            Text(stringResource(R.string.st_theme)); Gap(4)
            Chips(
                listOf(
                    "system" to stringResource(R.string.th_system),
                    "light" to stringResource(R.string.th_light),
                    "dark" to stringResource(R.string.th_dark)
                ), theme
            ) { theme = it; Prefs.theme = it; UiState.theme = it }
            ToggleRow(stringResource(R.string.st_wallpaper), null, wall) { wall = it; Prefs.wallpaper = it; UiState.wallpaper = it }
        }

        SCard(stringResource(R.string.st_sampling)) {
            Chips(
                listOf("500" to stringResource(R.string.iv_05), "1000" to stringResource(R.string.iv_1), "2000" to stringResource(R.string.iv_2)), iv
            ) { iv = it; Prefs.intervalMs = it.toInt() }
        }

        SCard(stringResource(R.string.st_battery)) {
            Text(stringResource(R.string.st_battery_desc), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.st_mult), modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { mult = (mult - 10).coerceAtLeast(10); Prefs.calMult = mult }) { Text("-") }
                Text("%.1fx".format(mult / 100f), modifier = Modifier.padding(horizontal = 12.dp))
                OutlinedButton(onClick = { mult = (mult + 10).coerceAtMost(500); Prefs.calMult = mult }) { Text("+") }
            }
            ToggleRow(stringResource(R.string.st_dual), null, dual) { dual = it; Prefs.calDual = it }
            Text(stringResource(R.string.st_unit)); Gap(4)
            Chips(
                listOf("auto" to stringResource(R.string.unit_auto), "ua" to "\u00B5A", "ma" to "mA"), unit
            ) { unit = it; Prefs.calUnit = it }
        }

        SCard {
            ToggleRow(stringResource(R.string.st_boot), null, boot) { boot = it; Prefs.bootStart = it }
        }

        SCard(stringResource(R.string.st_about)) {
            Text(stringResource(R.string.about_text))
            Gap(6)
            Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DeviceScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var caps by remember { mutableStateOf<List<Pair<Int, Int>>?>(null) }
    var run by remember { mutableStateOf(0) }
    LaunchedEffect(run) {
        caps = null
        caps = withContext(Dispatchers.IO) { DeviceInfo.probe(ctx) }
    }
    BackHandler(onBack = onBack)
    val list = caps
    Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
        TextButton(onClick = onBack) { Text("\u2039 " + stringResource(R.string.rec_back)) }
        SCard(stringResource(R.string.st_phone)) {
            DeviceInfo.basics(ctx).forEach { KV(stringResource(it.first), it.second) }
        }
        SCard(stringResource(R.string.dev_support)) {
            if (list == null) {
                Text(stringResource(R.string.dev_checking), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                list.forEach { (label, status) ->
                    KV(stringResource(label), stringResource(when (status) {
                        0 -> R.string.cap_ok
                        1 -> R.string.cap_needs
                        else -> R.string.cap_no
                    }))
                }
                Gap(6)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { run++ }) { Text(stringResource(R.string.dev_again)) }
                }
            }
        }
    }
}
