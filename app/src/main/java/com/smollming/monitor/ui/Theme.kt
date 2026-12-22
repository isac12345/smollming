package com.smollming.monitor.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.smollming.monitor.core.AppState
import com.smollming.monitor.core.Prefs
import com.smollming.monitor.core.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties

/**
 * A character theme: the folder `assets/themes/<id>/` with a `theme.conf`. The schema is checked in CI by
 * `smollming-core` (`theme::validate_dir`), so another repo can ship another folder and nothing else changes.
 */
class ThemeConf(val id: String, private val p: Properties) {
    val name: String get() = p.getProperty("name") ?: id
    val character: String get() = p.getProperty("character") ?: name
    fun file(key: String): String? = p.getProperty(key)
    fun color(key: String, fallback: Long): Color {
        val v = p.getProperty(key)?.trim()?.removePrefix("#") ?: return Color(fallback)
        val n = v.toLongOrNull(16) ?: return Color(fallback)
        return Color(if (v.length <= 6) 0xFF000000 or n else n)
    }
    /** `voice.<name>` entries, sorted by name. */
    fun voices(): List<Pair<String, String>> =
        p.stringPropertyNames().filter { it.startsWith("voice.") }.sorted().map { it.removePrefix("voice.") to p.getProperty(it) }
    /** File of the short sound for an app action (`sfx.<action>`), or null when the theme has none. */
    fun sfx(action: String): String? = p.getProperty("sfx.$action")
    /** Clips of the variety pack for an action, or empty when the theme has none. */
    fun sfxMix(action: String): List<String> =
        p.getProperty("sfx.$action.mix")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
}

object Themes {
    const val DEFAULT = "suoming"
    var current by mutableStateOf<ThemeConf?>(null)
        private set

    fun list(ctx: Context): List<ThemeConf> =
        (ctx.assets.list("themes") ?: emptyArray()).mapNotNull { runCatching { read(ctx, it) }.getOrNull() }

    private fun read(ctx: Context, id: String): ThemeConf {
        val p = Properties()
        ctx.assets.open("themes/$id/theme.conf").use { p.load(it.reader(Charsets.UTF_8)) }
        return ThemeConf(id, p)
    }

    fun load(ctx: Context) {
        current = runCatching { read(ctx, Prefs.themeId) }.getOrNull()
            ?: runCatching { read(ctx, DEFAULT) }.getOrNull()
            ?: list(ctx).firstOrNull()
    }

    fun select(ctx: Context, id: String) { Prefs.themeId = id; dropImages(); load(ctx) }

    fun credits(ctx: Context): String {
        val t = current ?: return ""
        val f = t.file("credits") ?: return ""
        return runCatching { ctx.assets.open("themes/${t.id}/$f").bufferedReader().use { it.readText() } }.getOrDefault("")
    }

    /** Decodes a theme image, scaled down so no image is larger than [maxSide] pixels. */
    fun decode(ctx: Context, t: ThemeConf, key: String, maxSide: Int = 1280, opaque: Boolean = false): ImageBitmap? {
        val f = t.file(key) ?: return null
        return runCatching {
            val path = "themes/${t.id}/$f"
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.assets.open(path).use { BitmapFactory.decodeStream(it, null, b) }
            var ss = 1
            while (maxOf(b.outWidth, b.outHeight) / (ss * 2) >= maxSide) ss *= 2
            val o = BitmapFactory.Options().apply {
                inSampleSize = ss
                // Opaque pictures (wallpaper, splash) need no alpha channel: half the memory.
                if (opaque) inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
            }
            ctx.assets.open(path).use { BitmapFactory.decodeStream(it, null, o) }?.asImageBitmap()
        }.getOrNull()
    }

    private var player: MediaPlayer? = null
    private var playerSince = 0L
    private const val STUCK_MS = 60_000L

    /** Plays the theme's sound for an app action (`sfx.<action>`) when sounds are on and the ringer is normal. */
    fun playSfx(ctx: Context, action: String) {
        if (!Prefs.sfx) return
        val t = current ?: return
        val mix = if (Prefs.sfxPack == "mix") t.sfxMix(action) else emptyList()
        val f = if (mix.isNotEmpty()) pickMix(action, mix) else (t.sfx(action) ?: return)
        // A button tap is dropped while something plays; every other action waits (one slot, newest wins).
        playVoice(ctx, f, queue = action != "button_tap")
    }

    private val lastPick = HashMap<String, String>()
    /** Random clip of the pack, never the one played last for this action. */
    private fun pickMix(action: String, clips: List<String>): String {
        val pool = if (clips.size > 1) clips.filter { it != lastPick[action] } else clips
        return pool.random().also { lastPick[action] = it }
    }

