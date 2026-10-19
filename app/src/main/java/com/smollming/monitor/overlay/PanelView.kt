package com.smollming.monitor.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** One line of the info panel. [pct] is 0..100 for bars and rings, or -1 when there is no load number. */
class PRow(val key: String, val label: String, val full: String, val short: String, val pct: Float)

/**
 * The whole floating panel is ONE view that draws itself (no child views, no layout passes).
 * Six looks: list, bar, grid, ring, spark, mini. It is used by the overlay window and by the preview in the app.
 *
 * Every look has one function that both measures and draws: with a null canvas it only measures.
 * Mode 0 = FPS pill, 1 = info, 2 = recording pill.
 */
class PanelView(ctx: Context) : View(ctx) {
    var sizeSp = 11f
    var opacity = 80
    var recLabel = "Record"
    /** Widest the panel may be, in pixels. 0 = screen width minus a small margin. It shrinks to fit when wider. */
    var maxWidthPx = 0

    var desiredW = 0
        private set
    var desiredH = 0
        private set

    private var style = "list"
    private var mode = 0
    private var fps: String? = null
    private var all: List<PRow> = emptyList()
    private var recText = ""
    private var spark = FloatArray(0)
    private var u = 0f
    private var cw = 0f
    private var chh = 0f
    private var sc = 1f
    private val recRect = RectF()
    private val rect = RectF()
    private val path = Path()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val q = Paint(Paint.ANTI_ALIAS_FLAG)

