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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nogarbo.leflac.Speaker
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import kotlinx.coroutines.delay

internal val Panel = Color(0xFFEDE7D7)
internal val Ink = Color(0xFF171D1D)
internal val Paper = Color(0xFFFFFAEE)
internal val Type = Color(0xFF51564F)
internal val Orange = Color(0xFFFF5027)
internal val Cyan = Color(0xFF72F6ED)
internal val Seam = Color(0xFF9B9A8C)
private val KeyShape = RoundedCornerShape(50)
private val Graphite = Color(0xff232526)
private val Cap = Color(0xff454949)
private val Mint = Color(0xff9cfdd2)
private val Sky = Color(0xff92dfff)
private val Ash = Color(0xffbcc1bb)
private val Cobalt = Color(0xff244fa6)

internal fun buckleShape(reverse: Boolean) = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    fun x(fraction: Float) = w * (if (reverse) 1 - fraction else fraction)
    moveTo(x(0f), h * .5f)
    cubicTo(x(0f), h * .12f, x(.06f), 0f, x(.24f), 0f)
    cubicTo(x(.69f), 0f, x(1f), h * .04f, x(1f), h * .5f)
    cubicTo(x(1f), h * .96f, x(.69f), h, x(.24f), h)
    cubicTo(x(.06f), h, x(0f), h * .88f, x(0f), h * .5f)
    close()
}
private val LeftKey = buckleShape(false)
private val RightKey = buckleShape(true)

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
    levels: Levels, setLevel: (Fader, Int) -> Unit,
    display: NightSettings = NightSettings()
) {
    val active = status.stage in listOf(Stage.CONNECTING, Stage.LIVE, Stage.STOPPING)
    val editable = !active && !pending
    val adjustable = editable || status.stage == Stage.LIVE
    val preview = status.stage == Stage.MONITOR
    val ready = preview && editable && validRooms(speakers) && validSelection(inputs, Process.myUid())
    val message = warning.ifBlank { status.message }
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val header: @Composable () -> Unit = { Nameplate(status, pending) { choose("DISPLAY") } }

    BoxWithConstraints(Modifier.fillMaxSize().background(Graphite).safeDrawingPadding(),
        contentAlignment = Alignment.Center) {
        val available = maxHeight
        val wide = maxWidth > maxHeight && maxWidth >= 650.dp
        val unit = ((maxHeight.value - 10) / (if (wide) 380f else 780f)).coerceIn(.84f, 1.15f)
        val width = minOf(if (wide) (maxWidth - 36.dp) / 2 else maxWidth - 28.dp, 490.dp)
        val scopeHeight = if (wide) minOf(width * .66f, maxHeight - 84.dp).coerceAtLeast(180.dp)
            else minOf(251.dp * unit, width * .75f).coerceAtLeast(182.dp)
        val levelRow = maxOf(48.dp, 54.dp * unit, 28.dp * font)
        val keyHeight = maxOf(52.dp, 60.dp * unit, 40.dp * font)
        val actionHeight = maxOf(70.dp, 80.dp * unit, 49.dp * font)

        val scope: @Composable () -> Unit = {
            Aperture(status, inputs, speakers, levels, display, scopeHeight, message)
        }
        val faders: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth()) {
                Fader.entries.forEachIndexed { i, fader ->
                    val master = fader == Fader.OUT
                    val input = inputs.getOrNull(i)
                    val routed = if (master) speakers.isNotEmpty() else input != null
                    val value = when (fader) { Fader.A -> levels.a; Fader.B -> levels.b; Fader.OUT -> levels.out }
                    val tint = when (fader) { Fader.A -> Mint; Fader.B -> Sky; Fader.OUT -> Paper }
                    val peak = status.peaks.getOrNull(i) ?: 0f
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xff3a3c3c)))
                    Row(Modifier.fillMaxWidth().height(levelRow), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.width(width * if (master && width < 333.dp) .23f else .305f),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(25.dp).background(Ink, LeftKey), contentAlignment = Alignment.Center) {
                                Print(if (master) "Σ" else fader.name, color = tint, size = 13)
                            }
                            Column(Modifier.padding(start = 6.dp, end = 3.dp)) {
                                Print(if (master) "Master" else input?.label ?: "—", color = Paper, size = 13, mono = false)
                                if (input != null && peak > 0f && font <= 1.15f)
                                    Print("${(20 * kotlin.math.log10(peak)).toInt()} dB", color = tint, size = 10)
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            val desc = when {
                                !master -> "Input ${fader.name} gain"
                                speakers.size > 1 -> "Master volume"
                                else -> "Speaker volume"
                            }
                            VolumeFader(fader, if (routed) value else 0, routed && adjustable,
                                setLevel, desc, "", tint)
                        }
                        if (master) {
                            Spacer(Modifier.width(8.dp))
                            HardKey("Output mix", speakers.isNotEmpty() && adjustable,
                                if (speakers.isEmpty()) Cap else Cobalt, { choose("MIX") },
                                Modifier.width(if (width < 333.dp) 68.dp else 87.dp).fillMaxHeight(), reverse = true) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (width >= 333.dp && font < 1.3f) {
                                        Canvas(Modifier.size(16.dp)) {
                                            for (r in 0..1) {
                                                val y = size.height * (.28f + r * .44f)
                                                drawLine(Paper, Offset(0f, y), Offset(size.width, y), 1.25.dp.toPx())
                                                drawCircle(Paper, 2.4.dp.toPx(), Offset(size.width * (.28f + r * .44f), y))
                                            }
                                        }
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Print("MIX", color = Paper, size = 13)
                                }
                            }
                        }
                    }
                }
            }
        }
        val guard: @Composable () -> Unit = {
            var attention by remember(active) { mutableIntStateOf(0) }
            LaunchedEffect(attention) {
                if (attention != 0) {
                    delay(1400)
                    attention = 0
                }
            }
            val border = if (attention > 0) Orange else Color(0xff5b5f5e)
            val shell = RoundedCornerShape(23.dp)
            Column(Modifier.fillMaxWidth().background(Color(0xff181b1c), shell)
                .border(1.dp, if (active) border else Color(0xff111213), shell).padding(8.dp)) {
                Box {
                    Column(Modifier.graphicsLayer { alpha = if (active) .29f else 1f },
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (i in 0..1) {
                                val id = if (i == 0) "A" else "B"
                                InputBay(id, inputs.getOrNull(i), editable && i <= inputs.size, { choose(id) },
                                    Modifier.weight(1f).height(keyHeight))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val route = if (speakers.isEmpty()) "Select speakers" else speakers.joinToString(" + ") { it.name }
                            HardKey("Output, $route", editable, Cap, { choose("OUT") },
                                Modifier.weight(1f).height(keyHeight)) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Print("OUT", color = Mint, size = 14)
                                    Box(Modifier.padding(horizontal = 9.dp).width(1.dp).height(21.dp).background(Seam))
                                    Column(Modifier.weight(1f)) {
                                        if (font < 1.25f) Print("${speakers.size} OUTPUT${if (speakers.size == 1) "" else "S"}",
                                            color = Ash, size = 10)
                                        Print(route, color = Paper, size = 15, mono = false)
                                    }
                                    Print("›", color = Paper, size = 20)
                                }
                            }
                            val bt = speakers.any { it.isBluetooth }
                            Print(when {
                                speakers.isEmpty() -> "—"
                                bt && speakers.size > 1 -> "AP + BT"
                                bt -> "BT"
                                else -> "AIRPLAY"
                            }, Modifier.padding(horizontal = 9.dp), color = Mint, size = 10)
                        }
                        BufferSwitch(depth, editable, setDepth)
                    }
                    if (active) {
                        Canvas(Modifier.matchParentSize().clip(RoundedCornerShape(16.dp))
                            .clickable(interactionSource = null, indication = null, role = Role.Button,
                                onClickLabel = "Show how to unlock routing", onClick = { attention++ })
                            .semantics { contentDescription = "Routing covered. Stop to edit inputs, outputs or buffer" }) {
                            val pitch = 10.dp.toPx()
                            var x = 0f
                            while (x < size.width + size.height) {
                                drawLine(Paper.copy(alpha = .06f), Offset(x, 0f),
                                    Offset(x - size.height, size.height), 1.dp.toPx())
                                x += pitch
                            }
                        }
                    }
                }
                Spacer(Modifier.height(5.dp))
                if (active) {
                    Canvas(Modifier.fillMaxWidth().height(4.dp).clip(KeyShape)) {
                        var x = 0f
                        while (x < size.width) {
                            drawLine(Orange, Offset(x, size.height), Offset(x + size.height, 0f), 3.dp.toPx())
                            x += 10.dp.toPx()
                        }
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = actionHeight).background(Graphite, RoundedCornerShape(15.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(start = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Canvas(Modifier.size(13.dp)) {
                                    drawCircle(Orange)
                                    drawCircle(Paper, 1.5.dp.toPx(), Offset(size.width*.35f, size.height*.25f))
                                }
                                Print(when (status.stage) {
                                    Stage.CONNECTING -> "LINKING"
                                    Stage.STOPPING -> "STOPPING"
                                    else -> "ON AIR"
                                }, Modifier.padding(start = 8.dp), Color(0xffff7149), if (font > 1.2f) 14 else 20)
                            }
                            Print(if (attention > 0) "Press STOP to edit" else "Stop to edit routing",
                                Modifier.padding(top = 4.dp), Paper, 13, false, false, 2)
                        }
                        HardKey("Stop transmission", status.stage != Stage.STOPPING, Orange, stop,
                            Modifier.width(width * .41f).height(actionHeight - 10.dp), reverse = true) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(19.dp).background(Ink, RoundedCornerShape(2.dp)))
                                Spacer(Modifier.width(8.dp))
                                Print("STOP", size = if (font > 1.25f) 18 else 24, mono = false)
                            }
                        }
                    }
                } else {
                    Row(Modifier.padding(top = 4.dp).fillMaxWidth().height(actionHeight),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (preview) {
                            HardKey("Stop preview", true, Cap, stop, Modifier.weight(.31f).fillMaxHeight()) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Print("■ STOP", color = Paper, size = 13)
                                    Print("PREVIEW", color = Mint, size = 10)
                                }
                            }
                        }
                        ArmKey(ready, start, Modifier.weight(if (preview) .69f else 1f).fillMaxHeight(),
                            if (pending) "WAIT" else if (inputs.isEmpty()) "LOAD INPUT A" else "SELECT OUT")
                    }
                }
            }
        }
        val column = Modifier.width(width).verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(column, verticalArrangement = Arrangement.Center) { header(); scope() }
                Column(Modifier.width(width).verticalScroll(rememberScrollState()).heightIn(min = available),
                    verticalArrangement = Arrangement.SpaceEvenly) { faders(); guard() }
            }
        } else {
            Column(column, verticalArrangement = Arrangement.SpaceBetween) {
                header()
                scope()
                faders()
                guard()
                Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Print("⊖   LOZÄRN · SCHWIIZ", color = Ash, size = 10)
                    Canvas(Modifier.size(56.dp,12.dp)) {
                        repeat(9) { x -> repeat(2) { y ->
                            drawCircle(Color.Black,1.6.dp.toPx(),Offset((3+6*x).dp.toPx(),(3+6*y).dp.toPx()))
                        } }
                    }
                    Print("TX  /  01   ⊖", color = Ash, size = 10)
                }
            }
        }
    }
}

