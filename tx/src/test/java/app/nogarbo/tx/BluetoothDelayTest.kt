package app.nogarbo.tx

import app.nogarbo.leflac.Speaker
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class BluetoothDelayTest {
    private val bt = Speaker("Headphones", "", 0, "A2DP", 9)
    private val air = List(4) { Speaker("Room $it", "192.0.2.${it + 1}", 7000) }

    @Test fun oneBluetoothSlotMayAppearAnywhereAlongsideThreeAirPlayRooms() {
        assertTrue(validRooms(listOf(bt)))
        assertTrue(validRooms(air))
        assertTrue(validRooms(listOf(bt) + air.take(3)))
        assertTrue(validRooms(air.take(2) + bt))
        assertFalse(validRooms(air + bt))
        assertFalse(validRooms(listOf(bt, bt.copy(bluetoothId = 10))))
        assertFalse(validRooms(listOf(bt.copy(bluetoothId = 0))))
        assertFalse(validRooms(listOf(bt.copy(host = "192.0.2.1", port = 7000))))
    }

    @Test fun calibrationAndTrimFollowOnlyTheSameConnectedDevice() {
        val levels = Levels(out = 15, trims = listOf(0, 70), bluetoothOffsetMs = -125)
        val previous = listOf(bt, air[0])
        val swapped = levels.route(previous, previous.reversed())
        assertEquals(0, swapped.volume(1))
        assertEquals(11, swapped.volume(0))
        assertEquals(-125, swapped.bluetoothOffsetMs)
        val changed = levels.route(previous, listOf(bt.copy(bluetoothId = 11), air[0]))
        assertEquals(0, changed.bluetoothOffsetMs)
        assertEquals(15, changed.volume(0))
    }

    @Test fun directPlusOneCapturedAppAllowedWithoutDuplicatingAUid() {
        val direct = Input("deck", "Direct", 19600, direct = true)
        val captured = Input("other", "Other", 19601)
        assertTrue(validSelection(listOf(direct, captured), 19602))
        assertTrue(validSelection(listOf(captured, direct), 19602))
        assertFalse(validSelection(listOf(direct, captured.copy(direct = true)), 19602))
        assertFalse(validSelection(listOf(direct, captured.copy(uid = direct.uid)), 19602))
    }

    @Test fun startsOnAirPlayClockWithWarmUpCodecDelayAndCorrectionIncluded() {
        for (rate in listOf(44_100, 48_000)) {
            assertEquals(rate, bluetoothLeadFrames(rate, 400_000_000, 100_000_000, 0))
            assertEquals(rate / 2, bluetoothLeadFrames(rate, 400_000_000, 100_000_000, -500))
            assertEquals(rate * 3 / 2, bluetoothLeadFrames(rate, 400_000_000, 100_000_000, 500))
            assertEquals(-rate / 10, bluetoothLeadFrames(rate, 500_000_000, 600_000_000, -500))
        }
    }

    @Test fun nativeShortWritesAndBluetoothBackpressureCannotDuplicateStereoBytes() {
        val delay = BluetoothDelay(48_000)
        val raw = ByteArray(97_920) { (it * 13 + 7).toByte() }
        val pcm = ByteBuffer.allocateDirect(raw.size).put(raw)
        delay.append(pcm, 0, 480)
        delay.append(pcm, 480, raw.size - 480)
        assertEquals(raw.size, pcm.position())
        assertFalse(delay.drain { _, _, _ -> 0 })
        val out = ByteArrayOutputStream()
        repeat(512) {
            delay.drain { bytes, offset, size ->
                val n = minOf(432, size)
                out.write(bytes, offset, n)
                n
            }
        }
        assertArrayEquals(raw, out.toByteArray())
    }

    @Test fun trimChangesPadOrSkipTheBluetoothLegAndPreserveStereoFrames() {
        val delay = BluetoothDelay(48_000)
        val raw = ByteArray(48_000) { (it % 117 + 1).toByte() }
        val out = ByteArrayOutputStream()
        fun next() = delay.drain { data, offset, n -> out.write(data, offset, n); n }
        delay.append(ByteBuffer.wrap(raw), 0, raw.size)
        delay.start(1_320_000_000L, 180_000_000L, 0)
        delay.adjust(25)
        repeat(3) { assertTrue(next()) }
        assertArrayEquals(ByteArray(4800), out.toByteArray())
        out.reset()
        delay.adjust(-25)
        while (next()) Unit
        assertArrayEquals(raw.copyOfRange(9600, raw.size), out.toByteArray())
    }

    @Test fun repeatedWrapAndStalledOutputStayBounded() {
        val delay = BluetoothDelay(44_100)
        val raw = ByteArray(44_100 * 4 * 3) { (it * 7).toByte() }
        val buffer = ByteBuffer.wrap(raw)
        delay.append(buffer, 0, raw.size)
        assertThrows(IllegalStateException::class.java) { delay.append(buffer, 0, 4) }
        assertTrue(delay.drain { _, _, n -> n })
        delay.append(buffer, 0, 1764)
        val out = ByteArrayOutputStream()
        while (delay.drain { bytes, offset, n -> out.write(bytes, offset, n); n }) Unit
        assertArrayEquals(raw.copyOfRange(1764, raw.size) + raw.copyOfRange(0, 1764), out.toByteArray())
    }
}