    fun set(style: String, mode: Int, fps: String?, rows: List<PRow>, recText: String, spark: FloatArray) {
        this.style = style; this.mode = mode; this.fps = fps; this.recText = recText; this.spark = spark
        u = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, resources.displayMetrics)
        all = if (fps != null) listOf(PRow("fps", "FPS", fps, fps, 100f)) + rows else rows
        layoutOrDraw(null)
        val dm = resources.displayMetrics
        val maxW = if (maxWidthPx > 0) maxWidthPx.toFloat() else dm.widthPixels - 16f * dm.density
        sc = if (cw > maxW && cw > 0f) maxW / cw else 1f
        val w = ceil(cw * sc).toInt()
        val h = ceil(chh * sc).toInt()
        val changed = w != desiredW || h != desiredH
        desiredW = w; desiredH = h
        if (changed) requestLayout()
        invalidate()
    }

    /** True when the point (view coordinates) is on the record button of the current look. */
    fun hitRec(x: Float, y: Float): Boolean = !recRect.isEmpty && recRect.contains(x / sc, y / sc)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(desiredW, desiredH)
    }

    override fun onDraw(canvas: Canvas) {
        if (desiredW == 0 || desiredH == 0) return
        canvas.save()
        if (sc != 1f) canvas.scale(sc, sc)
        layoutOrDraw(canvas)
        canvas.restore()
    }

    // ------------------------------------------------------------------ drawing helpers

    private fun bgc() = Color.argb((opacity * 255 / 100).coerceIn(0, 255), 10, 14, 20)

    /** Draws a text centred on [cy] (centre of the digits) and returns its width. With a null canvas it only measures. */
    private fun txt(c: Canvas?, s: String, x: Float, cy: Float, k: Float, bold: Boolean, col: Int, al: Paint.Align = Paint.Align.LEFT): Float {
        p.textSize = u * k
        p.typeface = if (bold) BOLD else MONO
        val w = p.measureText(s)
        if (c != null) {
            p.color = col; p.textAlign = al
            c.drawText(s, x, cy + u * k * 0.36f, p)
        }
        return w
    }

    private fun tw(s: String, k: Float, bold: Boolean): Float = txt(null, s, 0f, 0f, k, bold, 0)

    private fun rr(c: Canvas?, x: Float, y: Float, w: Float, h: Float, r: Float, col: Int) {
        if (c == null) return
        q.style = Paint.Style.FILL; q.color = col
        rect.set(x, y, x + w, y + h)
        c.drawRoundRect(rect, r, r, q)
    }

    private fun recDot(c: Canvas?, cx: Float, cy: Float, d: Float) {
        if (c == null) return
        q.style = Paint.Style.FILL
        q.color = RED; c.drawCircle(cx, cy, d / 2f, q)
        q.color = Color.WHITE; c.drawCircle(cx, cy, d * 0.19f, q)
    }

    private fun arc(c: Canvas?, cx: Float, cy: Float, d: Float, frac: Float) {
        if (c == null) return
        val sw = d * 0.11f
        q.style = Paint.Style.STROKE; q.strokeWidth = sw; q.strokeCap = Paint.Cap.ROUND
        rect.set(cx - d / 2f + sw / 2f, cy - d / 2f + sw / 2f, cx + d / 2f - sw / 2f, cy + d / 2f - sw / 2f)
        q.color = TRACK; c.drawArc(rect, 0f, 360f, false, q)
        if (frac > 0f) { q.color = ACC; c.drawArc(rect, -90f, 360f * min(1f, frac), false, q) }
        q.style = Paint.Style.FILL
    }

    private fun line(c: Canvas?, x: Float, y: Float, w: Float, h: Float) {
        if (c == null || spark.size < 2) return
        var lo = spark.min(); var hi = spark.max()
        if (hi - lo < 8f) { val m = (hi + lo) / 2f; lo = m - 4f; hi = m + 4f }
        path.reset()
        for (i in spark.indices) {
            val px = x + w * i / (spark.size - 1)
            val py = y + h - (spark[i] - lo) / (hi - lo) * h
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        q.style = Paint.Style.STROKE; q.strokeWidth = u * 0.14f; q.strokeCap = Paint.Cap.ROUND; q.strokeJoin = Paint.Join.ROUND
        q.color = ACC; c.drawPath(path, q)
        q.style = Paint.Style.FILL
    }

    /** Short names for the compact looks. The list look uses the full words from the string resources. */
    private fun ab(r: PRow): String = when (r.key) { "ram" -> "RAM"; "pwr" -> "PWR"; "tmp" -> "TMP"; else -> r.label }

    // ------------------------------------------------------------------ looks

    private fun layoutOrDraw(c: Canvas?) {
        recRect.setEmpty()
        when (mode) {
            2 -> when (style) {
                "pill" -> recPill(c)
                else -> {
                    when (style) {
                        "bar" -> bar(c); "grid" -> grid(c); "ring" -> ring(c)
                        "spark" -> sparkLook(c); "mini" -> mini(c); else -> list(c)
                    }
                    recStrip(c, recText)
                }
            }
            0 -> pill(c)
            else -> when (style) {
                "bar" -> bar(c)
                "grid" -> grid(c)
                "ring" -> ring(c)
                "spark" -> sparkLook(c)
                "mini" -> mini(c)
                else -> list(c)
            }
        }
    }

    private fun recPill(c: Canvas?) {
        val w = tw(recText, 1f, true) + 1.8f * u; val h = 2.3f * u
        rr(c, 0f, 0f, w, h, h / 2f, RED)
        txt(c, recText, w / 2f, h / 2f, 1f, true, Color.WHITE, Paint.Align.CENTER)
        cw = w; chh = h
    }

    private fun recStrip(c: Canvas?, rt: String) {
        val w = tw(rt, 1f, true) + 1.8f * u
        val h = 2.3f * u
        rr(c, 0f, chh, w, h, h / 2f, RED)
        txt(c, rt, w / 2f, chh + h / 2f, 1f, true, Color.WHITE, Paint.Align.CENTER)
        recDot(c, w - 0.9f * u, chh + h / 2f, 1.6f * u)
        chh += h
        cw = maxOf(cw, w)
    }

    private fun pill(c: Canvas?) {
        val f = fps
        if (f != null && style == "grid") {
            val w = max(tw("FPS", 0.78f, false), tw(f, 1.5f, true)) + 1.4f * u; val h = 3.2f * u
            rr(c, 0f, 0f, w, h, 0.8f * u, bgc())
            txt(c, "FPS", w / 2f, 0.95f * u, 0.78f, false, W60, Paint.Align.CENTER)
            txt(c, f, w / 2f, 2.2f * u, 1.5f, true, Color.WHITE, Paint.Align.CENTER)
            cw = w; chh = h; return
        }
        if (f != null && style == "ring") {
            val d = 3.7f * u
            rr(c, 0f, 0f, d, d, d / 2f, bgc())
            arc(c, d / 2f, d / 2f, d * 0.86f, f.toFloatOrNull()?.let { it / 60f } ?: 0f)
            txt(c, f, d / 2f, d / 2f, 1.05f, true, Color.WHITE, Paint.Align.CENTER)
            cw = d; chh = d; return
        }
        if (f != null && style == "spark") {
            val fw = tw(f, 1.9f, true) + 0.3f * u + tw("FPS", 0.75f, false)
            val w = max(fw, 5.5f * u) + 1.4f * u; val h = 4.9f * u
            rr(c, 0f, 0f, w, h, 1.0f * u, bgc())
            var x = 0.7f * u
            x += txt(c, f, x, 1.65f * u, 1.9f, true, Color.WHITE) + 0.3f * u
            txt(c, "FPS", x, 1.95f * u, 0.75f, false, W60)
            line(c, 0.7f * u, 2.9f * u, w - 1.4f * u, 1.5f * u)
            cw = w; chh = h; return
        }
        if (f != null && style == "mini") {
            val w = max(tw(f, 1.3f, true), tw("FPS", 0.65f, false)) + 1.3f * u; val h = 2.9f * u
            rr(c, 0f, 0f, w, h, 0.9f * u, bgc())
            txt(c, "FPS", w / 2f, 0.8f * u, 0.65f, false, W60, Paint.Align.CENTER)
            txt(c, f, w / 2f, 1.95f * u, 1.3f, true, Color.WHITE, Paint.Align.CENTER)
            cw = w; chh = h; return
        }
        val t = if (f != null) "$f FPS" else "FPS"
        val w = tw(t, 1f, true) + 1.8f * u; val h = 2.3f * u
        rr(c, 0f, 0f, w, h, h / 2f, bgc())
        txt(c, t, w / 2f, h / 2f, 1f, true, if (f != null) Color.WHITE else W60, Paint.Align.CENTER)
        cw = w; chh = h
    }

    private fun list(c: Canvas?) {
        val pad = 0.9f * u; val lh = 1.6f * u; val btnH = 2.0f * u
        val labW = (all.maxOfOrNull { tw(it.label, 0.9f, false) } ?: 0f) + 0.9f * u
        val valW = all.maxOfOrNull { tw(it.full, 1f, true) } ?: 0f
        val btn = "\u25CF $recLabel"
        val w = max(pad * 2 + labW + valW, tw(btn, 0.95f, true) + 1.6f * u + pad * 2)
        val h = pad * 2 + all.size * lh + (if (all.isEmpty()) 0f else 0.5f * u) + btnH
        rr(c, 0f, 0f, w, h, 0.9f * u, bgc())
        var y = pad
        for (r in all) {
            val cy = y + lh / 2f
            txt(c, r.label, pad, cy, 0.9f, false, W60)
            txt(c, r.full, pad + labW, cy, 1f, true, Color.WHITE)
            y += lh
        }
        if (all.isNotEmpty()) y += 0.5f * u
        rr(c, pad, y, w - pad * 2, btnH, 0.6f * u, RED)
        txt(c, btn, w / 2f, y + btnH / 2f, 0.95f, true, Color.WHITE, Paint.Align.CENTER)
        recRect.set(pad, y, w - pad, y + btnH)
        cw = w; chh = h
    }

    private fun bar(c: Canvas?) {
        val h = 2.4f * u; val cy = h / 2f
        var x = 0.9f * u
        for ((i, r) in all.withIndex()) {
            if (i > 0) {
                x += 0.5f * u
                if (c != null) { q.style = Paint.Style.FILL; q.color = W30; c.drawRect(x, cy - 0.5f * u, x + 1f, cy + 0.5f * u, q) }
                x += 0.6f * u
            }
            if (r.key == "fps") {
                x += txt(c, r.short, x, cy, 1.35f, true, Color.WHITE) + 0.25f * u
                x += txt(c, "FPS", x, cy, 0.75f, false, W60)
            } else {
                x += txt(c, ab(r), x, cy, 0.75f, false, W60) + 0.3f * u
                x += txt(c, r.short, x, cy, 1.1f, true, Color.WHITE)
            }
        }
        val d = 1.7f * u
        x += 0.6f * u
        val total = x + d + 0.45f * u
        rr(c, 0f, 0f, total, h, h / 2f, bgc())
        recDot(c, x + d / 2f, cy, d)
        recRect.set(x - 0.3f * u, 0f, x + d + 0.5f * u, h)
        cw = total; chh = h
    }

    private fun grid(c: Canvas?) {
        val cells = all
        val cols = if (cells.isEmpty()) 1 else min(3, cells.size)
        val pad = 0.5f * u; val gap = 0.4f * u; val btnH = 2.0f * u; val ch = 3.3f * u
        var cwid = 4.0f * u
        for (r in cells) cwid = max(cwid, max(tw(ab(r), 0.75f, false), tw(r.short, 1.15f, true)) + 1.0f * u)
        val n = if (cells.isEmpty()) 0 else (cells.size + cols - 1) / cols
        val w = pad * 2 + cols * cwid + (cols - 1) * gap
        val h = pad * 2 + n * ch + max(0, n - 1) * gap + (if (n > 0) gap else 0f) + btnH
        rr(c, 0f, 0f, w, h, 1.0f * u, bgc())
        for ((i, r) in cells.withIndex()) {
            val x = pad + (i % cols) * (cwid + gap); val y = pad + (i / cols) * (ch + gap)
            rr(c, x, y, cwid, ch, 0.6f * u, CELL)
            txt(c, ab(r), x + 0.5f * u, y + 0.85f * u, 0.75f, false, W60)
            txt(c, r.short, x + 0.5f * u, y + 1.95f * u, 1.15f, true, Color.WHITE)
            if (r.pct >= 0f) {
                val bw = cwid - 1.0f * u
                rr(c, x + 0.5f * u, y + 2.7f * u, bw, 0.22f * u, 0.11f * u, TRACK)
                rr(c, x + 0.5f * u, y + 2.7f * u, max(0.22f * u, bw * (r.pct / 100f).coerceIn(0f, 1f)), 0.22f * u, 0.11f * u, ACC)
            }
        }
        val by = h - pad - btnH
        rr(c, pad, by, w - pad * 2, btnH, 0.6f * u, RED)
        txt(c, "\u25CF $recLabel", w / 2f, by + btnH / 2f, 0.95f, true, Color.WHITE, Paint.Align.CENTER)
        recRect.set(pad, by, w - pad, by + btnH)
        cw = w; chh = h
    }

    /** Big FPS number on the left and the record dot on the right; shared by the ring and spark looks. */
    private fun header(c: Canvas?, w: Float, pad: Float, headH: Float) {
        val hy = pad + headH / 2f
        val f = all.firstOrNull { it.key == "fps" }
        var x = pad
        if (f != null) {
            x += txt(c, f.short, x, hy, 2.3f, true, Color.WHITE) + 0.3f * u
            txt(c, "FPS", x, hy + 0.45f * u, 0.8f, false, W60)
        } else {
            txt(c, "FPS", x, hy, 1f, false, W60)
        }
        val d = 1.7f * u
        recDot(c, w - pad - d / 2f, hy, d)
        recRect.set(w - pad - d - 0.4f * u, pad, w, pad + headH)
    }

    private fun headerWidth(): Float {
        val f = all.firstOrNull { it.key == "fps" }
        val fw = if (f != null) tw(f.short, 2.3f, true) + 0.3f * u + tw("FPS", 0.8f, false) else tw("FPS", 1f, false)
        return fw + 1.0f * u + 1.7f * u
    }

    private fun ring(c: Canvas?) {
        val pad = 0.8f * u; val headH = 2.6f * u; val d = 3.3f * u; val gap = 0.5f * u
        val rs = all.filter { it.key == "cpu" || it.key == "gpu" || it.key == "ram" }
        val foot = all.filter { it.key == "pwr" || it.key == "tmp" }.joinToString(" \u00B7 ") { it.full }
        val ringsW = rs.size * d + max(0, rs.size - 1) * gap
        val footW = if (foot.isEmpty()) 0f else tw(foot, 0.85f, false)
        val w = pad * 2 + max(max(ringsW, footW), headerWidth())
        val h = pad * 2 + headH + (if (rs.isNotEmpty()) 0.4f * u + d + 1.1f * u else 0f) + (if (foot.isNotEmpty()) 1.7f * u else 0f)
        rr(c, 0f, 0f, w, h, 1.0f * u, bgc())
        header(c, w, pad, headH)
        val y0 = pad + headH + 0.4f * u
        for ((i, r) in rs.withIndex()) {
            val cx = pad + i * (d + gap) + d / 2f; val cy = y0 + d / 2f
            arc(c, cx, cy, d, if (r.pct > 0f) r.pct / 100f else 0f)
            txt(c, r.short.removeSuffix("%"), cx, cy, 0.8f, true, Color.WHITE, Paint.Align.CENTER)
            txt(c, ab(r), cx, y0 + d + 0.6f * u, 0.7f, false, W60, Paint.Align.CENTER)
        }
        if (foot.isNotEmpty()) txt(c, foot, pad, h - pad - 0.6f * u, 0.85f, false, W70)
        cw = w; chh = h
    }

    private fun sparkLook(c: Canvas?) {
        val pad = 0.8f * u; val headH = 2.6f * u; val sh = 2.0f * u
        val foot = all.filter { it.key == "cpu" || it.key == "gpu" || it.key == "ram" }.joinToString(" \u00B7 ") { ab(it) + " " + it.short }
        val footW = if (foot.isEmpty()) 0f else tw(foot, 0.85f, false)
        val w = pad * 2 + max(max(9f * u, footW), headerWidth())
        val h = pad * 2 + headH + 0.3f * u + sh + (if (foot.isNotEmpty()) 1.7f * u else 0f)
        rr(c, 0f, 0f, w, h, 1.0f * u, bgc())
        header(c, w, pad, headH)
        line(c, pad, pad + headH + 0.3f * u, w - pad * 2, sh)
        if (foot.isNotEmpty()) txt(c, foot, pad, h - pad - 0.6f * u, 0.85f, false, W70)
        cw = w; chh = h
    }

    private fun mini(c: Canvas?) {
        val pad = 0.6f * u; val lh = 1.5f * u; val dd = 1.5f * u
        var ww = dd
        for (r in all) ww = max(ww, tw(r.short, if (r.key == "fps") 1.35f else 1.05f, true))
        val w = ww + pad * 2 + 0.2f * u
        val n = all.size
        val h = pad * 2 + n * lh + (if (n > 0) 0.3f * u else 0f) + dd
        rr(c, 0f, 0f, w, h, 1.0f * u, bgc())
        for ((i, r) in all.withIndex()) {
            txt(c, r.short, w / 2f, pad + i * lh + lh / 2f, if (r.key == "fps") 1.35f else 1.05f, true, Color.WHITE, Paint.Align.CENTER)
        }
        val dy = h - pad - dd / 2f
        recDot(c, w / 2f, dy, dd)
        recRect.set(0f, dy - dd / 2f - 0.3f * u, w, h)
        cw = w; chh = h
    }

    private companion object {
        val MONO: Typeface = Typeface.MONOSPACE
        val BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val RED = Color.argb(235, 214, 69, 93)
        val ACC = Color.rgb(239, 106, 126)
        val W60 = Color.argb(150, 255, 255, 255)
        val W70 = Color.argb(180, 255, 255, 255)
        val W30 = Color.argb(60, 255, 255, 255)
        val TRACK = Color.argb(45, 255, 255, 255)
        val CELL = Color.argb(22, 255, 255, 255)
    }
}
