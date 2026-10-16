package com.smollming.monitor.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.smollming.monitor.data.CsvLog
import com.smollming.monitor.data.GpuResult
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.RecState
import com.smollming.monitor.data.Snapshot
import kotlin.math.abs

private const val BAR_BG = "#0A0C10" // alpha 82% dipakai saat membuat drawable
private const val BTN_RED = "#C0405A"
private const val BTN_DARK = "#2C2F36"

/** Tombol bulat 18dp yang digambar sendiri: rekam, log FPS, ciut. */
private class BarButton(ctx: Context) : View(ctx) {
    var kind = 0 // 0 rekam, 1 log, 2 ciut
    var on = false
    var flip = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var d = 0f

    override fun onMeasure(w: Int, h: Int) {
        d = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 18f, resources.displayMetrics)
        setMeasuredDimension(d.toInt(), d.toInt())
    }

    override fun onDraw(c: Canvas) {
        val r = d / 2f
        p.style = Paint.Style.FILL
        p.color = Color.parseColor(if (kind == 0 || on) BTN_RED else BTN_DARK)
        c.drawCircle(r, r, r, p)
        p.color = Color.WHITE
        when (kind) {
            0 -> if (on) {
                val s = d * 0.28f
                c.drawRect(r - s / 2, r - s / 2, r + s / 2, r + s / 2, p)
            } else {
                c.drawCircle(r, r, d * 0.17f, p)
            }
            1 -> { // garis aktivitas
                p.style = Paint.Style.STROKE
                p.strokeWidth = d * 0.09f
                p.strokeCap = Paint.Cap.ROUND
                p.strokeJoin = Paint.Join.ROUND
                val w = d * 0.62f; val x0 = r - w / 2; val dx = w / 5
                val y = floatArrayOf(-0.1f, 0.1f, -0.32f, 0.32f, -0.1f, 0.1f)
                val path = android.graphics.Path()
                for (i in y.indices) {
                    val px = x0 + dx * i; val py = r + y[i] * d * 0.5f
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                c.drawPath(path, p)
            }
            else -> { // panah ciut (berbalik saat ciut)
                p.style = Paint.Style.STROKE
                p.strokeWidth = d * 0.11f
                p.strokeCap = Paint.Cap.ROUND
                p.strokeJoin = Paint.Join.ROUND
                val s = d * 0.2f
                val path = android.graphics.Path()
                if (!flip) {
                    path.moveTo(r + s, r - s * 1.4f); path.lineTo(r - s, r); path.lineTo(r + s, r + s * 1.4f)
                } else {
                    path.moveTo(r - s, r - s * 1.4f); path.lineTo(r + s, r); path.lineTo(r - s, r + s * 1.4f)
                }
                c.drawPath(path, p)
            }
        }
    }
}

/** Logika posisi bar: fraksi 0..1 dari lebar layar, murni (bisa diuji tanpa HP). */
object BarPos {
    /** Fraksi -> piksel X, dijepit supaya bar tidak keluar layar. */
    fun toPx(frac: Float, barW: Int, scrW: Int): Int {
        val max = maxOf(0, scrW - barW)
        return (frac.coerceIn(0f, 1f) * max).toInt()
    }

    /** Piksel X -> fraksi 0..1. */
    fun toFrac(x: Int, barW: Int, scrW: Int): Float {
        val max = maxOf(0, scrW - barW)
        if (max <= 0) return 0.5f
        return (x.toFloat() / max).coerceIn(0f, 1f)
    }
}

/**
 * Satu bar tipis di tepi atas: [rekam layar] [rekam FPS] [angka] [ciut].
 * - Hanya digeser horizontal (Y tetap di atas). Posisi = fraksi lebar layar,
 *   tersimpan terpisah untuk portrait dan landscape.
 * - Tombol tidak memicu geser. Sentuhan di luar bar sampai ke game.
 */
