package app.nogarbo.tx

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.InetAddresses
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.ParcelFileDescriptor
import android.os.Process
import app.nogarbo.leflac.Speaker
import app.nogarbo.direct.PcmPort
import java.net.Inet4Address
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Stage { OFF, OPENING, MONITOR, CONNECTING, LIVE, STOPPING, ERROR }

internal val Stage.active get() = this != Stage.OFF && this != Stage.ERROR && this != Stage.STOPPING

internal data class Status(
    val stage: Stage = Stage.OFF,
    val inputs: List<Input> = emptyList(),
    val speakers: List<Speaker> = emptyList(),
    val peaks: List<Float> = emptyList(),
    val message: String = "",
    val startedMs: Long = 0L,
    val depth: BufferDepth = BufferDepth.SHORT,
    val levels: Levels = Levels(),
    val pcm: String = ""
)

class TxService : Service() {
    private data class Request(val consent: Intent?)

    internal companion object {
        private const val START = "app.nogarbo.tx.START"
        private const val STOP = "app.nogarbo.tx.STOP"
        private const val CHANNEL = "tx"
        private const val NOTICE = 1
        @Volatile var dimmed = false
        private val state = MutableStateFlow(Status())
        val status: StateFlow<Status> = state.asStateFlow()

        // Keep the one-use result in process memory. Neither a service restart
        // nor replaying an Intent can re-arm a previous capture session.
        private var pending: Request? = null

        fun monitor(context: Context, inputs: List<Input>, resultCode: Int, data: Intent?, depth: BufferDepth,
                    levels: Levels, speakers: List<Speaker>) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val upgrade = state.value.stage == Stage.MONITOR && state.value.inputs.all { it.direct }
            if (!upgrade && state.value.stage != Stage.OFF && state.value.stage != Stage.ERROR) return
            val capture = inputs.any { !it.direct }
            if ((capture && (data == null || resultCode != Activity.RESULT_OK)) || !validSelection(inputs, Process.myUid())) {
                state.value = Status(Stage.ERROR, message = "Select an app and grant playback access")
                return
            }
            val notifications = context.getSystemService(NotificationManager::class.java)!!
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "Audio transmission", NotificationManager.IMPORTANCE_LOW)
            )
            if (!notifications.visible() ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
                (capture && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)) {
                state.value = Status(Stage.ERROR, message = "Enable playback and TX notification permissions")
                return
            }
            pending = Request(data)
            state.value = Status(Stage.OPENING, inputs.toList(), speakers.toList(), depth = depth, levels = levels)
            if (upgrade) return
            try {
                context.startForegroundService(Intent(context, TxService::class.java).setAction(START))
            } catch (_: RuntimeException) {
                pending = null
                state.value = Status(Stage.ERROR, message = "Open TX and grant playback access again")
            }
        }

        private fun NotificationManager.visible(): Boolean =
            areNotificationsEnabled() &&
                (getNotificationChannel(CHANNEL)?.importance ?: 0) > NotificationManager.IMPORTANCE_NONE

        private fun validSpeaker(speaker: Speaker): Boolean {
            if (speaker.isBluetooth) return speaker.bluetoothId!! > 0 && speaker.host.isEmpty() && speaker.port == 0
            if (!InetAddresses.isNumericAddress(speaker.host) || speaker.port !in 1..65535) return false
            val ip = InetAddresses.parseNumericAddress(speaker.host)
            return ip is Inet4Address && !ip.isLoopbackAddress && !ip.isAnyLocalAddress && !ip.isMulticastAddress
        }

        fun repatch(inputs: List<Input>, levels: Levels) {
            if (!validSelection(inputs, Process.myUid())) return
            state.update {
                if (it.stage != Stage.MONITOR) it
                else Status(Stage.OPENING, inputs.toList(), it.speakers, depth = it.depth, levels = levels)
            }
        }

        fun selectRooms(speakers: List<Speaker>, levels: Levels) {
            if (speakers.isNotEmpty() && !validRooms(speakers)) return
            state.update {
                if (it.stage != Stage.MONITOR) it
                else it.copy(speakers = speakers.toList(), levels = levels)
            }
        }

        fun setBluetoothOffset(ms: Int) {
            state.update {
                if (it.stage == Stage.LIVE && it.speakers.any { s -> s.isBluetooth } && it.speakers.size > 1)
                    it.copy(levels = it.levels.copy(bluetoothOffsetMs = ms.coerceIn(-500, 500)))
                else it
            }
        }

        fun setTrim(room: Int, percent: Int) {
            state.update {
                if (it.stage != Stage.LIVE || room !in it.speakers.indices) it
                else it.copy(levels = it.levels.setTrim(room, percent))
            }
        }

        // Only a separate hold (or accessible confirmation) can arm a live
        // output. Consent, a new selection and notification taps never do.
        fun transmit(speakers: List<Speaker>, depth: BufferDepth) {
            if (!validRooms(speakers) || !speakers.all(::validSpeaker)) return
            state.update {
                if (it.stage != Stage.MONITOR || it.speakers != speakers) it
                else it.copy(stage = Stage.CONNECTING, depth = depth,
                    message = "", peaks = emptyList())
            }
        }

        fun setLevel(fader: Fader, percent: Int) {
            state.update { current ->
                if (current.stage != Stage.LIVE && current.stage != Stage.MONITOR) current
                else current.copy(levels = current.levels.set(fader, percent))
            }
        }

        fun stop(context: Context) {
            check(Looper.myLooper() == Looper.getMainLooper())
            if (state.value.stage.active) {
                pending = null
                state.update { it.copy(stage = Stage.STOPPING) }
                val service = Intent(context, TxService::class.java)
                if (!context.stopService(service)) state.value = Status()
            }
        }
    }

    private val scope = MainScope()
    private val notifications by lazy { getSystemService(NotificationManager::class.java)!! }
    private var worker: Job? = null
    private var projection: MediaProjection? = null
    private var screenWatching = false
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { if (projection != null) stopCapture() }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stopCapture()
    }

    override fun onBind(intent: Intent) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopCapture()
            return START_NOT_STICKY
        }
        if (worker != null) return START_NOT_STICKY
        val request = pending
        pending = null
        if (intent?.action != START || request == null || state.value.stage != Stage.OPENING) {
            stopSelf()
            return START_NOT_STICKY
        }
        worker = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var finalStatus = Status()
            try {
                // Configure projection only for non-deck inputs. Adding the
                // first such input requires a fresh Android grant.
                var token = request.consent
                var relay: PlaybackRelay? = null
                var previewLink: ParcelFileDescriptor? = null
                // A virtual output has no AudioTrack wake lock. Renew only from
                // the active worker, with a hard expiry if it ever stalls.
                val wake = getSystemService(PowerManager::class.java)!!
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LF1:Direct")
                    .apply { setReferenceCounted(false) }
                var renewAt = 0L
                fun checkSession(inputs: List<Input>) {
                    verify(inputs)
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (inputs.any { !it.direct }) {
                        if (wake.isHeld) wake.release()
                        renewAt = 0L
                    } else if (now >= renewAt) {
                        wake.acquire(90_000)
                        renewAt = now + 45_000
                    }
                }
                try {
                    while (state.value.stage == Stage.OPENING) {
                        val patch = state.value
                        val capture = patch.inputs.any { !it.direct }
                        val direct = patch.inputs.any { it.direct }
                        val type = (if (capture) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0) or
                            (if (direct) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
                        if (!capture) releaseProjection()
                        startForeground(NOTICE, notice(patch), type)
                        checkSession(patch.inputs)
                        if (capture && projection == null) {
                            val consent = token ?: pending?.consent ?: error("Select the app and share playback again")
                            token = null
                            pending = null
                            registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
                            screenWatching = true
                            projection = getSystemService(MediaProjectionManager::class.java)!!
                                .getMediaProjection(Activity.RESULT_OK, consent) ?: error("Playback access denied")
                            projection!!.registerCallback(callback, Handler(mainLooper))
                        }
                        val records = projection?.let { AppPlaybackInputs(it) }
                        val source = if (direct) DirectInputs(applicationContext, records,
                            connecting = { state.value.stage == Stage.CONNECTING },
                            hold = { previewLink = it },
                            format = { format -> state.update { it.copy(pcm = format) } })
                        else requireNotNull(records)
                        val current = PlaybackRelay(source, applicationContext)
                        relay = current
                        withContext(Dispatchers.IO) {
                            current.preview(patch.inputs, { checkSession(patch.inputs) }, { state.value }) { peaks, message ->
                                state.update {
                                    if (it.inputs == patch.inputs && (it.stage == Stage.OPENING || it.stage == Stage.MONITOR))
                                        it.copy(stage = Stage.MONITOR, peaks = peaks, message = message)
                                    else it
                                }
                            }
                        }
                    }
                    val live = state.value
                    if (live.stage != Stage.CONNECTING) return@launch
                    notifications.notify(NOTICE, notice(live))
                    val current = requireNotNull(relay)
                    withContext(Dispatchers.IO) {
                        current.run(live.inputs, live.speakers, live.depth,
                            verify = { checkSession(live.inputs) },
                            levels = { state.value.levels }
                        ) { start, peaks, message ->
                            state.update { snapshot ->
                                if (snapshot.stage != Stage.CONNECTING && snapshot.stage != Stage.LIVE) snapshot
                                else snapshot.copy(stage = Stage.LIVE, startedMs = start, peaks = peaks, message = message)
                            }
                        }
                    }
                } finally {
                    if (wake.isHeld) wake.release()
                    previewLink?.close()
                }
            } catch (_: CancellationException) {
                // Explicit STOP, task removal, lock screen or revoked consent.
            } catch (_: SecurityException) {
                finalStatus = Status(Stage.ERROR, message = "Grant playback and notification access again")
            } catch (failure: IllegalStateException) {
                finalStatus = Status(Stage.ERROR, message = failure.message ?: "Transmission stopped")
            } catch (_: java.io.IOException) {
                finalStatus = Status(Stage.ERROR, message = "LF-1 Direct disconnected")
            } catch (_: RuntimeException) {
                finalStatus = Status(Stage.ERROR, message = "App playback capture unavailable")
            } catch (_: LinkageError) {
                finalStatus = Status(Stage.ERROR, message = "AirPlay engine unavailable")
            } finally {
                pending = null
                releaseProjection()
                stopForeground(STOP_FOREGROUND_REMOVE)
                // Revoking the projection can make the final read return
                // ERROR_DEAD_OBJECT while the worker is being cancelled.
                state.value = when {
                    !unlocked() && state.value.inputs.any { !it.direct } -> Status(message = "Sharing ended · phone locked")
                    state.value.stage == Stage.STOPPING -> Status()
                    else -> finalStatus
                }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun unlocked() = getSystemService(PowerManager::class.java)!!.isInteractive &&
        !getSystemService(KeyguardManager::class.java)!!.isDeviceLocked

    private fun verify(inputs: List<Input>) {
        val capture = inputs.any { !it.direct }
        if (capture) check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Grant playback access"
        }
        check(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            notifications.visible()) {
            "Enable TX notifications to transmit"
        }
        if (capture && !unlocked()) throw CancellationException("Phone locked")
        for (input in inputs) {
            if (input.direct) check(input.pkg == PcmPort.DECK && PcmPort.available(this)) {
                "Update LF-1 OFF to use Direct"
            }
            val info = try {
                packageManager.getPackageInfo(input.pkg, PackageManager.PackageInfoFlags.of(0))
            } catch (_: PackageManager.NameNotFoundException) {
                error("Selected app unavailable")
            }
            // Shared UIDs cannot be isolated with the playback capture API.
            @Suppress("DEPRECATION")
            check(Process.isApplicationUid(input.uid) && info.applicationInfo?.uid == input.uid &&
                info.sharedUserId == null && packageManager.getPackagesForUid(input.uid)?.singleOrNull() == input.pkg) {
                "Selected app cannot be isolated"
            }
        }
    }

    private fun notice(request: Status): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(this, 0, Intent(this, TxService::class.java).setAction(STOP), flags)
        val launch = requireNotNull(packageManager.getLaunchIntentForPackage(packageName))
        val show = PendingIntent.getActivity(this, 0, launch, flags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tx)
            .setContentTitle(if (request.stage == Stage.CONNECTING || request.stage == Stage.LIVE)
                "TX · ${request.speakers.roomLabel}" else "TX · Local preview · Output off")
            .setContentText(request.inputs.joinToString(" + ") { it.label })
            .setOnlyAlertOnce(true)
            .setContentIntent(show)
            .setDeleteIntent(stop)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "STOP", stop).build())
            .build()
    }

    private fun releaseProjection() {
        if (screenWatching) {
            runCatching { unregisterReceiver(screen) }
            screenWatching = false
        }
        projection?.let {
            projection = null
            runCatching { it.unregisterCallback(callback) }
            runCatching { it.stop() }
        }
    }

    private fun stopCapture() {
        if (worker?.isActive == true) {
            state.update { it.copy(stage = Stage.STOPPING) }
            worker?.cancel()
        }
        releaseProjection()
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) = stopCapture()

    override fun onDestroy() {
        stopCapture()
        scope.cancel()
        if (worker == null && state.value.stage == Stage.STOPPING) state.value = Status()
        super.onDestroy()
    }
}
