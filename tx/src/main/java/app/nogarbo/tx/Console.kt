package app.nogarbo.tx

import android.animation.ValueAnimator
import android.os.Process
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import kotlinx.coroutines.Job
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nogarbo.leflac.Speaker
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.log10

internal val Panel = Color(0xFFEDE7D7)
internal val Ink = Color(0xFF171D1D)
internal val Paper = Color(0xFFFFFAEE)
internal val Type = Color(0xFF51564F)
internal val Orange = Color(0xFFFF5027)
internal val Cyan = Color(0xFF72F6ED)
internal val Seam = Color(0xFF9B9A8C)
private val KeyShape = RoundedCornerShape(50)
private val Case = RoundedCornerShape(32.dp)

@Composable
internal fun Print(
    text: String, modifier: Modifier = Modifier, color: Color = Ink,
    size: Int = 11, bold: Boolean = true, mono: Boolean = true, lines: Int = 1
) {
    Text(text, modifier, color = color, fontSize = size.sp, lineHeight = (size + 3).sp,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif,
        fontWeight = if (!bold) FontWeight.Normal else if (mono) FontWeight.Bold else FontWeight.Black,
        letterSpacing = if (mono) 0.25.sp else (-0.45).sp, maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Console(
    status: Status, inputs: List<Input>, speakers: List<Speaker>, warning: String, pending: Boolean,
    choose: (String) -> Unit, start: () -> Unit, stop: () -> Unit,
    depth: BufferDepth, setDepth: (BufferDepth) -> Unit,
    levels: Levels, setLevel: (Fader, Int) -> Unit
) {
    val active = status.stage in listOf(Stage.CONNECTING, Stage.LIVE, Stage.STOPPING)
    val editable = !active && !pending
    val adjustable = editable || status.stage == Stage.LIVE
    val preview = status.stage == Stage.MONITOR
    val ready = preview && editable && validRooms(speakers) && validSelection(inputs, Process.myUid())
    val instruction = when {
        warning.isNotEmpty() -> warning
        status.stage == Stage.OPENING -> "Opening playback inputs"
        pending -> "Waiting for Android consent"
        status.message.isNotEmpty() -> status.message
        status.stage == Stage.CONNECTING -> "Pairing with ${speakers.roomLabel}"
        status.stage == Stage.STOPPING -> "Releasing audio"
        status.stage == Stage.LIVE -> "${status.pcm.ifEmpty { "On air" }}  /  ${speakers.roomLabel}"
        !preview -> "Select input A for a local preview"
        speakers.isEmpty() && status.pcm.isNotEmpty() -> "${status.pcm}  /  select OUT"
        speakers.isEmpty() -> "Select an output"
        else -> "Ready  /  hold TRANSMIT for 1 s"
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Ink).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        val wide = maxWidth > maxHeight && maxWidth >= 650.dp
        val unit = (maxHeight.value / (if (wide) 420f else 770f)).coerceIn(0.8f, 1.15f)
        val typeScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val tall = maxHeight
        val head: @Composable () -> Unit = {
            Nameplate(status.stage, pending) { choose("DISPLAY") }
            Aperture(status, instruction, (if (wide) 160.dp else 181.dp) * unit, pending)
        }
        val controls: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                for (i in 0..1) {
                    val id = if (i == 0) "A" else "B"
                    Column(Modifier.weight(1f)) {
                        InputBay(id, inputs.getOrNull(i), status.peaks.getOrNull(i) ?: 0f,
                            editable && i <= inputs.size, { choose(id) }, Modifier.fillMaxWidth(),
                            maxOf(58.dp * unit, 17.dp + 36.dp * typeScale))
                        VolumeFader(if (i == 0) Fader.A else Fader.B, if (i == 0) levels.a else levels.b,
                            adjustable && i < inputs.size, setLevel)
                    }
                }
            }
            Column {
                val group = speakers.size > 1
                val mixing = group && status.stage == Stage.LIVE
                OutputKey(speakers, editable || mixing, mixing, { choose(if (mixing) "MIX" else "OUT") },
                    maxOf(52.dp, 56.dp * unit))
                VolumeFader(Fader.OUT, levels.out, adjustable && speakers.isNotEmpty(), setLevel,
                    label = if (group) "Master volume" else "Speaker volume",
                    legend = if (group) "MASTER" else "VOL")
            }
            if (!wide) BufferSwitch(depth, editable, setDepth)
            if (active) {
                HardKey("Stop transmission", status.stage != Stage.STOPPING, Orange, stop,
                    Modifier.fillMaxWidth().height(80.dp * unit)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(25.dp).background(Ink))
                        Spacer(Modifier.width(12.dp))
                        Print(if (status.stage == Stage.STOPPING) "STOPPING" else "STOP", color = Ink, size = 32, mono = false)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().height(maxOf(80.dp * unit, 22.dp + 43.dp * typeScale)),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (preview) {
                        HardKey("Stop preview", true, Color(0xFF303838), stop, Modifier.weight(0.34f).fillMaxHeight()) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(12.dp).background(Paper))
                                Print("STOP", color = Paper, size = 14, mono = false)
                                Print("PREVIEW", color = Cyan, size = 10)
                            }
                        }
                    }
                    ArmKey(ready, start, Modifier.weight(if (preview) 0.66f else 1f).fillMaxHeight())
                }
            }
        }
        val column = Modifier.clip(Case).background(Panel).border(2.dp, Paper, Case).verticalScroll(rememberScrollState()).heightIn(min = tall)
            .padding(horizontal = 19.dp, vertical = 12.dp)
        if (wide) {
            Row(Modifier.widthIn(max = 1040.dp)) {
                Column(Modifier.weight(1f).then(column), verticalArrangement = Arrangement.SpaceBetween) {
                    head()
                    BufferSwitch(depth, editable, setDepth)
                    SafetyPlate(inputs.size == 1 && inputs.first().direct)
                }
                Column(Modifier.weight(1f).then(column), verticalArrangement = Arrangement.SpaceBetween) { controls() }
            }
        } else {
            Column(Modifier.widthIn(max = 520.dp).then(column), verticalArrangement = Arrangement.SpaceBetween) {
                head()
                controls()
                SafetyPlate(inputs.size == 1 && inputs.first().direct)
            }
        }
    }
}

