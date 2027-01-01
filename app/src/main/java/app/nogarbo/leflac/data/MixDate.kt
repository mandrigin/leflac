package app.nogarbo.leflac.data

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.YearMonth

/** MediaStore only indexes years. Read the original DATE without decoding audio or artwork. */
internal object MixDate {
    private const val MAX_COMMENT = 512 * 1024
    private val iso = Regex("[0-9]{4}(-[0-9]{2}(-[0-9]{2})?)?")

    fun valid(value: String): String? {
        val date = value.trim().substringBefore('T')
        if (!iso.matches(date) || date.startsWith("0000")) return null
        return runCatching {
            when (date.length) {
                10 -> LocalDate.parse(date)
                7 -> YearMonth.parse(date)
            }
            date
        }.getOrNull()
    }

    fun read(input: InputStream): String? = runCatching {
        val data = DataInputStream(input)
        if (data.readInt() != 0x664c6143) return null // fLaC
        var budget = 16 * 1024 * 1024
        repeat(64) {
            val block = data.readUnsignedByte()
            val length = (data.readUnsignedByte() shl 16) or data.readUnsignedShort()
            budget -= length
            if (budget < 0) return null
            if (block and 127 == 4) {
                if (length > MAX_COMMENT) return null
                val comments = ByteArray(length)
                data.readFully(comments)
                return tags(ByteBuffer.wrap(comments).order(ByteOrder.LITTLE_ENDIAN))
            }
            if (block and 128 != 0 || data.skipBytes(length) != length) return null
        }
        null
    }.getOrNull()

    private fun tags(data: ByteBuffer): String? {
        val vendor = data.int
        if (vendor !in 0..data.remaining()) return null
        data.position(data.position() + vendor)
        var fallback: String? = null
        repeat(data.int.coerceIn(0, 4096)) {
            val size = data.int
            if (size !in 0..data.remaining()) return null
            if (size in 9..128) {
                val tag = String(data.array(), data.position(), size, Charsets.UTF_8)
                val date = valid(tag.substringAfter('=', ""))
                if (date != null) when (tag.substringBefore('=').uppercase()) {
                    "DATE" -> return date
                    "RELEASEDATE", "ORIGINALDATE", "YEAR" ->
                        if (date.length > (fallback?.length ?: 0)) fallback = date
                }
            }
            data.position(data.position() + size)
        }
        return fallback
    }
}
