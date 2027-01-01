package app.nogarbo.tx

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.nogarbo.leflac.Speaker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BluetoothRoutingTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()
    private val bt = Speaker("Headset", "", 0, "A2DP", 67)
    private val air = Speaker("Studio", "192.0.2.13", 7000)

    @Test fun selectBluetoothAndAirPlayAndDisableAnotherBluetoothDevice() {
        val other = bt.copy(name = "Another headset", bluetoothId = 68)
        var rooms = emptyList<Speaker>()
        var levels = Levels()
        screen.runOnUiThread {
            screen.activity.setContent {
                RoomSelector(listOf(bt, air, other), false, emptyList(), Levels(), {}) { next, mix ->
                    rooms = next
                    levels = mix
                }
            }
        }
        screen.onNodeWithText("Headset").performClick()
        screen.onNodeWithText("Another headset").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Bluetooth 25 milliseconds earlier").assertDoesNotExist()
        screen.onNodeWithText("Studio").performClick()
        screen.onNodeWithContentDescription("Bluetooth 25 milliseconds earlier").performClick()
        screen.onNodeWithText("-25 ms").assertIsDisplayed()
        screen.onNodeWithContentDescription("Apply output").performClick()
        screen.runOnIdle {
            assertEquals(listOf(bt, air), rooms)
            assertEquals(-25, levels.bluetoothOffsetMs)
            assertEquals(Stage.OFF, TxService.status.value.stage)
        }
    }

    @Test fun liveTimingIsIndependentOfVolumeAndStopRemainsAccessible() {
        val status = Status(Stage.LIVE, speakers = listOf(bt, air))
        var correction = 0
        var stopped = false
        screen.runOnUiThread {
            screen.activity.setContent {
                RoomMixer(status, close = {}, trim = { _, _ -> fail() }, master = { fail() },
                    stop = { stopped = true }, offset = { correction = it })
            }
        }
        screen.onNodeWithContentDescription("Bluetooth 25 milliseconds later").performClick()
        screen.runOnIdle { assertEquals(25, correction) }
        screen.onNodeWithContentDescription("Reset Bluetooth timing").performClick()
        screen.onNodeWithContentDescription("Stop transmission").performClick()
        screen.runOnIdle {
            assertEquals(0, correction)
            assertTrue(stopped)
        }
    }

    @Test fun staleBluetoothPortCannotReadPcmOrFallBackToAnotherOutput() = runBlocking {
        var released = false
        val input = object : PlaybackInputs {
            override fun start(inputs: List<Input>) = 44_100
            override fun read(index: Int, pcm: ShortArray, offset: Int, count: Int): Int =
                error("Should not read any PCM")
            override fun release() { released = true }
        }
        val relay = PlaybackRelay(input, screen.activity.applicationContext)
        try {
            relay.run(listOf(Input("test", "Direct", 19600, direct = true)),
                bt.copy(model = "absent port", bluetoothId = Int.MAX_VALUE),
                BufferDepth.SHORT, {}, { Levels() }) { _, _, _ -> fail("Unexpected output") }
            fail("Expected a missing device")
        } catch (failure: IllegalStateException) {
            assertEquals("Bluetooth device disconnected", failure.message)
        }
        assertTrue(released)
    }
}
