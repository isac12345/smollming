package com.smollming.monitor.overlay

import com.smollming.monitor.ui.Themes
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import com.smollming.monitor.R
import com.smollming.monitor.core.Curve
import com.smollming.monitor.core.Native
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.core.Tok
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.RecState
import com.smollming.monitor.data.Snapshot
import kotlin.math.abs
import java.util.Locale

private enum class Mode { FPS, INFO }

/**
 * Two plain-view windows:
 *  - the main panel: tap switches FPS pill <-> info view (with a Record button), recording shows a red pill,
 *    tap while recording stops it
 *  - the thread panel (separate, own switch)
 * Both can be dragged but always stay inside the screen. Positions are remembered separately for portrait and
 * landscape. Holding either one for 0.6 s hides everything (the notification brings it back).
 */
class OverlayManager(private val ctx: Context, private val onHide: () -> Unit) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val displays = ctx.getSystemService(DisplayManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val handler = Handler(Looper.getMainLooper())
    private val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private var hiddenByApp = false
    private var mode = Mode.FPS
    private var lastSnap: Snapshot? = null
    private var lastRec: RecState? = null
    private var mainOn = false
    private var touching = false

    // An invisible full-screen window. Its measured size is what the drag limits must use,
    // because some ROMs report portrait metrics (sc=576x1280, rot=0) while the screen is really
    // landscape. Measuring avoids trusting the rotation report. It never reads data and takes no
    // touch, because FLAG_NOT_TOUCHABLE is set.
    private val probe = View(ctx)
    private val probeLp = WindowManager.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSPARENT
    ).apply { gravity = Gravity.TOP or Gravity.START }
    private var probeW = 0
    private var probeH = 0
    private var probeOn = false

    private fun ensureProbe() {
        if (probeOn) return
        try { wm.addView(probe, probeLp) } catch (_: Exception) { return }
        probeOn = true
    }

    private fun dropProbe() {
        if (!probeOn) return
        try { wm.removeView(probe) } catch (_: Exception) {}
        probeOn = false
        probeW = 0; probeH = 0
    }

    /**
     * Screen size in the CURRENT rotation, used for the drag limits.
     * Prefers the measured probe, then the live window bounds (API 30+), then Display.getSize.
     */
    private fun screen(): IntArray {
        if (probeW > 0 && probeH > 0) return intArrayOf(probeW, probeH)
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            return intArrayOf(b.width(), b.height())
        }
        @Suppress("DEPRECATION")
        val p = Point()
        @Suppress("DEPRECATION")
        displays.getDisplay(Display.DEFAULT_DISPLAY).getSize(p)
        return intArrayOf(p.x, p.y)
    }

    private fun posKey(key: String): String { val s = screen(); return key + (if (s[0] > s[1]) "L" else "P") }

    /** Keep a window fully inside the screen. */
    private fun clampLp(v: View, lp: WindowManager.LayoutParams) {
        val s = screen()
        val w = if (lp.width > 0) lp.width else if (v.width > 0) v.width else dp(150)
        val h = if (lp.height > 0) lp.height else if (v.height > 0) v.height else dp(60)
        lp.x = lp.x.coerceIn(0, maxOf(0, s[0] - w))
        lp.y = lp.y.coerceIn(0, maxOf(0, s[1] - h))
    }

    private fun params(key: String, defX: Int, defY: Int) = WindowManager.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = Prefs.posX(posKey(key), defX); y = Prefs.posY(posKey(key), defY)
        val s = screen()
        x = x.coerceIn(0, maxOf(0, s[0] - dp(150))); y = y.coerceIn(0, maxOf(0, s[1] - dp(80)))
    }

    // The main panel is one self-drawing view (see PanelView), the thread panel is a plain TextView.
    private val panel = PanelView(ctx)
    private val hist = FloatArray(HIST)
    private var histN = 0
    private val mainLp = params("panel", dp(8), dp(90))

    /**
     * A small read-only text window next to the main panel (busiest threads, temperatures, busiest apps).
     * Same rules as the main panel: own saved position, hidden while Smollming is open, re-added when a ROM drops it.
     */
    private inner class TextPanel(val key: String, val idx: Int, val enabled: () -> Boolean, val text: (Snapshot) -> String) {
        val tv = TextView(ctx)
        val lp = params(key, defX(idx), defY(idx))
        var on = false
        fun attach() { attachTouch(tv, lp, key) { } }
        fun sync() {
            if (enabled()) {
                style(tv)
                tv.visibility = if (hiddenByApp) View.GONE else View.VISIBLE
                if (!on) { try { wm.addView(tv, lp); on = true } catch (_: Exception) {} }
            } else remove()
        }
        fun remove() { if (on) { try { wm.removeView(tv) } catch (_: Exception) {}; on = false } }
        fun update(s: Snapshot) {
            if (!enabled()) return
            setText(tv, text(s)); fit(tv, lp, on, textWidth(tv))
        }
        /** Size from the text itself, so it is right before the view has been laid out. */
        fun width() = if (lp.width > 0) lp.width else dp(150)
        fun height() = tv.text.toString().split('\n').size * tv.lineHeight + tv.paddingTop + tv.paddingBottom
        fun lost() = enabled() && on && !tv.isAttachedToWindow
    }

    // First guess for a text panel; arrange() places it for real once its size is known.
    private fun landscape() = screen().let { it[0] > it[1] }
    private fun defX(i: Int) = if (landscape()) dp(8) + i * dp(150) else dp(8)
    private fun defY(i: Int) = if (landscape()) dp(130) else dp(210) + i * dp(120)

    private val extras = listOf(
        TextPanel("thread", 0, { Prefs.ovThread }) { threadPanelText(ctx, it) },
        TextPanel("temp", 1, { Prefs.ovTemp }) { tempPanelText(ctx, it) },
        TextPanel("proc", 2, { Prefs.ovProc }) { procPanelText(ctx, it) }
    )

    /**
     * Text panels the user never dragged are packed by their real size, so they do not overlap: in portrait
     * one below the other (next column when full), in landscape side by side (next row when full).
     */
    private fun arrange() {
        if (touching) return
        val s = screen()
        val land = landscape()
        val left = dp(8); val top = if (land) dp(130) else dp(210); val gap = dp(8)
        var x = left; var y = top; var span = 0
        for (e in extras) {
            if (!e.on || Prefs.hasPos(posKey(e.key))) continue
            val w = e.width(); val h = e.height()
            if (land && x > left && x + w > s[0]) { x = left; y += span + gap; span = 0 }
            if (!land && y > top && y + h > s[1]) { y = top; x += span + gap; span = 0 }
            val nx = x.coerceIn(0, maxOf(0, s[0] - w)); val ny = y.coerceIn(0, maxOf(0, s[1] - h))
            if (nx != e.lp.x || ny != e.lp.y) {
                e.lp.x = nx; e.lp.y = ny
                try { wm.updateViewLayout(e.tv, e.lp) } catch (_: Exception) {}
            }
            if (land) { x += w + gap; span = maxOf(span, h) } else { y += h + gap; span = maxOf(span, w) }
        }
    }

    /** Put every window where it belongs for the current screen size: saved position, else the default. */
    private fun place() {
        if (touching) return
        moveToSaved(panel, mainLp, mainOn, "panel", dp(8), dp(90))
        extras.forEach { moveToSaved(it.tv, it.lp, it.on, it.key, defX(it.idx), defY(it.idx)) }
        arrange()
    }

    init {
        attachTouch(panel, mainLp, "panel") { e -> onMainTap(e) }
        extras.forEach { it.attach() }
        probe.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = r - l
            val h = b - t
            if (w > 0 && h > 0 && (w != probeW || h != probeH)) {
                probeW = w; probeH = h
                place()
            }
        }
    }

    /** Drag to move, short tap = onTap, long press = hide everything. */
    private fun attachTouch(v: View, lp: WindowManager.LayoutParams, key: String, onTap: (MotionEvent) -> Unit) {
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false; var long = false
        val longRun = Runnable { long = true; onHide() }
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    touching = true
                    sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY; moved = false; long = false
                    handler.postDelayed(longRun, 600); true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (!moved && (abs(dx) > dp(6) || abs(dy) > dp(6))) { moved = true; handler.removeCallbacks(longRun) }
                    if (moved) {
                        lp.x = sx + dx; lp.y = sy + dy; clampLp(v, lp)
                        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longRun)
                    touching = false
                    if (long) { /* already hidden */ } else if (moved) Prefs.setPos(posKey(key), lp.x, lp.y) else onTap(e)
                    true
                }
                MotionEvent.ACTION_CANCEL -> { touching = false; handler.removeCallbacks(longRun); true }
                else -> false
            }
        }
    }

    private fun style(tv: TextView) {
        tv.setTextColor(Color.WHITE)
        tv.textSize = Prefs.ovTextSize.toFloat()
        tv.typeface = Typeface.MONOSPACE
        tv.setHorizontallyScrolling(true)   // never wrap a line, whatever width the system gives
        tv.setPadding(dp(10), dp(6), dp(10), dp(6))
        val bg = Color.argb(Prefs.ovOpacity * 255 / 100, 10, 14, 20)
        tv.background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(bg) }
    }

    /** Only touch the view when the text really changed, so nothing is re-measured needlessly. */
    private fun setText(tv: TextView, t: String) { if (tv.tag != t) { tv.tag = t; tv.text = t } }

    /** Pixel width of the widest line of a TextView (0 when it is hidden or empty). */
    private fun textWidth(tv: TextView): Int {
        if (tv.visibility == View.GONE) return 0
        var w = 0f
        for (line in tv.text.toString().split('\n')) w = maxOf(w, tv.paint.measureText(line))
        return if (w <= 0f) 0 else w.toInt() + tv.paddingLeft + tv.paddingRight + dp(2)
    }

    /**
     * Give the window the exact width its text needs (computed from the text itself, not from the system).
     * With WRAP_CONTENT, Android narrows a window that sits near the right edge and the text wraps.
     * A fixed width plus keeping the window inside the screen avoids that.
     */
    private fun fit(v: View, lp: WindowManager.LayoutParams, on: Boolean, width: Int, height: Int = 0) {
        if (!on) return
        val ox = lp.x; val oy = lp.y
        var changed = false
        if (width > 0 && lp.width != width) { lp.width = width; changed = true }
        if (height > 0 && lp.height != height) { lp.height = height; changed = true }
        clampLp(v, lp)
        if (changed || lp.x != ox || lp.y != oy) { try { wm.updateViewLayout(v, lp) } catch (_: Exception) {} }
    }

    private fun applyVisibility() {
        val v = if (hiddenByApp) View.GONE else View.VISIBLE
        panel.visibility = v; extras.forEach { it.tv.visibility = v }
    }

    /** Add or remove the windows to match the settings and re-apply their look. */
    fun sync(quiet: Boolean = false) {
        ensureProbe()
        if (Prefs.ovPanel) {
            panel.sizeSp = Prefs.ovTextSize.toFloat(); panel.opacity = Prefs.ovOpacity
            panel.accent = accentColor(Prefs.ovAccent)
            panel.recLabel = ctx.getString(R.string.ov_rec_btn)
            applyVisibility()
            if (!mainOn) { try { wm.addView(panel, mainLp); mainOn = true; animatePanel(panel, true); if (!quiet) Themes.playSfx(ctx, "float_show") } catch (_: Exception) {} }
            lastSnap?.let { render(it, lastRec) }
        } else if (mainOn) {
            try { wm.removeView(panel) } catch (_: Exception) {}
            mainOn = false
            if (!quiet) Themes.playSfx(ctx, "float_hide")
        }
        extras.forEach { it.sync() }
    }

    fun removeAll() {
        touching = false
        if (mainOn) { try { wm.removeView(panel) } catch (_: Exception) {}; mainOn = false }
        extras.forEach { it.remove() }
        dropProbe()
    }

    /** Called when the screen turns on or the phone is unlocked: some ROMs drop overlay windows, so add them again. */
    fun reattach() { removeAll(); sync(quiet = true) }

    /** Some ROMs drop overlay windows silently. If a window we think is up is not attached, add it again. */
    fun ensureAttached() {
        val lost = (Prefs.ovPanel && mainOn && !panel.isAttachedToWindow) || extras.any { it.lost() }
        if (lost) reattach()
    }

    /**
     * Called after a rotation. The probe calls place() when its new size is known; the delayed call covers
     * a ROM that reports the configuration change after (or without) that layout.
     */
    fun onRotate() {
        probe.requestLayout()
        handler.postDelayed({ place() }, 500)
    }

    private fun moveToSaved(v: View, lp: WindowManager.LayoutParams, on: Boolean, key: String, defX: Int, defY: Int) {
        lp.x = Prefs.posX(posKey(key), defX); lp.y = Prefs.posY(posKey(key), defY)
        clampLp(v, lp)
        if (on) { try { wm.updateViewLayout(v, lp) } catch (_: Exception) {} }
    }

    /** Hide the panels while the Smollming window itself is open. */
    fun setHidden(h: Boolean) { hiddenByApp = h; applyVisibility() }

    fun update(s: Snapshot, rec: RecState?) {
        if (Prefs.ovPanel) render(s, rec)
        extras.forEach { it.update(s) }
        arrange()
    }

    private fun render(s: Snapshot, rec: RecState?) {
        lastSnap = s; lastRec = rec
        val recording = rec != null
        val fps = fpsText(s)
        val style = Prefs.ovStyle
        val m = if (recording) 2 else if (mode == Mode.INFO) 1 else 0   // 0 FPS pill, 1 info + button, 2 recording pill
        val f = s.fps
        if (f != null && f.isFinite()) {
            if (histN < HIST) hist[histN++] = f else { System.arraycopy(hist, 1, hist, 0, HIST - 1); hist[HIST - 1] = f }
        }
        val rows = if (m == 1) panelRows(ctx, s) else emptyList()
        val rt = if (m == 2) {
            val sec = ((SystemClock.elapsedRealtime() - (rec?.startMs ?: 0L)) / 1000).toInt()
            String.format(Locale.US, "\u25A0 %02d:%02d", sec / 60, sec % 60) + (fps?.let { " \u00B7 $it FPS" } ?: "")
        } else ""
        val spark = if (style == "spark" && m != 2) hist.copyOf(histN) else EMPTY
        panel.set(style, m, fps, rows, rt, spark)
        fit(panel, mainLp, mainOn, panel.desiredW, panel.desiredH)
    }

    private fun onMainTap(e: MotionEvent) {
        if (Monitor.recording.value != null) {
            Monitor.toggleRecord(); mode = Mode.FPS
        } else if (mode == Mode.FPS) {
            mode = Mode.INFO
            Themes.playSfx(ctx, "panel_mode")
        } else {
            if (panel.hitRec(e.x, e.y)) Monitor.toggleRecord() else { mode = Mode.FPS; Themes.playSfx(ctx, "float_tap") }
        }
        animatePanel(panel, false)
        lastSnap?.let { render(it, Monitor.recording.value) }
    }

    /**
     * Short pop on show and on a mode change. Runs on the Choreographer with Rust easing, so it works with
     * animator scale 0, and it stops by itself after [Tok.PANEL_MS]: no loop, no cost while idle.
     */
    private fun animatePanel(v: View, fromZero: Boolean) {
        val dur = Native.token(Tok.PANEL_MS)
        val start = System.nanoTime()
        val a0 = if (fromZero) 0f else 0.75f
        val s0 = if (fromZero) 0.88f else 0.94f
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                val p = Native.progress(start, System.nanoTime(), dur)
                val e = Native.ease(Curve.OUT_BACK, p)
                v.alpha = a0 + (1f - a0) * Native.ease(Curve.OUT_CUBIC, p)
                val sc = s0 + (1f - s0) * e
                v.scaleX = sc; v.scaleY = sc
                if (p < 1f) Choreographer.getInstance().postFrameCallback(this) else { v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f }
            }
        }
        v.alpha = a0; v.scaleX = s0; v.scaleY = s0
        Choreographer.getInstance().postFrameCallback(cb)
    }

    private companion object {
        const val HIST = 20
        val EMPTY = FloatArray(0)
    }
}
