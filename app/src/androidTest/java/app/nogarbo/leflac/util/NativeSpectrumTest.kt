package app.nogarbo.leflac.util

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeSpectrumTest {
    /** Exercise the packaged JNI library, including on 16 KB page-size emulators. */
    @Test fun nativeFftFindsKnownFrequency() {
        val size = 1024
        val bin = 37
        val input = FloatArray(size) { sin(2 * PI * bin * it / size).toFloat() }
        val magnitudes = FloatArray(size / 2)
        FastFFT.computeMagnitudes(input, FloatArray(size * 2), magnitudes)
        assertEquals(bin, magnitudes.indices.maxBy { magnitudes[it] })
    }
}
