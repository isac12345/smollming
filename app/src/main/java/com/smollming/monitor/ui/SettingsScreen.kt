package com.smollming.monitor.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.BuildConfig
import com.smollming.monitor.R
import com.smollming.monitor.access.Access
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.core.UiState
import com.smollming.monitor.core.findActivity
import com.smollming.monitor.data.DeviceInfo
import com.smollming.monitor.data.Monitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ask the system not to close Smollming in the background (the panel needs the service to stay alive). */
fun openKeepAlive(ctx: android.content.Context) {
    val pkg = Uri.parse("package:" + ctx.packageName)
    val asked = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    val first = if (asked) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
    else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
    try { ctx.startActivity(first.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {
        try { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}

/** Choose and check Basic / Shizuku / Root. Used in Settings and in onboarding. */
@Composable
fun AccessPanel() {
    val ctx = LocalContext.current
    val st by Access.state.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(Prefs.accessMode) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Text(stringResource(R.string.st_access_desc), fontSize = 12.sp, color = muted)
        Gap(8)
        Chips(
            listOf(
                "basic" to stringResource(R.string.mode_basic),
                "shizuku" to stringResource(R.string.mode_shizuku),
                "root" to stringResource(R.string.mode_root)
            ), mode
        ) { mode = it; Prefs.accessMode = it; Access.refresh() }
        Gap(8)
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
    // Settings stays quiet: no button sounds here (the sound switch itself is the only audio control).
    CompositionLocalProvider(LocalButtonSound provides false) {
        ScreenSwitch(device) { d -> if (d) DeviceScreen { device = false } else SettingsMain { device = true } }
    }
}

@Composable
private fun SettingsMain(onDevice: () -> Unit) {
    val ctx = LocalContext.current
    val acc by Access.state.collectAsStateWithLifecycle()
    var lang by remember { mutableStateOf(Prefs.language) }
    var theme by remember { mutableStateOf(Prefs.theme) }
    var wall by remember { mutableStateOf(Prefs.wallpaper) }
    var iv by remember { mutableStateOf(Prefs.intervalMs.coerceIn(1000, 3000).toString()) }
    var mult by remember { mutableStateOf(Prefs.calMult) }
    var dual by remember { mutableStateOf(Prefs.calDual) }
    var unit by remember { mutableStateOf(Prefs.calUnit) }
    var boot by remember { mutableStateOf(Prefs.bootStart) }
    var fm by remember { mutableStateOf(Prefs.fpsMethod) }
    val permOk = Settings.canDrawOverlays(ctx)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val langName = when (lang) { "en" -> "English"; "in" -> "Bahasa Indonesia"; else -> stringResource(R.string.lang_system) }
    val themeName = when (theme) {
        "light" -> stringResource(R.string.th_light); "dark" -> stringResource(R.string.th_dark)
        else -> stringResource(R.string.th_system)
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(stringResource(R.string.tab_settings), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Gap(8)
        SettingRow(stringResource(R.string.st_access), stringResource(levelRes(acc.level))) { AccessPanel() }
        SettingRow(
            stringResource(R.string.st_permissions),
            stringResource(if (permOk) R.string.perm_all_ok else R.string.perm_missing)
        ) { PermissionRows(all = true) }
        ListRow(stringResource(R.string.st_check), onClick = onDevice, trailing = { Text("\u203A", color = muted) })
        SettingRow(stringResource(R.string.st_language), langName) {
            Chips(
                listOf("system" to stringResource(R.string.lang_system), "en" to "English", "in" to "Bahasa Indonesia"), lang
            ) { lang = it; Prefs.language = it; ctx.findActivity()?.recreate() }
        }
        SettingRow(stringResource(R.string.st_theme), themeName) {
            Chips(
                listOf(
                    "system" to stringResource(R.string.th_system),
                    "light" to stringResource(R.string.th_light),
                    "dark" to stringResource(R.string.th_dark)
                ), theme
            ) { theme = it; Prefs.theme = it; UiState.theme = it }
        }
        SwitchRow(stringResource(R.string.st_wallpaper), checked = wall) { wall = it; Prefs.wallpaper = it; UiState.wallpaper = it }
        SettingRow(stringResource(R.string.st_sampling), when (iv) { "2000" -> stringResource(R.string.iv_2); "3000" -> stringResource(R.string.iv_3); else -> stringResource(R.string.iv_1) }) {
            Chips(
                listOf("1000" to stringResource(R.string.iv_1), "2000" to stringResource(R.string.iv_2), "3000" to stringResource(R.string.iv_3)), iv
            ) { iv = it; Prefs.intervalMs = it.toInt() }
        }
        SettingRow(
            stringResource(R.string.st_fpsm),
            stringResource(when (fm) { "light" -> R.string.fm_light; "detail" -> R.string.fm_detail; else -> R.string.fm_auto }),
            stringResource(R.string.st_fpsm_desc)
        ) {
            Chips(
                listOf("auto" to stringResource(R.string.fm_auto), "light" to stringResource(R.string.fm_light), "detail" to stringResource(R.string.fm_detail)), fm
            ) { fm = it; Prefs.fpsMethod = it }
        }
        SettingRow(stringResource(R.string.st_battery), "%.1fx".format(mult / 100f), stringResource(R.string.st_battery_desc)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.st_mult), modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { mult = (mult - 10).coerceAtLeast(10); Prefs.calMult = mult }) { Text("-") }
                Text("%.1fx".format(mult / 100f), modifier = Modifier.padding(horizontal = 12.dp))
                OutlinedButton(onClick = { mult = (mult + 10).coerceAtMost(500); Prefs.calMult = mult }) { Text("+") }
            }
            Gap(8)
            Chips(listOf("auto" to stringResource(R.string.unit_auto), "ua" to "\u00B5A", "ma" to "mA"), unit) {
                unit = it; Prefs.calUnit = it
            }
            SwitchRow(stringResource(R.string.st_dual), checked = dual, divider = false) { dual = it; Prefs.calDual = it }
        }
        SwitchRow(stringResource(R.string.st_boot), checked = boot) { boot = it; Prefs.bootStart = it }
        ListRow(
            stringResource(R.string.st_keep), stringResource(R.string.st_keep_desc), onClick = { openKeepAlive(ctx) },
            value = if (ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)) stringResource(R.string.fl_allowed) else null,
            valueColor = MaterialTheme.colorScheme.secondary,
            trailing = { Text("  \u203A", color = muted) }
        )
        Gap(16)
        AboutTheme()
        Gap(8)
        Text(stringResource(R.string.about_text), fontSize = 12.sp, color = muted)
        Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), fontSize = 12.sp, color = muted)
    }
}

