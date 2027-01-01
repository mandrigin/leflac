package app.nogarbo.tx

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.nogarbo.leflac.Speaker
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NightPanelTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()
    private val fake = Status(
        Stage.LIVE, listOf(Input("test.music", "LF-1 OFF", 11222), Input("test.radio", "Radio", 11223)),
        listOf("Studio", "Kitchen", "A very long receiver name", "Bedroom").mapIndexed { i, name ->
            Speaker(name, "192.0.2.${i+1}", 7000)
        }, listOf(.34f, .13f), startedMs = SystemClock.elapsedRealtime() - 195000,
        levels = Levels(85, 60, 35, listOf(100, 70, 20, 0))
    )

    private fun record(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screens") != "1") return
        val test = InstrumentationRegistry.getInstrumentation()
        screen.waitForIdle()
        // Wait for the activity transition on the system compositor.
        SystemClock.sleep(650)
        val image = test.uiAutomation.takeScreenshot()
        test.targetContext.cacheDir.resolve("$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
    }

    @Test fun showFromIdleCannotStartCapture() {
        screen.onNodeWithContentDescription("Standby settings").performClick()
        screen.onNodeWithContentDescription("Show standby").performScrollTo().assertIsDisplayed()
        record("displaySettings")
        screen.onNodeWithContentDescription("Show standby").performClick()
        screen.onNodeWithContentDescription("Idle. Output off.").assertIsDisplayed()
        screen.onNodeWithText("■   STOP").assertDoesNotExist()
        screen.onNodeWithText("TAP TO WAKE").performTouchInput { click() }
        screen.onNodeWithText("OFF").assertIsDisplayed()
        assertEquals(Stage.OFF, TxService.status.value.stage)
    }

    @Test fun orbitShowsOnlyActiveRoomsAndStopsWithoutWaking() {
        var stop = false
        val status = fake.copy(speakers = fake.speakers.take(2))
        screen.runOnUiThread {
            screen.activity.setContent {
                NightPanel(status, NightSettings(Face.ORBIT), wake = { error("Stop leaked into wake") }) { stop = true }
            }
        }
        screen.onNodeWithContentDescription("Kitchen 25 percent", substring = true).assertIsDisplayed()
        record("nightOrbit")
        screen.onNodeWithText("■   STOP").performTouchInput { click() }
        screen.runOnIdle { assertEquals(true, stop) }
    }

    @Test fun fourRoomTapeDisplaysMutedRoom() {
        screen.runOnUiThread {
            screen.activity.setContent { NightPanel(fake, NightSettings(Face.TAPE), {}, {}) }
        }
        screen.onNodeWithContentDescription("Bedroom 0 percent", substring = true).assertIsDisplayed()
        screen.onNodeWithText("■   STOP").assertIsDisplayed()
        record("nightTape")
    }

    @Test fun previewDoesNotClaimToBeTransmitting() {
        screen.runOnUiThread {
            screen.activity.setContent { NightPanel(fake.copy(stage = Stage.MONITOR), NightSettings(Face.RELAY), {}, {}) }
        }
        screen.onNodeWithContentDescription("Output off.", substring = true).assertIsDisplayed()
        screen.onNodeWithContentDescription("Kitchen", substring = true).assertDoesNotExist()
        record("nightPreview")
    }
}
