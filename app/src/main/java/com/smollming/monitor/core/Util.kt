package com.smollming.monitor.core

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import java.util.Locale

object LocaleHelper {
    /** Wrap a context so the app language setting (en / in) is applied. */
    fun wrap(base: Context): Context {
        val lang = Prefs.language
        if (lang == "system") return base
        val loc = Locale(lang)
        Locale.setDefault(loc)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        return base.createConfigurationContext(cfg)
    }
}

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

fun appLabel(ctx: Context, pkg: String): String = try {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (_: Exception) { pkg }

/** [0,1,2,3] -> "0-3", [0,2,3] -> "0,2-3" */
fun rangeStr(cores: List<Int>): String {
    if (cores.isEmpty()) return ""
    val s = cores.sorted(); val out = ArrayList<String>()
    var a = s[0]; var b = s[0]
    for (i in 1 until s.size) {
        if (s[i] == b + 1) b = s[i] else { out.add(if (a == b) "$a" else "$a-$b"); a = s[i]; b = s[i] }
    }
    out.add(if (a == b) "$a" else "$a-$b")
    return out.joinToString(",")
}

/** Splits shell output on "@@NAME" marker lines. */
fun parseSections(out: String): Map<String, List<String>> {
    val m = HashMap<String, MutableList<String>>()
    var cur: MutableList<String>? = null
    for (l in out.lineSequence()) {
        if (l.startsWith("@@")) { val n = ArrayList<String>(); m[l.substring(2).trim()] = n; cur = n } else cur?.add(l)
    }
    return m
}
