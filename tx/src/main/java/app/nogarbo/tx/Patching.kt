package app.nogarbo.tx

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nogarbo.leflac.Speaker
import app.nogarbo.leflac.speakers
import kotlinx.coroutines.flow.catch

@Composable
internal fun Selector(
    title: String, close: () -> Unit, dismiss: String = "Cancel",
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.safeDrawingPadding().imePadding().padding(16.dp)) {
            Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().heightIn(max = maxHeight)
                .background(Panel, RoundedCornerShape(28.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Print(title, Modifier.weight(1f), Ink, 18, mono = false)
                    Print("LF-1  TX", color = Type, size = 12)
                }
                content()
                HardKey(dismiss, true, Paper, close, Modifier.fillMaxWidth().height(53.dp)) {
                    Print(dismiss.uppercase(), color = Ink, size = 13)
                }
            }
        }
    }
}

@Composable
private fun Choice(name: String, detail: String, choose: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(15.dp)).clickable(role = Role.Button, onClick = choose).padding(12.dp)) {
        Print(name, color = Paper, size = 16, mono = false)
        Print(detail, color = Cyan, size = 10)
    }
}

@Composable
internal fun Sources(
    context: Context, inputs: List<Input>, index: Int, close: () -> Unit, selected: (Input?) -> Unit
) {
    val apps by produceState<List<Input>?>(null, context) { value = launchers(context) }
    var search by remember { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val choices = remember(apps, search, inputs) {
        apps.orEmpty().filter { app ->
            inputs.filterIndexed { i, _ -> i != index }.none { it.uid == app.uid } &&
                (app.label.contains(search, true) || app.pkg.contains(search, true))
        }
    }
    Selector(if (index == 0) "INPUT  A" else "INPUT  B", close) {
        Print("Select an app to preview locally after Android consent. Only apps allowing capture produce sound.", color = Type, size = 12, lines = 4)
        BasicTextField(search, { search = it }, Modifier.fillMaxWidth().border(1.dp, Seam).padding(12.dp)
            .semantics { contentDescription = "Filter apps" }, singleLine = true, cursorBrush = SolidColor(Ink),
            textStyle = TextStyle(color = Ink, fontFamily = FontFamily.Monospace, fontSize = 15.sp),
            decorationBox = { inner ->
                Box {
                    if (search.isEmpty()) Print("SEARCH APPS", color = Type, size = 13)
                    inner()
                }
            })
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (index < inputs.size) {
                item { Choice("Eject input", inputs[index].label) { selected(null) } }
            }
            if (choices.isEmpty()) {
                item { Print(if (apps == null) "Loading apps…" else "No matching apps", color = Type) }
            }
            items(choices, key = { it.pkg }) { input ->
                Choice(input.label, input.pkg) {
                    keyboard?.hide()
                    selected(input)
                }
            }
        }
    }
}

@Composable
internal fun Speakers(
    context: Context, selected: List<Speaker>, levels: Levels, close: () -> Unit,
    apply: (List<Speaker>, Levels) -> Unit
) {
    var failed by remember { mutableStateOf(false) }
    val devices by remember(context) { speakers(context).catch { failed = true } }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    RoomSelector(devices, failed, selected, levels, close, apply)
}

