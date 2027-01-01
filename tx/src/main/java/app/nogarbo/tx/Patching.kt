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
internal fun Selector(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.safeDrawingPadding().imePadding().padding(16.dp)) {
            Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().heightIn(max = maxHeight)
                .background(Panel, RoundedCornerShape(28.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Print(title, Modifier.weight(1f), Ink, 18, mono = false)
                    Print("LF-1  TX", color = Type, size = 12)
                }
                content()
                HardKey("Cancel", true, Paper, close, Modifier.fillMaxWidth().height(53.dp)) {
                    Print("CANCEL", color = Ink, size = 13)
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
internal fun Speakers(context: Context, close: () -> Unit, selected: (Speaker) -> Unit) {
    var failed by remember { mutableStateOf(false) }
    val devices by remember(context) { speakers(context).catch { failed = true } }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    Selector("OUT  /  AIRPLAY 2", close) {
        Print(when {
            failed -> "Discovery failed. Check Wi-Fi and reopen OUT."
            devices.isEmpty() -> "Scanning local Wi-Fi for speakers…"
            else -> "Select a receiver. Start volume is 25%."
        }, color = Type, size = 12, lines = 3)
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(devices, key = { it.name }) { device ->
                Choice(device.name, device.host) { selected(device) }
            }
        }
    }
}
