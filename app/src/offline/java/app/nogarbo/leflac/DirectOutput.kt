@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.nogarbo.leflac

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import java.nio.ByteBuffer

internal class DeckOutputProvider(context: Context) :
    ForwardingAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build()) {
    @Volatile var link = DirectLink.current
    override fun getAudioOutput(config: OutputConfig): AudioOutput {
        val bytes = when (config.encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }
        val channels = Integer.bitCount(config.channelMask)
        val live = link?.takeIf { it.live }
        if (live != null) {
            if (bytes == 0 || channels !in 1..8) throw AudioOutputProvider.InitializationException()
            return DirectOutput(live, config.sampleRate, channels, bytes)
        }
        val local = super.getAudioOutput(config)
        if (bytes == 0 || channels !in 1..8) return local
        return object : ForwardingAudioOutput(local) {
            override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
                val start = buffer.position()
                val done = super.write(buffer, encodedAccessUnitCount, presentationTimeUs)
                val preview = link
                if (preview != null && !preview.live && buffer.position() > start) {
                    val pcm = buffer.duplicate().apply { limit(buffer.position()); position(start) }
                    while (pcm.hasRemaining()) {
                        val n = preview.send(pcm, config.sampleRate, channels, bytes)
                        if (n <= 0) break
                        pcm.position(pcm.position() + n)
                    }
                }
                return done
            }
        }
    }
}

// The live deck is clocked by a bounded virtual output. There is no local
// AudioTrack to fall back to if TX or its selected speaker disappears.
private class DirectOutput(
    val link: DirectLink, val rate: Int, channels: Int, val bytes: Int
) : AudioOutput {
    private val channelCount = channels
    private val frameSize = bytes * channels
    private val listeners = mutableSetOf<AudioOutput.Listener>()
    // Media3 primes its output before play(). Keep those frames private until
    // play, including after a paused seek, so TX never hears paused audio.
    private val primed = ByteBuffer.allocateDirect(rate * 150 / 1000 * frameSize)
    private fun drainPrimed(): Boolean {
        if (primed.position() == 0) return true
        primed.flip()
        while (primed.hasRemaining()) {
            val n = link.send(primed, rate, channelCount, bytes)
            if (n == 0) break
            primed.position(primed.position() + n)
        }
        primed.compact()
        return primed.position() == 0
    }

    private var frames = 0L
    private var playing = false
    private var since = 0L
    private var baseUs = 0L
    private var advanced = false
    private val durationUs get() = (frames * 1_000_000 + rate - 1) / rate

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        if (link !== DirectLink.current || (playing && !drainPrimed())) return false
        val position = positionUs()
        val available = (position + 150_000 - durationUs) * rate / 1_000_000
        if (available <= 0) return false
        val source = buffer.duplicate()
        source.limit(source.position() + minOf(available * frameSize, source.remaining().toLong()).toInt())
        val n = if (playing) link.send(source, rate, channelCount, bytes) else {
            val count = minOf(primed.remaining(), source.remaining())
            source.limit(source.position() + count)
            primed.put(source)
            count
        }
        if (n == 0) return false
        if (position == durationUs) {
            baseUs = position
            since = SystemClock.elapsedRealtimeNanos()
        }
        frames += n / frameSize
        buffer.position(buffer.position() + n)
        return !buffer.hasRemaining()
    }

    private fun positionUs() = minOf(durationUs, baseUs +
        if (playing) (SystemClock.elapsedRealtimeNanos() - since) / 1000 else 0L)

    override fun play() {
        if (!playing) since = SystemClock.elapsedRealtimeNanos()
        playing = true
        drainPrimed()
    }
    override fun pause() { baseUs = positionUs(); playing = false }
    override fun stop() = Unit
    override fun flush() {
        primed.clear()
        frames = 0
        advanced = false
        baseUs = 0
        since = SystemClock.elapsedRealtimeNanos()
    }
    override fun release() {
        listeners.forEach { it.onReleased() }
        listeners.clear()
    }
    override fun getPositionUs(): Long {
        if (playing) drainPrimed()
        val pos = positionUs()
        if (pos > 0 && !advanced) {
            advanced = true
            listeners.forEach { it.onPositionAdvancing(System.currentTimeMillis()) }
        }
        return pos
    }
    override fun getBufferSizeInFrames() = rate * 150L / 1000
    override fun getSampleRate() = rate
    override fun setVolume(volume: Float) = Unit // TX has independent input and room faders.
    override fun isOffloadedPlayback() = false
    override fun isStalled() = false
    override fun getAudioSessionId() = C.AUDIO_SESSION_ID_UNSET
    override fun getPlaybackParameters() = PlaybackParameters.DEFAULT
    override fun addListener(listener: AudioOutput.Listener) { listeners += listener }
    override fun removeListener(listener: AudioOutput.Listener) { listeners -= listener }
    override fun setPlaybackParameters(playbackParams: PlaybackParameters) = Unit
    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) = Unit
    override fun setOffloadEndOfStream() = Unit
    override fun attachAuxEffect(effectId: Int) = Unit
    override fun setAuxEffectSendLevel(level: Float) = Unit
    override fun setPreferredDevice(preferredDevice: AudioDeviceInfo?) = Unit
}
