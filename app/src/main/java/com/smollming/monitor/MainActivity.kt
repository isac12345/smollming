package com.smollming.monitor

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.smollming.monitor.access.Access
import com.smollming.monitor.core.AppState
import com.smollming.monitor.overlay.MonitorService
import com.smollming.monitor.core.LocaleHelper
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.ui.AppBackground
import com.smollming.monitor.ui.MainScaffold
import com.smollming.monitor.ui.NoticeHost
import com.smollming.monitor.ui.SplashOverlay
import com.smollming.monitor.ui.Onboarding
import com.smollming.monitor.ui.SmollmingTheme
import com.smollming.monitor.ui.Themes

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(LocaleHelper.wrap(newBase)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SmollmingTheme { AppBackground { Root(); NoticeHost(); SplashOverlay() } }
        }
    }

    override fun onStart() { super.onStart(); AppState.uiVisible.value = true; MonitorService.ensure(this) }
    override fun onDestroy() { Themes.stopVoice(); super.onDestroy() }
    override fun onStop() { AppState.uiVisible.value = false; super.onStop() }

    override fun onResume() {
        super.onResume()
        Access.refresh()   // e.g. user came back from the Shizuku app
    }
}

@Composable
private fun Root() {
    var onboarded by remember { mutableStateOf(Prefs.onboarded) }
    if (!onboarded) Onboarding { Prefs.onboarded = true; onboarded = true } else MainScaffold()
}