@Composable
private fun Nameplate(stage: Stage, pending: Boolean, settings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(46.dp).semantics { contentDescription = "Standby settings" }
            .clickable(enabled = !pending && stage != Stage.CONNECTING && stage != Stage.STOPPING,
                role = Role.Button, onClick = settings).padding(4.dp)) {
            drawCircle(Orange, size.width * .43f)
            rotate(-34f) {
                drawOval(Ink, Offset.Zero.copy(y = size.height * .33f),
                    Size(size.width, size.height * .34f), style = Stroke(2.dp.toPx()))
                drawCircle(Paper, 3.dp.toPx(), Offset(size.width * .9f, size.height * .6f))
            }
        }
        Spacer(Modifier.width(6.dp))
        Print("LF-1 TX", size = 26, mono = false)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Print("AIRPLAY / BT", size = 10)
            Print("TRANSMITTER", color = Type, size = 10)
        }
        val hot = stage == Stage.LIVE
        val state = when {
            hot -> "ON AIR"
            stage == Stage.OPENING -> "INPUT"
            pending -> "CONSENT"
            stage == Stage.MONITOR -> "PREVIEW"
            stage == Stage.CONNECTING -> "LINK"
            else -> stage.name
        }
        Row(Modifier.background(if (hot) Orange else Ink, KeyShape).padding(horizontal = 11.dp, vertical = 7.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(9.dp)) {
                drawCircle(when { hot -> Ink; pending || stage != Stage.OFF -> Cyan; else -> Type })
                drawCircle(Paper, 1.dp.toPx(), center - Offset(1.dp.toPx(), 1.dp.toPx()))
            }
            Print(state, Modifier.padding(start = 7.dp), if (hot) Ink else Paper, 12)
        }
    }
}

@Composable
private fun SafetyPlate(direct: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(30.dp, 23.dp)) {
            repeat(5) { x -> repeat(4) { y ->
                drawCircle(if (x + y == 3) Orange else Ink, 1.45.dp.toPx(),
                    Offset((2 + x * 6).dp.toPx(), (2 + y * 6).dp.toPx()))
            } }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Print(if (direct) "DIRECT  /  NO SCREEN SHARING" else "NO MIC  /  SCREEN STAYS ON WHILE SHARING", size = 10, lines = 2)
            Print(if (direct) "Lock OK · stops after 60 s of silence" else "Stops on lock or 60 s of silence", color = Type, size = 12, bold = false, lines = 2)
        }
    }
}

