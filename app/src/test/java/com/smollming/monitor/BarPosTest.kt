package com.smollming.monitor

import com.smollming.monitor.overlay.BarPos
import org.junit.Assert.assertEquals
import org.junit.Test

class BarPosTest {
    @Test fun tengah_default() { assertEquals(0, BarPos.toPx(0f, 100, 1000)) }
    @Test fun kiri_nol() { assertEquals(0, BarPos.toPx(0f, 100, 1000)) }
    @Test fun kanan_penuh() { assertEquals(900, BarPos.toPx(1f, 100, 1000)) }
    @Test fun tengah_setengah() { assertEquals(450, BarPos.toPx(0.5f, 100, 1000)) }
    @Test fun clamp_lebih_dari_satu() { assertEquals(900, BarPos.toPx(1.5f, 100, 1000)) }
    @Test fun clamp_negatif() { assertEquals(0, BarPos.toPx(-1f, 100, 1000)) }
    @Test fun bulat_pakai_pusat() {
        val f = BarPos.toFrac(450, 100, 1000)
        assertEquals(450, BarPos.toPx(f, 100, 1000))
    }
    @Test fun bar_lebih_lebar_dari_layar() { assertEquals(0, BarPos.toPx(0.5f, 500, 400)) }
}
