package app.nogarbo.tx

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

    val shape = remember { buckleShape(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Print("BUFFER", color = Paper, size = 11)
        Spacer(Modifier.width(10.dp))
        Row(Modifier.weight(1f).height(49.dp).selectableGroup().pointerInput(enabled) {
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
                val face = if (active) Panel else Color(0xff37393a)
                Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 2.dp)
                    .semantics { contentDescription = "Buffer ${step.ms} milliseconds" }
                    .selectable(active, enabled, Role.RadioButton) { detent(step) }
                    .background(face.copy(alpha = .5f), shape).padding(bottom = 4.dp)
                    .background(face, shape).border(1.dp, Paper.copy(alpha = .2f), shape),
                    contentAlignment = Alignment.Center) {
                    Print("${step.ms} ms", color = if (active) Ink else Paper, size = 13)
                }
            }
        }
    }
}
