package app.nogarbo.tx

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nogarbo.leflac.Speaker
import app.nogarbo.direct.PcmPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    internal var lastTouch by mutableLongStateOf(android.os.SystemClock.elapsedRealtime())
        private set

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastTouch = android.os.SystemClock.elapsedRealtime()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent { Transmitter() }
    }
}

private data class Patch(val previous: List<Input>, val sources: List<Input>, val selected: Input, val depth: BufferDepth, val levels: Levels)

@Composable
private fun MainActivity.Transmitter() {
    val status by TxService.status.collectAsStateWithLifecycle()
    val engaged = status.stage.active
    val monitoring = status.stage == Stage.MONITOR
    val routing = status.stage == Stage.LIVE || status.stage == Stage.CONNECTING
    // Deliberately ephemeral. Never replay a pending request after process
    // death, configuration change, denied permission or cancelled consent.
    var request by remember { mutableStateOf<Patch?>(null) }
    var warning by remember { mutableStateOf("") }
    val sources = status.inputs
    var receivers by remember { mutableStateOf(status.speakers) }
    val rooms = if (engaged) status.speakers else receivers
    var depth by rememberSaveable { mutableStateOf(BufferDepth.SHORT) }
    var levels by rememberSaveable { mutableStateOf(status.levels) }
    var wasEngaged by rememberSaveable { mutableStateOf(engaged) }
    LaunchedEffect(engaged) {
        if (wasEngaged && !engaged) levels = levels.copy(out = START_VOLUME)
        wasEngaged = engaged
    }
    var picker by remember { mutableStateOf("") }
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val patch = request
        request = null
        if (result.resultCode == Activity.RESULT_OK && result.data != null && patch != null &&
            patch.previous == TxService.status.value.inputs) {
            TxService.monitor(this, patch.sources, result.resultCode, result.data!!, patch.depth, patch.levels, receivers)
            if (TxService.status.value.stage == Stage.OPENING) rememberPick(patch.selected)
        } else warning = "Sharing cancelled. Output off."
    }
    fun consent() {
        if (request == null) return
        if (!getSystemService(NotificationManager::class.java)!!.areNotificationsEnabled()) {
            request = null
            warning = "Enable TX notifications to keep Stop available."
            return
        }
        val patch = request ?: return
        if (patch.sources.all { it.direct }) {
            request = null
            TxService.monitor(this, patch.sources, Activity.RESULT_OK, null, patch.depth, patch.levels, receivers)
            if (TxService.status.value.stage == Stage.OPENING) rememberPick(patch.selected)
            return
        }
        try {
            grant.launch(getSystemService(MediaProjectionManager::class.java)!!.createScreenCaptureIntent())
        } catch (_: RuntimeException) {
            request = null
            warning = "Android playback sharing unavailable."
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.all { ok -> ok } && it.isNotEmpty()) consent()
        else {
            request = null
            warning = "Access denied. Check TX permissions in Android settings."
        }
    }

    LaunchedEffect(engaged) { if (!engaged) picker = "" }
    val prefs = remember { NightSettings.preferences(this) }
    var display by remember { mutableStateOf(NightSettings.load(prefs)) }
    var manual by remember(status.stage, status.sharing) { mutableStateOf(false) }
    if (powerSavingDisplay(status, picker.isEmpty(), display, manual) { manual = false }) return
    if (picker == "DISPLAY") {
        DisplaySettings(display, change = { display = it; it.save(prefs) },
            show = { picker = ""; manual = true }, close = { picker = "" }, sharing = status.sharing)
    }
    Console(status, sources, rooms,
        warning = warning, pending = request != null || status.stage == Stage.OPENING,
        depth = if (routing) status.depth else depth, setDepth = { depth = it },
        levels = if (engaged) status.levels else levels,
        setLevel = { fader, value ->
            if (!engaged || monitoring || status.stage == Stage.LIVE) {
                levels = status.levels.takeIf { engaged }?.set(fader, value) ?: levels.set(fader, value)
                if (engaged) TxService.setLevel(fader, value)
            }
        },
        choose = { picker = it; warning = "" },
        start = {
            if (monitoring && request == null && lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED) {
                TxService.transmit(rooms, depth)
            }
        },
        stop = { TxService.stop(this) }, display = display)
    if (picker == "MIX" && !routing && rooms.isNotEmpty()) {
        val mix = if (engaged) status.levels else levels
        fun adjust(value: Levels) {
            levels = value
            if (monitoring) TxService.selectRooms(rooms, value)
        }
        RoomMixer(status.copy(speakers = rooms, levels = mix), close = { picker = "" },
            trim = { index, value -> adjust(mix.setTrim(index, value)) },
            master = { adjust(mix.set(Fader.OUT, it)) }, stop = { TxService.stop(this) },
            offset = { adjust(mix.copy(bluetoothOffsetMs = it)) })
    } else if (picker == "MIX" && status.stage == Stage.LIVE) {
        RoomMixer(status, close = { picker = "" }, trim = { room, value -> TxService.setTrim(room, value) },
            master = { TxService.setLevel(Fader.OUT, it) }, stop = { TxService.stop(this) },
            offset = { TxService.setBluetoothOffset(it) })
    } else if ((!engaged || monitoring) && (picker == "A" || picker == "B" || picker == "OUT")) {
        val close = { picker = "" }
        if (picker == "OUT") Speakers(this, rooms, if (monitoring) status.levels else levels, close) { next, mix ->
            receivers = next
            levels = mix
            TxService.selectRooms(next, mix)
            close()
        }
        else Sources(this, sources, if (picker == "A") 0 else 1, close) { selected ->
            val index = if (picker == "A") 0 else 1
            close()
            levels = if (monitoring) status.levels else levels
            if (selected == null && index == 0 && sources.size == 2) {
                levels = levels.copy(a = levels.b, b = 100)
            }
            val next = sources.toMutableList().apply {
                if (index < size) removeAt(index)
                if (selected != null) add(minOf(index, size), selected)
            }
            if (next.isEmpty()) {
                TxService.stop(this)
            } else if (monitoring && (sources.any { !it.direct } || next.all { it.direct })) {
                if (next != sources) {
                    TxService.repatch(next, levels)
                    if (selected != null) rememberPick(selected)
                }
            } else if (selected != null && request == null && validSelection(next, Process.myUid())) {
                request = Patch(sources, next, selected, depth, levels)
                warning = ""
                val needed = listOfNotNull(Manifest.permission.POST_NOTIFICATIONS,
                    Manifest.permission.RECORD_AUDIO.takeIf { next.any { !it.direct } })
                    .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                if (needed.isEmpty()) consent() else permissions.launch(needed.toTypedArray())
            }
        }
    }
}

private fun Context.rememberPick(input: Input) {
    val history = getSharedPreferences("input_counts", Context.MODE_PRIVATE)
    val count = history.getInt(input.pkg, 0)
    if (count < Int.MAX_VALUE) history.edit().putInt(input.pkg, count + 1).apply()
}

@Suppress("DEPRECATION")
internal suspend fun launchers(context: Context): List<Input> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val counts = context.getSharedPreferences("input_counts", Context.MODE_PRIVATE).all
    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .distinctBy { it.activityInfo.packageName }.mapNotNull { entry ->
            val app = entry.activityInfo.applicationInfo
            if (app.uid == Process.myUid() || !Process.isApplicationUid(app.uid)) return@mapNotNull null
            val info = runCatching { pm.getPackageInfo(app.packageName,0) }.getOrNull() ?: return@mapNotNull null
            if (info.sharedUserId != null) return@mapNotNull null
            val direct = app.packageName == PcmPort.DECK && PcmPort.available(context)
            Input(app.packageName, if (direct) "LF-1 Direct" else entry.loadLabel(pm).toString(), app.uid, direct)
        }.sortedWith(inputOrder(counts))
}