@Composable
fun DeviceScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val snap by Monitor.snapshot.collectAsStateWithLifecycle()
    val specs = remember { DeviceInfo.specs(ctx) }
    var caps by remember { mutableStateOf<List<Pair<Int, Int>>?>(null) }
    var run by remember { mutableStateOf(0) }
    LaunchedEffect(run) {
        caps = null
        caps = withContext(Dispatchers.IO) { DeviceInfo.probe(ctx) }
    }
    BackHandler(onBack = onBack)
    val list = caps
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        TextButton(onClick = onBack) { Text("\u2039 " + stringResource(R.string.rec_back)) }
        Text(stringResource(R.string.st_phone), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Gap(8)
        DeviceInfo.basics(ctx).forEach { KV(stringResource(it.first), it.second) }
        specs.forEach { KV(stringResource(it.first), it.second) }
        if (snap.clusters.isNotEmpty()) {
            KV(stringResource(R.string.specs_clusters), snap.clusters.joinToString(" + ") { it.cores.toString() })
        }
        if (snap.sensors.isNotEmpty()) KV(stringResource(R.string.specs_sensors), snap.sensors.size.toString())
        SectionLabel(stringResource(R.string.dev_support))
        if (list == null) {
            Text(stringResource(R.string.dev_checking), color = muted, modifier = Modifier.padding(top = 10.dp))
            LoadingDots()
        } else {
            list.forEachIndexed { i, (label, status) ->
                ListRow(
                    stringResource(label), divider = i > 0,
                    value = stringResource(when (status) {
                        0 -> R.string.cap_ok
                        1 -> R.string.cap_needs
                        3 -> R.string.cap_freq_only
                        else -> R.string.cap_no
                    }),
                    valueColor = when (status) {
                        0 -> MaterialTheme.colorScheme.secondary
                        3 -> MaterialTheme.colorScheme.primary
                        else -> muted
                    }
                )
            }
            TextButton(onClick = { run++ }) { Text(stringResource(R.string.dev_again)) }
        }
    }
}


/** Theme picker, voice lines and the theme's CREDITS.txt. The credits are always reachable from here. */
@Composable
private fun AboutTheme() {
    val ctx = LocalContext.current
    val cur = Themes.current ?: return
    val all = remember { Themes.list(ctx) }
    var showCredits by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SectionLabel(stringResource(R.string.st_about))
    if (all.size > 1) {
        SettingRow(stringResource(R.string.st_character), cur.name) {
            Chips(all.map { it.id to it.name }, cur.id) { Themes.select(ctx, it) }
        }
    } else {
        KV(stringResource(R.string.st_character), cur.name)
    }
    var sfx by remember { mutableStateOf(Prefs.sfx) }
    SwitchRow(stringResource(R.string.st_sfx), stringResource(R.string.st_sfx_sub), checked = sfx, divider = false) {
        sfx = it; Prefs.sfx = it
    }
    if (sfx) {
        var pack by remember { mutableStateOf(Prefs.sfxPack) }
        Chips(listOf("standard" to stringResource(R.string.sfx_standard), "mix" to stringResource(R.string.sfx_mix)), pack) {
            pack = it; Prefs.sfxPack = it
        }
    }
    TextButton(onClick = { showCredits = !showCredits }) {
        Text(stringResource(if (showCredits) R.string.st_credits_hide else R.string.st_credits))
    }
    Appear(showCredits) {
        val text = remember(cur.id) { Themes.credits(ctx) }
        Text(text, fontSize = 12.sp, color = muted, modifier = Modifier.padding(bottom = 6.dp))
    }
}