@Composable
private fun InputBay(
    id: String, input: Input?, peak: Float, enabled: Boolean, select: () -> Unit, modifier: Modifier, height: Dp
) {
    val db = if (peak <= 0f) -99 else (20f * log10(peak)).toInt()
    val level = if (db <= -60) 0 else (1 + (db + 60) * 23 / 60).coerceIn(1, 24)
    Column(modifier.padding(top = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Print("INPUT  $id", Modifier.weight(1f), if (enabled || input != null) Ink else Type)
            Print(if (level > 0) "$db dB" else "−∞ dB", color = if (level > 0) Ink else Type, size = 10)
        }
        Canvas(Modifier.fillMaxWidth().padding(vertical = 7.dp).height(14.dp).background(Ink, KeyShape).padding(horizontal = 5.dp, vertical = 3.dp)) {
            val step = size.width / 24f
            repeat(24) { i ->
                val color = when {
                    i >= level -> if (i > 20) Color(0xFF4C312A) else Color(0xFF343A39)
                    i > 20 -> Orange
                    else -> Cyan
                }
                drawRect(color, Offset(step * i, 0f), Size(step * 0.77f, size.height))
            }
        }
        HardKey("Input $id, ${input?.label ?: "empty"}", enabled,
            if (enabled) Paper else Color(0xFFD5D3C6), select, Modifier.fillMaxWidth().height(height)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(29.dp).background(if (enabled) Ink else Type, KeyShape), contentAlignment = Alignment.Center) {
                    Print(id, color = if (input != null) Cyan else Paper, size = 18, mono = false)
                }
                Spacer(Modifier.width(8.dp))
                Print(input?.label ?: if (id == "A") "Load app" else "Add app", Modifier.weight(1f),
                    color = if (enabled) Ink else Type, size = 15, mono = false)
            }
        }
    }
}

@Composable
private fun OutputKey(speakers: List<Speaker>, enabled: Boolean, mixing: Boolean, select: () -> Unit, height: Dp) {
    val route = when {
        speakers.isEmpty() -> "Select speakers"
        mixing -> "${speakers.roomLabel}  /  Levels"
        speakers.size > 1 -> "${speakers.size}  /  " + speakers.joinToString(" + ") { it.name }
        else -> speakers.roomLabel
    }
    val label = if (speakers.isEmpty()) "choose Bluetooth or AirPlay speaker" else route
    HardKey("Output, $label", enabled, Color(0xFF303838), select,
        Modifier.fillMaxWidth().height(height)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Print("OUT", color = Cyan, size = 17, mono = false)
            Box(Modifier.padding(horizontal = 14.dp).width(1.dp).height(20.dp).background(Type))
            Print(route, Modifier.weight(1f), color = Paper, size = 15, mono = false)
            Canvas(Modifier.size(24.dp, 22.dp)) {
                val pen = 1.7.dp.toPx()
                drawLine(Cyan, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), pen)
                drawLine(Cyan, Offset(size.width * 0.6f, 0f), Offset(size.width, size.height / 2), pen)
                drawLine(Cyan, Offset(size.width * 0.6f, size.height), Offset(size.width, size.height / 2), pen)
            }
        }
    }
}

@Composable
internal fun HardKey(
    label: String, enabled: Boolean, face: Color, action: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    KeyBody(modifier.semantics { contentDescription = label }.clickable(
        interactionSource = source, indication = null, enabled = enabled, role = Role.Button
    ) {
        haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
        action()
    }, face, pressed, content)
}

@Composable
private fun KeyBody(modifier: Modifier, face: Color, pressed: Boolean, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.background(Seam, KeyShape).padding(top = 1.dp, bottom = 1.dp)
        .background(Ink, KeyShape).padding(2.dp)) {
        Box(Modifier.fillMaxSize().background(face.copy(alpha = 0.52f), KeyShape).padding(
            top = if (pressed) 4.dp else 0.dp, bottom = if (pressed) 1.dp else 5.dp
        ).clip(KeyShape).background(face).border(1.dp, Color.White.copy(alpha = 0.32f), KeyShape),
            contentAlignment = Alignment.Center, content = content)
    }
}

