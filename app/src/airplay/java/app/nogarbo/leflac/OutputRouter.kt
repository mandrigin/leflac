@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.nogarbo.leflac

import android.content.Context
import android.os.Handler
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow

internal data class Speaker(val name: String, val host: String, val port: Int, val model: String = "")
internal data class Route(val speaker: Speaker? = null, val connecting: Boolean = false, val volume: Int = 25) {
    val onHomePod: Boolean get() = !connecting && speaker?.isHomePod == true
}

internal class OutputRouter(private val context: Context, private val player: () -> ExoPlayer) {
    companion object {
        val route = MutableStateFlow(Route())
    }

    private val provider = RoutingProvider(context)
    private val scope = MainScope()
    private val prefs = context.getSharedPreferences("airplay", Context.MODE_PRIVATE)
    val reserve = MutableStateFlow(prefs.getInt("seconds", 4).takeIf { it in listOf(1,2,4,8) } ?: 4)
    val health get() = active?.health
    private val network = java.util.concurrent.Executors.newSingleThreadExecutor { work ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
            work.run()
        }, "LF-1 RTP")
    }.asCoroutineDispatcher()

    fun buffer(seconds: Int) {
        if (seconds !in listOf(1, 2, 4, 8)) return
        reserve.value = seconds
        prefs.edit().putInt("seconds", seconds).apply()
        active?.control(seconds)
    }

    fun volume(percent: Int) {
        val session = active ?: return
        val level = percent.coerceIn(0, 100)
        session.control(reserve.value, level)
        route.value = route.value.copy(volume = level)
    }
    private var worker: Job? = null
    private var active: AirplaySession? = null

    fun configure(builder: ExoPlayer.Builder): ExoPlayer.Builder {
        // Keep MediaSession requests local even with INTERNET granted for RAOP.
        val local = ResolvingDataSource.Factory(DefaultDataSource.Factory(context)) { spec ->
            when (spec.uri.scheme) {
                "content", "file", "android.resource", "asset", null -> spec
                else -> throw java.io.IOException("Only local media is supported")
            }
        }
        return builder.setMediaSourceFactory(DefaultMediaSourceFactory(local))
            .setAudioOutputProvider(provider)
    }

    // MediaController extrapolates between session updates. During the RTP
    // lead-in use the actual renderer clock for the pre-analysed visuals.
    fun remotePositionMs(): Long? = if (active != null) player().currentPosition else null

    fun select(speaker: Speaker?) {
        if (speaker == route.value.speaker) return
        worker?.cancel()
        if (active != null) switch(null, pause = speaker != null)
        route.value = Route(speaker, connecting = speaker != null)
        if (speaker == null) return
        val session = AirplaySession(speaker, reserve.value)
        worker = scope.launch {
            val result = withContext(network) {
                session.run {
                    session.control(reserve.value)
                    switch(session, pause = false)
                    route.value = Route(speaker)
                }
            }
            val lost = active === session
            if (lost) switch(null, pause = true)
            route.value = Route()
            val message = when {
                lost -> "Speaker disconnected · Playback paused"
                result == -2 -> "Speaker requires a PIN · Transient pairing only"
                else -> "Could not connect · Check Wi-Fi and speaker access"
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun switch(session: AirplaySession?, pause: Boolean) {
        val deck = player()
        val prepared = deck.playbackState == Player.STATE_READY || deck.playbackState == Player.STATE_BUFFERING
        if (pause) deck.pause()
        // Stop releases the old output while preserving playWhenReady, queue
        // and current position. Order the provider change with renderer work.
        if (prepared) deck.stop()
        Handler(deck.playbackLooper).post { provider.remote = session }
        active = session
        deck.setWakeMode(if (session == null) C.WAKE_MODE_NONE else C.WAKE_MODE_NETWORK)
        if (prepared) deck.prepare()
    }

    fun close() {
        scope.cancel()
        network.close()
        route.value = Route()
    }
}
