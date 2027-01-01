package app.nogarbo.leflac.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class MixDateTest {
    private fun flac(vararg tags: String): ByteArray {
        val comments = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        comments.putInt(0).putInt(tags.size)
        for (tag in tags) {
            val bytes = tag.toByteArray()
            comments.putInt(bytes.size).put(bytes)
        }
        return ByteBuffer.allocate(12 + 34 + comments.position()).apply {
            putInt(0x664c6143).putInt(34).put(ByteArray(34))
            putInt(0x84000000.toInt() or comments.position())
            put(comments.array(), 0, comments.position())
        }.array()
    }

    @Test fun preservesPrecision() {
        for (date in listOf("2025", "2026-02", "2024-02-29")) {
            assertEquals(date, MixDate.read(flac("TITLE=Été", "year=2000", "date=$date").inputStream()))
        }
        assertEquals("2025-05-08", MixDate.valid("2025-05-08T16:00:00Z"))
    }

    @Test fun invalidAndTruncatedFieldsAreIgnored() {
        for (tag in listOf("DATE=2025-02-29", "DATE=2026-13", "DATE=0000", "TITLE=2025"))
            assertNull(MixDate.read(flac(tag).inputStream()))
        val bytes = flac("DATE=2026-10-21")
        for (n in bytes.indices) assertNull(MixDate.read(bytes.inputStream(0, n)))
        assertNull(MixDate.read(flac("DATE=2026").also { it[43] = 0x7f }.inputStream()))
    }
}