class OverlayManager(private val ctx: Context, private val onHide: () -> Unit) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val displays = ctx.getSystemService(DisplayManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())
    private val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private var lastSnap: Snapshot? = null
    private var min = false
    private var logOn = false
    private var mainOn = false
    private var thrOn = false
    private var hiddenByApp = false

    private fun screen(): IntArray {
        @Suppress("DEPRECATION")
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        displays.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        return intArrayOf(m.widthPixels, m.heightPixels)
    }

    private fun land(): Boolean { val s = screen(); return s[0] > s[1] }
    private fun posKey() = if (land()) "barL" else "barP"

    private fun statusH(): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else dp(24)
    }

    private val recBtn = BarButton(ctx).apply { kind = 0 }
    private val logBtn = BarButton(ctx).apply { kind = 1 }
    private val minBtn = BarButton(ctx).apply { kind = 2 }
    private val statsTv = TextView(ctx).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(Color.WHITE)
        setSingleLine(true)
    }
    private val bar = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val bg = GradientDrawable()
        bg.cornerRadius = dp(20).toFloat()
        bg.setColor(Color.argb((255 * 0.82f).toInt(), 0x0A, 0x0C, 0x10))
        background = bg
        val m = dp(3)
        setPadding(dp(4), m, dp(8), m)
        addView(recBtn)
        addView(logBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        addView(statsTv, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        addView(minBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
    }
    private val barLp = WindowManager.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private val thrTv = TextView(ctx)
    private val thrLp = WindowManager.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = com.smollming.monitor.core.Prefs.posX(thKey(), dp(8))
        y = com.smollming.monitor.core.Prefs.posY(thKey(), dp(300))
    }

    private fun thKey(): String { val s = screen(); return "thread" + (if (s[0] > s[1]) "L" else "P") }

    init {
        min = com.smollming.monitor.core.Prefs.barMin
        placeBar()
        // geser: tahan badan angka (tombol punya klik sendiri, tidak memicu geser)
        var sx = 0; var tx = 0f; var moved = false
        statsTv.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = barLp.x; tx = e.rawX; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt()
                    if (!moved && abs(dx) > slop) moved = true
                    if (moved) { moveBar(sx + dx); }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) saveBar()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        recBtn.setOnClickListener {
            Monitor.toggleRecord()
            lastSnap?.let { render(it, Monitor.recording.value) }
        }
        logBtn.setOnClickListener {
            val (started, name) = CsvLog.toggle(ctx)
            logOn = started
            logBtn.on = started; logBtn.invalidate()
            Toast.makeText(ctx, if (started) "FPS log: $name" else "FPS log berhenti: $name",
                Toast.LENGTH_SHORT).show()
        }
        minBtn.setOnClickListener {
            min = !min
            com.smollming.monitor.core.Prefs.barMin = min
            lastSnap?.let { render(it, Monitor.recording.value) }
        }
        // panel thread lama: teks + geser bebas seperti dulu
        attachThr()
    }

    private fun placeBar() {
        val s = screen()
        bar.measure(View.MeasureSpec.makeMeasureSpec(s[0], View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(s[1], View.MeasureSpec.AT_MOST))
        val w = bar.measuredWidth
        barLp.x = BarPos.toPx(com.smollming.monitor.core.Prefs.barF(posKey(), 0.5f), w, s[0])
        barLp.y = statusH() + dp(4)
    }

    private fun moveBar(x: Int) {
        bar.measure(View.MeasureSpec.makeMeasureSpec(screen()[0], View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(screen()[1], View.MeasureSpec.AT_MOST))
        barLp.x = BarPos.toPx(BarPos.toFrac(x, bar.measuredWidth, screen()[0]).let { it }, bar.measuredWidth, screen()[0])
        try { wm.updateViewLayout(bar, barLp) } catch (_: Exception) {}
    }

    private fun saveBar() {
        val s = screen()
        bar.measure(View.MeasureSpec.makeMeasureSpec(s[0], View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(s[1], View.MeasureSpec.AT_MOST))
        com.smollming.monitor.core.Prefs.setBarF(posKey(), BarPos.toFrac(barLp.x, bar.measuredWidth, s[0]))
    }

    private fun attachThr() {
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
        val longRun = Runnable { onHide() }
        thrTv.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = thrLp.x; sy = thrLp.y; tx = e.rawX; ty = e.rawY; moved = false
                    handler.postDelayed(longRun, 600); true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) { moved = true; handler.removeCallbacks(longRun) }
                    if (moved) {
                        thrLp.x = sx + dx; thrLp.y = sy + dy
                        try { wm.updateViewLayout(thrTv, thrLp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longRun)
                    if (moved) com.smollming.monitor.core.Prefs.setPos(thKey(), thrLp.x, thrLp.y)
                    true
                }
                MotionEvent.ACTION_CANCEL -> { handler.removeCallbacks(longRun); true }
                else -> false
            }
        }
    }

    private fun styleThr() {
        thrTv.setTextColor(Color.WHITE)
        thrTv.textSize = com.smollming.monitor.core.Prefs.ovTextSize.toFloat()
        thrTv.typeface = Typeface.MONOSPACE
        thrTv.setHorizontallyScrolling(true)
        thrTv.setPadding(dp(10), dp(6), dp(10), dp(6))
        thrTv.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.argb(com.smollming.monitor.core.Prefs.ovOpacity * 255 / 100, 10, 14, 20))
        }
    }

    private fun setText(tv: TextView, t: CharSequence) { if (tv.tag != t.toString()) { tv.tag = t.toString(); tv.text = t } }

    private fun gpuText(s: Snapshot): String = when {
        s.gpuPct != null -> "${s.gpuPct!!.toInt()}%"
        s.gpuMhz != null -> "${s.gpuMhz}MHz"
        else -> "--"
    }

    private fun tempText(s: Snapshot): String {
        val t = s.socTempC ?: s.battTempC ?: return "--"
        return "${t.toInt()}°C"
    }

    private fun statsText(s: Snapshot): SpannableString {
        val parts: List<String> = if (min) emptyList()
        else if (land()) listOf(
            "FPS ${s.fps?.toInt()?.toString() ?: "--"}",
            "CPU ${s.cpuPct?.toInt()?.toString()?.plus("%") ?: "--"}",
            "GPU ${gpuText(s)}",
            tempText(s)
        )
        else listOf(s.fps?.toInt()?.toString() ?: "--", tempText(s))
        val raw = parts.joinToString(" | ")
        val sp = SpannableString(raw)
        var i = raw.indexOf('|')
        while (i >= 0) {
            sp.setSpan(ForegroundColorSpan(Color.argb(90, 255, 255, 255)), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            i = raw.indexOf('|', i + 1)
        }
        return sp
    }

    private fun applyVisibility() {
        val v = if (hiddenByApp) View.GONE else View.VISIBLE
        bar.visibility = v; thrTv.visibility = v
    }

    fun sync() {
        val P = com.smollming.monitor.core.Prefs
        if (P.ovPanel) {
            applyVisibility()
            if (!mainOn) { try { wm.addView(bar, barLp); mainOn = true } catch (_: Exception) {} }
            lastSnap?.let { render(it, null) }
        } else if (mainOn) {
            try { wm.removeView(bar) } catch (_: Exception) {}
            mainOn = false
        }
        if (P.ovThread) {
            styleThr()
            applyVisibility()
            if (!thrOn) { try { wm.addView(thrTv, thrLp); thrOn = true } catch (_: Exception) {} }
        } else if (thrOn) {
            try { wm.removeView(thrTv) } catch (_: Exception) {}
            thrOn = false
        }
    }

    fun removeAll() {
        if (mainOn) { try { wm.removeView(bar) } catch (_: Exception) {}; mainOn = false }
        if (thrOn) { try { wm.removeView(thrTv) } catch (_: Exception) {}; thrOn = false }
    }

    fun reattach() { removeAll(); sync() }

    fun ensureAttached() {
        val P = com.smollming.monitor.core.Prefs
        val lost = (P.ovPanel && mainOn && !bar.isAttachedToWindow) ||
            (P.ovThread && thrOn && !thrTv.isAttachedToWindow)
        if (lost) reattach()
    }

    fun onRotate() {
        placeBar()
        if (mainOn) { try { wm.updateViewLayout(bar, barLp) } catch (_: Exception) {} }
        val P = com.smollming.monitor.core.Prefs
        thrLp.x = P.posX(thKey(), dp(8)); thrLp.y = P.posY(thKey(), dp(300))
        if (thrOn) { try { wm.updateViewLayout(thrTv, thrLp) } catch (_: Exception) {} }
    }

    fun setHidden(h: Boolean) { hiddenByApp = h; applyVisibility() }

    fun update(s: Snapshot, rec: RecState?) {
        val P = com.smollming.monitor.core.Prefs
        if (P.ovPanel) render(s, rec)
        if (P.ovThread) {
            setText(thrTv, threadPanelText(ctx, s))
            if (thrOn) { try { wm.updateViewLayout(thrTv, thrLp) } catch (_: Exception) {} }
        }
    }

    private fun render(s: Snapshot, rec: RecState?) {
        lastSnap = s
        val recording = rec != null
        recBtn.on = recording; recBtn.invalidate()
        minBtn.flip = min; minBtn.invalidate()
        statsTv.visibility = if (min) View.GONE else View.VISIBLE
        setText(statsTv, statsText(s))
        placeBarKeepX()
    }

    /** Samakan posisi X dengan fraksi tersimpan tanpa menggeser saat teks berubah lebar. */
    private fun placeBarKeepX() {
        val sc = screen()
        bar.measure(View.MeasureSpec.makeMeasureSpec(sc[0], View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(sc[1], View.MeasureSpec.AT_MOST))
        // kunci tengah seperti preview: bar tidak loncat saat teks berubah
        val cx = barLp.x + bar.measuredWidth / 2
        val frac = BarPos.toFrac(cx, bar.measuredWidth, sc[0])
        barLp.x = BarPos.toPx(frac, bar.measuredWidth, sc[0])
        if (mainOn) { try { wm.updateViewLayout(bar, barLp) } catch (_: Exception) {} }
    }
}
