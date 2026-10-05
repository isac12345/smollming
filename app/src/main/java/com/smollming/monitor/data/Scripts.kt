package com.smollming.monitor.data

import android.content.Context

/** Shell snippets are kept in assets/sh so $ signs need no escaping. */
object Scripts {
    lateinit var base: String
    lateinit var therm: String
    lateinit var procs: String
    lateinit var topo: String
    lateinit var cmdline: String
    lateinit var mem: String

    fun load(ctx: Context) {
        base = read(ctx, "base"); therm = read(ctx, "therm"); procs = read(ctx, "procs")
        topo = read(ctx, "topo"); cmdline = read(ctx, "cmdline"); mem = read(ctx, "mem")
    }

    private fun read(ctx: Context, n: String): String =
        ctx.assets.open("sh/$n.sh").bufferedReader().use { it.readText() }
}
