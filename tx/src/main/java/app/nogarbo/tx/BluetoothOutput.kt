package app.nogarbo.tx

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.nogarbo.leflac.Speaker
import java.nio.ByteBuffer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

private val playback = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
    .build()

private fun AudioDeviceInfo.bluetoothRoom(): Speaker? {
    if (!isSink || id <= 0) return null
    val profile = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "A2DP"
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> "LE AUDIO"
        else -> return null
    }
    return Speaker(productName.toString().ifBlank { "Bluetooth $id" }, "", 0, profile, id)
}

private fun AudioManager.outputs() = getDevices(AudioManager.GET_DEVICES_OUTPUTS)

// Already connected media outputs only. No pairing, radio scans, MAC address,
// Bluetooth permissions, SCO call routes or system-wide routing changes.
internal fun bluetoothRooms(context: Context) = callbackFlow {
    val manager = context.getSystemService(AudioManager::class.java)!!
    fun update() { trySend(manager.outputs().mapNotNull { it.bluetoothRoom() }) }
    val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = update()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = update()
    }
    manager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
    update()
    awaitClose { manager.unregisterAudioDeviceCallback(callback) }
}

internal fun checkBluetoothSource(context: Context, speaker: Speaker, inputs: List<Input>) {
    if (inputs.none { !it.direct }) return
    val manager = context.getSystemService(AudioManager::class.java)!!
    val routes = manager.getAudioDevicesForAttributes(playback)
    check(routes.isNotEmpty()) { "Cannot verify media output · use LF Direct" }
    check(routes.none { it.id == speaker.bluetoothId }) {
        "App already routes to Bluetooth · select AirPlay only or use LF Direct"
    }
}

/**
 * A preferred output is only a request. Warm up the route with silence at
 * zero gain, require the exact port before unmuting, and stop the entire
 * group if Android changes it. PCM is never intentionally routed elsewhere.
 */
internal class BluetoothOutput private constructor(
    private val context: Context, private val device: AudioDeviceInfo,
    private val rate: Int, private val mixed: Boolean, private val track: AudioTrack
) {
    private val manager = context.getSystemService(AudioManager::class.java)!!
    private val handler = Handler(Looper.getMainLooper())
    private val fifo = BluetoothDelay(rate)
    private val silence = ByteArray(rate / 100 * 4)
    private val stamp = AudioTimestamp()
    private var firstStamp: Long? = null
    private var nextProbe = 0L
    private var anchor = 0L
    private var calibrated = false
    private var totalFrames = 0L
    private var gain = 0
    private var confirmed = false
    private var aborted = false
    private var closed = false

    companion object {
        fun open(context: Context, speaker: Speaker, rate: Int, mixed: Boolean): BluetoothOutput {
            val manager = context.getSystemService(AudioManager::class.java)!!
            val device = manager.outputs().firstOrNull { it.bluetoothRoom() == speaker }
                ?: error("Bluetooth device disconnected")
            val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setSampleRate(rate).build()
            val minimum = AudioTrack.getMinBufferSize(rate, format.channelMask, format.encoding)
            check(minimum > 0) { "Bluetooth stereo unavailable" }
            val track = AudioTrack.Builder().setAudioAttributes(playback).setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minimum, rate * 4 * 80 / 1000)).build()
            val output = BluetoothOutput(context, device, rate, mixed, track)
            try {
                output.begin()
                return output
            } catch (failure: Throwable) {
                output.close()
                throw failure
            }
        }
    }

    private val removal = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (removed.any { it.id == device.id }) revoke()
        }
    }
    private val reroute = AudioRouting.OnRoutingChangedListener {
        synchronized(this) {
            if (!closed && confirmed && !runCatching { matches() }.getOrDefault(false)) revoke()
        }
    }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = revoke()
    }

    private fun begin() {
        check(track.setVolume(0f) == AudioTrack.SUCCESS && track.setPreferredDevice(device)) {
            "Android refused the Bluetooth output"
        }
        manager.registerAudioDeviceCallback(removal, handler)
        track.addOnRoutingChangedListener(reroute, handler)
        context.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            Context.RECEIVER_NOT_EXPORTED)
        track.play()
    }

    private fun matches(): Boolean {
        val route = if (Build.VERSION.SDK_INT >= 36) track.routedDevices.singleOrNull()
            else track.routedDevice
        return route?.id == device.id && route.type == device.type
    }

    @Synchronized
    private fun revoke() {
        if (closed || aborted) return
        aborted = true
        runCatching { track.setVolume(0f) }
        runCatching { track.pause() }
        runCatching { track.flush() }
    }

    @Synchronized
    fun close() {
        if (closed) return
        revoke()
        closed = true
        runCatching { context.unregisterReceiver(noisy) }
        runCatching { manager.unregisterAudioDeviceCallback(removal) }
        runCatching { track.removeOnRoutingChangedListener(reroute) }
        runCatching { track.release() }
    }

    fun append(pcm: ByteBuffer, offset: Int, bytes: Int) = fifo.append(pcm, offset, bytes)

    private fun write(data: ByteArray, offset: Int, size: Int): Int {
        val result = track.write(data, offset, size, AudioTrack.WRITE_NON_BLOCKING)
        check(result >= 0 && result % 4 == 0) { "Bluetooth output failed" }
        totalFrames += result / 4
        return result
    }

    /** Only the first 400 ms of a mixed route are needed for clock warmup.
     * AudioTimestamp is monotonic. Estimate when the next queued frame will
     * present. Some Bluetooth stacks expose no reliable hardware timestamp. */
    private fun pendingNs(now: Long): Long {
        if (firstStamp != null && track.getTimestamp(stamp) && stamp.framePosition > firstStamp!! &&
            stamp.framePosition <= totalFrames) {
            val predicted = stamp.nanoTime - now + (totalFrames - stamp.framePosition) * 1_000_000_000L / rate
            if (predicted in 0L..800_000_000L) return predicted
        }
        return BT_FALLBACK_MS * 1_000_000L
    }

    // At most 40 ms of work on any network turn. Non-blocking writes retain
    // their unread tail so a slow BT device cannot block AirPlay feedback.
    @Synchronized
    fun pump(primed: Boolean, volume: Int, offsetMs: Int): Boolean {
        check(!aborted && !closed) { "Bluetooth disconnected" }
        if (confirmed) {
            check(matches()) { "Bluetooth route changed" }
        } else if (matches()) confirmed = true
        val now = System.nanoTime()
        if (primed && confirmed && anchor == 0L) anchor = now
        val elapsed = now - anchor
        if (anchor == 0L || (mixed && elapsed < 400_000_000L)) {
            // A2DP timestamps often become available after playback starts.
            if (mixed && confirmed && firstStamp == null && now >= nextProbe) {
                if (track.getTimestamp(stamp)) firstStamp = stamp.framePosition
                nextProbe = now + 80_000_000L
            }
            for (i in 0..3) if (write(silence, 0, silence.size) < silence.size) break
            return confirmed
        }
        if (!calibrated) {
            if (mixed) fifo.start(elapsed, pendingNs(now), offsetMs)
            calibrated = true
        }
        if (mixed) fifo.adjust(offsetMs)
        if (volume != gain) {
            check(track.setVolume(volume / 100f) == AudioTrack.SUCCESS) { "Bluetooth gain unavailable" }
            gain = volume
        }
        for (i in 0..3) if (!fifo.drain(::write)) break
        return true
    }
}
