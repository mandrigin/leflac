package app.nogarbo.tx

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.util.Locale

private val Glass = Color(0xFF071718)
private val Dim = Color(0xFF194249)
private val Afterglow = Color(0xFFACFFEA)
private val Bezel = RoundedCornerShape(38.dp)
private val Lens = RoundedCornerShape(31.dp)

@Composable
internal fun Aperture(status: Status, instruction: String, size: Dp, pending: Boolean) {
    val snap = remember { Animatable(0f) }
    LaunchedEffect(status.stage) {
        if (status.stage == Stage.CONNECTING && ValueAnimator.areAnimatorsEnabled()) {
            snap.snapTo(1f)
            snap.animateTo(0f, tween(230))
        } else snap.snapTo(0f)
    }
    val live = status.stage == Stage.LIVE
    val preview = status.stage == Stage.MONITOR
    val seconds by produceState(0L, live, status.startedMs) {
        while (live && status.startedMs > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - status.startedMs).coerceAtLeast(0)
            value = elapsed / 1000
            delay(1000 - elapsed % 1000)
        }
        value = 0
    }
    val clock = String.format(Locale.US, "%02d:%02d:%02d", seconds / 3600 % 100, seconds / 60 % 60, seconds % 60)
    Column(Modifier.fillMaxWidth().height(size).background(Seam, Bezel)
        .padding(1.dp).background(Ink, Bezel).padding(6.dp).border(1.dp, Type, Lens)
        .padding(1.dp).clip(Lens).background(Brush.radialGradient(listOf(Color(0xFF123839), Glass))).drawWithContent {
            drawContent()
            if (snap.value > 0f) {
                val h = this.size.height
                val shift = snap.value * 14.dp.toPx()
                clipRect(top = h * 0.23f, bottom = h * 0.39f) {
                    translate(shift, 0f) { this@drawWithContent.drawContent() }
                }
                clipRect(top = h * 0.59f, bottom = h * 0.69f) {
                    translate(-shift, 0f) { this@drawWithContent.drawContent() }
                }
                drawRect(Cyan.copy(alpha = snap.value), style = Stroke(shift / 2))
            }
            var y = 0f
            while (y < this.size.height) {
                drawLine(Color.Black.copy(alpha = 0.14f), Offset(0f, y), Offset(this.size.width, y), 1.5f)
                y += 2.dp.toPx()
            }
        }.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Orbit(seconds, status.peaks.maxOrNull() ?: 0f, live, Modifier.weight(.36f).fillMaxHeight())
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(.64f).fillMaxHeight().padding(vertical = 5.dp)) {
                Print(when {
                    pending -> "AWAITING CONSENT"
                    preview -> "LOCAL  /  NOT SENDING"
                    live && status.speakers.any { it.isBluetooth } ->
                        if (status.speakers.size > 1) "AIRPLAY + BT" else "BLUETOOTH"
                    live -> "AIRPLAY  /  44.1 kHz"
                    else -> "TX   /   ELAPSED"
                }, color = Cyan, size = 11)
                Canvas(Modifier.fillMaxWidth().weight(1f).semantics { contentDescription = "Elapsed $clock" }) {
                    val scale = minOf(this.size.width / 270f, this.size.height / 54f)
                    translate((this.size.width - scale * 270f) / 2f, (this.size.height - scale * 46f) / 2f) {
                        withTransform({ scale(scale, scale, Offset.Zero) }) {
                            digits(clock, Afterglow, ghost = true)
                            clipRect(0f, 13f, 270f, 16f) {
                                translate(-1.6f, 0f) { digits(clock, Color(0xFFFF7D62), ghost = false) }
                                translate(1.6f, 0f) { digits(clock, Cyan, ghost = false) }
                            }
                        }
                    }
                }
                Scope(status, Modifier.fillMaxWidth().weight(0.74f))
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp).height(1.dp).background(Dim))
        Print(instruction, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 3.dp),
            if (status.stage == Stage.ERROR) Color(0xFFFFA489) else Afterglow, 12, lines = 2)
    }
}

