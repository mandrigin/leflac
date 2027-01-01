package app.nogarbo.tx

import app.nogarbo.leflac.Speaker
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class Input(val pkg: String, val label: String, val uid: Int, val direct: Boolean = false)

internal fun inputOrder(counts: Map<String, *>): Comparator<Input> =
    compareByDescending<Input> { counts[it.pkg] as? Int ?: 0 }
        .thenBy { !it.pkg.startsWith("app.nogarbo.leflac") }
        .thenBy { it.label.lowercase() }

internal const val START_VOLUME = 25
internal const val MAX_ROOMS = 4 // bounded per-session queues, matches pumpRooms()

internal val Speaker.isBluetooth get() = bluetoothId != null
internal val Speaker.endpoint get() = bluetoothId?.let { "bt:$it" } ?: "ap:$host:$port"

internal fun validRooms(rooms: List<Speaker>): Boolean =
    rooms.size in 1..MAX_ROOMS && rooms.distinctBy { it.endpoint }.size == rooms.size &&
        rooms.count { it.isBluetooth } <= 1 && rooms.all {
            if (it.isBluetooth) it.bluetoothId!! > 0 && it.host.isEmpty() && it.port == 0
            else it.host.isNotBlank() && it.port in 1..65535
        }

internal val List<Speaker>.roomLabel: String
    get() = singleOrNull()?.name ?: "$size rooms"

/** Store only the numbers. The immutable trim list follows the explicit OUT
 * order, independent of subsequent network discovery and its ordering. */
internal data class Levels(
    val a: Int = 100, val b: Int = 100, val out: Int = START_VOLUME,
    val trims: List<Int> = emptyList(),
    val bluetoothOffsetMs: Int = 0
) : java.io.Serializable {
    init {
        require(a in 0..100 && b in 0..100 && out in 0..100)
        require(trims.size <= MAX_ROOMS && trims.all { it in 0..100 })
        require(bluetoothOffsetMs in -500..500)
    }

    fun trim(room: Int) = trims.getOrNull(room) ?: 100
    fun volume(room: Int) = (out * trim(room) + 50) / 100

    fun setTrim(room: Int, value: Int): Levels {
        require(room in 0 until MAX_ROOMS)
        return copy(trims = List(maxOf(trims.size, room + 1)) {
            if (it == room) value.coerceIn(0, 100) else trim(it)
        })
    }

    // Never transfer another room's trim or raise a quiet master on re-patch.
    fun route(old: List<Speaker>, next: List<Speaker>): Levels {
        if (old == next) return this
        val bluetooth = next.firstOrNull { it.isBluetooth }
        return copy(out = minOf(out, START_VOLUME),
            bluetoothOffsetMs = if (bluetooth != null && bluetooth in old) bluetoothOffsetMs else 0,
            trims = next.map { speaker ->
                val oldIndex = old.indexOf(speaker)
                if (oldIndex < 0) 100 else trim(oldIndex)
            })
    }

    fun set(fader: Fader, percent: Int): Levels {
        val gain = percent.coerceIn(0, 100)
        return when (fader) {
            Fader.A -> copy(a = gain)
            Fader.B -> copy(b = gain)
            Fader.OUT -> copy(out = gain)
        }
    }
}

internal enum class Fader { A, B, OUT }

internal enum class BufferDepth(val ms: Int) {
    SHORT(80), MEDIUM(160), LONG(240);

    // Count accepted stereo PCM16 bytes, not wall time or attempted writes.
    // The JNI ring holds at least 250 ms of stereo samples at either rate.
    fun ready(sampleRate: Int, bytes: Long): Boolean = bytes >= sampleRate * ms / 1000 * 4
}

internal fun validSelection(inputs: List<Input>, self: Int): Boolean =
    inputs.size in 1..2 && inputs.count { it.direct } <= 1 &&
        inputs.all { it.pkg.isNotBlank() && it.uid > 0 && it.uid != self } &&
        inputs.distinctBy { it.pkg }.size == inputs.size && inputs.distinctBy { it.uid }.size == inputs.size

