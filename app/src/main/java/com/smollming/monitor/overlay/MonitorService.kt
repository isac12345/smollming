package com.smollming.monitor.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.ServiceInfo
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Foreground service that owns the floating panels. */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var om: OverlayManager
    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { Monitor.setScreen(i.action == Intent.ACTION_SCREEN_ON) }
    }

    override fun attachBaseContext(base: Context) { super.attachBaseContext(LocaleHelper.wrap(base)) }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        om = OverlayManager(this)
        ContextCompat.registerReceiver(
            this, screenRx,
            IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        scope.launch {
            combine(AppState.uiVisible, AppState.floatingTab) { v, f -> v && !f }.collect { om.setHidden(it) }
        }
        scope.launch {
            combine(Monitor.snapshot, Monitor.recording) { s, r -> s to r }.collect { (s, r) -> om.update(s, r) }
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
            Prefs.ovLoad = false; Prefs.ovThread = false; Prefs.ovFps = false
            stopSelf()
            return START_NOT_STICKY
        }
        om.sync()
        Monitor.need("service", Needs(fps = Prefs.ovLoad && Prefs.showFps, threads = Prefs.ovThread, fg = Prefs.ovFps || Prefs.ovThread))
        return START_STICKY
    }

    override fun onDestroy() {
        Monitor.need("service", null)
        try { unregisterReceiver(screenRx) } catch (_: Exception) {}
        if (::om.isInitialized) om.removeAll()
        scope.cancel()
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null as Icon?, getString(R.string.notif_stop), stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    companion object {
        private const val CHANNEL = "monitor"
        private const val ACTION_STOP = "com.smollming.monitor.STOP"

        /** Start, refresh or stop the service so it matches the settings. */
        fun sync(ctx: Context) {
            val want = Prefs.ovLoad || Prefs.ovThread || Prefs.ovFps
            val i = Intent(ctx, MonitorService::class.java)
            if (want && Settings.canDrawOverlays(ctx)) ContextCompat.startForegroundService(ctx, i) else ctx.stopService(i)
        }
    }
}
