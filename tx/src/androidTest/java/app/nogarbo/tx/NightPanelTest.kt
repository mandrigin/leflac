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

    @Test fun idleHasNoSharingScreen() {
        screen.onNodeWithContentDescription("Standby settings").performClick()
        screen.onNodeWithContentDescription("Show standby").assertDoesNotExist()
        screen.onNodeWithText("MOTION").assertIsDisplayed()
        record("displaySettings")
        screen.onNodeWithContentDescription("Done").performClick()
        screen.onNodeWithText("OFF").assertIsDisplayed()
        assertEquals(Stage.OFF, TxService.status.value.stage)
    }

    @Test fun switchingToDirectReleasesStandbyAndScreenFlag() {
        val a = screen.activity
        val current = androidx.compose.runtime.mutableStateOf(fake)
        val brightness = a.window.attributes.screenBrightness
        val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        screen.mainClock.autoAdvance = false
        try {
            screen.runOnUiThread {
                a.setContent { if (!a.powerSavingDisplay(current.value, true)) Print("Console visible") }
            }
            screen.mainClock.advanceTimeBy(31_000)
            screen.onNodeWithText("TAP TO WAKE").assertIsDisplayed()
            screen.runOnUiThread {
                assertEquals(flag, a.window.attributes.flags and flag)
                current.value = fake.copy(inputs = listOf(fake.inputs.first().copy(direct = true)))
            }
            screen.mainClock.advanceTimeBy(32_000)
            screen.onNodeWithText("Console visible").assertIsDisplayed()
            screen.onNodeWithText("TAP TO WAKE").assertDoesNotExist()
            screen.runOnUiThread {
                assertEquals(0, a.window.attributes.flags and flag)
                assertEquals(brightness, a.window.attributes.screenBrightness)
                assertEquals(false, TxService.dimmed)
            }
        } finally { screen.mainClock.autoAdvance = true }
    }

    @Test fun orbitalConsoleShowsOneStopCoverAndExposesTheFaders() {
        val state = androidx.compose.runtime.mutableStateOf(fake.copy(
            inputs = listOf(fake.inputs[0].copy(label = "LF-1 Direct", direct = true), fake.inputs[1]),
            pcm = "F32 · 96.0 kHz", speakers = fake.speakers.take(2),
            startedMs = SystemClock.elapsedRealtime() - 48_000
        ))
        screen.runOnUiThread {
            screen.activity.setContent {
                val s = state.value
                Console(s, s.inputs, s.speakers, "", false, {}, {}, {}, BufferDepth.MEDIUM, {}, s.levels, { _, _ -> })
            }
        }
        screen.onAllNodesWithText("ON AIR").assertCountEquals(1)
        screen.onNodeWithContentDescription("Output mix").assertIsEnabled()
        screen.onNodeWithContentDescription("Input A gain").assertIsEnabled()
        record("orbitalLive")
        screen.runOnUiThread { state.value = state.value.copy(stage = Stage.MONITOR) }
        screen.onNodeWithContentDescription("Routing covered", substring = true).assertDoesNotExist()
        screen.onNodeWithContentDescription("Buffer 160 milliseconds").assertIsEnabled()
        record("orbitalPreview")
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