/**
 * A bounded stereo PCM16 mixer. Keep one 10 ms block per selected UID.
 * Partial nonblocking reads are carried across sender polls. Only submit a
 * block when every channel is ready, including platform-supplied silence.
 */
internal class CaptureMixer(count: Int, sampleRate: Int) {
    init {
        require(count in 1..2)
        require(sampleRate == 44_100 || sampleRate == 48_000)
    }

    private val samples = sampleRate / 100 * 2
    var levels = Levels()
    private var previous = levels
    private var firstBlock = true
    private val tracks = Array(count) { ShortArray(samples) }
    private val filled = IntArray(count)
    private val peaks = IntArray(count)
    private val output = ByteBuffer.allocateDirect(samples * 2).order(ByteOrder.nativeOrder())
    private var sent = 0
    private var pending = false
    var bytesSent = 0L
        private set

    // One call can produce at most one block. Keep polling the network even
    // when an input is late or the sender cannot accept an entire block.
    inline fun transfer(
        read: (index: Int, pcm: ShortArray, offset: Int, count: Int) -> Int,
        write: (pcm: ByteBuffer, offset: Int, bytes: Int) -> Int
    ): Boolean {
        if (!pending) {
            for (i in tracks.indices) {
                val needed = samples - filled[i]
                if (needed == 0) continue
                val got = read(i, tracks[i], filled[i], needed)
                check(got in 0..needed && got % 2 == 0) { "App playback capture stopped" }
                filled[i] += got
            }
            if (filled.any { it < samples }) return false
            output.clear()
            // Ease gain changes over the first 5 ms of each new block. Both
            // stereo samples get the same gain. A hard mute always wins.
            val rampFrames = samples / 4
            if (firstBlock) previous = levels
            for (j in 0 until samples) {
                var sum = 0
                for (i in tracks.indices) {
                    val gain = if (i == 0) levels.a else levels.b
                    val start = if (i == 0) previous.a else previous.b
                    val frame = j / 2
                    val raw = tracks[i][j].toInt()
                    val value = when {
                        gain == 0 -> 0
                        frame >= rampFrames || gain == start -> raw * gain / 100
                        else -> raw * (start * rampFrames + (gain - start) * frame) / (100 * rampFrames)
                    }
                    peaks[i] = maxOf(peaks[i], abs(value))
                    sum += value
                }
                // Unity in solo. Give both inputs equal, fixed headroom when
                // mixing so correlated full-scale signals cannot clip or wrap.
                output.putShort((sum / tracks.size).toShort())
            }
            firstBlock = false
            previous = levels
            output.flip()
            filled.fill(0)
            pending = true
            sent = 0
        }
        val remaining = output.limit() - sent
        val bytes = write(output, sent, remaining)
        check(bytes in 0..remaining && bytes % 4 == 0) { "AirPlay write failed" }
        bytesSent += bytes
        sent += bytes
        pending = sent < output.limit()
        return !pending
    }

    fun takePeaks(): List<Float> = peaks.map { it / 32768f }.also { peaks.fill(0) }
}

internal class CaptureWatchdog(startMs: Long) {
    private var lastSignal = startMs
    private var lastWrite = startMs
    private var written = 0L

    fun check(nowMs: Long, bytesSent: Long, peaks: List<Float>): String {
        if (bytesSent > written) lastWrite = nowMs
        written = bytesSent
        if (peaks.any { it > 4f / 32768f }) lastSignal = nowMs
        check(nowMs - lastWrite < 3_000L) { "Playback capture or AirPlay stalled" }
        check(nowMs - lastSignal < 60_000L) { "Stopped after one minute of silence" }
        return if (nowMs - lastSignal >= 5_000L) "No signal · start playback or check app capture policy" else ""
    }
}
