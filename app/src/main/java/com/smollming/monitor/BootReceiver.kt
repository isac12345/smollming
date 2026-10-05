package com.smollming.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smollming.monitor.access.Access
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.overlay.MonitorService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Access.refresh()
        if (Prefs.bootStart) MonitorService.sync(context)
    }
}
