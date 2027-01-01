package app.nogarbo.tx

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.SystemClock.elapsedRealtime
import app.nogarbo.leflac.NativeAirplay
import app.nogarbo.leflac.Speaker
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A single worker owns the session, stream and AudioRecords through teardown. */
internal class PlaybackRelay(private val source: PlaybackInputs) {

    // This path has no receiver, network handle, file or retained audio.
    suspend fun preview(
        inputs: List<Input>, verify: () -> Unit, status: () -> Status,
        report: (List<Float>, String) -> Unit
    ) {
        try {
            val mixer = CaptureMixer(inputs.size, source.start(inputs))
            var now = elapsedRealtime()
            val watchdog = CaptureWatchdog(now)
            var nextCheck = now + 1_000
            var nextMeter = now
            while (true) {
                val patch = status()
                if (patch.inputs != inputs || (patch.stage != Stage.MONITOR && patch.stage != Stage.OPENING)) return
                mixer.levels = patch.levels
                for (block in 0 until 8) {
                    if (!mixer.transfer({ index, pcm, offset, count ->
                        source.read(index, pcm, offset, count)
                    }, { _, _, bytes -> bytes })) break
                }
                now = elapsedRealtime()
                if (now >= nextCheck) {
                    verify()
                    nextCheck = now + 1_000
                }
                if (now >= nextMeter) {
                    val peaks = mixer.takePeaks()
                    report(peaks, watchdog.check(now, mixer.bytesSent, peaks))
                    nextMeter = now + if (TxService.dimmed) 1000 else 100
                }
                kotlinx.coroutines.delay(30)
            }
        } finally {
            source.release()
        }
    }

    suspend fun run(
        inputs: List<Input>, speaker: Speaker, depth: BufferDepth,
        verify: () -> Unit,
        levels: () -> Levels,
        report: (startedMs: Long, peaks: List<Float>, message: String) -> Unit
    ) {
        val job = currentCoroutineContext()
        val deadline = elapsedRealtime() + 20_000
        verify()
        job.ensureActive()
        val session = NativeAirplay.open(speaker.host, speaker.port)
        check(session != 0L) { "Cannot open AirPlay session" }
        var stream = 0L
        try {
            // Do not acquire any audio until this receiver accepts the session.
            while (true) {
                job.ensureActive()
                check(elapsedRealtime() < deadline) { "Speaker connection timed out" }
                when (NativeAirplay.pump(session)) {
                    0 -> continue
                    1 -> break
                    -2 -> error("Speaker requires a PIN")
                    else -> error("AirPlay connection failed")
                }
            }
            job.ensureActive()
            verify()
            job.ensureActive()
            val rate = source.start(inputs)
            val mixer = CaptureMixer(inputs.size, rate)
            stream = NativeAirplay.attach(session, rate)
            check(stream != 0L) { "Cannot start AirPlay stream" }
            val started = elapsedRealtime()
            val watchdog = CaptureWatchdog(started)
            var nextMeter = started
            var nextCheck = started + 1_000
            var primed = false
            var sentVolume = -1
            var nextVolume = 0L
            while (true) {
                job.ensureActive()
                check(NativeAirplay.pump(session) == 1) { "Speaker disconnected" }
                val now = elapsedRealtime()
                val mix = levels()
                mixer.levels = mix
                // Only the worker touches JNI. Coalesce a fast drag to at
                // most 10 receiver updates per second, except for mute.
                if (mix.out != sentVolume && (now >= nextVolume || mix.out == 0)) {
                    job.ensureActive()
                    NativeAirplay.control(session, 0, mix.out)
                    sentVolume = mix.out
                    nextVolume = now + 100L
                }
                if (now >= nextCheck) {
                    verify()
                    nextCheck = now + 1_000
                }
                // Nonblocking reads keep the socket pump running even if a
                // selected source goes away. Limit catch-up work to 40 ms.
                for (block in 0 until 4) {
                    job.ensureActive()
                    val complete = mixer.transfer(
                        read = { index, pcm, offset, count ->
                            source.read(index, pcm, offset, count)
                        },
                        write = { pcm, offset, bytes ->
                            job.ensureActive()
                            NativeAirplay.write(stream, pcm, offset, bytes, 2, 1f)
                        }
                    )
                    if (!complete) break
                    // Only enable the native ring consumer after the selected
                    // number of complete 10 ms blocks has been accepted.
                    if (!primed && depth.ready(rate, mixer.bytesSent)) {
                        job.ensureActive()
                        NativeAirplay.play(stream, true)
                        primed = true
                        break
                    }
                }
                if (now >= nextMeter) {
                    val peaks = mixer.takePeaks()
                    report(started, peaks, watchdog.check(now, mixer.bytesSent, peaks))
                    nextMeter = now + if (TxService.dimmed) 1000 else 100
                }
            }
        } finally {
            // Discard the ring immediately. STOP must not drain queued audio.
            try {
                if (stream != 0L) NativeAirplay.release(stream)
                source.release()
            } finally {
                NativeAirplay.close(session)
            }
        }
    }

}

internal interface PlaybackInputs {
    fun start(inputs: List<Input>): Int
    fun read(index: Int, pcm: ShortArray, offset: Int, count: Int): Int
    fun release()
}

internal class AppPlaybackInputs(private val projection: MediaProjection) : PlaybackInputs {
    private val records = mutableListOf<AudioRecord>()

    override fun read(index: Int, pcm: ShortArray, offset: Int, count: Int): Int =
        records[index].read(pcm, offset, count, AudioRecord.READ_NON_BLOCKING)

    override fun start(inputs: List<Input>): Int {
        val rate = openRecords(inputs)
        for (record in records) {
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Playback capture unavailable" }
        }
        return rate
    }

    // TxService verifies RECORD_AUDIO before building the records. A playback
    // capture config is mandatory on each builder. There is no input fallback.
    @SuppressLint("MissingPermission")
    private fun openRecords(inputs: List<Input>): Int {
        for (rate in listOf(44_100, 48_000)) {
            val channels = AudioFormat.CHANNEL_IN_STEREO
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val minimum = AudioRecord.getMinBufferSize(rate, channels, encoding)
            if (minimum <= 0) continue
            val format = AudioFormat.Builder().setEncoding(encoding)
                .setChannelMask(channels).setSampleRate(rate).build()
            try {
                for (input in inputs) {
                    val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUid(input.uid)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()
                    records += AudioRecord.Builder()
                        .setAudioPlaybackCaptureConfig(config)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(maxOf(minimum * 2, rate / 10 * 4))
                        .build()
                }
                val actual = records.first().sampleRate
                if ((actual == 44_100 || actual == 48_000) && records.all {
                        it.state == AudioRecord.STATE_INITIALIZED && it.sampleRate == actual &&
                            it.channelCount == 2 && it.audioFormat == encoding
                    }) return actual
            } catch (_: UnsupportedOperationException) {
                // Some playback devices only support 48 kHz.
            }
            release()
        }
        error("Stereo playback capture unavailable for this selection")
    }

    override fun release() {
        for (record in records) {
            runCatching { record.stop() }
            runCatching { record.release() }
        }
        records.clear()
    }
}
