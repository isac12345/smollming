package com.smollming.monitor.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.smollming.monitor.core.Prefs

/**
 * Bar overlay tipis: titik rekam + teks statistik, digambar sendiri (tanpa gambar/ikon).
 * Gaya melepuh: radius penuh saat horizontal, sudut kecil saat vertikal.
 */
class BarView(c: Context) : LinearLayout(c) {

    /** Titik rekam: lingkaran merah, isi putih jadi titik (idle) atau kotak (rekam). */
    class Dot(c: Context) : View(c) {
        var rec = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onMeasure(w: Int, h: Int) {
            val s = dp(22)
            setMeasuredDimension(s, s)
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = dp(9)
            p.color = Color.parseColor("#C0405A")
            c.drawCircle(cx, cy, r.toFloat(), p)
            p.color = Color.WHITE
            val inner = r * 0.34f
            if (rec) c.drawRoundRect(cx - inner, cy - inner, cx + inner, cy + inner, 2f, 2f, p)
            else c.drawCircle(cx, cy, inner, p)
        }

        private fun dp(v: Int): Int =
            (v * resources.displayMetrics.density).toInt()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    val dot = Dot(c)
    val text = TextView(c)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        text.typeface = Typeface.MONOSPACE
        text.setTextColor(Color.WHITE)
        text.includeFontPadding = false
        addView(dot)
        addView(text)
        applyStyle()
    }

    fun setRecording(on: Boolean) {
        if (dot.rec != on) { dot.rec = on; dot.invalidate() }
    }

    fun applyStyle() {
        val vert = Prefs.barVertical
        orientation = if (vert) VERTICAL else HORIZONTAL
        gravity = if (vert) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
        val cols = intArrayOf(0xFF0A0C10.toInt(), 0xFF000000.toInt(), 0xFF14213D.toInt(), 0xFF3A1420.toInt())
        val a = Prefs.ovOpacity
        val col = (cols[Prefs.barColor] and 0x00FFFFFF) or (a * 255 / 100 shl 24)
        background = GradientDrawable().apply {
            setColor(col)
            cornerRadius = dp(if (vert) 14 else 100).toFloat()
        }
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, Prefs.ovTextSize.toFloat())
        val tp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        if (vert) {
            setPadding(dp(8), dp(6), dp(8), dp(8))
            tp.topMargin = dp(4)
            text.gravity = Gravity.CENTER_HORIZONTAL
        } else {
            setPadding(dp(4), dp(3), dp(10), dp(3))
            tp.leftMargin = dp(6)
            text.gravity = Gravity.START
        }
        text.layoutParams = tp
    }
}