/** The outer ring counts transmitted seconds. The inner globe responds to the louder input. */
@Composable
private fun Orbit(seconds: Long, peak: Float, live: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2f
        val pen = 0.75.dp.toPx()
        repeat(60) { i ->
            rotate(i * 6f) {
                val major = i % 5 == 0
                val length = if (major) r * .1f else r * .04f
                val tip = center - Offset(0f, r)
                val elapsed = live && i <= seconds % 60
                drawLine(if (elapsed) Orange else if (major) Cyan else Color(0xFF578382),
                    tip, tip + Offset(0f, length), if (major) pen * 2 else pen)
            }
        }
        val globe = r * (.54f + peak.coerceIn(0f, 1f) * .16f)
        drawCircle(Dim, globe)
        drawCircle(Cyan, globe, style = Stroke(pen))
        fun ellipse(x: Float, y: Float, color: Color, stroke: Float = pen) {
            drawOval(color, center - Offset(x, y), Size(x * 2, y * 2), style = Stroke(stroke))
        }
        rotate(24f) {
            for (i in 1..3) ellipse(globe * i / 3.5f, globe, Cyan.copy(alpha = .65f))
            drawLine(Cyan, center - Offset(0f, globe), center + Offset(0f, globe), pen)
            ellipse(globe, globe * .32f, Cyan.copy(alpha = .65f))
        }
        rotate(-32f) {
            ellipse(r * .98f, r * .22f, Ink, pen * 5f)
            ellipse(r * .98f, r * .22f, Afterglow, pen * 1.7f)
            drawCircle(Orange, r * .08f, center + Offset(r * .76f, r * .14f))
        }
    }
}

internal val digitSegments = intArrayOf(0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F)

private fun DrawScope.digits(clock: String, color: Color, ghost: Boolean) {
    val bar = Path().apply {
        moveTo(3f, 0f)
        lineTo(26f, 0f)
        lineTo(29f, 3f)
        lineTo(26f, 6f)
        lineTo(3f, 6f)
        lineTo(0f, 3f)
        close()
    }
    val post = Path().apply {
        moveTo(0f, 3f)
        lineTo(3f, 0f)
        lineTo(6f, 3f)
        lineTo(6f, 17f)
        lineTo(3f, 20f)
        lineTo(0f, 17f)
        close()
    }
    var x = 0f
    for (ch in clock) {
        if (ch == ':') {
            drawRect(color, Offset(x + 4f, 10f), Size(6f,6f))
            drawRect(color, Offset(x + 4f, 30f), Size(6f,6f))
            x += 18f
            continue
        }
        val bits = digitSegments[ch.digitToInt()]
        fun segment(n: Int, dx: Float, y: Float, path: Path) {
            val lit = bits and (1 shl n) != 0
            if (lit || ghost) translate(x + dx, y) { drawPath(path, if (lit) color else Dim) }
        }
        segment(0, 2f, 0f, bar)
        segment(1, 27f, 3f, post)
        segment(2, 27f, 23f, post)
        segment(3, 2f, 40f, bar)
        segment(4, 0f, 23f, post)
        segment(5, 0f, 3f, post)
        segment(6, 2f, 20f, bar)
        x += 40f
    }
}

@Composable
private fun Scope(status: Status, modifier: Modifier) {
    val monitoring = status.stage == Stage.MONITOR || status.stage == Stage.LIVE
    val latest by rememberUpdatedState(status.peaks)
    val traces = remember(monitoring) { Array(2) { FloatArray(60) } }
    var cursor by remember(monitoring) { mutableIntStateOf(0) }
    LaunchedEffect(monitoring) {
        while (monitoring) {
            traces.forEachIndexed { i, samples -> samples[cursor] = latest.getOrNull(i) ?: 0f }
            cursor = (cursor + 1) % traces.first().size
            delay(90)
        }
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        for (i in 0..16) {
            val x = w * i / 16
            drawLine(Dim, Offset(x, 0f), Offset(x, h), 1.dp.toPx())
            val tick = if (i % 4 == 0) 4.dp.toPx() else 1.dp.toPx()
            drawLine(Cyan, Offset(x, 0f), Offset(x, tick), 1.dp.toPx())
            drawLine(Cyan, Offset(x, h - tick), Offset(x, h), 1.dp.toPx())
        }
        val count = status.inputs.size.coerceIn(1, 2)
        repeat(count) { channel ->
            val trace = traces[channel]
            val base = h * (channel + .5f) / count
            val color = if (channel == 0) Cyan else Color(0xFFFF9C71)
            drawLine(color, Offset(0f, base), Offset(w, base), 1.dp.toPx())
            repeat(trace.size) { i ->
                val x = w * (i + 0.5f) / trace.size
                val amplitude = kotlin.math.sqrt(trace[(cursor + i) % trace.size].coerceIn(0f, 1f)) * h / (2 * count)
                drawLine(color, Offset(x, base - amplitude), Offset(x, base + amplitude), w * 0.76f / trace.size)
            }
        }
    }
}
