package app.nogarbo.tx

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

/** Three fixed positions. Tap a marking, or slide across the full rail. */
@Composable
internal fun BufferSwitch(depth: BufferDepth, enabled: Boolean, select: (BufferDepth) -> Unit) {
    val view = LocalView.current
    val change by rememberUpdatedState(select)
    val current by rememberUpdatedState(depth)
    fun detent(next: BufferDepth) {
        if (!enabled || current == next) return
        view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
        change(next)
    }

    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Print(if (enabled) "BUFFER" else "BUFFER  /  LOCK")
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).height(1.dp).background(Seam))
            Spacer(Modifier.width(10.dp))
            Print("Adds to AirPlay delay", color = Type, size = 10)
        }
        val shape = RoundedCornerShape(50)
        Row(Modifier.fillMaxWidth().height(52.dp).selectableGroup().background(Ink, shape)
            .border(1.dp, Seam, shape).padding(3.dp).pointerInput(enabled) {
                if (!enabled) return@pointerInput
                fun snap(x: Float) {
                    val slot = (x * BufferDepth.entries.size / size.width).toInt()
                    detent(BufferDepth.entries[slot.coerceIn(0, BufferDepth.entries.lastIndex)])
                }
                detectHorizontalDragGestures(onDragStart = { snap(it.x) }) { change, _ ->
                    change.consume()
                    snap(change.position.x)
                }
            }) {
            for (step in BufferDepth.entries) {
                val active = step == depth
                val cap = if (enabled) Paper else Seam
                val label = if (active) Ink else Paper
                Box(Modifier.weight(1f).fillMaxHeight()
                    .semantics { contentDescription = "Buffer ${step.ms} milliseconds" }
                    .selectable(active, enabled, Role.RadioButton) { detent(step) }
                    .background(if (active) cap.copy(alpha = 0.52f) else Ink, shape)
                    .padding(bottom = 4.dp)
                    .background(if (active) cap else Ink, shape),
                    contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (active) {
                            // Raised grip on the moving switch cap.
                            Canvas(Modifier.size(14.dp, 17.dp)) {
                                repeat(3) {
                                    val x = (it * 4 + 1).dp.toPx()
                                    drawLine(Ink.copy(alpha = 0.65f), Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                                    drawLine(Color.White.copy(alpha = 0.48f),
                                        Offset(x + 1.dp.toPx(), 0f), Offset(x + 1.dp.toPx(), size.height), 1.dp.toPx())
                                }
                            }
                            Spacer(Modifier.width(5.dp))
                        }
                        Print(step.ms.toString(), color = label, size = 16)
                        Print(" ms", color = label, size = 11)
                    }
                    if (!active) {
                        Box(Modifier.align(Alignment.BottomCenter).width(2.dp).height(5.dp).background(Seam))
                    }
                }
            }
        }
    }
}
