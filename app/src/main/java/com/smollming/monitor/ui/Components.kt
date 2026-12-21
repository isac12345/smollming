package com.smollming.monitor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smollming.monitor.R
import com.smollming.monitor.access.Level
import com.smollming.monitor.core.UiState

fun levelRes(l: Level): Int = when (l) {
    Level.BASIC -> R.string.mode_basic
    Level.SHIZUKU -> R.string.mode_shizuku
    Level.ROOT -> R.string.mode_root
}

/** Wallpaper (dimmed) behind everything. Also fixes the default text colour for the whole app. */
@Composable
fun AppBackground(content: @Composable BoxScope.() -> Unit) {
    val bg = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize().background(bg)) {
        if (UiState.wallpaper) {
            val wp = themeImage("wallpaper", 720, opaque = true)
            if (wp != null) Image(wp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.16f)
            else Image(painterResource(R.drawable.wallpaper), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.11f)
        }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) { content() }
    }
}

@Composable
fun Gap(h: Int = 8) { Spacer(Modifier.height(h.dp)) }

@Composable
fun SectionLabel(t: String) {
    Text(t, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 22.dp, bottom = 2.dp))
}

/** Rounded tile used on the home screen. */
@Composable
fun Tile(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = if (onClick != null) modifier.clip(shape).pressable(onClick = onClick) else modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) { Column(Modifier.padding(14.dp), content = content) }
}

@Composable
fun TLabel(t: String) { Text(t, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
fun TValue(v: String, unit: String = "") {
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 2.dp)) {
        Text(v, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.9).sp)
        if (unit.isNotEmpty()) {
            Text(unit, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 5.dp, bottom = 5.dp))
        }
    }
}

@Composable
fun TSub(t: String) { Text(t, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }

/** Thin bar. The ease animation is read in the draw phase, so it never recomposes. */
@Composable
fun Meter(progress: Float) {
    // Steps of 5 %: a value that drifts a little every sample must not start an animation (and a redraw
    // at every frame) each time; the exact number is shown as text next to the bar.
    val p = rememberClockFloat(Math.round(progress.coerceIn(0f, 1f) * 20f) / 20f)
    val track = MaterialTheme.colorScheme.outlineVariant
    val fill = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(4.dp)) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        drawRoundRect(fill, size = androidx.compose.ui.geometry.Size(size.width * p.value, size.height), cornerRadius = r)
    }
}

@Composable
fun Sparkline(values: List<Float>, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().height(26.dp)) {
        if (values.size < 2) return@Canvas
        val hi = values.max().coerceAtLeast(1f)
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            val y = size.height - (v / hi).coerceIn(0f, 1f) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, c, style = Stroke(width = 3f, cap = StrokeCap.Round))
    }
}

@Composable
fun LineChart(values: List<Float>, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val step = if (values.size > 600) values.size / 600 + 1 else 1
    val v = values.filterIndexed { i, _ -> i % step == 0 }
    Canvas(modifier.fillMaxWidth().height(130.dp)) {
        if (v.size < 2) return@Canvas
        val mx = (v.max() * 1.1f).coerceAtLeast(1f)
        val w = size.width; val h = size.height
        for (i in 0..3) { val y = h * i / 3f; drawLine(grid, Offset(0f, y), Offset(w, y), 1f) }
        val path = Path()
        v.forEachIndexed { i, x ->
            val px = w * i / (v.size - 1); val py = h - (x / mx) * h
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, line, style = Stroke(width = 3f, cap = StrokeCap.Round))
    }
}

/** A list row with an optional divider on top. */
@Composable
fun ListRow(
    title: String, sub: String? = null, value: String? = null, divider: Boolean = true,
    valueColor: Color = Color.Unspecified, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        if (divider) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            (if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier).fillMaxWidth()
                .heightIn(min = 48.dp).padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title)
                if (sub != null) Text(sub, fontSize = 12.sp, color = muted)
            }
            if (value != null) Text(value, color = if (valueColor == Color.Unspecified) muted else valueColor)
            trailing?.invoke()
        }
    }
}

@Composable
fun SwitchRow(title: String, sub: String? = null, checked: Boolean, divider: Boolean = true, onChange: (Boolean) -> Unit) {
    ListRow(title, sub, divider = divider, trailing = {
        Switch(checked = checked, onCheckedChange = onChange, label = title)
    })
}

/** Settings row that opens its options in place. */
@Composable
fun SettingRow(title: String, value: String, sub: String? = null, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    val rot = rememberClockFloat(if (open) 90f else 0f, 180f)
    ListRow(title, sub, onClick = { open = !open }, trailing = {
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("  \u203A", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.graphicsLayer { rotationZ = rot.value })
    })
    Appear(open) { Column(Modifier.padding(bottom = 10.dp), content = content) }
}

@Composable
fun KV(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(value, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Chips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, l) ->
            FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(l) })
        }
    }
}

@Composable
fun FieldChip(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    FilterChip(selected = on, onClick = { on = !on; onChange(on) }, label = { Text(label) })
}

@Composable
fun TextTabs(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        options.forEach { (v, l) ->
            val on = v == selected
            Column(Modifier.pressable { onSelect(v) }.padding(vertical = 6.dp)) {
                Text(l, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = if (on) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.padding(top = 4.dp).height(2.dp).width(if (on) 20.dp else 0.dp).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

/** Header image with the app name and the current access mode. No slogan. */
@Composable
fun Banner(level: Level) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Box(Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(20.dp))) {
        val hdr = themeImage("header", 960)
        if (hdr != null) Image(hdr, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        else Image(painterResource(R.drawable.banner), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3080A0E)))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ThemeIcon(Modifier.size(34.dp).clip(CircleShape).pressable { playRandomVoice(ctx) }, stringResource(R.string.st_voice))
            Text(stringResource(R.string.app_name), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 10.dp).weight(1f))
            Text(stringResource(levelRes(level)), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.background(Color(0x99101822), RoundedCornerShape(99.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

/** Thin strip: one tick per sample, accent colour where FPS dropped. */
@Composable
fun JankStrip(values: List<Float>, modifier: Modifier = Modifier) {
    val off = MaterialTheme.colorScheme.outlineVariant
    val on = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        if (values.isEmpty()) return@Canvas
        val avg = values.average().toFloat()
        val step = if (values.size > 200) values.size / 200 + 1 else 1
        val v = values.filterIndexed { i, _ -> i % step == 0 }
        val w = size.width / v.size
        v.forEachIndexed { i, x ->
            drawRect(if (x < avg * 0.9f) on else off, Offset(i * w, 0f),
                androidx.compose.ui.geometry.Size((w - 1f).coerceAtLeast(1f), size.height))
        }
    }
}

/** The theme's icon (falls back to the app logo when the theme has none). */
@Composable
fun ThemeIcon(modifier: Modifier = Modifier, description: String? = null) {
    val ic = themeImage("icon", 384)
    if (ic != null) Image(ic, description, modifier, contentScale = ContentScale.Crop)
    else Image(painterResource(R.drawable.logo), description, modifier, contentScale = ContentScale.Crop)
}

/** Plays one of the theme's voice lines, different from the last one when possible. */
private var lastVoice = -1
fun playRandomVoice(ctx: android.content.Context) {
    val v = Themes.current?.voices().orEmpty()
    if (v.isEmpty()) return
    var i = (System.nanoTime() % v.size).toInt().let { if (it < 0) -it else it }
    if (v.size > 1 && i == lastVoice) i = (i + 1) % v.size
    lastVoice = i
    Themes.playVoice(ctx, v[i].second)
}
