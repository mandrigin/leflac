package app.nogarbo.tx

import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.nogarbo.leflac.Speaker
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ConsoleTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()
    private val source = Input("example.source", "Example Player", 99871)
    private val sink = Speaker("Test receiver", "192.0.2.1", 7000)

    @Test fun launchIsOffAndCannotArmWithoutAPatch() {
        screen.onNodeWithText("OFF").assertIsDisplayed()
        screen.onNodeWithContentDescription("Transmit").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Input B, empty").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Input A, empty").performClick()
        screen.onNodeWithContentDescription("Filter apps").assertIsDisplayed()
        screen.onNodeWithContentDescription("Cancel").performClick()
        screen.onNodeWithText("OFF").assertIsDisplayed()
        assertEquals(Stage.OFF, TxService.status.value.stage)
    }

    @Test fun bufferSelectionIsIndependentOfArming() {
        screen.onNodeWithContentDescription("Buffer 80 milliseconds").assertIsSelected()
        screen.onNodeWithContentDescription("Buffer 160 milliseconds").performClick().assertIsSelected()
        screen.onNodeWithContentDescription("Buffer 240 milliseconds").performClick().assertIsSelected()
        screen.onNodeWithContentDescription("Transmit").assertIsNotEnabled()
        assertEquals(Stage.OFF, TxService.status.value.stage)
    }

    @Test fun previewNeedsConsentAndCanStopWithoutSpeaker() {
        var stopped = false
        render(Status())
        screen.onNodeWithContentDescription("Transmit").assertIsNotEnabled()
        screen.runOnUiThread {
            screen.activity.setContent {
                Console(Status(Stage.MONITOR, listOf(source)), listOf(source), null, "", false,
                    {}, {}, { stopped = true }, BufferDepth.SHORT, {}, Levels(), { _, _ -> })
            }
        }
        screen.onNodeWithContentDescription("Transmit").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Stop preview").performClick()
        screen.runOnIdle { assertEquals(true, stopped) }
    }

    @Test fun saverDimsShiftsAndWakesWithoutTriggeringTransmit() {
        val status = Status(Stage.LIVE, listOf(source), sink, listOf(0.5f))
        val activity = screen.activity
        val original = activity.window.attributes.screenBrightness
        screen.mainClock.autoAdvance = false
        try {
            screen.runOnUiThread {
                activity.setContent {
                    if (!activity.powerSavingDisplay(status, true)) Print("Awake")
                }
            }
            screen.mainClock.advanceTimeBy(31_000)
            val stop = screen.onNodeWithText("■   STOP")
            stop.assertIsDisplayed()
            screen.runOnUiThread {
                assertEquals(0.04f, activity.window.attributes.screenBrightness)
                assertEquals(true, TxService.dimmed)
            }
            val before = stop.fetchSemanticsNode().boundsInRoot
            screen.mainClock.advanceTimeBy(61_000)
            org.junit.Assert.assertNotEquals(before, stop.fetchSemanticsNode().boundsInRoot)
            screen.onNodeWithText("TAP TO WAKE").performTouchInput { click() }
            screen.mainClock.advanceTimeBy(100)
            screen.onNodeWithText("Awake").assertIsDisplayed()
            screen.runOnUiThread {
                assertEquals(original, activity.window.attributes.screenBrightness)
                assertEquals(false, TxService.dimmed)
                assertEquals(Stage.OFF, TxService.status.value.stage)
            }
        } finally {
            screen.mainClock.autoAdvance = true
        }
    }

    @Test fun tapDoesNotArmAndAccessibilityRequiresConfirmation() {
        var requests = 0
        render(Status(Stage.MONITOR, listOf(source)), start = { requests++ })
        val key = screen.onNodeWithContentDescription("Transmit")
        screen.onNodeWithText("HOLD  1 SEC").assertIsDisplayed()
        key.performTouchInput { click() }
        screen.runOnIdle { assertEquals(0, requests) }
        key.performSemanticsAction(SemanticsActions.OnClick)
        screen.onNodeWithText("Confirm transmission").assertIsDisplayed()
        screen.runOnIdle { assertEquals(0, requests) }
        screen.onNodeWithContentDescription("Start transmission").performClick()
        screen.runOnIdle { assertEquals(1, requests) }
    }

    @Test fun releasingEarlyResetsTheHoldWithoutSending() {
        var requests = 0
        render(Status(Stage.MONITOR, listOf(source)), start = { requests++ })
        val key = screen.onNodeWithContentDescription("Transmit")
        key.assertIsEnabled()
        screen.mainClock.autoAdvance = false
        try {
            key.performTouchInput { down(center) }
            screen.mainClock.advanceTimeBy(600)
            key.performTouchInput { up() }
            screen.mainClock.advanceTimeBy(1100)
        } finally {
            screen.mainClock.autoAdvance = true
        }
        screen.runOnIdle { assertEquals(0, requests) }
        screen.onNodeWithText("HOLD  1 SEC").assertIsDisplayed()
    }

    @Test fun liveFadersAdjustIndividuallyWithoutChangingTheRoute() {
        var volumes = Levels()
        val inputs = listOf(source, source.copy(uid = 99872, pkg = "example.second"))
        val status = Status(Stage.LIVE, inputs, sink, listOf(0.4f, 0.1f), startedMs = SystemClock.elapsedRealtime())
        screen.runOnUiThread {
            screen.activity.setContent {
                Console(status, inputs, sink, "", false, {}, {}, {}, status.depth, {}, status.levels,
                    { fader, next -> volumes = volumes.set(fader, next) })
            }
        }
        screen.onNodeWithContentDescription("Input A gain").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        screen.onNodeWithContentDescription("Input B gain").performSemanticsAction(SemanticsActions.SetProgress) { it(51f) }
        screen.onNodeWithContentDescription("Speaker volume").performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
        screen.runOnIdle { assertEquals(Levels(a = 0, b = 50, out = 40), volumes) }
        screen.onNodeWithContentDescription("Output, Test receiver").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Stop transmission").assertIsEnabled()
    }

    @Test fun aContinuousHoldArmsOnlyOnce() {
        var requests = 0
        render(Status(Stage.MONITOR, listOf(source)), start = { requests++ })
        val key = screen.onNodeWithContentDescription("Transmit")
        key.assertIsEnabled()
        screen.mainClock.autoAdvance = false
        try {
            key.performTouchInput { down(center) }
            screen.mainClock.advanceTimeBy(700)
            screen.runOnUiThread { assertEquals(0, requests) }
            screen.mainClock.advanceTimeBy(600)
            key.performTouchInput { up() }
        } finally {
            screen.mainClock.autoAdvance = true
        }
        screen.runOnIdle { assertEquals(1, requests) }
    }

    @Test fun liveLocksRoutingAndStopIsImmediate() {
        var stopped = 0
        render(Status(Stage.LIVE, listOf(source), sink, listOf(0.25f),
            startedMs = SystemClock.elapsedRealtime(), depth = BufferDepth.LONG), stop = { stopped++ })
        screen.onNodeWithContentDescription("Buffer 240 milliseconds").assertIsSelected().assertIsNotEnabled()
        screen.onNodeWithContentDescription("Speaker volume").assertIsEnabled()
        screen.onNodeWithContentDescription("Input A gain").assertIsEnabled()
        screen.onNodeWithContentDescription("Input B gain").assertIsNotEnabled()
        screen.onNodeWithText("ON AIR").assertIsDisplayed()
        screen.onNodeWithText("-12 dB").assertIsDisplayed()
        screen.onNodeWithContentDescription("Input A, Example Player").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Output, Test receiver").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Stop transmission").performClick()
        screen.runOnIdle { assertEquals(1, stopped) }
    }

    // Exercise the instrument alone. A test must never start a real projection
    // or connect to a receiver, even when run on a paired phone.
    private fun render(status: Status, start: () -> Unit = {}, stop: () -> Unit = {}) {
        screen.runOnUiThread {
            screen.activity.setContent {
                Console(status, listOf(source), sink, "", false, {}, start, stop, status.depth, {}, status.levels, { _, _ -> })
            }
        }
    }
}
