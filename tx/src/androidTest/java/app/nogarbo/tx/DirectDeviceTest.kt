package app.nogarbo.tx

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.EAGAIN
import androidx.test.platform.app.InstrumentationRegistry
import app.nogarbo.direct.PcmPort
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in disposable emulator with OFF's synthetic car queue already prepared. */
class DirectDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun command(cmd: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(cmd))
            .bufferedReader().use { it.readText() }

    /** Start a synthetic 96 kHz tone in OFF and the host's single-room receiver first. */
    @Test fun highRateDeckThroughNativeSender() = kotlinx.coroutines.runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("directReceiver") == "true")
        check(command("getprop ro.kernel.qemu").trim() == "1")
        check(command("dumpsys media_session").contains("description=Direct 96 Test"))
        var format = ""
        val source = DirectInputs(context, null, { true }, { it.close() }, { format = it })
        val input = Input(PcmPort.DECK, "Direct", 10001, true)
        var level = Levels(out = 20)
        var elapsed = 0L
        try {
            PlaybackRelay(source).run(listOf(input), app.nogarbo.leflac.Speaker("Fixture", "10.0.2.2", 17420),
                BufferDepth.LONG, {}, { level }) { start, _, _ ->
                elapsed = SystemClock.elapsedRealtime() - start
                if (elapsed > 3000) level = Levels(out = 25)
                else if (elapsed > 1500) level = Levels(out = 15)
                check(elapsed < 45000)
            }
            fail("Expected receiver hangup")
        } catch (e: IllegalStateException) {
            assertEquals("Speaker disconnected", e.message)
        }
        assertTrue(format, format.contains("96.0 kHz"))
        assertTrue(elapsed > 30000)
    }

    @Test fun bothBayOrdersMixTheDeckAndAnIndependentInput() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("directFixture") == "true")
        check(command("getprop ro.kernel.qemu").trim() == "1")
        val deck = Input(PcmPort.DECK, "LF-1 Direct", 10001, true)
        val other = Input("fixture", "Fixture", 10002)
        for (inputs in listOf(listOf(deck, other), listOf(other, deck))) {
            val synthetic = object : PlaybackInputs {
                override fun start(inputs: List<Input>): Int {
                    assertEquals(listOf(other), inputs)
                    return 48000
                }
                override fun read(index: Int, pcm: ShortArray, offset: Int, count: Int): Int {
                    assertEquals(0, index)
                    pcm.fill(12000, offset, offset + count)
                    return count
                }
                override fun release() {}
            }
            var format = ""
            val source = DirectInputs(context, synthetic, { true }, { it.close() }, { format = it })
            try {
                val mixer = CaptureMixer(2, source.start(inputs))
                command("cmd media_session dispatch play")
                val limit = SystemClock.elapsedRealtime() + 3500
                var both = 0
                while (both < 25 && SystemClock.elapsedRealtime() < limit) {
                    if (!mixer.transfer(source::read) { buffer, _, bytes ->
                        var low = false
                        var high = false
                        for (i in 0 until bytes step 2) {
                            val sample = buffer.getShort(i).toInt()
                            if (sample in 3500..5900) low = true
                            if (sample in 6100..8500) high = true
                        }
                        if (high && low) both++
                        bytes
                    }) SystemClock.sleep(3)
                }
                assertTrue(format, format.isNotEmpty())
                assertEquals(25, both)
            } finally {
                source.release()
                SystemClock.sleep(400)
            }
        }
    }

    @Test fun virtualDeckPlaysWithoutProjectionAndPausesOnDisconnect() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("directFixture") == "true")
        check(command("getprop ro.kernel.qemu").trim() == "1")
        assertTrue(PcmPort.available(context))
        assertFalse(command("dumpsys media_projection").contains(context.packageName))
        val packet = PcmPort.packet()
        for (mix in listOf(false, true)) {
            val link = requireNotNull(context.contentResolver.openFileDescriptor(PcmPort.uri(true, mix), "r"))
            link.use {
                command("cmd media_session dispatch play")
                val deck = DeckConverter(44100)
                val pcm = ShortArray(882)
                val limit = SystemClock.elapsedRealtime() + 4500
                var heard = 0
                while (heard < 40 && SystemClock.elapsedRealtime() < limit) {
                    packet.clear()
                    val n = try { Os.read(it.fileDescriptor, packet) }
                    catch (e: ErrnoException) {
                        if (e.errno != EAGAIN) throw e
                        SystemClock.sleep(5)
                        continue
                    }
                    check(n > PcmPort.HEADER) { "Deck link ended" }
                    packet.flip()
                    deck.accept(packet)
                    while (deck.available() >= 441) {
                        assertEquals(pcm.size, deck.pull(pcm, 0, pcm.size))
                        if (pcm.any { sample -> sample.toInt() != 0 }) heard++
                    }
                }
                assertEquals("Expected 400 ms of synthetic audio", 40, minOf(40, heard))
            }
            SystemClock.sleep(650)
            val state = command("dumpsys media_session").substringAfter("package=" + PcmPort.DECK)
                .substringAfter("state=PlaybackState").take(100)
            assertTrue(state, state.contains("PAUSED"))
        }
    }
}