@Composable
private fun Nameplate(status: Status, pending: Boolean, settings: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(48.dp).semantics { contentDescription = "Standby settings" }
            .clickable(enabled = !pending && status.stage != Stage.CONNECTING && status.stage != Stage.STOPPING,
                role = Role.Button, onClick = settings).padding(5.dp)) {
            drawCircle(Orange, size.width * .43f)
            rotate(-34f) {
                drawOval(Graphite, Offset(-size.width*.09f, size.height*.36f),
                    Size(size.width*1.18f,size.height*.28f),style=Stroke(4.5.dp.toPx()))
                drawOval(Orange, Offset(-size.width*.09f, size.height*.36f),
                    Size(size.width*1.18f,size.height*.28f),style=Stroke(1.5.dp.toPx()))
                drawCircle(Paper, 2.5.dp.toPx(), Offset(size.width*.91f,size.height*.45f))
            }
        }
        Column(Modifier.weight(1f).padding(start = 6.dp)) {
            Print("LF-1 TX", color = Paper, size = 25, mono = false)
            Print("TRANSMITTER", color = Ash, size = 10)
        }
        val state = when {
            pending -> "CONSENT"
            status.stage == Stage.MONITOR -> "PREVIEW"
            status.stage == Stage.OPENING -> "INPUT"
            status.stage.active || status.stage == Stage.STOPPING -> null
            else -> status.stage.name
        }
        if (state != null) Print(state, Modifier.background(Ink, KeyShape).padding(horizontal = 11.dp, vertical = 7.dp),
            if (status.stage == Stage.ERROR) Orange else Mint, size = 12)
    }
}

