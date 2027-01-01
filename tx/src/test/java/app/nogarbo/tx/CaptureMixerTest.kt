package app.nogarbo.tx

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CaptureMixerTest {
    @Test fun oftenSelectedInputsComeFirstWithoutReadingPhoneUsage() {
        val deck = Input("app.nogarbo.leflac.offline", "LF-1 OFF", 10)
        val radio = Input("radio", "Radio", 11)
        val podcast = Input("podcast", "Podcast", 12)
        val available = listOf(deck, podcast, radio)
        assertEquals(listOf(radio, podcast, deck), available.sortedWith(inputOrder(mapOf("radio" to 8, "podcast" to 2))))
        assertEquals(available, available.sortedWith(inputOrder(emptyMap<String, Int>())))
    }

    @Test fun requireOneOrTwoDifferentAppsAndRejectSelf() {
        val a = Input("one", "One", 10101)
        val b = Input("two", "Two", 10102)
        val tx = 10103
        assertFalse(validSelection(emptyList(), tx))
        assertTrue(validSelection(listOf(a), tx))
        assertTrue(validSelection(listOf(a, b), tx))
        assertFalse(validSelection(listOf(a, b), b.uid))
        assertFalse(validSelection(listOf(a, b.copy(uid = a.uid)), tx))
        assertFalse(validSelection(listOf(a, a.copy(uid = b.uid)), tx))
        assertFalse(validSelection(listOf(a.copy(pkg = "")), tx))
        assertFalse(validSelection(listOf(a.copy(uid = 0)), tx))
        assertFalse(validSelection(listOf(a, b, Input("three", "Three", 10104)), tx))
    }

    @Test fun delayUsesAcceptedStereoFramesAtBothCaptureRates() {
        for (rate in listOf(44_100, 48_000)) {
            for (depth in BufferDepth.entries) {
                val target = depth.ms * rate / 1000 * 4L
                assertTrue(target < rate / 4 * 4)
                val mixer = CaptureMixer(1, rate)
                fun feed(short: Boolean) = mixer.transfer({ _, _, _, n -> n }) { _, _, n ->
                    if (short) n - 4 else n
                }
                repeat(depth.ms / 10 - 1) { assertTrue(feed(false)) }
                assertFalse(feed(true))
                assertEquals(target - 4, mixer.bytesSent)
                assertFalse(depth.ready(rate, mixer.bytesSent))
                assertTrue(feed(false))
                assertEquals(target, mixer.bytesSent)
                assertTrue(depth.ready(rate, mixer.bytesSent))
            }
        }
    }

    @Test fun soloIsBitExactAcrossBackpressureAndShortReads() {
        val mixer = CaptureMixer(1, 44_100)
        val expected = ShortArray(882) { (it * 101).toShort() }
        val captured = ByteBuffer.allocate(1764).order(ByteOrder.nativeOrder())
        var reads = 0
        var writes = 0
        fun read(index: Int, pcm: ShortArray, offset: Int, count: Int): Int {
            assertEquals(0, index)
            reads++
            val got = if (reads == 1) 124 else count
            expected.copyInto(pcm, offset, offset, offset + got)
            return got
        }
        fun write(pcm: ByteBuffer, offset: Int, bytes: Int): Int {
            assertTrue(pcm.isDirect)
            assertEquals(captured.position(), offset)
            assertEquals(captured.remaining(), bytes)
            val written = when (writes++) { 0 -> 0; 1 -> 144; else -> bytes }
            repeat(written) { captured.put(pcm[offset + it]) }
            return written
        }
        repeat(3) { assertFalse(mixer.transfer(::read, ::write)) }
        assertTrue(mixer.transfer(::read, ::write))
        assertEquals(2, reads)
        assertEquals(3, writes)
        assertEquals(1764L, mixer.bytesSent)
        captured.flip()
        expected.forEach { assertEquals(it, captured.short) }
    }

    @Test fun twoInputsRetainChannelOrderAndSeparatePeakMeters() {
        val mixer = CaptureMixer(2, 48_000)
        val left = shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE)
        val right = shortArrayOf(-8192, 16384)
        val reads = IntArray(2)
        val read = { index: Int, pcm: ShortArray, offset: Int, count: Int ->
            val wait = ++reads[index] == 1 && index == 1
            val samples = if (index == 0) left else right
            if (wait) 0 else {
                repeat(count) { pcm[offset + it] = samples[it % 2] }
                count
            }
        }
        assertFalse(mixer.transfer(read) { _, _, _ -> error("second app still filling") })
        assertTrue(mixer.transfer(read) { buffer, offset, bytes ->
            assertEquals(0, offset)
            assertEquals(1920, bytes)
            repeat(480) {
                assertEquals(-20480, buffer.getShort(it * 4).toInt())
                assertEquals(24575, buffer.getShort(it * 4 + 2).toInt())
            }
            bytes
        })
        assertArrayEquals(intArrayOf(1, 2), reads)
        assertEquals(listOf(1f, 0.5f), mixer.takePeaks())
        assertEquals(listOf(0f, 0f), mixer.takePeaks())
    }

    @Test fun independentInputGainsMeterAfterGainAndKeepDualHeadroom() {
        val mixer = CaptureMixer(2, 48_000)
        val read = { index: Int, pcm: ShortArray, _: Int, count: Int ->
            pcm.fill(if (index == 0) 16384 else -8192)
            count
        }
        mixer.levels = Levels(a = 25, b = 50)
        mixer.transfer(read) { data, _, n ->
            // Equal and opposite scaled signals cancel at the output.
            repeat(n / 2) { assertEquals(0, data.getShort(it * 2).toInt()) }
            n
        }
        assertEquals(listOf(0.125f, 0.125f), mixer.takePeaks())
        mixer.levels = mixer.levels.set(Fader.A, 0)
        mixer.transfer(read) { data, _, n ->
            // Muting A never raises B's gain. Each retains its fixed headroom.
            repeat(n / 2) { assertEquals(-2048, data.getShort(it * 2).toInt()) }
            n
        }
        assertEquals(listOf(0f, 0.125f), mixer.takePeaks())
        mixer.levels = mixer.levels.set(Fader.B, 0)
        mixer.transfer(read) { data, _, n ->
            repeat(n / 2) { assertEquals(0, data.getShort(it * 2).toInt()) }
            n
        }
        assertEquals(listOf(0f, 0f), mixer.takePeaks())
    }

    @Test fun changingSpeakerSetpointDoesNotScalePcmAndNewSessionsReset() {
        val mixer = CaptureMixer(1, 44_100)
        assertEquals(25, mixer.levels.out)
        mixer.levels = mixer.levels.set(Fader.OUT, 130)
        assertEquals(100, mixer.levels.out)
        mixer.levels = mixer.levels.set(Fader.OUT, -8)
        assertEquals(0, mixer.levels.out)
        mixer.transfer({ _, pcm, _, count -> pcm.fill(Short.MIN_VALUE); count }) { data, _, n ->
            assertEquals(Short.MIN_VALUE, data.getShort(0))
            n
        }
        assertEquals(listOf(1f), mixer.takePeaks())
        assertEquals(25, Levels().out)
    }

    @Test fun gainRampsApplyIdenticalScalingToBothChannels() {
        val mixer = CaptureMixer(1, 48_000)
        val read = { _: Int, pcm: ShortArray, _: Int, n: Int -> pcm.fill(20000); n }
        mixer.transfer(read) { _, _, n -> n }
        mixer.levels = mixer.levels.set(Fader.A, 50)
        mixer.transfer(read) { data, _, n ->
            assertEquals(20000, data.getShort(0).toInt())
            assertEquals(15000, data.getShort(120 * 4).toInt())
            assertEquals(10000, data.getShort(240 * 4).toInt())
            repeat(n / 4) { assertEquals(data.getShort(it * 4), data.getShort(it * 4 + 2)) }
            n
        }
    }

    @Test fun stereoSilenceDoesNotReplayAPriorSignal() {
        val mixer = CaptureMixer(1, 44_100)
        mixer.transfer({ _, pcm, _, count -> pcm.fill(1234); count }) { _, _, n -> n }
        mixer.takePeaks()
        mixer.transfer({ _, pcm, _, count -> pcm.fill(0); count }) { pcm, _, n ->
            repeat(n) { assertEquals(0, pcm[it].toInt()) }
            n
        }
        assertEquals(listOf(0f), mixer.takePeaks())
    }

    @Test fun readOrTransportErrorsAbortInsteadOfReplayingAudio() {
        for (failure in listOf(-6, 1, 1000)) {
            assertThrows(IllegalStateException::class.java) {
                CaptureMixer(1, 44_100).transfer({ _, _, _, _ -> failure }) { _, _, _ -> throw AssertionError("unexpected output") }
            }
        }
        for (failure in listOf(-1, 2, 2048)) {
            assertThrows(IllegalStateException::class.java) {
                CaptureMixer(1, 44_100).transfer({ _, _, _, n -> n }) { _, _, _ -> failure }
            }
        }
    }

    @Test fun silenceStopsAfterOneMinuteAndOnlyRealSignalResetsTheTimer() {
        val guard = CaptureWatchdog(100)
        assertTrue(guard.check(110, 100, listOf(0f)).isEmpty())
        assertTrue(guard.check(5_100, 200, listOf(0f)).contains("No signal"))
        assertTrue(guard.check(60_099, 300, listOf(0f, 0.4f)).isEmpty())
        guard.check(120_098, 400, listOf(0.00001f))
        assertThrows(IllegalStateException::class.java) { guard.check(120_099, 500, listOf(0f)) }
    }

    @Test fun noWritesStopsBeforeSilenceTimeout() {
        val guard = CaptureWatchdog(100)
        guard.check(200, 4, listOf(1f))
        guard.check(3_199, 4, listOf(1f))
        assertThrows(IllegalStateException::class.java) { guard.check(3_200, 4, listOf(1f)) }
    }
}
