package app.nogarbo.tx

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.SystemClock.elapsedRealtime
import app.nogarbo.leflac.NativeAirplay
import app.nogarbo.leflac.Speaker
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** A single worker owns every session, the shared stream and AudioRecords through teardown. */
internal class PlaybackRelay(private val source: PlaybackInputs, private val context: Context? = null) {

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
    ) = run(inputs, listOf(speaker), depth, verify, levels, report)

    suspend fun run(
        inputs: List<Input>, speakers: List<Speaker>, depth: BufferDepth,
        verify: () -> Unit,
        levels: () -> Levels,
        report: (startedMs: Long, peaks: List<Float>, message: String) -> Unit
    ) {
        val job = currentCoroutineContext()
        val deadline = elapsedRealtime() + 20_000
        require(validRooms(speakers))
        verify()
        job.ensureActive()
        // Keep OUT indices stable when Bluetooth occupies any position.
        val air = speakers.indices.filter { !speakers[it].isBluetooth }
        val btIndex = speakers.indexOfFirst { it.isBluetooth }
        val btRoom = speakers.getOrNull(btIndex)
        var bluetooth: BluetoothOutput? = null
        val sessions = LongArray(air.size)
        val sentVolume = IntArray(air.size)
        val nextVolume = LongArray(air.size)
        suspend fun pump(connecting: Boolean): Boolean {
            if (sessions.isEmpty()) {
                delay(8)
                return true
            }
            val result = if (sessions.size == 1) NativeAirplay.pump(sessions[0])
                else NativeAirplay.pumpRooms(sessions)
            if (result == 1) return true
            if (result == 0 && connecting) return false
            // Group failures encode the room index. PIN and disconnect have
            // distinct ranges. Single-session pump predates this convention.
            val pin = if (sessions.size == 1) result == -2 else result <= -101
            val reason = when {
                pin -> "Speaker requires a PIN"
                connecting -> "AirPlay connection failed"
                else -> "Speaker disconnected"
            }
            if (sessions.size == 1) error(reason)
            val index = -result - if (pin) 101 else 1
            error("$reason · ${air.getOrNull(index)?.let { speakers[it].name } ?: "group"}")
        }
        var stream = 0L
        try {
            val initial = levels()
            if (btRoom != null) checkBluetoothSource(checkNotNull(context), btRoom, inputs)
            for ((i, room) in air.withIndex()) {
                job.ensureActive()
                val speaker = speakers[room]
                sessions[i] = NativeAirplay.open(speaker.host, speaker.port)
                check(sessions[i] != 0L) { "Cannot connect · ${speaker.name}" }
                // Apply even a muted room's setpoint before RECORD.
                sentVolume[i] = initial.volume(room)
                NativeAirplay.control(sessions[i], 0, sentVolume[i])
            }
            // No live capture until every authenticated receiver is ready.
            do {
                job.ensureActive()
                check(elapsedRealtime() < deadline) { "Speaker connection timed out" }
            } while (!pump(connecting = true))
            job.ensureActive()
            verify()
            job.ensureActive()
            val rate = source.start(inputs)
            val mixer = CaptureMixer(inputs.size, rate)
            if (btRoom != null) {
                val sink = BluetoothOutput.open(checkNotNull(context), btRoom, rate, sessions.isNotEmpty())
                bluetooth = sink
                val timeout = elapsedRealtime() + 3_000
                while (!sink.pump(false, 0, 0)) {
                    job.ensureActive()
                    check(elapsedRealtime() < timeout) { "Bluetooth route not confirmed" }
                    pump(connecting = false)
                }
                // Android may have changed the default media route during startup.
                checkBluetoothSource(context, btRoom, inputs)
            }
            if (sessions.isNotEmpty()) {
                stream = NativeAirplay.attach(sessions.first(), rate)
                check(stream != 0L) { "Cannot start AirPlay stream" }
            }
            val started = elapsedRealtime()
            val watchdog = CaptureWatchdog(started)
            var nextMeter = started
            var nextCheck = started + 1_000
            var primed = false
            var onAir = 0L
            while (true) {
                job.ensureActive()
                pump(connecting = false)
                job.ensureActive()
                val now = elapsedRealtime()
                // The first pump after play() establishes the shared NTP
                // anchor. Exclude setup and local pre-roll from the TX clock.
                if (primed && onAir == 0L) {
                    onAir = now
                    nextMeter = now
                }
                val mix = levels()
                mixer.levels = mix
                bluetooth?.pump(primed, mix.volume(btIndex), mix.bluetoothOffsetMs)
                // Only the worker touches JNI. Coalesce a fast drag to at
                // most 10 receiver updates per second, except for mute.
                for (i in sessions.indices) {
                    val volume = mix.volume(air[i])
                    if (volume == sentVolume[i] || (now < nextVolume[i] && volume != 0)) continue
                    job.ensureActive()
                    NativeAirplay.control(sessions[i], 0, volume)
                    sentVolume[i] = volume
                    nextVolume[i] = now + 100L
                }
                if (now >= nextCheck) {
                    verify()
                    if (btRoom != null) checkBluetoothSource(checkNotNull(context), btRoom, inputs)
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
                            val accepted = if (stream == 0L) bytes
                                else NativeAirplay.write(stream, pcm, offset, bytes, 2, 1f)
                            if (accepted > 0) bluetooth?.append(pcm, offset, accepted)
                            accepted
                        }
                    )
                    if (!complete) break
                    // Only enable the native ring consumer after the selected
                    // number of complete 10 ms blocks has been accepted.
                    if (!primed && depth.ready(rate, mixer.bytesSent)) {
                        job.ensureActive()
                        if (stream != 0L) NativeAirplay.play(stream, true)
                        primed = true
                        break
                    }
                }
                if (now >= nextMeter) {
                    val peaks = mixer.takePeaks()
                    val message = watchdog.check(now, mixer.bytesSent, peaks)
                    if (onAir != 0L) report(onAir, peaks, message)
                    nextMeter = now + if (TxService.dimmed) 1000 else 100
                }
            }
        } finally {
            // Discard the ring immediately. STOP must not drain queued audio.
            try {
                bluetooth?.close()
                if (stream != 0L) NativeAirplay.release(stream)
                source.release()
            } finally {
                for (session in sessions) if (session != 0L) NativeAirplay.close(session)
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
