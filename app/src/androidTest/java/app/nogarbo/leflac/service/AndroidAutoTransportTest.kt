package app.nogarbo.leflac.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import androidx.media3.common.Player
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.nogarbo.leflac.data.AndroidAutoVisualScheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class AndroidAutoTransportTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val service = ComponentName(context, AudioService::class.java)

    @Test fun exposesOneMediaBrowserWithProjectedMediaDescriptor() {
        val pm = context.packageManager
        val hosts = pm.queryIntentServices(
            Intent("android.media.browse.MediaBrowserService").setPackage(context.packageName), 0)
        assertEquals(listOf(service.className), hosts.map { it.serviceInfo.name })
        assertTrue(hosts.single().serviceInfo.exported)
        val info = pm.getApplicationInfo(context.packageName, android.content.pm.PackageManager.GET_META_DATA)
        val id = info.metaData.getInt("com.google.android.gms.car.application")
        context.resources.getXml(id).use {
            if (it.next() != org.xmlpull.v1.XmlPullParser.START_TAG) it.nextTag()
            assertEquals("automotiveApp", it.name)
            it.nextTag()
            assertEquals("uses", it.name)
            assertEquals("media", it.getAttributeValue(null, "name"))
        }
        for (scheme in AndroidAutoVisualScheme.entries) {
            val art = AndroidAutoLibrary(context).artworkUri(scheme)
            context.contentResolver.openInputStream(art)!!.use {
                assertNotNull("Controller must be able to decode $scheme artwork", BitmapFactory.decodeStream(it))
            }
        }
        assertThrows(java.io.FileNotFoundException::class.java) {
            context.contentResolver.openInputStream(Uri.parse("content://${context.packageName}.carart/private"))?.close()
        }
    }

    @Test fun media3PrefersTrackNavigation() = runBlocking {
        withContext(Dispatchers.Main) {
            val token = SessionToken(context, service)
            val browser = androidx.media3.session.MediaBrowser.Builder(context, token).buildAsync().await()
            try {
                assertFalse(browser.isCommandAvailable(Player.COMMAND_SEEK_BACK))
                assertFalse(browser.isCommandAvailable(Player.COMMAND_SEEK_FORWARD))
                val roots = browser.getChildren(AndroidAutoLibrary.ROOT_ID, 0, 4, null).await().value!!
                if (roots.any { it.mediaId == AndroidAutoLibrary.ALL_TRACKS_ID }) {
                    assertEquals(AndroidAutoLibrary.ALL_TRACKS_ID, roots.first().mediaId)
                }
            } finally {
                browser.release()
            }
        }
    }

    // Opt-in. Run on an isolated emulator containing only the generated signals.
    @Test fun projectedHostBrowsesSelectsAndSkipsSongs() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("carFixture") == "true" &&
            android.os.Build.MODEL.startsWith("sdk_gphone"))
        withTimeout(20_000L) {
            withContext(Dispatchers.Main) {
                val ready = CompletableDeferred<Unit>()
                val host = MediaBrowser(context, service, object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() { ready.complete(Unit) }
                    override fun onConnectionFailed() { ready.completeExceptionally(IllegalStateException()) }
                }, null)
                suspend fun children(id: String): List<MediaBrowser.MediaItem> {
                    val page = CompletableDeferred<List<MediaBrowser.MediaItem>>()
                    host.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
                        override fun onChildrenLoaded(parentId: String, children: List<MediaBrowser.MediaItem>) {
                            page.complete(children)
                        }
                        override fun onError(parentId: String) {
                            page.completeExceptionally(IllegalStateException(parentId))
                        }
                    })
                    return page.await()
                }
                host.connect()
                try {
                    ready.await()
                    val songs = children(host.root).first()
                    assertEquals(AndroidAutoLibrary.ALL_TRACKS_ID, songs.mediaId)
                    val tracks = children(songs.mediaId!!)
                    assertTrue(tracks.size >= 2 && tracks.all { it.isPlayable })
                    check(tracks.all { it.description.title.toString() in setOf("signal", "lf-car-321", "lf-car-512") }) {
                        "Use an isolated emulator with only the synthetic signals"
                    }
                    val controller = MediaController(context, host.sessionToken)
                    val transport = controller.transportControls
                    fun current() = controller.metadata?.description?.mediaId
                    suspend fun awaitState(name: String, test: () -> Boolean) {
                        repeat(100) {
                            if (test()) return
                            delay(25)
                        }
                        fail("$name failed at ${current()}: ${controller.playbackState}")
                    }
                    assertNotEquals(PlaybackState.STATE_PLAYING, controller.playbackState?.state)
                    transport.playFromMediaId(tracks[0].mediaId, null)
                    awaitState("playFromMediaId") {
                        current() == tracks[0].mediaId && controller.playbackState?.state == PlaybackState.STATE_PLAYING
                    }
                    transport.pause()
                    awaitState("pause") { controller.playbackState?.state == PlaybackState.STATE_PAUSED }
                    val actions = controller.playbackState!!.actions
                    assertTrue(actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
                    assertTrue(actions and PlaybackState.ACTION_SEEK_TO != 0L)
                    assertEquals(0L, actions and (PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD))
                    transport.skipToNext()
                    awaitState("NEXT") { current() == tracks[1].mediaId }
                    transport.seekTo(4100L)
                    awaitState("absolute seek") { (controller.playbackState?.position ?: 0L) > 3900 }
                    assertTrue(controller.playbackState!!.actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
                    transport.skipToPrevious()
                    awaitState("PREV beyond three seconds") { current() == tracks[0].mediaId }
                    transport.prepareFromUri(Uri.parse(tracks[1].mediaId), null)
                    awaitState("prepareFromUri") { current() == tracks[1].mediaId }
                    assertTrue(controller.queue.orEmpty().size >= 2)
                    assertNotEquals(PlaybackState.STATE_PLAYING, controller.playbackState?.state)
                } finally {
                    host.disconnect()
                }
            }
        }
    }
}
