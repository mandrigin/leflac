@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.nogarbo.leflac

import android.os.Handler
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.media3.exoplayer.ExoPlayer

internal class OutputRouter(private val context: Context, private val player: () -> ExoPlayer) {
    private val provider = DeckOutputProvider(context)
    private var route = DirectLink.current
    fun configure(builder: ExoPlayer.Builder) = builder
        .setRenderersFactory(DefaultRenderersFactory(context).setEnableAudioFloatOutput(true))
        .setAudioOutputProvider(provider)

    fun route(next: DirectLink?) {
        val deck = player()
        val previous = route
        route = next
        val rebuild = previous?.live == true || next?.live == true
        val prepared = deck.playbackState == Player.STATE_READY || deck.playbackState == Player.STATE_BUFFERING
        if (previous?.live == true) deck.pause()
        if (rebuild && prepared) deck.stop()
        // The other source owns Android focus only for a deliberate mixed session.
        deck.setAudioAttributes(deck.audioAttributes, next?.mixed != true)
        Handler(deck.playbackLooper).post { provider.link = next }
        if (rebuild && prepared) deck.prepare()
    }
    fun manageFocus() = route?.mixed != true
    fun remotePositionMs(): Long? = null
    fun close() = Unit
}

@Composable
internal fun OutputSelector() = Unit

@Composable
internal fun OutputWatermark(modifier: androidx.compose.ui.Modifier, local: @Composable () -> Unit) = local()
