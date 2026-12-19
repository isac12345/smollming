package com.smollming.monitor.access

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.smollming.monitor.core.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import rikka.shizuku.Shizuku

enum class Level { BASIC, SHIZUKU, ROOT }

data class AccessState(
    val level: Level = Level.BASIC,
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuGranted: Boolean = false,
    val rootOk: Boolean? = null
)

/** Decides which shell the app reads data with (Basic / Shizuku / Root). Read-only use only. */
object Access {
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val REQ_CODE = 1001

    val state = MutableStateFlow(AccessState())

    @Volatile
    var level: Level = Level.BASIC
        private set

    private var session: ShellSession = Shells.local()
    @Volatile private var daemon: DaemonClient? = null
    private lateinit var app: Context
    private val lock = Any()

    fun session(): ShellSession = session
    fun daemon(): DaemonClient? = daemon

    fun init(ctx: Context) {
        app = ctx.applicationContext
        try {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener { refresh() }
            Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        } catch (_: Throwable) {}
        refresh()
    }

    /** Re-check everything in the background. Safe to call often. */
    fun refresh() { Thread { synchronized(lock) { doRefresh() } }.start() }

    private fun doRefresh() {
        val mode = Prefs.accessMode
        var installed = false; var running = false; var granted = false
        try { app.packageManager.getPackageInfo(SHIZUKU_PKG, 0); installed = true } catch (_: Exception) {}
        try {
            running = Shizuku.pingBinder()
            if (running) granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {}

        var lvl = Level.BASIC
        var next: ShellSession? = null
        var rootOk: Boolean? = state.value.rootOk

        if (mode == "shizuku" && granted) {
            next = if (level == Level.SHIZUKU && session.alive()) session else Shells.shizuku()
            lvl = Level.SHIZUKU
        } else if (mode == "root") {
            if (level == Level.ROOT && session.alive()) {
                next = session; lvl = Level.ROOT; rootOk = true
            } else {
                val s = Shells.root()
                val out = s.exec("id", 15000)
                rootOk = out?.contains("uid=0") == true
                if (rootOk == true) { next = s; lvl = Level.ROOT } else s.close()
            }
        }
        val ns = next ?: (if (level == Level.BASIC && session.alive()) session else Shells.local())
        if (ns !== session) { val old = session; session = ns; old.close() }
        if (lvl != level || daemon == null) {
            val oldD = daemon
            daemon = DaemonClient.binaryPath(app)?.let { DaemonClient(it, lvl) }
            oldD?.close()
        }
        level = lvl
        state.value = AccessState(lvl, installed, running, granted, rootOk)
    }

    fun requestShizuku() {
        try { if (Shizuku.pingBinder()) Shizuku.requestPermission(REQ_CODE) } catch (_: Throwable) {}
    }

    fun openShizuku(ctx: Context) {
        val i = ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}
