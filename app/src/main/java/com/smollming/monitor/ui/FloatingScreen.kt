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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import com.smollming.monitor.overlay.PRow
import com.smollming.monitor.overlay.PanelView
import com.smollming.monitor.overlay.fpsText
import com.smollming.monitor.overlay.panelRows
import com.smollming.monitor.overlay.setPanelKey
import com.smollming.monitor.overlay.panelOrder
import com.smollming.monitor.overlay.panelKeyOn
import com.smollming.monitor.overlay.accentColor
import com.smollming.monitor.overlay.PANEL_KEYS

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

private val STYLES = listOf(
    "list" to R.string.st_list, "bar" to R.string.st_bar, "grid" to R.string.st_grid,
    "ring" to R.string.st_ring, "spark" to R.string.st_spark, "mini" to R.string.st_mini
)
private val names2 = mapOf(
    "fps" to R.string.f_fps, "cpu" to R.string.f_cpu, "gpu" to R.string.f_gpu, "ram" to R.string.f_ram,
    "pwr" to R.string.f_power, "tmp" to R.string.f_temp, "batt" to R.string.f_batt, "cur" to R.string.f_current,
    "volt" to R.string.f_voltage, "net" to R.string.f_net, "hz" to R.string.f_hz
)
private val DEMO_FPS = floatArrayOf(60f, 62f, 59f, 61f, 60f, 58f, 60f, 61f, 57f, 60f, 59f, 60f, 61f, 60f, 52f, 58f, 60f, 61f, 60f, 60f)
private val DEMO_ROWS = listOf(
    PRow("cpu", "CPU", "34% \u00B7 2000 MHz", "34%", 34f), PRow("gpu", "GPU", "28% \u00B7 680 MHz", "28%", 28f),
    PRow("ram", "Memory", "5.8 GB", "5.8", 72f), PRow("pwr", "Power", "4.2 W", "4.2W", 52f), PRow("tmp", "Temp", "36 \u00B0C", "36\u00B0", 40f),
    PRow("batt", "Battery", "82%", "82%", 82f), PRow("cur", "Current", "850 mA", "850", -1f), PRow("volt", "Voltage", "3.95 V", "3.95", -1f),
    PRow("net", "Network", "D 1.2M U 80K", "D 1.2M U 80K", -1f), PRow("hz", "Refresh", "120 Hz", "120", -1f)
)

