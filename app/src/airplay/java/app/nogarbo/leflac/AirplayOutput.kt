@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.nogarbo.leflac

import android.content.Context
import android.media.AudioDeviceInfo
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport
import androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal object NativeAirplay {
    init { System.loadLibrary("leairplay") }

    external fun open(host: String, port: Int): Long
    external fun pump(session: Long): Int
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

// One network worker owns the RTSP session. Media3 can replace the PCM stream
// on every seek without reconnecting or racing the worker's final teardown.
internal data class StreamHealth(val fillMs: Int = 0, val shortPackets: Int = 0, val retries: Int = 0)

internal class AirplaySession(private val speaker: Speaker, initialReserve: Int) {
    private var handle = 0L
    @Volatile var reserve = initialReserve
        private set
    val health = kotlinx.coroutines.flow.MutableStateFlow(StreamHealth())

    @Synchronized
    fun control(seconds: Int, volume: Int = -1) {
        reserve = seconds
        if (handle != 0L) NativeAirplay.control(handle, seconds, volume)
    }

    @Synchronized
    fun attach(rate: Int): Long = if (handle == 0L) 0L else NativeAirplay.attach(handle, rate)

    suspend fun run(ready: () -> Unit): Int {
        val ptr = NativeAirplay.open(speaker.host, speaker.port)
        if (ptr == 0L) return -1
        try {
            val samples = IntArray(3)
            var nextSample = 0L
            var connected = false
            while (currentCoroutineContext().isActive) {
                val result = NativeAirplay.pump(ptr)
                if (result < 0) return result
                if (result == 1 && !connected) {
                    connected = true
                    synchronized(this) {
                        handle = ptr
                        control(reserve)
                    }
                    withContext(Dispatchers.Main) { ready() }
                }
                if (connected && android.os.SystemClock.elapsedRealtime() >= nextSample) {
                    NativeAirplay.health(ptr, samples)
                    health.value = StreamHealth(samples[0], samples[1], samples[2])
                    nextSample = android.os.SystemClock.elapsedRealtime() + 500
                }
            }
            return 0
        } finally {
            synchronized(this) { handle = 0 }
            NativeAirplay.close(ptr)
        }
    }
}

internal class RoutingProvider(context: Context) :
    ForwardingAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build()) {
    // Updated on the playback looper between stop and prepare.
    var remote: AirplaySession? = null

    override fun getFormatSupport(formatConfig: FormatConfig): FormatSupport {
        if (remote != null && formatConfig.format.sampleMimeType != MimeTypes.AUDIO_RAW) {
            return FormatSupport.UNSUPPORTED // Always decode. No passthrough or offload.
        }
        return super.getFormatSupport(formatConfig)
    }

    override fun getOutputConfig(formatConfig: FormatConfig): OutputConfig {
        if (remote == null) return super.getOutputConfig(formatConfig)
        val format = formatConfig.format
        if (format.pcmEncoding != C.ENCODING_PCM_16BIT || format.channelCount !in 1..8 ||
            format.sampleRate !in 8000..384000) {
            throw AudioOutputProvider.ConfigurationException("Unsupported AirPlay PCM format")
        }
        return OutputConfig.Builder()
            .setEncoding(format.pcmEncoding)
            .setChannelMask(Util.getAudioTrackChannelConfig(format.channelCount))
            .setSampleRate(format.sampleRate)
            .setAudioAttributes(formatConfig.audioAttributes)
            .setUsePlaybackParameters(false) // Let the Media3 processor handle speed and pitch.
            // Physical capacity is constant. Changing the fill limit must not
            // make Media3 tear down an otherwise gapless output on the next track.
            .setBufferSize(format.sampleRate * 8 * 2 * format.channelCount)
            .build()
    }

    override fun getAudioOutput(config: OutputConfig): AudioOutput {
        val session = remote ?: return super.getAudioOutput(config)
        return AirplayOutput(session, config.sampleRate, Integer.bitCount(config.channelMask))
    }
}

internal class AirplayOutput(
    private val session: AirplaySession,
    private val rate: Int,
    private val channels: Int
) : AudioOutput {
    private var stream = session.attach(rate)
    private var gain = 1f
    private var playing = false
    private var advanced = false
    private val listeners = mutableSetOf<AudioOutput.Listener>()

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        if (stream == 0L) return false // Service is handling a lost session.
        val bytes = NativeAirplay.write(stream, buffer, buffer.position(), buffer.remaining(), channels, gain)
        if (bytes < 0) throw AudioOutput.WriteException(-2, false)
        buffer.position(buffer.position() + bytes)
        return !buffer.hasRemaining()
    }

    override fun play() {
        playing = true
        if (stream != 0L) NativeAirplay.play(stream, true)
    }

    override fun pause() {
        playing = false
        if (stream != 0L) NativeAirplay.play(stream, false)
    }

    override fun stop() {
        if (stream != 0L) NativeAirplay.end(stream) // Drain, including the latency tail.
    }

    override fun flush() {
        if (stream != 0L) NativeAirplay.release(stream)
        stream = session.attach(rate)
        advanced = false
        if (playing) play()
    }

    override fun release() {
        if (stream != 0L) NativeAirplay.release(stream)
        stream = 0L
        listeners.forEach { it.onReleased() }
        listeners.clear()
    }

    override fun getPositionUs(): Long {
        val position = if (stream != 0L) NativeAirplay.position(stream) else 0
        if (!advanced && position > 0) {
            advanced = true
            listeners.forEach { it.onPositionAdvancing(System.currentTimeMillis()) }
        }
        return position
    }

    override fun setVolume(volume: Float) { gain = volume.coerceIn(0f, 1f) }
    override fun getSampleRate() = rate
    override fun getBufferSizeInFrames() = rate.toLong() * session.reserve
    override fun isOffloadedPlayback() = false
    override fun isStalled() = false
    override fun getAudioSessionId() = C.AUDIO_SESSION_ID_UNSET
    override fun getPlaybackParameters() = PlaybackParameters.DEFAULT
    override fun addListener(listener: AudioOutput.Listener) { listeners += listener }
    override fun removeListener(listener: AudioOutput.Listener) { listeners -= listener }

    // No platform AudioTrack, hardware effects or offload on this route.
    override fun setPlaybackParameters(playbackParams: PlaybackParameters) = Unit
    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) = Unit
    override fun setOffloadEndOfStream() = Unit
    override fun attachAuxEffect(effectId: Int) = Unit
    override fun setAuxEffectSendLevel(level: Float) = Unit
    override fun setPreferredDevice(preferredDevice: AudioDeviceInfo?) = Unit
}
