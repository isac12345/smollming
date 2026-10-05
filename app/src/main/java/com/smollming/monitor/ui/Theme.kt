package com.smollming.monitor.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.smollming.monitor.core.UiState

@Composable
fun SmollmingTheme(content: @Composable () -> Unit) {
    val dark = when (UiState.theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFF8FA0FF), onPrimary = Color(0xFF0C1218), secondary = Color(0xFF3CCDB9),
        background = Color(0xFF0C1218), onBackground = Color(0xFFE8EEF3),
        surface = Color(0xFF161F28), onSurface = Color(0xFFE8EEF3),
        surfaceVariant = Color(0xFF26323E), onSurfaceVariant = Color(0xFF8A9AA9)
    ) else lightColorScheme(
        primary = Color(0xFF4A5BD8), onPrimary = Color.White, secondary = Color(0xFF0E9F8E),
        background = Color(0xFFE7ECF1), onBackground = Color(0xFF14202B),
        surface = Color.White, onSurface = Color(0xFF14202B),
        surfaceVariant = Color(0xFFD8DFE6), onSurfaceVariant = Color(0xFF667585)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
