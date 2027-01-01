package app.nogarbo.leflac.data

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.nogarbo.leflac.service.AudioService
import app.nogarbo.leflac.service.UpNextQueue
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

// Opt-in round-trip on a disposable emulator with a synthetic signal.flac.
// Run the stages in order using scripts/check_deck_link.sh.
class DeckLinkDeviceTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = app.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
    private val fixture = "instrumentation://deck-link"
    private val digest = "0a".repeat(16)
    private val peer = if (app.packageName.endsWith(".offline")) "app.nogarbo.leflac" else "app.nogarbo.leflac.offline"

    // Instrumentation exits abruptly. Flush asynchronous edits before the
    // next stage opens the provider in a fresh process.
    private fun flush() {
        listOf(PREFERENCES_FILE, "flac_stats_v2", "flac_mix_segments_v1", "flac_profiles_v4").forEach {
            assertTrue(app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().commit())
        }
    }

    @Test fun companionRoundTrip() = runBlocking {
        val stage = InstrumentationRegistry.getArguments().getString("deckStage")
        assumeTrue(stage != null && android.os.Build.MODEL.startsWith("sdk_gphone"))
        val id = LocalAudioLibrary(app).load().allTracks.first { it.title == "signal" }.uri.toString()
        val ids = JSONArray(listOf(id, id)).toString()
        val pending = JSONArray(listOf(id)).toString()
        when (stage) {
            "seed" -> {
                assertEquals("app.nogarbo.leflac", app.packageName)
                AndroidAutoVisualScheme.write(app, AndroidAutoVisualScheme.FIELD)
                assertTrue(prefs.edit().stamp("is_shuffle").putBoolean("is_shuffle", true)
                    .stamp("theme_mode").putInt("theme_mode", 2)
                    .stamp("runtime_ms").putLong("runtime_ms", 5_000_000_000L)
                    .putString("private", "must stay local")
                    .stamp(QUEUE).putString("playback_last_media_id", id)
                    .putLong("playback_last_position_ms", 1200L)
                    .putString("playback_future_media_ids", ids)
                    .putString("playback_up_next_media_ids", pending).commit())
                PlayStatsStore.savePosition(app, fixture, 1L)
                PlayStatsStore.savePosition(app, fixture, 123456L)
                MixSegmentStore.updateCueMap(app, fixture, 60_000L, listOf(23_000L))
                TrackProfileStore.put(app, fixture, TrackProfileStore.Profile(bpm = 170))
                GZIPOutputStream(File(app.cacheDir, "analysis_$digest.json.gz").outputStream())
                    .bufferedWriter().use { it.write("analysis fixture") }
                flush()
                return@runBlocking
            }
            "denied" -> {
                assertNull(DeckLink.analysis(app, digest))
                assertFalse(DeckLink.pull(app))
                return@runBlocking
            }
            "receive" -> {
                assertEquals("app.nogarbo.leflac.offline", app.packageName)
                assertTrue(DeckLink.pull(app, includeQueue = false))
                assertEquals(AndroidAutoVisualScheme.FIELD, AndroidAutoVisualScheme.read(app))
                assertTrue(prefs.getBoolean("is_shuffle", false))
                assertEquals(2, prefs.getInt("theme_mode", -1))
                assertEquals(5_000_000_000L, prefs.getLong("runtime_ms", -1))
                assertFalse(prefs.contains("private"))
                assertEquals(123456L, PlayStatsStore.getPosition(app, fixture))
                assertEquals(170, TrackProfileStore.get(app, fixture)?.bpm)
                assertEquals(listOf(23_000L), MixSegmentStore.get(app, fixture)?.cuePointsMs)
                val stream = requireNotNull(DeckLink.analysis(app, digest))
                assertEquals("analysis fixture", GZIPInputStream(stream).bufferedReader().use { it.readText() })
                assertThrows(java.io.FileNotFoundException::class.java) {
                    app.contentResolver.openInputStream(Uri.parse("content://$peer.deck/other-file"))?.close()
                }
                assertTrue(DeckLink.pull(app))
                assertFalse(DeckLink.pull(app))
                assertEquals(ids, prefs.getString("playback_future_media_ids", null))
                assertEquals(pending, prefs.getString("playback_up_next_media_ids", null))
                AndroidAutoVisualScheme.write(app, AndroidAutoVisualScheme.POCKET)
                PlayStatsStore.savePosition(app, fixture, 789012L)
            }
            "return" -> {
                assertEquals("app.nogarbo.leflac", app.packageName)
                assertTrue(DeckLink.pull(app))
                assertEquals(AndroidAutoVisualScheme.POCKET, AndroidAutoVisualScheme.read(app))
                assertEquals(789012L, PlayStatsStore.getPosition(app, fixture))
            }
            else -> error("Invalid stage")
        }
        val revision = prefs.queueRevision()
        val expected = if (stage == "receive") 1200L else 3000L
        withTimeout(10_000) {
            withContext(Dispatchers.Main) {
                val token = SessionToken(app, ComponentName(app, AudioService::class.java))
                val browser = MediaBrowser.Builder(app, token).buildAsync().await()
                try {
                    while (browser.mediaItemCount < 2 || browser.playbackState != androidx.media3.common.Player.STATE_READY) delay(20)
                    assertEquals(id, browser.currentMediaItem?.mediaId)
                    assertEquals(expected, browser.currentPosition)
                    assertTrue(UpNextQueue.isMarked(browser.getMediaItemAt(1)))
                    assertFalse(browser.playWhenReady)
                    assertEquals(revision, prefs.queueRevision())
                    if (stage == "receive") {
                        browser.seekTo(3000L)
                        while (prefs.getLong("playback_last_position_ms", 0) != 3000L) delay(20)
                        assertTrue(prefs.queueRevision() > revision)
                        assertFalse(DeckLink.pull(app))
                    }
                } finally {
                    browser.release()
                }
            }
        }
        flush()
    }
}
