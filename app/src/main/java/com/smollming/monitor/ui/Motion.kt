package com.smollming.monitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.smollming.monitor.core.Curve
import com.smollming.monitor.core.Native
import com.smollming.monitor.core.Tok

/*
 * Motion. Every animation here runs on our own frame clock (`withFrameNanos`, the Choreographer) and
 * gets its numbers (durations, easing, progress) from Rust. Compose's built-in animations and the
 * Material ripple obey the system "Animator duration scale", so with scale 0 they jump to the end;
 * these do not. They only invalidate the draw or layout phase, never the whole composition.
 */

/** Runs one animation on the frame clock. [onValue] gets the eased progress 0..1. */
private suspend fun runClock(durMs: Float, curve: Int, onValue: (Float) -> Unit) {
    val start = androidx.compose.runtime.withFrameNanos { it }
    while (true) {
        val now = androidx.compose.runtime.withFrameNanos { it }
        val p = Native.progress(start, now, durMs)
        onValue(Native.ease(curve, p))
        if (p >= 1f) break
    }
}

/** Follows [target] with an eased transition. Reading `.value` inside a draw or layout block costs no recomposition. */
@Composable
fun rememberClockFloat(target: Float, durMs: Float = Native.token(Tok.METER_MS), curve: Int = Curve.OUT_CUBIC): State<Float> {
    val state = remember { mutableFloatStateOf(target) }
    LaunchedEffect(target) {
        val from = state.floatValue
        if (from == target) return@LaunchedEffect
        runClock(durMs, curve) { e -> state.floatValue = from + (target - from) * e }
        state.floatValue = target
    }
    return state
}

/** Press feedback: a small scale-down and an expanding soft circle from the touch point. Also exposes the click to accessibility. */
fun Modifier.pressable(
    enabled: Boolean = true, role: Role = Role.Button, toggled: Boolean? = null, onClick: () -> Unit
): Modifier = composed {
    // The tap handler below lives across recompositions; it must always call the newest onClick
    // (a captured old one would keep sending stale values, e.g. a switch that only flips once).
    val latestClick by rememberUpdatedState(onClick)
    val ctx = LocalContext.current
    val sound = LocalButtonSound.current
    val currentClick = { if (sound) Themes.playSfx(ctx, "button_tap"); latestClick() }
    var pressed by remember { mutableStateOf(false) }
    val scale = rememberClockFloat(if (pressed) Native.token(Tok.PRESS_SCALE) else 1f, Native.token(Tok.TAP_MS))
    val ripple = remember { mutableFloatStateOf(1f) }
    val origin = remember { mutableStateOf(Offset.Zero) }
    val rippleKey = remember { mutableIntStateOf(0) }
    val color = MaterialTheme.colorScheme.primary
    LaunchedEffect(rippleKey.intValue) {
        if (rippleKey.intValue == 0) return@LaunchedEffect
        ripple.floatValue = 0f
        runClock(Native.token(Tok.RIPPLE_MS), Curve.OUT_CUBIC) { ripple.floatValue = it }
        ripple.floatValue = 1f
    }
    this
        .semantics(mergeDescendants = true) {
            this.role = role
            if (toggled != null) toggleableState = androidx.compose.ui.state.ToggleableState(toggled)
            if (!enabled) disabled()
            onClick { if (enabled) { currentClick(); true } else false }
        }
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .clipToBounds()
        .drawWithContent {
            drawContent()
            val r = ripple.floatValue
            if (r < 1f) {
                val radius = size.maxDimension * (0.35f + 0.9f * r)
                drawCircle(color.copy(alpha = 0.18f * (1f - r)), radius, origin.value)
            }
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectTapGestures(
                onPress = { o ->
                    origin.value = o; rippleKey.intValue++; pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
                onTap = { currentClick() }
            )
        }
}

/** Shows [content] with a height + fade transition. Replaces AnimatedVisibility. */
@Composable
fun Appear(visible: Boolean, content: @Composable () -> Unit) {
    val p = rememberClockFloat(if (visible) 1f else 0f, Native.token(Tok.ENTER_MS), Curve.OUT_CUBIC)
    if (visible || p.value > 0.001f) {
        Box(
            Modifier.clipToBounds().layout { m, c ->
                val pl = m.measure(c)
                val h = (pl.height * p.value).toInt()
                layout(pl.width, h) { pl.placeWithLayer(0, 0) { alpha = p.value } }
            }
        ) { content() }
    }
}

/** Switches content with a short fade + rise on entry. Replaces AnimatedContent/Crossfade; the old content leaves at once. */
@Composable
fun <K> ScreenSwitch(key: K, modifier: Modifier = Modifier, content: @Composable (K) -> Unit) {
    val first = remember { booleanArrayOf(true) }
    val p = remember(key) { mutableFloatStateOf(if (first[0]) 1f else 0f) }
    SideEffect { first[0] = false }
    val off = with(LocalDensity.current) { Native.token(Tok.ENTER_OFFSET_DP).dp.toPx() }
    LaunchedEffect(key) {
        if (p.floatValue >= 1f) return@LaunchedEffect
        runClock(Native.token(Tok.SCREEN_MS), Curve.OUT_CUBIC) { p.floatValue = it }
        p.floatValue = 1f
    }
    Box(modifier.graphicsLayer { alpha = p.floatValue; translationY = (1f - p.floatValue) * off }) { content(key) }
}

/** Staggered entry for list items: item [index] starts a bit later than the previous one. */
fun Modifier.enterStagger(index: Int): Modifier = composed {
    val p = remember { mutableFloatStateOf(0f) }
    val off = with(LocalDensity.current) { Native.token(Tok.ENTER_OFFSET_DP).dp.toPx() }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay((Native.token(Tok.STAGGER_MS) * index.coerceAtMost(8)).toLong())
        runClock(Native.token(Tok.ENTER_MS), Curve.OUT_CUBIC) { p.floatValue = it }
        p.floatValue = 1f
    }
    graphicsLayer { alpha = p.floatValue; translationY = (1f - p.floatValue) * off }
}

