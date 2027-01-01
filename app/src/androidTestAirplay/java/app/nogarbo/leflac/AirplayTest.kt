@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.nogarbo.leflac

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class AirplayTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var deck: ExoPlayer
    private val router = OutputRouter(context) { deck }

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(timeoutMs: Long = 8000, check: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        do {
            var done = false
            main {
                assertNull(deck.playerError)
                done = check()
            }
            if (done) return
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < until)
        main { fail("Timed out at ${deck.currentMediaItemIndex}/${deck.currentPosition}, ${OutputRouter.route.value}") }
    }

    @Test fun refusedConnectionReturnsToLocal() {
        main {
            deck = router.configure(ExoPlayer.Builder(context)).build()
            router.select(Speaker("Unavailable", "127.0.0.1", 1))
        }
        try {
            await { OutputRouter.route.value == Route() }
        } finally {
            main { deck.release(); router.close() }
        }
    }

    // Opt in with the emulator fixture in docs/AIRPLAY.md.
    @Test fun streamThroughReceiver() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("airplayFixture") == "true")
        val file = File(context.cacheDir, "airplay-test.flac")
        assertTrue(file.isFile)
        main {
            deck = router.configure(ExoPlayer.Builder(context)).build()
            deck.setMediaItems(List(10) {
                MediaItem.Builder().setMediaId("track-$it").setUri(Uri.fromFile(file)).build()
            })
            deck.prepare()
            router.select(Speaker("Fixture", "10.0.2.2", 17420))
        }
        try {
            await { OutputRouter.route.value.speaker != null && !OutputRouter.route.value.connecting }
            main {
                router.buffer(4)
                router.volume(30)
                assertEquals(30, OutputRouter.route.value.volume)
                deck.play()
            }
            SystemClock.sleep(650)
            main { assertTrue("RTP delay", deck.currentPosition < 250) }
            await { deck.currentPosition > 500 && (router.health?.value?.fillMs ?: 0) > 2500 }
            main {
                router.buffer(1)
                router.volume(25)
                deck.pause()
            }
            SystemClock.sleep(300)
            main {
                assertFalse(deck.isPlaying)
                deck.seekTo(3000)
                deck.play()
            }
            await { deck.currentPosition > 3300 }
            main { router.buffer(4) }
            await { deck.currentMediaItemIndex == 1 && deck.currentPosition > 300 }
            main { assertEquals(10, deck.mediaItemCount) }
            await(40000) { OutputRouter.route.value == Route() }
            main {
                assertFalse(deck.playWhenReady)
                assertEquals(10, deck.mediaItemCount)
                assertTrue(deck.currentMediaItemIndex >= 4)
                assertNotEquals(Player.STATE_ENDED, deck.playbackState)
            }
        } finally {
            main { deck.release(); router.close() }
        }
    }
}
