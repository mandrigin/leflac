package app.nogarbo.leflac

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nogarbo.leflac.ui.skins.LocalFieldSkin

@Composable
internal fun OutputControls(seconds: Int, volume: Int?, health: StreamHealth?,
    setBuffer: (Int) -> Unit, setVolume: (Int) -> Unit) {
    val skin = LocalFieldSkin.current
    val ink = MaterialTheme.colorScheme.onBackground
    val type = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace,
        fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Bold)
    val view = LocalView.current

    @Composable fun RowScope.Key(label: String, description: String, active: Boolean, press: () -> Unit) {
        Box(Modifier.weight(1f).height(48.dp).semantics {
            contentDescription = description
            if (label.endsWith("s")) selected = active
        }.clickable(role = Role.Button) {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            press()
        }.padding(bottom = if (active) 1.dp else 4.dp)
            .background(if (active) skin.accent else skin.buttonBase)
            .border(1.dp, if (active) skin.accent else skin.dim),
            contentAlignment = Alignment.Center) {
            Text(label, style = type.copy(fontSize = 15.sp),
                color = if (active) skin.chassis else if (skin.isLcd) skin.buttonContent else ink)
        }
    }

    Column(Modifier.width(264.dp).padding(horizontal = 16.dp)) {
        if (volume != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Key("−", "Lower speaker volume by five", false) { setVolume(volume - 5) }
                Column(Modifier.weight(2.5f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("SPEAKER  /  SET", style = type, color = skin.dim)
                    Text("$volume%", style = type.copy(fontSize = 22.sp, lineHeight = 25.sp), color = skin.accent)
                }
                Key("+", "Raise speaker volume by five", false) { setVolume(volume + 5) }
            }
        }
        Row(Modifier.padding(vertical = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("PCM RESERVE", style = type, color = ink)
            Text(if (health == null) "SECONDS" else "%.1f / %d s".format(health.fillMs / 1000f, seconds),
                style = type, color = skin.rng)
        }
        if (health != null) {
            Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                val dx = size.width / 32
                repeat(32) { i ->
                    val lit = i < (32f * health.fillMs / (seconds * 1000)).toInt()
                    drawRect(if (lit) skin.rng else skin.shadeLight, Offset(i * dx,0f), Size(dx * .72f, size.height))
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(1, 2, 4, 8).forEach { s ->
                Key("${s}s", "Buffer $s seconds", s == seconds) { setBuffer(s) }
            }
        }
        if (health != null) Text("SHORT ${health.shortPackets}  ·  RETRY ${health.retries}",
            Modifier.padding(vertical = 5.dp), color = skin.dim, style = type)
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(skin.dim))
    }
}
