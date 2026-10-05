package com.smollming.monitor.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** Three short steps: welcome, how to read data, permissions. */
@Composable
fun Onboarding(onDone: () -> Unit) {
    val ctx = LocalContext.current
    var step by rememberSaveable { mutableStateOf(0) }
    var lang by remember { mutableStateOf(Prefs.language) }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)
    ) {
        Image(
            painterResource(R.drawable.logo), null,
            Modifier.size(88.dp).clip(RoundedCornerShape(24.dp)), contentScale = ContentScale.Crop
        )
        Gap(14)
        when (step) {
            0 -> {
                Text(stringResource(R.string.ob_welcome), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Gap(8)
                Text(stringResource(R.string.ob_welcome_body))
                Gap(16)
                Text(stringResource(R.string.st_language))
                Gap(4)
                Chips(
                    listOf("system" to stringResource(R.string.lang_system), "en" to "English", "in" to "Bahasa Indonesia"), lang
                ) { lang = it; Prefs.language = it; ctx.findActivity()?.recreate() }
            }
            1 -> {
                Text(stringResource(R.string.ob_access_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Gap(8)
                Text(stringResource(R.string.ob_access_body))
                Gap(12)
                AccessCard()
            }
            else -> {
                Text(stringResource(R.string.ob_perm_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Gap(8)
                Text(stringResource(R.string.ob_perm_body))
                Gap(12)
                SCard { PermissionRows() }
            }
        }
        Gap(16)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step > 0) OutlinedButton(onClick = { step-- }) { Text(stringResource(R.string.ob_back)) }
            Button(onClick = { if (step < 2) step++ else onDone() }) {
                Text(stringResource(if (step < 2) R.string.ob_next else R.string.ob_finish))
            }
        }
    }
}
