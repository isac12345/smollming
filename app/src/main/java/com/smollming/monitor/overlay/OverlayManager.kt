package com.smollming.monitor.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.smollming.monitor.R
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.RecState
import com.smollming.monitor.data.Snapshot
import kotlin.math.abs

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
    private var pillRed: Boolean? = null
    private var mainOn = false
    private var thrOn = false

    /** Real screen size right now. Changes when the phone rotates. */
    @Suppress("DEPRECATION")
    private fun screen(): IntArray {
        val m = DisplayMetrics()
        displays.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        return intArrayOf(m.widthPixels, m.heightPixels)
    }

    private fun posKey(key: String): String { val s = screen(); return key + (if (s[0] > s[1]) "L" else "P") }

    /** Keep a window fully inside the screen. */
    private fun clampLp(v: View, lp: WindowManager.LayoutParams) {
        val s = screen()
        val w = if (lp.width > 0) lp.width else if (v.width > 0) v.width else dp(150)
        val h = if (v.height > 0) v.height else dp(60)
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

    private val infoTv = TextView(ctx)
    private val recTv = TextView(ctx)
    private val pillTv = TextView(ctx)
    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = android.view.Gravity.CENTER_HORIZONTAL
        addView(infoTv)
        addView(recTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); gravity = android.view.Gravity.CENTER_HORIZONTAL })
        addView(pillTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL })
    }
    private val mainLp = params("panel", dp(8), dp(90))
    private val thrTv = TextView(ctx)
    private val thrLp = params("thread", dp(8), dp(300))

    init {
        attachTouch(root, mainLp, "panel") { e -> onMainTap(e) }
        attachTouch(thrTv, thrLp, "thread") { }
    }

    /** Drag to move, short tap = onTap, long press = hide everything. */
    private fun attachTouch(v: View, lp: WindowManager.LayoutParams, key: String, onTap: (MotionEvent) -> Unit) {
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false; var long = false
        val longRun = Runnable { long = true; onHide() }
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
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
                    if (long) { /* already hidden */ } else if (moved) Prefs.setPos(posKey(key), lp.x, lp.y) else onTap(e)
                    true
                }
                MotionEvent.ACTION_CANCEL -> { handler.removeCallbacks(longRun); true }
                else -> false
            }
        }
    }

    private fun style(tv: TextView, pill: Boolean, red: Boolean) {
        tv.setTextColor(Color.WHITE)
        tv.textSize = Prefs.ovTextSize.toFloat()
        tv.typeface = Typeface.MONOSPACE
        tv.gravity = android.view.Gravity.CENTER
        tv.setHorizontallyScrolling(true)   // never wrap a line, whatever width the system gives
        tv.setPadding(dp(14), dp(8), dp(14), dp(8))
        val bg = if (red) Color.argb(235, 214, 69, 93) else Color.argb(Prefs.ovOpacity * 255 / 100, 10, 14, 20)
        tv.background = GradientDrawable().apply { cornerRadius = dp(if (pill) 40 else 12).toFloat(); setColor(bg) }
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
    private fun fit(v: View, lp: WindowManager.LayoutParams, on: Boolean, width: Int) {
        if (!on) return
        val ox = lp.x; val oy = lp.y
        var changed = false
        if (width > 0 && lp.width != width) { lp.width = width; changed = true }
        clampLp(v, lp)
        if (changed || lp.x != ox || lp.y != oy) { try { wm.updateViewLayout(v, lp) } catch (_: Exception) {} }
    }

    private fun applyVisibility() {
        val v = if (hiddenByApp) View.GONE else View.VISIBLE
        root.visibility = v; thrTv.visibility = v
    }

    /** Add or remove the windows to match the settings and re-apply their look. */
    fun sync() {
        if (Prefs.ovPanel) {
            style(infoTv, false, false); style(recTv, true, true); style(pillTv, true, false); pillRed = false
            applyVisibility()
            if (!mainOn) { try { wm.addView(root, mainLp); mainOn = true } catch (_: Exception) {} }
            lastSnap?.let { render(it, lastRec) }
        } else if (mainOn) {
            try { wm.removeView(root) } catch (_: Exception) {}
            mainOn = false
        }
        if (Prefs.ovThread) {
            style(thrTv, false, false)
            applyVisibility()
            if (!thrOn) { try { wm.addView(thrTv, thrLp); thrOn = true } catch (_: Exception) {} }
        } else if (thrOn) {
            try { wm.removeView(thrTv) } catch (_: Exception) {}
            thrOn = false
        }
    }

    fun removeAll() {
        if (mainOn) { try { wm.removeView(root) } catch (_: Exception) {}; mainOn = false }
        if (thrOn) { try { wm.removeView(thrTv) } catch (_: Exception) {}; thrOn = false }
    }

    /** Called when the screen turns on or the phone is unlocked: some ROMs drop overlay windows, so add them again. */
    fun reattach() { removeAll(); sync() }

    /** Some ROMs drop overlay windows silently. If a window we think is up is not attached, add it again. */
    fun ensureAttached() {
        val lost = (Prefs.ovPanel && mainOn && !root.isAttachedToWindow) || (Prefs.ovThread && thrOn && !thrTv.isAttachedToWindow)
        if (lost) reattach()
    }

    /** Called after a rotation: use the position saved for the new orientation, kept inside the screen. */
    fun onRotate() {
        moveToSaved(root, mainLp, mainOn, "panel", dp(8), dp(90))
        moveToSaved(thrTv, thrLp, thrOn, "thread", dp(8), dp(300))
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
        if (Prefs.ovThread) { setText(thrTv, threadPanelText(ctx, s)); fit(thrTv, thrLp, thrOn, textWidth(thrTv)) }
    }

    private fun render(s: Snapshot, rec: RecState?) {
        lastSnap = s; lastRec = rec
        val recording = rec != null
        val fps = s.fps?.let { "%.0f".format(it) } ?: "--"
        val m = if (recording) 2 else if (mode == Mode.INFO) 1 else 0   // 0 FPS pill, 1 info + button, 2 recording pill
        infoTv.visibility = if (m == 1) View.VISIBLE else View.GONE
        recTv.visibility = if (m == 1) View.VISIBLE else View.GONE
        pillTv.visibility = if (m == 1) View.GONE else View.VISIBLE
        when (m) {
            0 -> setText(pillTv, "$fps FPS")
            1 -> {
                setText(infoTv, loadPanelCompact(ctx, s))
                setText(recTv, "\u25CF " + ctx.getString(R.string.ov_rec_btn))
            }
            else -> {
                val sec = ((SystemClock.elapsedRealtime() - (rec?.startMs ?: 0L)) / 1000).toInt()
                setText(pillTv, "\u25A0 %02d:%02d \u00B7 %s FPS".format(sec / 60, sec % 60, fps))
            }
        }
        if (pillRed != recording) { pillRed = recording; style(pillTv, true, recording) }
        fit(root, mainLp, mainOn, maxOf(textWidth(infoTv), textWidth(recTv), textWidth(pillTv)))
    }

    private fun onMainTap(e: MotionEvent) {
        if (Monitor.recording.value != null) {
            Monitor.toggleRecord(); mode = Mode.FPS
        } else if (mode == Mode.FPS) {
            mode = Mode.INFO
        } else {
            val onButton = recTv.visibility == View.VISIBLE &&
                e.x >= recTv.left && e.x <= recTv.right && e.y >= recTv.top && e.y <= recTv.bottom
            if (onButton) Monitor.toggleRecord() else mode = Mode.FPS
        }
        lastSnap?.let { render(it, Monitor.recording.value) }
    }
}