@Composable
fun FloatingScreen() {
    val ctx = LocalContext.current
    val acc by Access.state.collectAsStateWithLifecycle()
    val snap by Monitor.snapshot.collectAsStateWithLifecycle()
    var panel by remember { mutableStateOf(Prefs.ovPanel) }
    var thr by remember { mutableStateOf(Prefs.ovThread) }
    var tmpPanel by remember { mutableStateOf(Prefs.ovTemp) }
    var procPanel by remember { mutableStateOf(Prefs.ovProc) }
    var accent by remember { mutableStateOf(Prefs.ovAccent) }
    var style by remember { mutableStateOf(Prefs.ovStyle) }
    var opacity by remember { mutableFloatStateOf(Prefs.ovOpacity.toFloat()) }
    var txtSize by remember { mutableFloatStateOf(Prefs.ovTextSize.toFloat()) }
    var len by remember { mutableStateOf(Prefs.recordSec.toString()) }
    var view by rememberSaveable { mutableStateOf("info") }
    var tick by remember { mutableIntStateOf(0) }
    val cs = MaterialTheme.colorScheme
    val muted = cs.onSurfaceVariant
    val density = LocalDensity.current.density
    val screenDp = LocalConfiguration.current.screenWidthDp
    val fontScale = ctx.resources.configuration.fontScale.coerceAtLeast(0.5f)

    DisposableEffect(Unit) {
        Monitor.need("float", Needs())
        onDispose { Monitor.need("float", null) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { panel = Prefs.ovPanel; thr = Prefs.ovThread; tmpPanel = Prefs.ovTemp; procPanel = Prefs.ovProc }

    fun change(on: Boolean, apply: () -> Unit) {
        if (on && !Settings.canDrawOverlays(ctx)) {
            Notice.show(ctx.getString(R.string.toast_need_overlay))
            openOverlaySettings(ctx)
            return
        }
        apply()
        MonitorService.sync(ctx)
    }

    // The preview shows the live numbers of this phone; demo numbers only fill in what is not readable yet.
    val rows = remember(snap, tick) { panelRows(ctx, snap).ifEmpty { DEMO_ROWS } }
    val fps = fpsText(snap) ?: "60"
    val recLabel = stringResource(R.string.ov_rec_btn)
    val mode = when (view) { "fps" -> 0; "rec" -> 2; else -> 1 }
    val recText = "\u25A0 00:12 \u00B7 $fps FPS"
    val demoMaxPx = ((screenDp - 36 - 24) * density).toInt()
    val thumbMaxPx = (92 * density).toInt()
    val stage = Brush.linearGradient(listOf(Color(0xFF1C2740), Color(0xFF0A0D12)))

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(stringResource(R.string.tab_floating), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Gap(10)
        Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(20.dp)).background(stage)) {
            Canvas(Modifier.matchParentSize()) {
                val ring = Stroke(2.dp.toPx())
                val c = Color(0x2EFFFFFF)
                drawCircle(c, 32.dp.toPx(), Offset(54.dp.toPx(), size.height - 56.dp.toPx()), style = ring)
                drawCircle(c, 18.dp.toPx(), Offset(size.width - 40.dp.toPx(), size.height - 44.dp.toPx()), style = ring)
                drawCircle(c, 13.dp.toPx(), Offset(size.width - 92.dp.toPx(), size.height - 34.dp.toPx()), style = ring)
                drawCircle(c, 13.dp.toPx(), Offset(size.width - 66.dp.toPx(), size.height - 78.dp.toPx()), style = ring)
            }
            if (panel) {
                AndroidView(
                    modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                    factory = { PanelView(it) },
                    update = { v ->
                        v.sizeSp = txtSize; v.opacity = opacity.toInt(); v.maxWidthPx = demoMaxPx; v.recLabel = recLabel; v.accent = accentColor(accent)
                        v.set(style, mode, fps, rows, recText, DEMO_FPS)
                    }
                )
            } else {
                Text(stringResource(R.string.fl_panel_off), color = Color(0x99FFFFFF), modifier = Modifier.align(Alignment.Center))
            }
            Text(stringResource(R.string.fl_preview), fontSize = 11.sp, color = Color(0x66FFFFFF),
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 6.dp))
        }
        Gap(10)
        Segmented(
            listOf("fps" to stringResource(R.string.fl_view_fps), "info" to stringResource(R.string.fl_view_info), "rec" to stringResource(R.string.fl_view_rec)),
            view
        ) { view = it }
        SectionLabel(stringResource(R.string.fl_style))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            STYLES.forEach { (k, res) ->
                val on = k == style
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier.clip(shape).border(2.dp, if (on) cs.primary else Color.Transparent, shape)
                        .pressable { style = k; Prefs.ovStyle = k; MonitorService.sync(ctx) }.padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(Modifier.size(width = 112.dp, height = 108.dp).clip(RoundedCornerShape(12.dp)).background(stage).padding(10.dp)) {
                        AndroidView(
                            factory = { PanelView(it) },
                            update = { v ->
                                v.sizeSp = 6f / fontScale; v.opacity = 85; v.maxWidthPx = thumbMaxPx; v.recLabel = recLabel; v.accent = accentColor(accent)
                                v.set(k, 1, fps, rows, "", DEMO_FPS)
                            }
                        )
                    }
                    Text(stringResource(res), fontSize = 12.sp, color = if (on) cs.onSurface else muted, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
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
        SwitchRow(stringResource(R.string.fl_temp_panel), stringResource(R.string.fl_temp_panel_desc), tmpPanel) { on ->
            change(on) { tmpPanel = on; Prefs.ovTemp = on }
        }
        SwitchRow(stringResource(R.string.fl_proc_panel), stringResource(R.string.fl_proc_panel_desc), procPanel) { on ->
            change(on) { procPanel = on; Prefs.ovProc = on }
        }
        if (acc.level == Level.BASIC) {
            Text(stringResource(R.string.fl_need_access), fontSize = 12.sp, color = cs.primary, modifier = Modifier.padding(bottom = 6.dp))
        }
        SettingRow(stringResource(R.string.fl_fields), "") {
            PANEL_KEYS.chunked(4).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    line.forEach { k -> FieldChip(stringResource(names2.getValue(k)), panelKeyOn(k)) { setPanelKey(k, it); tick++ } }
                }
            }
        }
        // Order of the groups that are on. Up / down buttons only: no drag and drop.
        SettingRow(stringResource(R.string.fl_order), "") {
            val order = panelOrder()
            val shown = order.filter { panelKeyOn(it) && tick >= 0 }
            fun move(k: String, d: Int) {
                val i = shown.indexOf(k); val j = i + d
                if (i < 0 || j !in shown.indices) return
                // swap the two neighbours inside the full order, so hidden keys keep their place
                val full = order.toMutableList()
                val a = full.indexOf(k); val b = full.indexOf(shown[j])
                full[a] = shown[j]; full[b] = k
                Prefs.ovOrder = full.joinToString(","); tick++
            }
            shown.forEachIndexed { i, k ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(names2.getValue(k)), Modifier.weight(1f))
                    // No button where a move is not possible (first row up, last row down).
                    if (i > 0) TextButton(onClick = { move(k, -1) }) { Text("^") } else Spacer(Modifier.width(64.dp))
                    if (i < shown.lastIndex) TextButton(onClick = { move(k, 1) }) { Text("v") } else Spacer(Modifier.width(64.dp))
                }
            }
        }
        SettingRow(stringResource(R.string.fl_accent), "") {
            Chips(
                listOf(
                    "rose" to stringResource(R.string.ac_rose), "blue" to stringResource(R.string.ac_blue),
                    "green" to stringResource(R.string.ac_green), "amber" to stringResource(R.string.ac_amber),
                    "cyan" to stringResource(R.string.ac_cyan), "purple" to stringResource(R.string.ac_purple)
                ), accent
            ) { accent = it; Prefs.ovAccent = it; MonitorService.sync(ctx) }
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
                value = txtSize, onValueChange = { txtSize = it },
                onValueChangeFinished = { Prefs.ovTextSize = txtSize.toInt(); MonitorService.sync(ctx) },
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
