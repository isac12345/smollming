package com.smollming.monitor.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.data.RecState
import com.smollming.monitor.data.Snapshot
import kotlin.math.abs

/** Draws the three floating panels with plain Android views (no Compose needed in a service). */
class OverlayManager(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private inner class Panel(val key: String, defX: Int, defY: Int, val pill: Boolean, val onTap: (() -> Unit)?) {
        val tv = TextView(ctx)
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = Prefs.posX(key, defX); y = Prefs.posY(key, defY)
        }
        var attached = false
        private var last = ""

        /** Only touch the view when the text really changed, so nothing is re-measured needlessly. */
        fun setText(t: String) { if (t != last) { last = t; tv.text = t } }

        init {
            var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
            tv.setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY; moved = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                        if (moved) { lp.x = sx + dx; lp.y = sy + dy; try { wm.updateViewLayout(tv, lp) } catch (_: Exception) {} }
                        true
                    }
                    MotionEvent.ACTION_UP -> { if (moved) Prefs.setPos(key, lp.x, lp.y) else onTap?.invoke(); true }
                    else -> false
                }
            }
        }

        fun style(red: Boolean = false) {
            tv.setTextColor(Color.WHITE)
            tv.textSize = Prefs.ovTextSize.toFloat()
            tv.typeface = Typeface.MONOSPACE
            tv.setPadding(dp(10), dp(6), dp(10), dp(6))
            val bg = if (red) Color.argb(235, 214, 69, 93) else Color.argb(Prefs.ovOpacity * 255 / 100, 10, 14, 20)
            tv.background = GradientDrawable().apply { cornerRadius = dp(if (pill) 40 else 12).toFloat(); setColor(bg) }
        }

        fun show() {
            style()
            tv.visibility = if (hidden) View.GONE else View.VISIBLE
            if (!attached) { try { wm.addView(tv, lp); attached = true } catch (_: Exception) {} }
        }

        fun hide() {
            if (attached) { try { wm.removeView(tv) } catch (_: Exception) {}; attached = false }
        }
    }

    private val loadP = Panel("load", dp(8), dp(90), false, null)
    private val thrP = Panel("thread", dp(8), dp(260), false, null)
    private val capP = Panel("cap", ctx.resources.displayMetrics.widthPixels - dp(150), dp(90), true) {
        com.smollming.monitor.data.Monitor.toggleRecord()
    }
    private var capRed: Boolean? = null
    private var hidden = false

    /** Hide the panels while the Smollming window itself is open. */
    fun setHidden(h: Boolean) {
        hidden = h
        val v = if (h) View.GONE else View.VISIBLE
        loadP.tv.visibility = v; thrP.tv.visibility = v; capP.tv.visibility = v
    }

    /** Add or remove panels to match the current settings and re-apply their look. */
    fun sync() {
        if (Prefs.ovLoad) loadP.show() else loadP.hide()
        if (Prefs.ovThread) thrP.show() else thrP.hide()
        if (Prefs.ovFps) { capP.show(); capRed = null } else capP.hide()
    }

    fun removeAll() { loadP.hide(); thrP.hide(); capP.hide() }

    fun update(s: Snapshot, rec: RecState?) {
        if (Prefs.ovLoad) loadP.setText(loadPanelText(ctx, s))
        if (Prefs.ovThread) thrP.setText(threadPanelText(ctx, s))
        if (Prefs.ovFps) {
            capP.setText(capText(s, rec))
            val red = rec != null
            if (capRed != red) { capRed = red; capP.style(red) }
        }
    }

    private fun f0(v: Float?) = v?.let { "%.0f".format(it) } ?: "--"

    private fun threadText(s: Snapshot): String {
        val sb = StringBuilder("APP ").append(s.fgLabel ?: "--").append('\n')
        sb.append("TID    NAME            CPU  CORE")
        if (s.threads.isEmpty()) sb.append("\n--")
        for (t in s.threads) {
            sb.append('\n').append("%-6d %-15s %3.0f%% %3d".format(t.tid, t.name.take(15), t.cpuPct, t.core))
        }
        return sb.toString()
    }

    private fun capText(s: Snapshot, rec: RecState?): String {
        val fps = f0(s.fps) + " FPS"
        if (rec == null) return if (s.fps != null) "\u25CF REC  $fps" else "\u25CF REC"
        val sec = ((SystemClock.elapsedRealtime() - rec.startMs) / 1000).toInt()
        return "\u25A0 %02d:%02d  %s".format(sec / 60, sec % 60, fps)
    }
}
