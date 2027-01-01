package app.nogarbo.tx

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A twenty-detent linear fader. Never couple the receiver setpoint to the PCM gains. */
@Composable
internal fun VolumeFader(
    fader: Fader, value: Int, enabled: Boolean, set: (Fader, Int) -> Unit,
    label: String = if (fader == Fader.OUT) "Speaker volume" else "Input ${fader.name} gain",
    legend: String = "VOL", tint: Color? = null
) {
    val view = LocalView.current
    val level by rememberUpdatedState(value)
    val write by rememberUpdatedState(set)
    fun move(request: Float): Boolean {
        val next = (request / 5).roundToInt().coerceIn(0, 20) * 5
        if (!enabled || level == next) return false
        view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
        write(fader, next)
        return true
    }

    val color = when {
        tint != null -> if (enabled) Paper else Seam
        !enabled -> Type
        value == 0 -> Color(0xFFC93814)
        else -> Ink
    }
    Row(Modifier.fillMaxWidth().height(48.dp).semantics(mergeDescendants = true) {
        contentDescription = label
        stateDescription = if (value == 0) "Muted" else "$value percent"
        progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), 0f..100f, 19)
        if (enabled) setProgress { move(it) } else disabled()
    }.onKeyEvent {
        if (it.type != KeyEventType.KeyDown) false else when (it.key) {
            Key.DirectionLeft -> move(level - 5f)
            Key.DirectionRight -> move(level + 5f)
            else -> false
        }
    }.focusable(enabled), verticalAlignment = Alignment.CenterVertically) {
        if (fader == Fader.OUT && legend.isNotEmpty()) Print(legend, Modifier.padding(end = 10.dp), color, 11)
        Canvas(Modifier.weight(1f).fillMaxHeight()
            .pointerInput(enabled) {
                if (enabled) detectTapGestures { point ->
                    val edge = 9.dp.toPx()
                    move((point.x - edge) * 100 / (size.width - edge * 2).coerceAtLeast(1f))
                }
            }
            .pointerInput(enabled) {
                if (enabled) detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val edge = 9.dp.toPx()
                    move((change.position.x - edge) * 100 / (size.width - edge * 2).coerceAtLeast(1f))
                }
            }) {
            val edge = 9.dp.toPx()
            val w = (size.width - 2 * edge).coerceAtLeast(1f)
            val x = edge + w * value / 100f
            val y = size.height / 2
            repeat(21) { i ->
                val tick = edge + w * i / 20f
                val d = if (i % 5 == 0) 6.dp.toPx() else 3.dp.toPx()
                drawLine(if (tint != null || i % 5 != 0) Seam else Type,
                    Offset(tick, y - 6.dp.toPx() - d), Offset(tick, y - 6.dp.toPx()), 1.dp.toPx())
            }
            val corner = CornerRadius(4.dp.toPx())
            drawRoundRect(if (tint == null) Ink else Color(0xff101112), Offset(0f, y - 3.dp.toPx()), Size(size.width, 7.dp.toPx()), corner)
            if (enabled) drawLine(tint ?: Orange, Offset(edge, y), Offset(x, y), 2.dp.toPx())
            val top = Offset(x - edge, y - 12.dp.toPx())
            drawRoundRect(Ink, top, Size(2 * edge, 27.dp.toPx()), corner)
            drawRoundRect(if (!enabled) Type else if (tint == null) Color(0xFF343B3B) else Paper, top, Size(2 * edge, 23.dp.toPx()), corner)
            drawLine(if (tint != null) Ink else if (enabled) Orange else Panel, Offset(x, top.y), Offset(x, top.y + 23.dp.toPx()), 3.dp.toPx())
        }
        Box(Modifier.width(43.dp), contentAlignment = Alignment.CenterEnd) {
            Print("$value%", color = color, size = 13)
        }
    }
}