/** Three pulsing dots, driven by the frame clock. Used while something loads. */
@Composable
fun LoadingDots(modifier: Modifier = Modifier) {
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val period = Native.token(Tok.LOADING_PERIOD_MS)
        val start = androidx.compose.runtime.withFrameNanos { it }
        while (true) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            t.floatValue = ((now - start) / 1e6f / period) % 1f
        }
    }
    val c = MaterialTheme.colorScheme.primary
    Canvas(modifier.padding(vertical = 10.dp).fillMaxWidth().height(14.dp)) {
        val r = 4.dp.toPx()
        for (i in 0 until 3) {
            val ph = ((t.floatValue - i * 0.18f) % 1f + 1f) % 1f
            val k = if (ph < 0.5f) ph * 2f else (1f - ph) * 2f
            drawCircle(c.copy(alpha = 0.3f + 0.7f * k), r * (0.7f + 0.5f * k), Offset(r + i * r * 3.2f, size.height / 2f))
        }
    }
}

/** One short message that slides in from the top, stays, then leaves. Replaces Toast inside the app. */
object Notice {
    var text by mutableStateOf<String?>(null)
        private set
    var seq by mutableIntStateOf(0)
        private set
    fun show(t: String) { text = t; seq++ }
}

@Composable
fun NoticeHost() {
    val p = remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Notice.seq) {
        val t = Notice.text ?: return@LaunchedEffect
        shown = t
        val dur = Native.token(Tok.NOTIF_MS)
        runClock(dur, Curve.OUT_BACK) { p.floatValue = it }
        kotlinx.coroutines.delay(2200)
        val from = p.floatValue
        runClock(dur, Curve.IN_OUT_CUBIC) { p.floatValue = from * (1f - it) }
        p.floatValue = 0f
        shown = null
    }
    val s = shown ?: return
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp), contentAlignment = Alignment.TopCenter) {
        Text(
            s, color = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .graphicsLayer { alpha = p.floatValue.coerceIn(0f, 1f); translationY = (p.floatValue - 1f) * 80f }
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}

/** Splash shown once per process start: the theme's art scales in slightly, then fades out. */
object SplashState { var done = false }

@Composable
fun SplashOverlay() {
    if (SplashState.done) return
    val p = remember { mutableFloatStateOf(0f) }
    var gone by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runClock(Native.token(Tok.SPLASH_MS), Curve.LINEAR) { p.floatValue = it }
        SplashState.done = true
        gone = true
    }
    if (gone) return
    val img = themeImage("splash", 1080, opaque = true)
    val bg = MaterialTheme.colorScheme.background
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val fade = ((p.floatValue - 0.65f) / 0.35f).coerceIn(0f, 1f)
            alpha = 1f - Native.ease(Curve.IN_OUT_CUBIC, fade)
        }.background(bg).pointerInput(Unit) { detectTapGestures { } }
    ) {
        if (img != null) {
            Image(
                img, null,
                Modifier.fillMaxSize().graphicsLayer {
                    val s = 1.08f - 0.08f * Native.ease(Curve.OUT_QUINT, (p.floatValue / 0.6f).coerceIn(0f, 1f))
                    scaleX = s; scaleY = s
                },
                contentScale = ContentScale.Crop
            )
        }
    }
}

// ---------------------------------------------------------------- buttons (press animation on our own clock)

/** Whether app buttons and chips play the theme's tap sound. Screens that should stay quiet (Settings) turn it off. */
val LocalButtonSound = androidx.compose.runtime.compositionLocalOf { true }

/** Smallest touch target, in dp. */
private const val MIN_TOUCH = 48

/**
 * A pill button. The touch target is at least [MIN_TOUCH] dp tall. With [slim] the drawn pill stays compact and
 * only the invisible touch area grows (chips); otherwise the pill itself is that tall (buttons).
 */
