package com.smollming.monitor.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smollming.monitor.R
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.core.findActivity

/** Three short steps. Each step slides in once; nothing animates in a loop. */
@Composable
fun Onboarding(onDone: () -> Unit) {
    val ctx = LocalContext.current
    var step by rememberSaveable { mutableStateOf(0) }
    var lang by remember { mutableStateOf(Prefs.language) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val sc by animateFloatAsState(if (shown) 1f else 0.85f, tween(450), label = "logo")
    val al by animateFloatAsState(if (shown) 1f else 0f, tween(450), label = "logoA")
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp)) {
        Image(
            painterResource(R.drawable.logo), null,
            Modifier.size(84.dp).scale(sc).alpha(al).clip(RoundedCornerShape(24.dp)), contentScale = ContentScale.Crop
        )
        Gap(18)
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                (slideInHorizontally(tween(220)) { it / 8 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(160)) { -it / 8 } + fadeOut(tween(120)))
            },
            label = "step"
        ) { s ->
            Column {
                when (s) {
                    0 -> {
                        Text(stringResource(R.string.ob_welcome), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                        Gap(8)
                        Text(stringResource(R.string.ob_welcome_body), color = muted)
                        Gap(18)
                        Text(stringResource(R.string.st_language), fontSize = 12.sp, color = muted)
                        Gap(6)
                        Chips(
                            listOf("system" to stringResource(R.string.lang_system), "en" to "English", "in" to "Bahasa Indonesia"), lang
                        ) { lang = it; Prefs.language = it; ctx.findActivity()?.recreate() }
                    }
                    1 -> {
                        Text(stringResource(R.string.ob_access_title), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        Gap(8)
                        Text(stringResource(R.string.ob_access_body), color = muted)
                        Gap(14)
                        AccessPanel()
                    }
                    else -> {
                        Text(stringResource(R.string.ob_perm_title), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        Gap(8)
                        Text(stringResource(R.string.ob_perm_body), color = muted)
                        Gap(14)
                        PermissionRows(all = true)
                    }
                }
            }
        }
        Gap(20)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step > 0) OutlinedButton(onClick = { step-- }) { Text(stringResource(R.string.ob_back)) }
            Button(onClick = { if (step < 2) step++ else onDone() }) {
                Text(stringResource(if (step < 2) R.string.ob_next else R.string.ob_finish))
            }
        }
    }
}
