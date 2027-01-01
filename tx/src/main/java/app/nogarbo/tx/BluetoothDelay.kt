package app.nogarbo.tx

import java.nio.ByteBuffer
import kotlin.math.roundToInt

// TX's AirPlay presentation offset is 66,150 stereo frames at 44.1 kHz.
// Allow manual compensation for codec and speaker delay not reported to Android.
internal const val AIRPLAY_LATENCY_MS = 1500
internal const val BT_FALLBACK_MS = 180

internal fun bluetoothLeadFrames(
    sampleRate: Int, elapsedNs: Long, pendingNs: Long, correctionMs: Int
): Int {
    val remainingNs = (AIRPLAY_LATENCY_MS + correctionMs) * 1_000_000L - elapsedNs - pendingNs
    return (sampleRate * (remainingNs / 1_000_000_000.0)).roundToInt()
}

/**
 * One bounded FIFO of accepted stereo PCM16. The native sender can partly
 * accept a block, and AudioTrack can partly write it. Keep both cursors
 * independent and never block the network pump. Adjust only the BT leg.
 */
internal class BluetoothDelay(private val rate: Int) {
    private val ring = ByteArray(rate * 4 * 3)
    private val silence = ByteArray(rate / 100 * 4)
    private var head = 0
    private var used = 0
    private var correction = 0
    private var trimMs = 0

    fun append(source: ByteBuffer, offset: Int, bytes: Int) {
        require(bytes >= 0 && bytes % 4 == 0)
        check(bytes <= ring.size - used) { "Bluetooth output stalled" }
        val tail = (head + used) % ring.size
        val first = minOf(bytes, ring.size - tail)
        val old = source.position()
        source.position(offset)
        source.get(ring, tail, first)
        if (first < bytes) source.get(ring, 0, bytes - first)
        source.position(old)
        used += bytes
    }

    fun start(elapsedNs: Long, pendingNs: Long, offsetMs: Int) {
        correction = bluetoothLeadFrames(rate, elapsedNs, pendingNs, offsetMs) * 4
        trimMs = offsetMs
    }

    fun adjust(offsetMs: Int) {
        if (offsetMs == trimMs) return
        // Apply a delta in frames, preserving stereo alignment at 44.1 kHz.
        fun frames(ms: Int) = (ms * rate / 1000.0).roundToInt()
        correction += (frames(offsetMs) - frames(trimMs)) * 4
        trimMs = offsetMs
    }

    private fun discard(bytes: Int) {
        head = (head + bytes) % ring.size
        used -= bytes
    }

    /** Return false when the sink or the mixed input has no more room/data. */
    fun drain(write: (ByteArray, Int, Int) -> Int): Boolean {
        if (correction < 0) {
            val skip = minOf(used, -correction)
            discard(skip)
            correction += skip
        }
        val padding = correction > 0
        val bytes = if (padding) minOf(correction, silence.size)
            else minOf(used, ring.size - head, silence.size)
        if (bytes == 0) return false
        val accepted = if (padding) write(silence, 0, bytes) else write(ring, head, bytes)
        check(accepted in 0..bytes && accepted % 4 == 0) { "Bluetooth output stopped" }
        if (padding) correction -= accepted else discard(accepted)
        return accepted == bytes
    }
}
