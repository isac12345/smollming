package com.smollming.monitor.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smollming.monitor.R
import com.smollming.monitor.core.AppState

@Composable
fun MainScaffold() {
    var tab by rememberSaveable { mutableStateOf(0) }
    val labels = listOf(R.string.tab_home, R.string.tab_floating, R.string.tab_fps, R.string.tab_settings)
    LaunchedEffect(tab) { AppState.floatingTab.value = tab == 1 }
    DisposableEffect(Unit) { onDispose { AppState.floatingTab.value = false } }
    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = { BottomTabs(tab, labels) { tab = it } }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            Crossfade(targetState = tab, animationSpec = tween(160), label = "tab") { t ->
                when (t) {
                    0 -> HomeScreen { tab = 3 }
                    1 -> FloatingScreen()
                    2 -> RecordsScreen()
                    else -> SettingsScreen()
                }
            }
        }
    }
}

/** Text-only tabs with a small accent mark on the active one. */
@Composable
private fun BottomTabs(tab: Int, labels: List<Int>, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { i, l ->
                val on = tab == i
                Box(
                    Modifier.weight(1f).clickable { onSelect(i) }.padding(vertical = 15.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(l), fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        color = if (on) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (on) {
                        Box(Modifier.align(Alignment.TopCenter).offset(y = (-15).dp).width(20.dp).height(2.dp)
                            .background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
    }
}
