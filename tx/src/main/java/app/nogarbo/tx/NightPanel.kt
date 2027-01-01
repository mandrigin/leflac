package app.nogarbo.tx

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withClip
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.random.Random

internal val Status.sharing: Boolean
    get() = stage.active && inputs.any { !it.direct }

// Only projection needs the display awake. Direct accepts a real lock.
@Composable
internal fun MainActivity.powerSavingDisplay(
    status: Status, unobscured: Boolean, settings: NightSettings = NightSettings(),
    manual: Boolean = false, close: () -> Unit = {}
): Boolean {
    val stage = status.stage
    val touch = lastTouch
    val keepAwake = status.sharing
    var dark by remember(stage, unobscured, manual, keepAwake) { mutableStateOf(keepAwake && manual) }
    DisposableEffect(keepAwake) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (keepAwake) window.addFlags(flag)
        onDispose { window.clearFlags(flag) }
    }
    if (!keepAwake) return false
    LaunchedEffect(stage, touch, unobscured, dark) {
        if (unobscured && !dark && (stage == Stage.MONITOR || stage == Stage.LIVE)) {
            delay(30_000)
            dark = true
        }
    }
    if (dark) {
        DisposableEffect(window) {
            val original = window.attributes.screenBrightness
            TxService.dimmed = true
            window.attributes = window.attributes.apply { screenBrightness = settings.brightness / 100f }
            onDispose {
                TxService.dimmed = false
                window.attributes = window.attributes.apply { screenBrightness = original }
            }
        }
        val wake = { dark = false; close() }
        BackHandler(onBack = wake)
        NightPanel(status, settings, wake = wake) { TxService.stop(this); close() }
    }
    return dark
}

@Composable
internal fun NightPanel(status: Status, settings: NightSettings, wake: () -> Unit, stop: () -> Unit) {
    val live = status.stage == Stage.LIVE
    val origin = remember(status.startedMs) {
        status.startedMs.takeIf { live && it > 0 } ?: SystemClock.elapsedRealtime()
    }
    var second by remember(origin) {
        mutableLongStateOf(((SystemClock.elapsedRealtime() - origin) / 1000).coerceAtLeast(0))
    }
    var shift by remember { mutableStateOf(Shift(tape = settings.face == Face.SHUFFLE && Random.nextBoolean())) }
    var tear by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, origin) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (true) {
                    val elapsed = (SystemClock.elapsedRealtime() - origin).coerceAtLeast(0)
                    second = elapsed / 1000
                    delay(1000 - elapsed % 1000)
                }
            }
            try {
                while (true) {
                    delay(60_000)
                    shift = shift.next(Random.nextFloat() < .65f)
                    if (settings.glitch && ValueAnimator.areAnimatorsEnabled()) {
                        for (step in intArrayOf(9, -5, 3)) {
                            tear = step
                            delay(55)
                        }
                        tear = 0
                    }
                }
            } finally { tear = 0 }
        }
    }
    val display = remember(settings.phosphor) { NightDisplay(settings.phosphor) }
    val description = buildString {
        append(if (live) "On air. " else if (status.stage == Stage.MONITOR) "Local preview. " else "Idle. ")
        status.inputs.forEachIndexed { i, app ->
            append("${app.label} ${if (i == 0) status.levels.a else status.levels.b} percent. ")
        }
        if (live) {
            append("Master ${status.levels.out} percent. ")
            status.speakers.forEachIndexed { i, room ->
                append("${room.name} ${status.levels.volume(i)} percent. ")
            }
        } else append("Output off.")
    }
    val main = Color(settings.phosphor.main)
    val accent = Color(settings.phosphor.accent)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()
        .clickable(onClickLabel = "Wake controls", onClick = wake), contentAlignment = Alignment.Center) {
        val face = when {
            maxHeight < 395.dp -> Face.RELAY
            settings.face != Face.SHUFFLE -> settings.face
            shift.tape -> Face.TAPE
            else -> Face.ORBIT
        }
        val height = panelHeight(status, face)
        val width = minOf(maxWidth * .88f, 414.dp, (maxHeight - 66.dp).coerceAtLeast(1.dp) * (300f / height))
        val artHeight = width * (height / 300f)
        val dx = (maxWidth - width) * .36f
        val dy = minOf(width * .36f, (maxHeight - artHeight - 62.dp).coerceAtLeast(0.dp) * .42f)
        Column(Modifier.width(width).offset {
            IntOffset((dx.toPx() * shift.x / 8).roundToInt(), (dy.toPx() * shift.y / 8).roundToInt())
        }) {
            Canvas(Modifier.fillMaxWidth().height(artHeight).semantics {
                contentDescription = description
                stateDescription = face.name
            }) {
                val scale = size.width / 300f
                val canvas = drawContext.canvas.nativeCanvas
                canvas.withScale(scale, scale) {
                    display.draw(this, status, face, second)
                    // Displace three narrow strips for 165 ms only on a shift.
                    if (tear != 0) for (y in intArrayOf(32, height / 2, height * 3 / 4)) {
                        withClip(0f, y.toFloat(), 300f, y + 5f) {
                            drawColor(android.graphics.Color.BLACK)
                            withTranslation(if (y == 32) -tear.toFloat() else tear.toFloat(), 0f) {
                                display.draw(this, status, face, second)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(50.dp), verticalAlignment = Alignment.CenterVertically) {
                Print("TAP TO WAKE", Modifier.weight(1f), main, 11)
                if (status.stage.active) {
                    Box(Modifier.border(1.dp, accent, CircleShape).clickable(role = Role.Button, onClick = stop)
                        .widthIn(min = 74.dp).height(48.dp).padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center) {
                        Print("■   STOP", color = accent, size = 13)
                    }
                }
            }
        }
    }
}
