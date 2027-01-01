package app.nogarbo.tx

import app.nogarbo.direct.PcmPort
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class DeckConverterTest {
    private fun header(rate: Int, ch: Int, bytes: Int) =
        PcmPort.packet().putInt(PcmPort.MAGIC).putInt(rate).putInt(ch).putInt(bytes)

    @Test fun pcm16IsBitExactAtUnityEvenAcrossWraps() {
        val c = DeckConverter(44100)
        val dest = ShortArray(2050)
        val src = ShortArray(2048) { (it * 147).toShort() }
        repeat(40) {
            val packet = header(44100, 2, 2)
            src.forEach { packet.putShort(it) }
            packet.flip()
            c.accept(packet)
            assertEquals(2048, c.pull(dest, 2, 2048))
            assertArrayEquals(src, dest.copyOfRange(2, 2050))
            assertEquals(0, c.available())
        }
    }

    @Test fun highRateFloatIsFilteredBeforeDecimation() {
        fun rms(hz: Int): Double {
            val c = DeckConverter(44100)
            val dest = ShortArray(9000)
            var n = 0
            repeat(10) { block ->
                val p = header(96000, 1, 4)
                repeat(960) { p.putFloat((.5 * sin(2 * PI * hz * (block * 960 + it) / 96000)).toFloat()) }
                p.flip()
                c.accept(p)
                n += c.pull(dest, n, dest.size - n)
            }
            assertTrue(n in 8780..8820)
            for (i in 0 until n step 2) assertEquals(dest[i], dest[i + 1])
            return sqrt((100 until n).map { dest[it].toDouble().pow(2) }.average())
        }
        assertEquals(11585.0, rms(1000), 30.0)
        assertTrue(rms(30000) < 30)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsIncompleteFrames() {
        val p = header(44100, 2, 2).putShort(42)
        p.flip()
        DeckConverter(44100).accept(p)
    }
}
