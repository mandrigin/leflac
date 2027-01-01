package app.nogarbo.tx

import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// Window-local adjustments only. Android may still lock when another app
// covers TX. Never change system brightness, timeouts or keyguard settings.
@Composable
internal fun MainActivity.powerSavingDisplay(status: Status, unobscured: Boolean): Boolean {
    val stage = status.stage
    val touch = lastTouch
    var dark by remember(stage, unobscured) { mutableStateOf(false) }
    DisposableEffect(stage.active) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (stage.active) window.addFlags(flag)
        onDispose { window.clearFlags(flag) }
    }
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
            window.attributes = window.attributes.apply { screenBrightness = 0.04f }
            onDispose {
                TxService.dimmed = false
                window.attributes = window.attributes.apply { screenBrightness = original }
            }
        }
        NightPanel(status, wake = { dark = false }) { TxService.stop(this) }
    }
    return dark
}

// No animated indicators, timer or waveform on OLED. Shift the illuminated
// marks once a minute. A wake tap cannot fall through to the transmit key.
@Composable
internal fun NightPanel(status: Status, wake: () -> Unit, stop: () -> Unit) {
    val live = status.stage == Stage.LIVE
    val name = status.speakers.takeIf { it.isNotEmpty() }?.roomLabel
    val color = if (live) Orange else Cyan
    var slot by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            slot = (slot + 1) % 7
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().clickable(
        onClickLabel = "Wake controls", onClick = wake
    ), contentAlignment = Alignment.Center) {
        Column(Modifier.offset {
            IntOffset(((slot * 11 % 39) - 19).dp.roundToPx(), ((slot * 31 % 75) - 37).dp.roundToPx())
        }
            .padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Print(if (live) "●   TX    /    ON AIR" else "●   MONITOR    /    LOCAL", color = color, size = 16)
            if (live && name != null) Print(name, Modifier.padding(top = 6.dp), color, 13)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                status.inputs.indices.forEach { index ->
                    val signal = status.peaks.getOrNull(index) ?: 0f
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Print(if (index == 0) "A" else "B", color = Cyan, size = 11)
                        Canvas(Modifier.padding(start = 6.dp).size(66.dp, 9.dp)) {
                            repeat(10) { i ->
                                drawCircle(if (i < kotlin.math.sqrt(signal) * 10) Cyan else Color(0xff34413e),
                                    1.6.dp.toPx(), Offset((i + .5f) * size.width / 10, size.height / 2))
                            }
                        }
                    }
                }
            }
            Print("TAP TO WAKE", Modifier.padding(vertical = 12.dp), Color.LightGray, 11)
            Box(Modifier.border(1.dp, color).clickable(role = Role.Button, onClick = stop)
                .size(128.dp, 54.dp), contentAlignment = Alignment.Center) {
                Print("■   STOP", color = color, size = 15)
            }
        }
    }
}
