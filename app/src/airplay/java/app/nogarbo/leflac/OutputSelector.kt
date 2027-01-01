package app.nogarbo.leflac

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nogarbo.leflac.service.AudioService
import app.nogarbo.leflac.ui.skins.LocalFieldSkin
import kotlinx.coroutines.flow.catch

@Composable
internal fun OutputSelector() {
    val skin = LocalFieldSkin.current
    val route by OutputRouter.route.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    val color = if (route.speaker == null) skin.dim else skin.accent
    val context = LocalContext.current
    val status = when {
        route.connecting -> "Connecting"
        route.speaker != null -> "AirPlay"
        else -> "Local"
    }
    Box(Modifier.padding(horizontal = 5.dp)) {
        Text(if (route.connecting) "···" else "OUT",
            Modifier.border(1.dp, color)
                .semantics { stateDescription = "$status ${route.speaker?.name.orEmpty()}" }
                .clickable(role = Role.Button, onClickLabel = "Select audio output") { expanded = true }
                .padding(horizontal = 5.dp, vertical = 2.dp),
            color = color, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1)
        if (expanded) {
            var failed by remember { mutableStateOf(false) }
            val devices by remember(context) {
                speakers(context).catch { failed = true }
            }.collectAsState(initial = emptyList())
            val router = AudioService.instance?.outputs
            DropdownMenu(expanded = true, onDismissRequest = { expanded = false },
                shape = androidx.compose.ui.graphics.RectangleShape,
                containerColor = skin.chassis, border = androidx.compose.foundation.BorderStroke(1.dp, skin.dim)) {
                Text("OUT  /  $status".uppercase(), Modifier.padding(16.dp, 6.dp),
                    color = skin.dim, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                if (router != null) {
                    val reserve by router.reserve.collectAsState()
                    val live = route.speaker != null && !route.connecting
                    val health = router.health?.collectAsState()?.value
                    OutputControls(reserve, if (live) route.volume else null, health, router::buffer, router::volume)
                }
                val rows = listOf(null) + (listOfNotNull(route.speaker) + devices).distinct()
                rows.forEach { device ->
                    val selected = route.speaker == device
                    DropdownMenuItem(text = {
                        Text((if (selected) "■  " else "□  ") + (device?.name ?: "LOCAL"),
                            color = if (selected) skin.accent else MaterialTheme.colorScheme.onBackground,
                            fontFamily = FontFamily.Monospace, fontSize = 14.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }, enabled = router != null, onClick = {
                        expanded = false
                        router?.select(device)
                    })
                }
                Text(when {
                    router == null -> "PLAYER UNAVAILABLE"
                    failed -> "DISCOVERY FAILED"
                    route.speaker != null && !route.connecting -> "ALAC  /  44.1 kHz  ·  16 BIT"
                    devices.isEmpty() -> "SCANNING  /  WI-FI"
                    else -> "AIRPLAY 2  ·  START 25%"
                }, Modifier.padding(16.dp, 6.dp), color = skin.dim,
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}
