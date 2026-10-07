package com.smollming.monitor.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smollming.monitor.R
import com.smollming.monitor.access.Access
import com.smollming.monitor.access.Level
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.Needs
import com.smollming.monitor.overlay.MonitorService
import com.smollming.monitor.overlay.loadPanelText

fun openOverlaySettings(ctx: Context) {
    val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
    try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
}

private fun notifGranted(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** Permission rows. With all = false only the missing ones are listed. Returns nothing to show when all is fine. */
@Composable
fun PermissionRows(all: Boolean = true) {
    val ctx = LocalContext.current
    var overlay by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var notif by remember { mutableStateOf(notifGranted(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notif = it }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        overlay = Settings.canDrawOverlays(ctx); notif = notifGranted(ctx)
    }
    val needNotif = Build.VERSION.SDK_INT >= 33
    if (all || !overlay) PermRow(stringResource(R.string.fl_perm_overlay), overlay) { openOverlaySettings(ctx) }
    if (needNotif && (all || !notif)) {
        PermRow(stringResource(R.string.fl_perm_notif), notif) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
}

@Composable
private fun PermRow(label: String, ok: Boolean, onGrant: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        if (ok) Text(stringResource(R.string.fl_allowed), color = MaterialTheme.colorScheme.secondary)
        else Button(onClick = onGrant) { Text(stringResource(R.string.fl_allow)) }
    }
}

@Composable
fun FloatingScreen() {
    val ctx = LocalContext.current
    val acc by Access.state.collectAsStateWithLifecycle()
    val snap by Monitor.snapshot.collectAsStateWithLifecycle()
    var panel by remember { mutableStateOf(Prefs.ovPanel) }
    var thr by remember { mutableStateOf(Prefs.ovThread) }
    var opacity by remember { mutableFloatStateOf(Prefs.ovOpacity.toFloat()) }
    var size by remember { mutableFloatStateOf(Prefs.ovTextSize.toFloat()) }
    var len by remember { mutableStateOf(Prefs.recordSec.toString()) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    DisposableEffect(Unit) {
        Monitor.need("float", Needs())
        onDispose { Monitor.need("float", null) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { panel = Prefs.ovPanel; thr = Prefs.ovThread }

    fun change(on: Boolean, apply: () -> Unit) {
        if (on && !Settings.canDrawOverlays(ctx)) {
            Toast.makeText(ctx, R.string.toast_need_overlay, Toast.LENGTH_LONG).show()
            openOverlaySettings(ctx)
            return
        }
        apply()
        MonitorService.sync(ctx)
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(stringResource(R.string.tab_floating), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Gap(10)
        Text(
            loadPanelText(ctx, snap, withFps = false),
            color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 17.sp,
            modifier = Modifier.background(Color(0xCC0A0E14), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp)
        )
        Gap(6)
        Text(stringResource(R.string.fl_how2), fontSize = 12.sp, color = muted)
        Gap(8)
        PermissionRows(all = false)
        SwitchRow(stringResource(R.string.fl_panel), stringResource(R.string.fl_panel_desc), panel, divider = false) { on ->
            change(on) { panel = on; Prefs.ovPanel = on }
        }
        SwitchRow(stringResource(R.string.fl_thread), stringResource(R.string.fl_thread_desc), thr) { on ->
            change(on) { thr = on; Prefs.ovThread = on }
        }
        if (acc.level == Level.BASIC) {
            Text(stringResource(R.string.fl_need_access), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 6.dp))
        }
        SettingRow(stringResource(R.string.fl_fields), "") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldChip(stringResource(R.string.f_cpu), Prefs.showCpu) { Prefs.showCpu = it }
                FieldChip(stringResource(R.string.f_gpu), Prefs.showGpu) { Prefs.showGpu = it }
                FieldChip(stringResource(R.string.f_ram), Prefs.showRam) { Prefs.showRam = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldChip(stringResource(R.string.f_power), Prefs.showPower) { Prefs.showPower = it }
                FieldChip(stringResource(R.string.f_temp), Prefs.showTemp) { Prefs.showTemp = it }
            }
        }
        SettingRow(stringResource(R.string.fl_look), "") {
            Text(stringResource(R.string.fl_opacity), fontSize = 12.sp, color = muted)
            Slider(
                value = opacity, onValueChange = { opacity = it },
                onValueChangeFinished = { Prefs.ovOpacity = opacity.toInt(); MonitorService.sync(ctx) },
                valueRange = 30f..100f
            )
            Text(stringResource(R.string.fl_size), fontSize = 12.sp, color = muted)
            Slider(
                value = size, onValueChange = { size = it },
                onValueChangeFinished = { Prefs.ovTextSize = size.toInt(); MonitorService.sync(ctx) },
                valueRange = 9f..16f
            )
        }
        SettingRow(
            stringResource(R.string.fl_length),
            stringResource(when (len) { "30" -> R.string.len_30; "60" -> R.string.len_60; "300" -> R.string.len_300; else -> R.string.len_manual })
        ) {
            Chips(
                listOf(
                    "0" to stringResource(R.string.len_manual), "30" to stringResource(R.string.len_30),
                    "60" to stringResource(R.string.len_60), "300" to stringResource(R.string.len_300)
                ), len
            ) { len = it; Prefs.recordSec = it.toInt() }
        }
    }
}
