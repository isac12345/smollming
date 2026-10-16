package com.smollming.monitor

import com.smollming.monitor.data.GpuParse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuParseTest {
    @Test fun satu_angka() { assertEquals(45f, GpuParse.number("45")!!, 0.01f) }
    @Test fun persen() { assertEquals(80f, GpuParse.number("80%")!!, 0.01f) }
    @Test fun busy_total() { assertEquals(25f, GpuParse.number("250 1000")!!, 0.01f) }
    @Test fun tiga_angka_pakai_dua_pertama() { assertEquals(40f, GpuParse.number("40 100 3")!!, 0.01f) }
    @Test fun total_nol_diabaikan() { assertEquals(5f, GpuParse.number("5 0")!!, 0.01f) }
    @Test fun sampah_null() { assertNull(GpuParse.number("N/A")) }
    @Test fun kosong_null() { assertNull(GpuParse.number("")) }
    @Test fun load_range() {
        assertTrue(GpuParse.loadOk(0f)); assertTrue(GpuParse.loadOk(100f)); assertTrue(!GpuParse.loadOk(101f))
    }
    @Test fun hz_ke_mhz() {
        assertEquals(650, GpuParse.hzToMhz(650_000_000))
        assertEquals(450, GpuParse.hzToMhz(450_000))
        assertEquals(800, GpuParse.hzToMhz(800))
    }
    @Test fun keluarga_mediatek_dulu() {
        assertEquals("mediatek", GpuParse.familyOf("Mali-G78", "ARM", "mt6789", ""))
    }
    @Test fun keluarga_adreno() {
        assertEquals("adreno", GpuParse.familyOf("Adreno (TM) 740", "Qualcomm", "sunfish", ""))
    }
    @Test fun keluarga_mali() {
        assertEquals("mali", GpuParse.familyOf("Mali-G78 MP20", "ARM", "exynos2400", ""))
    }
}
