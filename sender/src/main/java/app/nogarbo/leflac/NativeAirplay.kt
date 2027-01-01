package app.nogarbo.leflac

import java.nio.ByteBuffer

internal data class Speaker(
    val name: String, val host: String, val port: Int, val model: String = "",
    // TX only. Android audio port IDs are valid for the current connection.
    val bluetoothId: Int? = null
)

internal object NativeAirplay {
    init { System.loadLibrary("leairplay") }

    external fun open(host: String, port: Int): Long
    external fun pump(session: Long): Int
    // TX only. The first session owns the one attached PCM stream.
    external fun pumpRooms(sessions: LongArray): Int
    external fun close(session: Long)
    external fun control(session: Long, seconds: Int, volume: Int)
    external fun health(session: Long, output: IntArray)
    external fun attach(session: Long, rate: Int): Long
    external fun release(stream: Long)
    external fun play(stream: Long, playing: Boolean)
    external fun position(stream: Long): Long
    external fun write(stream: Long, buffer: ByteBuffer, offset: Int, bytes: Int, channels: Int, gain: Float): Int
    external fun end(stream: Long)
}
