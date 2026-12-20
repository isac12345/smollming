package com.smollming.monitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pill-shaped switcher with one selected option. */
@Composable
fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(cs.surfaceVariant, RoundedCornerShape(12.dp)).padding(3.dp)) {
        options.forEach { (v, l) ->
            val on = v == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (on) cs.surface else Color.Transparent)
                    .pressable { onSelect(v) }.padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(l, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                    color = if (on) cs.onSurface else cs.onSurfaceVariant)
            }
        }
    }
}

/** Small tile with a label and one value, used in grids of statistics. */
@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.background(cs.surface.copy(alpha = 0.86f), shape).border(1.dp, cs.outlineVariant, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(label, fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1)
        Text(value, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Round gauge: how close [value] got to [target] (the screen speed), with the number in the middle. */
@Composable
fun FpsRing(value: Float, target: Float, dia: Dp, big: Boolean = false) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val fill = MaterialTheme.colorScheme.primary
    val frac = if (target > 0f && value.isFinite()) (value / target).coerceIn(0f, 1f) else 0f
    Box(Modifier.size(dia), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val sw = size.minDimension * 0.09f
            val arcSize = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw)
            val tl = Offset(sw / 2f, sw / 2f)
            drawArc(track, 0f, 360f, false, tl, arcSize, style = Stroke(sw, cap = StrokeCap.Round))
            if (frac > 0f) drawArc(fill, -90f, 360f * frac, false, tl, arcSize, style = Stroke(sw, cap = StrokeCap.Round))
        }
        Text(Math.round(value).toString(), fontSize = if (big) 26.sp else 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Tiny line that fills its box, scaled between the lowest and highest value so dips are visible. */
@Composable
fun MiniLine(values: List<Float>, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme.primary
    val step = if (values.size > 120) values.size / 120 + 1 else 1
    val v = values.filterIndexed { i, _ -> i % step == 0 }
    Canvas(modifier) {
        if (v.size < 2) return@Canvas
        var lo = v.min(); var hi = v.max()
        if (hi - lo < 8f) { val m = (hi + lo) / 2f; lo = m - 4f; hi = m + 4f }
        val path = Path()
        v.forEachIndexed { i, x ->
            val px = size.width * i / (v.size - 1)
            val py = size.height - (x - lo) / (hi - lo) * size.height
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, c, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

private fun clockOf(sec: Float): String { val s = sec.toInt(); return "%d:%02d".format(s / 60, s % 60) }

private fun idxAt(x: Float, w: Int, n: Int): Int =
    if (n < 2 || w <= 0) -1 else Math.round((x / w).coerceIn(0f, 1f) * (n - 1))

/**
 * Area chart. Touch or drag on it to read the value and the time at that point.
 * The finger position is only read while drawing, so scrubbing does not recompose the whole screen.
 */
@Composable
fun ScrubChart(
    values: List<Float>, times: List<Float>, unit: (Float) -> String, hint: String, modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val line = cs.primary
    val grid = cs.outlineVariant
    val ink = cs.onSurface
    val step = if (values.size > 400) values.size / 400 + 1 else 1
    val v = values.filterIndexed { i, _ -> i % step == 0 }
    val t = times.filterIndexed { i, _ -> i % step == 0 }
    var sel by remember { mutableIntStateOf(-1) }
    Column(modifier) {
        Text(
            if (sel in v.indices && sel in t.indices) clockOf(t[sel]) + " \u00B7 " + unit(v[sel]) else hint,
            fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1, modifier = Modifier.height(18.dp)
        )
        Canvas(
            Modifier.fillMaxWidth().height(150.dp).pointerInput(v.size) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    sel = idxAt(down.position.x, size.width, v.size)
                    do {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull()
                        if (ch != null) sel = idxAt(ch.position.x, size.width, v.size)
                    } while (ev.changes.any { it.pressed })
                    sel = -1
                }
            }
        ) {
            if (v.size < 2) return@Canvas
            val w = size.width; val h = size.height
            var lo = v.min(); var hi = v.max()
            val pad = (hi - lo) * 0.12f
            lo = if (lo >= 0f) (lo - pad).coerceAtLeast(0f) else lo - pad
            hi += pad
            if (hi - lo < 1e-3f) hi = lo + 1f
            for (i in 0..3) { val y = h * i / 3f; drawLine(grid, Offset(0f, y), Offset(w, y), 1f) }
            val path = Path()
            v.forEachIndexed { i, x ->
                val px = w * i / (v.size - 1); val py = h - (x - lo) / (hi - lo) * h
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            val fill = Path().apply { addPath(path); lineTo(w, h); lineTo(0f, h); close() }
            drawPath(fill, Brush.verticalGradient(listOf(line.copy(alpha = 0.35f), Color.Transparent)))
            drawPath(path, line, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
            val s = sel
            if (s in v.indices) {
                val px = w * s / (v.size - 1); val py = h - (v[s] - lo) / (hi - lo) * h
                drawLine(ink.copy(alpha = 0.5f), Offset(px, 0f), Offset(px, h), 1f)
                drawCircle(line, 5.dp.toPx(), Offset(px, py))
            }
        }
    }
}