    private var pendingFile: String? = null
    private var pendingAt = 0L
    private var pendingCtx: Context? = null
    private const val PENDING_MS = 3_000L

    /**
     * Plays one voice line of the theme. One player at a time and a line is never cut: while one is still
     * playing the new request is dropped. The player is released when the line ends or fails; the time
     * limit only guards against a player that never reports back.
     */
    @Synchronized
    fun playVoice(ctx: Context, file: String, queue: Boolean = false) {
        val t = current ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (player != null) {
            if (now - playerSince < STUCK_MS) {
                if (queue) { pendingFile = file; pendingAt = now; pendingCtx = ctx.applicationContext }
                return
            }
            stopVoice()
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        if (am != null && am.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL) return
        runCatching {
            val fd = ctx.assets.openFd("themes/${t.id}/$file")
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            fd.close()
            mp.setOnCompletionListener { it.release(); if (player === it) player = null; playPending() }
            mp.setOnErrorListener { m, _, _ -> m.release(); if (player === m) player = null; playPending(); true }
            mp.setOnPreparedListener { it.start() }
            mp.prepareAsync()
            player = mp
            playerSince = now
        }.onFailure { stopVoice() }
    }

    /** Plays the line that was asked for while another one was playing, if it is still fresh. */
    private fun playPending() {
        val f = pendingFile; val c = pendingCtx
        pendingFile = null
        if (f != null && c != null && android.os.SystemClock.elapsedRealtime() - pendingAt < PENDING_MS) playVoice(c, f)
    }

    /** Stops and releases the player and forgets any waiting line; called when the service or the app goes away. */
    @Synchronized
    fun stopVoice() { pendingFile = null; runCatching { player?.release() }; player = null }

    // Theme pictures that were decoded for the screen are kept while the app is visible, so moving between
    // tabs does not decode them again (that made the banner flash its fallback picture). Dropped in the
    // background and when the theme changes. The splash is shown once and never kept.
    private val images = HashMap<String, ImageBitmap>()
    @Synchronized fun cachedImage(k: String): ImageBitmap? = images[k]
    @Synchronized fun keepImage(k: String, b: ImageBitmap) { images[k] = b }
    @Synchronized fun dropImages() { images.clear() }
}

/** A theme image, decoded once off the main thread. Null until ready (or when the theme has no such file). */
@Composable
fun themeImage(key: String, maxSide: Int = 1280, opaque: Boolean = false): ImageBitmap? {
    val ctx = LocalContext.current.applicationContext
    val t = Themes.current ?: return null
    // Pictures are only held while the app is on screen; in the background the bitmap is dropped and decoded
    // again (at display size) when the app comes back.
    val visible by AppState.uiVisible.collectAsState()
    val ck = "${t.id}/$key/$maxSide/$opaque"
    val state by produceState<ImageBitmap?>(if (visible) Themes.cachedImage(ck) else null, t.id, key, visible) {
        if (!visible) { Themes.dropImages(); value = null; return@produceState }
        if (value != null) return@produceState
        val b = withContext(Dispatchers.IO) { Themes.decode(ctx, t, key, maxSide, opaque) }
        if (b != null && key != "splash") Themes.keepImage(ck, b)
        value = b
    }
    return state
}

/** Colours come from the active theme; the neutral text and outline colours are shared by all themes. */
@Composable
fun SmollmingTheme(content: @Composable () -> Unit) {
    val dark = when (UiState.theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val t = Themes.current
    // Every colour comes from the theme's theme.conf (keys are required by the schema, checked in CI).
    // Without any theme at all the Material defaults apply.
    fun c(k: String): Color = t!!.color(k, 0xFF000000)
    val scheme = when {
        t == null -> if (dark) darkColorScheme() else lightColorScheme()
        dark -> darkColorScheme(
            primary = c("accent_dark"), onPrimary = c("on_accent_dark"), secondary = c("secondary_dark"),
            background = c("bg_dark"), onBackground = c("text_dark"),
            surface = c("surface_dark"), onSurface = c("text_dark"),
            surfaceVariant = c("variant_dark"), onSurfaceVariant = c("muted_dark"), outlineVariant = c("outline_dark")
        )
        else -> lightColorScheme(
            primary = c("accent"), onPrimary = c("on_accent"), secondary = c("secondary"),
            background = c("bg_light"), onBackground = c("text_light"),
            surface = c("surface_light"), onSurface = c("text_light"),
            surfaceVariant = c("variant_light"), onSurfaceVariant = c("muted_light"), outlineVariant = c("outline_light")
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
