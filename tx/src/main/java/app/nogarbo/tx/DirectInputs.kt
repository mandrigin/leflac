package app.nogarbo.tx

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.EAGAIN
import app.nogarbo.direct.PcmPort
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The private link transports Media3's original PCM frames. Only the final
 * mixer boundary needs PCM16. A silent deck or absent app signal must never
 * block the other input or the sender's socket pump.
 */
internal class DirectInputs(
    private val context: Context,
    private val apps: PlaybackInputs?,
    private val connecting: () -> Boolean,
    private val hold: (ParcelFileDescriptor) -> Unit,
    private val format: (String) -> Unit
) : PlaybackInputs {
    private var fd: ParcelFileDescriptor? = null
    private var index = 0
    private var live = false
    private var hz = 44100
    private val packet = PcmPort.packet()
    private var converter: DeckConverter? = null
    private var started = 0L
    private val consumed = LongArray(2)
    private var tag = ""

    override fun start(inputs: List<Input>): Int {
        check(PcmPort.available(context)) { "Update LF-1 OFF for Direct" }
        index = inputs.indexOfFirst { it.direct }
        check(index >= 0 && inputs[index].pkg == PcmPort.DECK)
        val others = inputs.filterNot { it.direct }
        hz = if (others.isEmpty()) 44100 else requireNotNull(apps).start(others)
        live = connecting()
        fd = context.contentResolver.openFileDescriptor(PcmPort.uri(live, others.isNotEmpty()), "r")
            ?: error("Could not open LF-1 Direct")
        converter = DeckConverter(hz)
        consumed.fill(0)
        started = SystemClock.elapsedRealtimeNanos()
        return hz
    }

    override fun read(index: Int, pcm: ShortArray, offset: Int, count: Int): Int {
        val frames = (SystemClock.elapsedRealtimeNanos() - started) * hz / 1_000_000_000
        if (frames - consumed[index] < count / 2) return 0
        val n = if (index == this.index) {
            val deck = requireNotNull(converter)
            var packets = 0
            while (deck.available() < count / 2 && packets++ < 32) {
                packet.clear()
                val size = try {
                    Os.read(requireNotNull(fd).fileDescriptor, packet)
                } catch (ex: ErrnoException) {
                    if (ex.errno == EAGAIN) break
                    error("LF-1 Direct disconnected")
                }
                check(size > PcmPort.HEADER) { "LF-1 Direct ended" }
                packet.flip()
                deck.accept(packet)
                if (tag != deck.format) {
                    tag = deck.format
                    format(tag)
                }
            }
            deck.pull(pcm, offset, count)
        } else {
            val got = requireNotNull(apps).read(0, pcm, offset, count)
            check(got in 0..count && got % 2 == 0) { "App playback capture ended" }
            got
        }
        if (n < count) pcm.fill(0, offset + n, offset + count)
        consumed[index] += count / 2
        return count
    }

    override fun release() {
        fd?.let {
            // Keep the mixed preview's focus policy until the group is
            // ready to take over. Never reuse preview samples on air.
            if (!live && connecting()) hold(it) else it.close()
        }
        fd = null
        converter = null
        apps?.release()
    }
}

/** Streaming polyphase low-pass resampler. Keeps phase through packet boundaries. */
internal class DeckConverter(private val target: Int) {
    private val ring = FloatArray(32768 * 2)
    private var write = 0L
    private var cursor = 0L
    private var rate = 0
    private var encoding = 0
    private var channels = 0
    private var kernel = emptyArray<FloatArray>()
    private var radius = 0
    var format = ""
        private set

    fun accept(packet: ByteBuffer) {
        check(packet.int == PcmPort.MAGIC)
        val hz = packet.int
        val ch = packet.int
        val bytes = packet.int
        check(hz in 8000..384000 && ch in 1..8 && (bytes == 2 || bytes == 4))
        check(packet.remaining() % (ch * bytes) == 0)
        if (rate != hz || encoding != bytes || channels != ch) {
            rate = hz
            encoding = bytes
            channels = ch
            format = "${if (bytes == 4) "F32" else "S16"} · ${hz / 1000.0} kHz"
            radius = if (hz == target) 0 else (16 * maxOf(1.0, hz.toDouble() / target)).roundToInt()
            kernel = if (radius == 0) emptyArray() else taps()
            cursor = 0L
            write = 0L
            ring.fill(0f)
        }
        val frames = packet.remaining() / (ch * bytes)
        check(write + frames - cursor / target < 32768 - radius)
        repeat(frames) {
            val pos = (write++.toInt() and 32767) * 2
            val l = sample(packet)
            val r = if (ch > 1) sample(packet) else l
            var extra = 0f
            for (i in 2 until ch) extra += sample(packet) / (ch - 2)
            ring[pos] = if (ch <= 2) l else (l + extra) * .5f
            ring[pos + 1] = if (ch <= 2) r else (r + extra) * .5f
        }
    }

    private fun sample(data: ByteBuffer): Float {
        if (encoding == 2) return data.short.toFloat()
        val value = data.float
        return if (value.isFinite()) value.coerceIn(-1f, 1f) * 32768 else 0f
    }

    fun available(): Int {
        val remaining = (write - radius) * target - cursor
        return if (rate == 0 || remaining <= 0) 0 else ((remaining + rate - 1) / rate).toInt()
    }

    fun pull(dest: ShortArray, offset: Int, count: Int): Int {
        val frames = minOf(available(), count / 2)
        var out = offset
        repeat(frames) {
            val center = (cursor / target).toInt()
            var l = 0f
            var r = 0f
            if (radius == 0) {
                val pos = (center and 32767) * 2
                l = ring[pos]
                r = ring[pos + 1]
            } else {
                val coeff = kernel[((cursor % target) * kernel.size / target).toInt()]
                for (k in coeff.indices) {
                    val pos = ((center + k - radius + 1) and 32767) * 2
                    l += ring[pos] * coeff[k]
                    r += ring[pos + 1] * coeff[k]
                }
            }
            dest[out++] = l.roundToInt().coerceIn(-32768, 32767).toShort()
            dest[out++] = r.roundToInt().coerceIn(-32768, 32767).toShort()
            cursor += rate
        }
        return frames * 2
    }

    private fun taps(): Array<FloatArray> {
        val cutoff = minOf(1.0, target.toDouble() / rate) * .94
        return Array(256) { phase ->
            val row = FloatArray(radius * 2) { k ->
                val t = k - radius + 1 - phase / 256.0
                val x = PI * t
                val sinc = if (t == 0.0) cutoff else sin(cutoff * x) / x
                (sinc * (.5 + .5 * cos(x / radius))).toFloat()
            }
            val norm = row.sum()
            for (i in row.indices) row[i] /= norm
            row
        }
    }
}
