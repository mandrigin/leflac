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
    private val pair = listOf(sink, Speaker("Kitchen", "192.0.2.2", 7000))

    @Test fun multiSelectRequiresApplyAndKeepsTheRoomOrderAfterDiscoveryChanges() {
        var result: List<Speaker> = emptyList()
        var levels = Levels()
        val found = androidx.compose.runtime.mutableStateOf(pair)
        screen.runOnUiThread {
            screen.activity.setContent {
                RoomSelector(found.value, false, emptyList(), Levels(), {}) { rooms, mix ->
                    result = rooms
                    levels = mix
                }
            }
        }
        screen.onNodeWithText("Kitchen").performClick()
        screen.onNodeWithText("Test receiver").performClick()
        screen.onNodeWithContentDescription("Kitchen trim")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(50f) }
        screen.runOnIdle {
            assertEquals(0, result.size)
            found.value = pair.take(1)
        }
        screen.onNodeWithContentDescription("Apply output").assertIsNotEnabled()
        screen.runOnIdle { found.value = pair.reversed() }
        screen.onNodeWithContentDescription("Apply output").performClick()
        screen.runOnIdle {
            assertEquals(pair.reversed(), result)
            assertEquals(13, levels.volume(0))
            assertEquals(25, levels.volume(1))
            assertEquals(Stage.OFF, TxService.status.value.stage)
        }
    }

    @Test fun liveMixerAllowsIndependentLevelsAndImmediateStopWithoutDiscoveryOrRepatch() {
        val live = Status(Stage.LIVE, listOf(source), pair)
        var mixer = ""
        var stopped = false
        var levels = live.levels
        screen.runOnUiThread {
            screen.activity.setContent {
                Console(live, live.inputs, pair, "", false, { mixer = it }, {}, {}, live.depth, {},
                    levels, { _, _ -> })
            }
        }
        screen.onNodeWithContentDescription("Master volume").assertIsEnabled()
        screen.onNodeWithContentDescription("Output, Test receiver + Kitchen").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Output mix").performClick()
        screen.runOnUiThread {
            assertEquals("MIX", mixer)
            screen.activity.setContent {
                RoomMixer(live, close = {}, trim = { index, value -> levels = levels.setTrim(index, value) },
                    master = { levels = levels.set(Fader.OUT, it) }, stop = { stopped = true })
            }
        }
        screen.onNodeWithContentDescription("Apply output").assertDoesNotExist()
        screen.onNodeWithContentDescription("Master volume")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
        screen.onNodeWithContentDescription("Kitchen trim")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        screen.onNodeWithContentDescription("Stop transmission").performClick()
        screen.runOnIdle {
            assertEquals(40, levels.volume(0))
            assertEquals(0, levels.volume(1))
            assertEquals(true, stopped)
            assertEquals(Stage.OFF, TxService.status.value.stage)
        }
    }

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
                Console(Status(Stage.MONITOR, listOf(source)), listOf(source), emptyList(), "", false,
                    {}, {}, { stopped = true }, BufferDepth.SHORT, {}, Levels(), { _, _ -> })
            }
        }
        screen.onNodeWithContentDescription("Transmit").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Stop preview").performClick()
        screen.runOnIdle { assertEquals(true, stopped) }
    }

    @Test fun saverDimsShiftsAndWakesWithoutTriggeringTransmit() {
        val status = Status(Stage.LIVE, listOf(source), listOf(sink), listOf(0.5f))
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
        val status = Status(Stage.LIVE, inputs, listOf(sink), listOf(0.4f, 0.1f), startedMs = SystemClock.elapsedRealtime())
        screen.runOnUiThread {
            screen.activity.setContent {
                Console(status, inputs, listOf(sink), "", false, {}, {}, {}, status.depth, {}, status.levels,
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
        render(Status(Stage.LIVE, listOf(source), listOf(sink), listOf(0.25f),
            startedMs = SystemClock.elapsedRealtime(), depth = BufferDepth.LONG), stop = { stopped++ })
        screen.onNodeWithContentDescription("Buffer 240 milliseconds").assertIsSelected().assertIsNotEnabled()
        screen.onNodeWithContentDescription("Speaker volume").assertIsEnabled()
        screen.onNodeWithContentDescription("Input A gain").assertIsEnabled()
        screen.onNodeWithContentDescription("Input B gain").assertIsNotEnabled()
        screen.onAllNodesWithText("ON AIR").assertCountEquals(1)
        screen.onNodeWithText("Stop to edit routing").assertIsDisplayed()
        screen.onNodeWithContentDescription("Routing covered", substring = true).performTouchInput { click() }
        screen.runOnIdle { assertEquals(0, stopped) }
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
                Console(status, listOf(source), listOf(sink), "", false, {}, start, stop, status.depth, {}, status.levels, { _, _ -> })
            }
        }
    }
}
