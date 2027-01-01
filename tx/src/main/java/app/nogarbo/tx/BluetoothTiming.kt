package app.nogarbo.tx

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun BluetoothTiming(value: Int, set: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(51.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HardKey("Bluetooth 25 milliseconds earlier", value > -500, Paper,
                { set((value - 25).coerceAtLeast(-500)) }, Modifier.width(52.dp).fillMaxHeight()) {
                Print("−", size = 20)
            }
            HardKey("Reset Bluetooth timing", true, Ink, { set(0) }, Modifier.weight(1f).fillMaxHeight()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Print("BT  /  OFFSET", color = Cyan, size = 10)
                    Print(if (value > 0) "+$value ms" else "$value ms", color = Paper, size = 14)
                }
            }
            HardKey("Bluetooth 25 milliseconds later", value < 500, Paper,
                { set((value + 25).coerceAtMost(500)) }, Modifier.width(52.dp).fillMaxHeight()) {
                Print("+", size = 20)
            }
        }
        Print("− earlier  /  + later  /  tap value to reset", color = Type, size = 10, lines = 2)
    }
}