@Composable
private fun InputBay(id: String, input: Input?, enabled: Boolean, action: () -> Unit, modifier: Modifier) {
    val right = id == "B"
    HardKey("Input $id, ${input?.label ?: "empty"}", enabled, Cap, action, modifier, reverse = right) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val badge: @Composable () -> Unit = {
                Box(Modifier.size(28.dp).background(Ink, KeyShape), contentAlignment = Alignment.Center) {
                    Print(id, color = if (right) Sky else Mint, size = 15)
                }
            }
            if (!right) badge() else Print("‹", color = Ash, size = 19)
            Column(Modifier.weight(1f).padding(horizontal = 6.dp),
                horizontalAlignment = if (right) Alignment.End else Alignment.Start) {
                if (LocalDensity.current.fontScale < 1.3f) Print("INPUT $id", color = Ash, size = 10)
                Print(input?.label ?: if (right) "Add app" else "Load app", color = Paper, size = 14, mono = false)
            }
            if (right) badge() else Print("›", color = Ash, size = 19)
        }
    }
}


@Composable
internal fun HardKey(
    label: String, enabled: Boolean, face: Color, action: () -> Unit, modifier: Modifier = Modifier,
    reverse: Boolean = false, content: @Composable BoxScope.() -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    KeyBody(modifier.semantics { contentDescription = label }.clickable(
        interactionSource = source, indication = null, enabled = enabled, role = Role.Button
    ) {
        haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
        action()
    }, face, pressed, if (reverse) RightKey else LeftKey, content)
}

