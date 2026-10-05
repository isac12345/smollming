package com.smollming.monitor.core

import kotlinx.coroutines.flow.MutableStateFlow

/** Tiny shared flags: is the app window open, and is the Floating tab selected. */
object AppState {
    val uiVisible = MutableStateFlow(false)
    val floatingTab = MutableStateFlow(false)
}
