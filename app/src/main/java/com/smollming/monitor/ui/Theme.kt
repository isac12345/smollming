package com.smollming.monitor.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.smollming.monitor.core.UiState

/** One accent colour, neutral surfaces. */
@Composable
fun SmollmingTheme(content: @Composable () -> Unit) {
    val dark = when (UiState.theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFFEF6A7E), onPrimary = Color(0xFF0B0E12), secondary = Color(0xFF3DBE8B),
        background = Color(0xFF0B0E12), onBackground = Color(0xFFECEFF3),
        surface = Color(0xFF181D24), onSurface = Color(0xFFECEFF3),
        surfaceVariant = Color(0xFF232A33), onSurfaceVariant = Color(0xFF8B95A1),
        outlineVariant = Color(0x1AFFFFFF)
    ) else lightColorScheme(
        primary = Color(0xFFD9485F), onPrimary = Color.White, secondary = Color(0xFF2FAE7C),
        background = Color(0xFFF2F3F5), onBackground = Color(0xFF14181D),
        surface = Color.White, onSurface = Color(0xFF14181D),
        surfaceVariant = Color(0xFFE3E6EA), onSurfaceVariant = Color(0xFF6A7480),
        outlineVariant = Color(0x1A14181D)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
