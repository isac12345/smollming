package com.smollming.monitor.data

import android.content.Context

/** Shell snippets are kept in assets/sh so $ signs need no escaping. They only use shell builtins where possible. */
object Scripts {
    lateinit var base: String
    lateinit var therm: String
    lateinit var procs: String
    lateinit var fg: String
    lateinit var topo: String
    lateinit var cmdline: String
    lateinit var gpu: String
    lateinit var engine: String
    lateinit var caps: String
    lateinit var mem: String
    lateinit var battery: String

    fun load(ctx: Context) {
        base = read(ctx, "base"); therm = read(ctx, "therm"); procs = read(ctx, "procs"); fg = read(ctx, "fg")
        topo = read(ctx, "topo"); cmdline = read(ctx, "cmdline"); gpu = read(ctx, "gpu"); engine = read(ctx, "engine"); caps = read(ctx, "caps"); mem = read(ctx, "mem"); battery = read(ctx, "battery")
    }

    private fun read(ctx: Context, n: String): String =
        ctx.assets.open("sh/$n.sh").bufferedReader().use { it.readText() }
}