@Composable
private fun ArmKey(enabled: Boolean, start: () -> Unit, modifier: Modifier) {
    var confirm by remember(enabled) { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var demo by remember(enabled) { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    val transmit by rememberUpdatedState(start)
    val showArrows = androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.1f
    val control = modifier.semantics(mergeDescendants = true) {
        role = Role.Button
        contentDescription = "Transmit"
        if (!enabled) disabled()
        stateDescription = if (enabled) "Hold for one second or activate to confirm" else "Preview an app and select a speaker to unlock"
        onClick("Confirm transmission") {
            if (enabled) confirm = true
            enabled
        }
    }.onKeyEvent {
        if (enabled && it.type == KeyEventType.KeyUp && it.key in listOf(Key.Enter, Key.Spacebar, Key.DirectionCenter)) {
            confirm = true
            true
        } else false
    }.focusable(enabled).pointerInput(enabled) {
        if (!enabled) return@pointerInput
        coroutineScope {
            var unwind: Job? = null
            awaitEachGesture {
                awaitFirstDown().consume()
                unwind?.cancel()
                fraction = 0f
                demo = 0f
                holding = true
                haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                // A physical second is invariant under animation speed settings.
                val fill = launch {
                    val began = withFrameMillis { it }
                    while (fraction < 1f) fraction = withFrameMillis { (it - began).coerceIn(0, 1000) / 1000f }
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    transmit()
                }
                try {
                    val up = waitForUpOrCancellation()
                    up?.consume()
                    fill.cancel()
                    val released = fraction
                    fraction = 0f
                    if (released < 1f && ValueAnimator.areAnimatorsEnabled()) {
                        // The demonstration is deliberately separate from the
                        // arming timer. Only the uninterrupted hold can start TX.
                        unwind = launch {
                            if (up != null && released < 0.23f) {
                                animate(0f, 1f, animationSpec = tween(650)) { value, _ -> demo = value }
                                demo = 0f
                            } else {
                                animate(released, 0f, animationSpec = tween(195)) { value, _ -> fraction = value }
                            }
                        }
                    }
                } finally {
                    fill.cancel()
                    holding = false
                }
            }
        }
    }
    KeyBody(control, if (enabled) Orange else Color(0xFFFF704A), holding) {
        val reducing = !ValueAnimator.areAnimatorsEnabled()
        val sweep = if (reducing) (fraction * 4).toInt() / 4f else fraction
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            if (sweep > 0f) {
                val x = w * sweep
                drawRect(Cyan, size = Size(x, h))
                drawLine(Paper, Offset(x, 0f), Offset(x, h), 3.dp.toPx())
                repeat(19) { i ->
                    val tick = w * (i + 1) / 20f
                    drawLine(Ink, Offset(tick, h - if (i % 5 == 4) 7.dp.toPx() else 4.dp.toPx()),
                        Offset(tick, h), 1.dp.toPx())
                }
            }
            // The two banks of arrows converge towards the pressure point.
            if (enabled && showArrows && w >= 198.dp.toPx()) {
                for (side in listOf(1, -1)) {
                    repeat(3) { i ->
                        val x = (if (side > 0) 0f else w) + side * (10 + 7 * i).dp.toPx()
                        val mid = h / 2
                        val intensity = (1f - kotlin.math.abs((demo * 4f - 1f) - i)).coerceIn(0f, 1f)
                        val d = (5 + 3 * intensity).dp.toPx()
                        val tip = Offset(x + side * d, mid)
                        val color = if (intensity > 0.3f) Paper else Ink.copy(alpha = 0.75f)
                        drawLine(color, Offset(x, mid - d), tip, 3.dp.toPx())
                        drawLine(color, Offset(x, mid + d), tip, 3.dp.toPx())
                    }
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Print("TRANSMIT", color = Ink, size = if (enabled) 21 else 24, mono = false)
            Print(when {
                !enabled -> "LOCKED"
                holding -> "HOLD   ${(100 * fraction).toInt()}%"
                else -> "HOLD  1 SEC"
            }, color = Ink, size = 11)
        }
    }
    if (confirm && enabled) {
        Selector("Confirm transmission", { confirm = false }) {
            Print("Send selected app playback to every selected room until you stop?", lines = 4, size = 14)
            HardKey("Start transmission", true, Orange,
                { confirm = false; transmit() }, Modifier.fillMaxWidth().height(58.dp)) {
                Print("START TRANSMISSION", color = Ink, size = 16)
            }
        }
    }
}
