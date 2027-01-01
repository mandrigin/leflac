package app.nogarbo.leflac

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.media3.exoplayer.ExoPlayer

// Keep the original renderer and permissions in the offline APK.
internal class OutputRouter(context: Context, player: () -> ExoPlayer) {
    fun configure(builder: ExoPlayer.Builder) = builder
    fun remotePositionMs(): Long? = null
    fun close() = Unit
}

@Composable
internal fun OutputSelector() = Unit

@Composable
internal fun OutputWatermark(modifier: androidx.compose.ui.Modifier, local: @Composable () -> Unit) = local()
