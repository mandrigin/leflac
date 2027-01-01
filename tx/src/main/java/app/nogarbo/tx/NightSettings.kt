package app.nogarbo.tx

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

internal data class NightSettings(
    val face: Face = Face.SHUFFLE,
    val phosphor: Phosphor = Phosphor.RGB,
    val brightness: Int = 4,
    val glitch: Boolean = true,
    val motion: Boolean = true,
    val rockets: Boolean = true
) {
    fun save(prefs: SharedPreferences) = prefs.edit {
        putString("face", face.name)
        putString("color", phosphor.name)
        putInt("brightness", brightness)
        putBoolean("glitch", glitch)
        putBoolean("motion", motion)
        putBoolean("rockets", rockets)
    }

    companion object {
        fun preferences(context: Context): SharedPreferences =
            context.getSharedPreferences("standby", Context.MODE_PRIVATE)

        fun load(prefs: SharedPreferences) = NightSettings(
            Face.entries.find { it.name == prefs.getString("face", null) } ?: Face.SHUFFLE,
            Phosphor.entries.find { it.name == prefs.getString("color", null) } ?: Phosphor.RGB,
            prefs.getInt("brightness", 4).coerceIn(1, 20),
            prefs.getBoolean("glitch", true),
            prefs.getBoolean("motion", true),
            prefs.getBoolean("rockets", true)
        )
    }
}

@Composable
internal fun DisplaySettings(
    settings: NightSettings, change: (NightSettings) -> Unit,
    show: () -> Unit, close: () -> Unit, sharing: Boolean
) {
    Selector("DISPLAY", close, dismiss = "Done") {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Print("ORBITAL DISPLAY", color = Type)
            Choices(listOf("STILL", "MOTION"), if (settings.motion) "MOTION" else "STILL") {
                change(settings.copy(motion = it == "MOTION"))
            }
            Choices(listOf("PLANETS", "+ ROCKETS"), if (settings.rockets) "+ ROCKETS" else "PLANETS") {
                change(settings.copy(rockets = it == "+ ROCKETS"))
            }
            Print("OLED standby starts after 30 seconds of app sharing. Direct alone uses the phone’s normal screen timeout.",
                size = 12, lines = 5)
            Print("FACE   /   SHUFFLE BETWEEN ORBIT AND TAPE", color = Type, size = 10, lines = 2)
            Choices(Face.entries.map { it.name }, settings.face.name) {
                change(settings.copy(face = Face.valueOf(it)))
            }
            Print("PHOSPHOR", color = Type)
            Phosphor.entries.chunked(4).forEach { row ->
                Choices(row.map { it.name }, settings.phosphor.name) {
                    change(settings.copy(phosphor = Phosphor.valueOf(it)))
                }
            }
            Print("BRIGHTNESS", color = Type)
            Choices(listOf("1%", "4%", "8%", "12%"), "${settings.brightness}%") {
                change(settings.copy(brightness = it.dropLast(1).toInt()))
            }
            Print("PIXEL SHIFT   /   60 SEC", color = Type)
            Choices(listOf("CLEAN", "GLITCH"), if (settings.glitch) "GLITCH" else "CLEAN") {
                change(settings.copy(glitch = it == "GLITCH"))
            }
            if (sharing) HardKey("Show standby", true, Orange, show, Modifier.fillMaxWidth().height(56.dp)) {
                Print("SHOW STANDBY", color = Ink, size = 15, mono = false)
            }
        }
    }
}

@Composable
private fun Choices(labels: List<String>, current: String, select: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        labels.forEach { name ->
            val chosen = current == name
            HardKey(name, true, if (chosen) Ink else Paper, { select(name) },
                Modifier.weight(1f).height(52.dp).semantics { selected = chosen }) {
                Print(name, color = if (chosen) Cyan else Ink, size = 11, mono = false)
            }
        }
    }
}
