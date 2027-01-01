package app.nogarbo.tx

import android.os.SystemClock.elapsedRealtime
import androidx.test.platform.app.InstrumentationRegistry
import app.nogarbo.leflac.Speaker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RelayTest {
    private val inputs = listOf(Input("a", "A", 10101), Input("b", "B", 10102))
    private val rooms = listOf(Speaker("A", "10.0.2.2", 17420), Speaker("B", "10.0.2.2", 17430))

    // Synthetic stereo test pulses paced by elapsed time. No projection,
    // device audio, real receiver or permission grants.
    private class Pulses : PlaybackInputs {
        var released = false
        var start = 0L
        val position = LongArray(2)
        override fun start(inputs: List<Input>): Int {
            start = elapsedRealtime()
            return 48000
        }

        override fun read(index: Int, pcm: ShortArray, offset: Int, count: Int): Int {
            val available = (elapsedRealtime() - start) * 96 - position[index]
            val n = minOf(count, available.toInt())
            for (i in 0 until n) {
                val value = if ((position[index] + i) % 192 < 96) 8000 else -8000
                pcm[offset + i] = (value / (index + 1)).toShort()
            }
            position[index] += n
            return n
        }

        override fun release() { released = true }
    }

    @Test fun previewMeasuresBothInputsThenReleasesOnRepatch() = runBlocking {
        val source = Pulses()
        var patch = Status(Stage.OPENING, inputs)
        PlaybackRelay(source).preview(inputs, {}, { patch }) { peaks, _ ->
            if (peaks[0] > 0f) {
                assertEquals(peaks[0], peaks[1] * 2f)
                patch = Status(Stage.OPENING, inputs.take(1))
            } else patch = patch.copy(stage = Stage.MONITOR)
        }
        assertTrue(source.released)
        assertEquals(1, patch.inputs.size)
    }

    @Test fun sendsMixedPcmAndReleasesOnDisconnect() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("airplayFixture") == "true")
        val source = Pulses()
        var level = Levels(a = 40, b = 85, out = 35)
        var duration = 0L
        try {
            PlaybackRelay(source).run(inputs, Speaker("Fixture", "10.0.2.2", 17420),
                BufferDepth.LONG, {}, { level }) { start, _, _ ->
                duration = elapsedRealtime() - start
                if (duration > 3000) level = Levels(a = 80, b = 0)
                else if (duration > 1500) level = level.copy(out = 15)
                check(duration < 45_000)
            }
            fail("Expected receiver hangup")
        } catch (failure: IllegalStateException) {
            assertEquals("Speaker disconnected", failure.message)
        }
        assertTrue(source.released)
        assertTrue(duration > 30_000)
    }

    // Run via scripts/check_tx_multiroom.sh. The two real loopback peers
    // validate the mix, group clock and receiver-specific RTSP messages.
    @Test fun delayedRoomJoinsAtFrameZeroAndLossStopsTheGroup() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("groupFixture") == "true")
        val source = Pulses()
        val initial = Levels(a = 40, b = 85, out = 40, trims = listOf(100, 50))
        val muted = initial.copy(trims = listOf(100, 0))
        val final = Levels(a = 80, b = 0, out = 30, trims = listOf(50, 100))
        var level = initial
        val connecting = elapsedRealtime()
        var duration = 0L
        try {
            PlaybackRelay(source).run(inputs, rooms, BufferDepth.MEDIUM, {}, { level }) { start, _, _ ->
                duration = elapsedRealtime() - start
                level = when {
                    duration >= 4000 -> final
                    duration >= 2000 -> muted
                    else -> initial
                }
                check(duration < 20_000) { "Group continued after losing B" }
            }
            fail("Expected group to stop")
        } catch (failure: IllegalStateException) {
            assertEquals("Speaker disconnected · B", failure.message)
        }
        assertTrue("Capture started before the delayed room paired", source.start - connecting >= 700)
        assertTrue("Unexpected stream duration $duration", duration in 11_000L..15_000L)
        assertTrue(source.released)
    }

    @Test fun failedRoomPairingNeverStartsCapture() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("groupFixture") == "true")
        val source = Pulses()
        try {
            PlaybackRelay(source).run(inputs, rooms, BufferDepth.SHORT, {}, { Levels() }) { _, _, _ ->
                fail("Capture started on an incomplete group")
            }
            fail("Expected room B to refuse pairing")
        } catch (failure: IllegalStateException) {
            assertEquals("AirPlay connection failed · B", failure.message)
        }
        assertEquals(0L, source.start)
        assertTrue(source.released)
    }
}
