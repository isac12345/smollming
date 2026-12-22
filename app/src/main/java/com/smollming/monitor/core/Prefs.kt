package com.smollming.monitor.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.reflect.KProperty

/** All settings live here. Plain SharedPreferences, no extra libraries. */
object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(c: Context) { sp = c.applicationContext.getSharedPreferences("smollming", Context.MODE_PRIVATE) }

    private class Pref<T : Any>(private val k: String, private val d: T) {
        @Suppress("UNCHECKED_CAST")
        operator fun getValue(r: Any?, p: KProperty<*>): T = when (d) {
            is Boolean -> sp.getBoolean(k, d) as T
            is Int -> sp.getInt(k, d) as T
            else -> (sp.getString(k, d as String) ?: d) as T
        }
        operator fun setValue(r: Any?, p: KProperty<*>, v: T) {
            val e = sp.edit()
            when (v) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                else -> e.putString(k, v as String)
            }
            e.apply()
        }
    }

    var language by Pref("lang", "system")          // system | en | in
    var theme by Pref("theme", "system")            // system | light | dark
    var themeId by Pref("theme_id", "suoming")      // folder in assets/themes
    var wallpaper by Pref("wallpaper", true)
    /** Short theme sounds for app actions (panel show/hide, recording, buttons). */
    var sfx by Pref("sfx", true)
    var sfxPack by Pref("sfx_pack", "standard")      // standard | mix (random short lines for taps)
    var accessMode by Pref("access", "basic")       // basic | shizuku | root
    var onboarded by Pref("onboarded", false)
    var intervalMs by Pref("interval", 2000)
    var ovPanel by Pref("ov_panel", false)          // the single floating panel (FPS / info / record)
    var ovThread by Pref("ov_thread", false)
    var ovStyle by Pref("ov_style", "list")          // list | bar | grid | ring | spark | mini
    var showFps by Pref("sh_fps", true)
    var showCpu by Pref("sh_cpu", true)
    var showGpu by Pref("sh_gpu", true)
    var showRam by Pref("sh_ram", true)
    var showPower by Pref("sh_power", true)
    var showTemp by Pref("sh_temp", true)
    var showBatt by Pref("sh_batt", false)
    var showCurrent by Pref("sh_current", false)
    var showVoltage by Pref("sh_voltage", false)
    var showNet by Pref("sh_net", false)
    var showHz by Pref("sh_hz", true)               // was part of the FPS group before it got its own switch
    /** Order of the info panel groups, comma separated. Keys missing here are appended in the default order. */
    var ovOrder by Pref("ov_order", "fps,cpu,gpu,ram,pwr,tmp")
    var ovAccent by Pref("ov_accent", "rose")       // rose | blue | green | amber | cyan | purple
    var ovTemp by Pref("ov_temp", false)            // separate panel with every temperature sensor
    var ovProc by Pref("ov_proc", false)            // separate panel with the busiest apps
    var ovOpacity by Pref("ov_opacity", 80)
    var ovTextSize by Pref("ov_size", 11)
    var recordSec by Pref("rec_sec", 0)
    var calMult by Pref("cal_mult", 100)
    var calDual by Pref("cal_dual", false)
    var calUnit by Pref("cal_unit", "auto")         // auto | ua | ma
    var bootStart by Pref("boot", false)
    var fpsMethod by Pref("fps_method", "auto")     // auto | light | detail

    fun hasPos(k: String) = sp.contains("x_$k")
    fun posX(k: String, d: Int) = sp.getInt("x_$k", d)
    fun posY(k: String, d: Int) = sp.getInt("y_$k", d)
    fun setPos(k: String, x: Int, y: Int) { sp.edit().putInt("x_$k", x).putInt("y_$k", y).apply() }
}

/** Values the Compose UI reacts to. */
object UiState {
    var theme by mutableStateOf("system")
    var wallpaper by mutableStateOf(true)
    fun load() { theme = Prefs.theme; wallpaper = Prefs.wallpaper }
}