@Composable
private fun KeyBody(modifier: Modifier, face: Color, pressed: Boolean, shape: Shape = LeftKey,
                    content: @Composable BoxScope.() -> Unit) {
    Box(modifier.background(Color(0xff0c0e0e), shape).padding(1.5.dp)) {
        Box(Modifier.fillMaxSize().background(face.copy(alpha = .53f), shape)
            .padding(top = if (pressed) 3.dp else 0.dp, bottom = if (pressed) 1.dp else 4.dp)
            .clip(shape).background(face).border(1.dp, Color.White.copy(alpha = .28f), shape),
            contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().padding(4.dp).border(1.dp, Color.Black.copy(alpha = .23f), shape))
            content()
        }
    }
}

@Composable
private fun ArmKey(enabled: Boolean, start: () -> Unit, modifier: Modifier, reason: String) {
    var confirm by remember(enabled) { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var demo by remember(enabled) { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    val transmit by rememberUpdatedState(start)
    val showArrows = LocalDensity.current.fontScale <= 1.1f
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
    KeyBody(control, if (enabled) Orange else Cap, holding) {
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
            Print("TRANSMIT", color = if (enabled) Ink else Ash, size = 22, mono = false)
            Print(when {
                !enabled -> reason
                holding -> "HOLD   ${(100 * fraction).toInt()}%"
                else -> "HOLD  1 SEC"
            }, color = if (enabled) Ink else Ash, size = 11)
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