// The draft is isolated from both service and NSD. Reordering, disappearing
// and rediscovered devices never change membership or inherit another trim.
@Composable
internal fun RoomSelector(
    devices: List<Speaker>, failed: Boolean, selected: List<Speaker>, levels: Levels,
    close: () -> Unit, apply: (List<Speaker>, Levels) -> Unit
) {
    var rooms by remember { mutableStateOf(selected) }
    var adjustments by remember { mutableStateOf(emptyMap<Speaker, Int>()) }
    val haptic = LocalHapticFeedback.current
    val route = levels.route(selected, rooms)
    val mix = route.copy(trims = rooms.mapIndexed { i, speaker -> adjustments[speaker] ?: route.trim(i) })
    val available = rooms.all { it in devices }
    val choices = (selected + devices + rooms).distinct().filter { it in devices || it in rooms }
    Selector("OUT  /  AIRPLAY 2", close) {
        Print(when {
            failed -> "Discovery failed. Check Wi-Fi and reopen OUT."
            !available -> "Waiting for a selected speaker. Remove it or wait for Wi-Fi."
            devices.isEmpty() -> "Scanning local Wi-Fi for speakers…"
            else -> "Select up to $MAX_ROOMS rooms. Trim scales the master level."
        }, color = Type, size = 12, lines = 3)
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            // A discovery callback may reorder the list mid-drag. Keep
            // Compose gesture state attached to the same endpoint.
            items(choices, key = { "${it.host}:${it.port}/${it.name}" }) { speaker ->
                val index = rooms.indexOf(speaker)
                val checked = index >= 0
                val enabled = checked || rooms.size < MAX_ROOMS && rooms.none { it.endpoint == speaker.endpoint }
                Column {
                    Row(Modifier.fillMaxWidth().background(if (enabled) Ink else Type, RoundedCornerShape(15.dp))
                        .toggleable(checked, enabled, Role.Checkbox) {
                            haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                            rooms = if (it) rooms + speaker else rooms - speaker
                        }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Print(if (checked) "0${index + 1}" else "＋", Modifier.width(37.dp),
                            if (checked) Cyan else Paper, 18)
                        Column(Modifier.weight(1f)) {
                            Print(speaker.name, color = Paper, size = 16, mono = false)
                            Print(if (speaker in devices) speaker.host else "OFFLINE", color = Cyan, size = 10)
                        }
                        if (checked) Print("${mix.volume(index)}%", color = Cyan, size = 15)
                    }
                    if (checked && rooms.size > 1) RoomTrim(speaker, mix.trim(index)) {
                        adjustments = adjustments + (speaker to it)
                    }
                }
            }
        }
        val clear = rooms.isEmpty()
        HardKey(if (clear) "Clear output" else "Apply output", available && (selected.isNotEmpty() || !clear),
            if (available && !clear) Orange else Paper, {
                // A lone receiver has one direct volume. Fold any retained
                // trim into it, avoiding a hidden attenuation or a mute.
                val committed = if (rooms.size == 1) mix.copy(out = mix.volume(0), trims = emptyList()) else mix
                apply(rooms, committed)
            }, Modifier.fillMaxWidth().height(54.dp)) {
            Print(if (clear) "CLEAR OUT" else "APPLY   /   ${rooms.size} SELECTED", size = 14)
        }
    }
}

@Composable
private fun RoomTrim(room: Speaker, value: Int, set: (Int) -> Unit) {
    VolumeFader(Fader.OUT, value, true, { _, next -> set(next) }, "${room.name} trim", "TRIM")
}

@Composable
internal fun RoomMixer(
    status: Status, close: () -> Unit, trim: (Int, Int) -> Unit, master: (Int) -> Unit, stop: () -> Unit
) {
    Selector("ON AIR  /  LEVELS", close, dismiss = "Done") {
        Print("Route locked. Each trim scales the master.", color = Type, size = 12, lines = 2)
        VolumeFader(Fader.OUT, status.levels.out, true, { _, next -> master(next) }, "Master volume", "MASTER")
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(status.speakers.size) { i ->
                val speaker = status.speakers[i]
                Column {
                    Row(Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(15.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Print("0${i + 1}", Modifier.width(32.dp), Cyan, 14)
                        Print(speaker.name, Modifier.weight(1f), Paper, 15, mono = false)
                        Print("${status.levels.volume(i)}%", color = Cyan, size = 15)
                    }
                    RoomTrim(speaker, status.levels.trim(i)) { trim(i, it) }
                }
            }
        }
        HardKey("Stop transmission", true, Orange, stop, Modifier.fillMaxWidth().height(54.dp)) {
            Print("■  STOP ALL", size = 16)
        }
    }
}
