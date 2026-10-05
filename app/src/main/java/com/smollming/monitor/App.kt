package com.smollming.monitor

import android.app.Application
import com.smollming.monitor.access.Access
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.core.UiState
import com.smollming.monitor.data.Monitor
import com.smollming.monitor.data.RecordStore
import com.smollming.monitor.data.Scripts

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        UiState.load()
        Scripts.load(this)
        RecordStore.init(this)
        Monitor.init(this)
        Access.init(this)
    }
}