@Composable
private fun PillBox(
    onClick: () -> Unit, modifier: Modifier, bg: Color, border: Color?, content: Color,
    padH: Int, padV: Int, slim: Boolean = false, body: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(50)
    var m = Modifier.background(bg, shape)
    if (border != null) m = m.border(1.dp, border, shape)
    val pill: @Composable () -> Unit = {
        Row(
            m.padding(horizontal = padH.dp, vertical = padV.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center
        ) {
            CompositionLocalProvider(LocalContentColor provides content) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) { body() }
            }
        }
    }
    if (slim) {
        Box(modifier.heightIn(min = MIN_TOUCH.dp).pressable(onClick = onClick), contentAlignment = Alignment.Center) { pill() }
    } else {
        Box(modifier.heightIn(min = MIN_TOUCH.dp).background(bg, shape).then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .pressable(onClick = onClick), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides content) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                    Row(Modifier.padding(horizontal = padH.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center) { body() }
                }
            }
        }
    }
}

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    PillBox(onClick, modifier, MaterialTheme.colorScheme.primary, null, MaterialTheme.colorScheme.onPrimary, 22, 11, body = content)

@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    PillBox(onClick, modifier, Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        MaterialTheme.colorScheme.primary, 22, 11, body = content)

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    PillBox(onClick, modifier, Color.Transparent, null, MaterialTheme.colorScheme.primary, 12, 9, body = content)

@Composable
fun FilterChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    PillBox(
        onClick, Modifier,
        if (selected) cs.primary.copy(alpha = 0.18f) else Color.Transparent,
        if (selected) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.4f),
        if (selected) cs.onSurface else cs.onSurfaceVariant, 14, 8, slim = true
    ) { label() }
}

/** On/off switch. The thumb slides on our own clock; announced to accessibility as a switch with its on/off state. */
@Composable
fun Switch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, label: String? = null) {
    val cs = MaterialTheme.colorScheme
    val k = rememberClockFloat(if (checked) 1f else 0f, Native.token(Tok.TAP_MS) * 1.6f, Curve.OUT_CUBIC)
    val off = cs.onSurfaceVariant.copy(alpha = 0.45f)
    val on = cs.primary
    Canvas(
        Modifier.size(width = 50.dp, height = 30.dp)
            .pressable(role = Role.Switch, toggled = checked) { onCheckedChange(!checked) }
            .semantics { if (label != null) contentDescription = label }
    ) {
        val h = size.height; val r = h / 2f
        val t = k.value
        drawRoundRect(androidx.compose.ui.graphics.lerp(off, on, t), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
        val tr = r - 4.dp.toPx() + 2.dp.toPx() * t
        drawCircle(Color.White, tr, Offset(r + (size.width - h) * t, r))
    }
}

/** Slider: tap or drag on the track. Exposes its range and value to accessibility (and supports its set-progress action). */
@Composable
fun Slider(
    value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f, onValueChangeFinished: (() -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val onChange by rememberUpdatedState(onValueChange)
    val onFinish by rememberUpdatedState(onValueChangeFinished)
    val lo = valueRange.start; val hi = valueRange.endInclusive
    val frac = ((value - lo) / (hi - lo)).coerceIn(0f, 1f)
    var width by remember { mutableFloatStateOf(1f) }
    fun at(x: Float) = lo + (hi - lo) * (x / width).coerceIn(0f, 1f)
    Canvas(
        modifier.fillMaxWidth().height(36.dp)
            .semantics {
                progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value.coerceIn(lo, hi), valueRange)
                setProgress { v -> onValueChange(v.coerceIn(lo, hi)); onValueChangeFinished?.invoke(); true }
            }
            .pointerInput(lo, hi) {
                detectTapGestures { o -> onChange(at(o.x)); onFinish?.invoke() }
            }
            .pointerInput(lo, hi) {
                detectHorizontalDragGestures(
                    onDragEnd = { onFinish?.invoke() },
                    onDragCancel = { onFinish?.invoke() }
                ) { ch, _ -> ch.consume(); onChange(at(ch.position.x)) }
            }
    ) {
        width = size.width.coerceAtLeast(1f)
        val cy = size.height / 2f; val th = 4.dp.toPx(); val pad = 10.dp.toPx()
        val w = size.width - 2 * pad
        drawRoundRect(cs.onSurfaceVariant.copy(alpha = 0.25f), Offset(pad, cy - th / 2), androidx.compose.ui.geometry.Size(w, th), androidx.compose.ui.geometry.CornerRadius(th / 2))
        drawRoundRect(cs.primary, Offset(pad, cy - th / 2), androidx.compose.ui.geometry.Size(w * frac, th), androidx.compose.ui.geometry.CornerRadius(th / 2))
        drawCircle(cs.primary, 9.dp.toPx(), Offset(pad + w * frac, cy))
    }
}
