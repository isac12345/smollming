package com.smollming.monitor.overlay

import com.smollming.monitor.ui.Themes
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.smollming.monitor.MainActivity
import com.smollming.monitor.R
import com.smollming.monitor.core.AppState
import com.smollming.monitor.core.LocaleHelper
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.data.Event
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.Needs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Foreground service that owns the floating panels. While the user has hidden them, nothing is read. */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var om: OverlayManager
    private var userHidden = false
    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) { Monitor.setScreen(false); return }
            Monitor.setScreen(true)
            // Screen on / unlocked: some ROMs drop overlay windows meanwhile, so put them back.
            if (!userHidden && ::om.isInitialized) { om.reattach(); applyNeeds() }
        }
    }

    override fun attachBaseContext(base: Context) { super.attachBaseContext(LocaleHelper.wrap(base)) }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        om = OverlayManager(this) { hideByUser() }
        ContextCompat.registerReceiver(
            this, screenRx,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // Watchdog: every 30 s make sure the windows are really up and the sampler is running (screen on only).
        scope.launch {
            while (true) {
                delay(30_000)
                if (!userHidden) { om.ensureAttached(); applyNeeds() }
            }
        }
        scope.launch {
            combine(AppState.uiVisible, AppState.floatingTab) { v, f -> v && !f }.collect { om.setHidden(it) }
        }
        scope.launch {
            combine(Monitor.snapshot, Monitor.recording) { s, r -> s to r }.collect { (s, r) ->
                if (!userHidden) om.update(s, r)
            }
        }
        scope.launch {
            Monitor.events.collect { e ->
                val res = when (e) {
                    Event.STARTED -> R.string.ev_started
                    Event.SAVED -> R.string.ev_saved
                    Event.TOO_SHORT -> R.string.ev_short
                    Event.NO_ACCESS -> R.string.ev_noaccess
                    Event.NO_TARGET -> R.string.ev_notarget
                }
                Toast.makeText(this@MonitorService, res, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        if (intent?.action == ACTION_STOP) {
            Prefs.ovPanel = false; Prefs.ovThread = false; Prefs.ovTemp = false; Prefs.ovProc = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_ENSURE) {      // the app was opened: make sure we are alive, keep the hidden state
            if (!userHidden) { om.sync(); applyNeeds() }
            return START_STICKY
        }
        userHidden = false          // start, settings change, or the "Show" button
        om.sync()
        applyNeeds()
        return START_STICKY
    }

    /** What the sampler has to read right now. Nothing at all while hidden. */
    private fun applyNeeds() {
        if (userHidden) { Monitor.need("service", null); return }
        Monitor.need(
            "service",
            // The process list is only read while the busiest-apps panel is on (and on its own screen).
            Needs(fps = Prefs.ovPanel, threads = Prefs.ovThread, procs = Prefs.ovProc, fg = Prefs.ovPanel || Prefs.ovThread)
        )
    }

    private fun hideByUser() {
        userHidden = true
        applyNeeds()
        om.removeAll()
        Themes.playSfx(this, "float_hide")
        Toast.makeText(this, R.string.ov_hidden, Toast.LENGTH_SHORT).show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::om.isInitialized) om.onRotate()
    }

    override fun onDestroy() {
        Monitor.need("service", null)
        try { unregisterReceiver(screenRx) } catch (_: Exception) {}
        if (::om.isInitialized) om.removeAll()
        Themes.stopVoice()
        scope.cancel()
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val show = PendingIntent.getService(
            this, 2, Intent(this, MonitorService::class.java).setAction(ACTION_SHOW), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null as Icon?, getString(R.string.notif_show), show).build())
            .addAction(Notification.Action.Builder(null as Icon?, getString(R.string.notif_stop), stop).build())
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(1, n)
        } catch (e: Exception) {
            // Background start not allowed by the system: stop quietly instead of crashing; opening the app starts it again.
            stopSelf()
        }
    }

    companion object {
        private const val CHANNEL = "monitor"
        private const val ACTION_STOP = "com.smollming.monitor.STOP"
        private const val ACTION_SHOW = "com.smollming.monitor.SHOW"
        private fun anyPanel() = Prefs.ovPanel || Prefs.ovThread || Prefs.ovTemp || Prefs.ovProc

        private const val ACTION_ENSURE = "com.smollming.monitor.ENSURE"

        /** Start the service if the settings want it and it is not running. Does not touch the hidden state. */
        fun ensure(ctx: Context) {
            if (anyPanel() && Settings.canDrawOverlays(ctx)) {
                ContextCompat.startForegroundService(ctx, Intent(ctx, MonitorService::class.java).setAction(ACTION_ENSURE))
            }
        }

        /** Start, refresh or stop the service so it matches the settings. */
        fun sync(ctx: Context) {
            val want = anyPanel()
            val i = Intent(ctx, MonitorService::class.java)
            if (want && Settings.canDrawOverlays(ctx)) ContextCompat.startForegroundService(ctx, i) else ctx.stopService(i)
        }
    }
}
