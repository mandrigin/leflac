package app.nogarbo.leflac.data

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.time.Instant
import org.json.JSONArray

private const val AP = "app.nogarbo.leflac"
private const val OFF = "$AP.offline"
private const val REV = "@deck/"
private const val END = "END"
internal const val QUEUE = "playback_"
private val stores = listOf(PREFERENCES_FILE, "flac_stats_v2", "flac_mix_segments_v1", "flac_profiles_v4")
private val settings = setOf("theme_mode", "ui_voice", KEY_ANDROID_AUTO_VISUAL_SCHEME, "is_shuffle", "runtime_ms")
private val queueKeys = listOf("playback_last_media_id", "playback_last_position_ms",
    "playback_up_next_media_ids", "playback_future_media_ids")

private val Context.peer get() = if (packageName == AP) OFF else AP
private fun Context.trustedPeer(): Boolean {
    val info = packageManager.resolveContentProvider("$peer.deck", 0) ?: return false
    return info.packageName == peer &&
        packageManager.checkSignatures(packageName, peer) == PackageManager.SIGNATURE_MATCH &&
        checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED &&
        packageManager.checkPermission(Manifest.permission.READ_MEDIA_AUDIO, peer) == PackageManager.PERMISSION_GRANTED
}

// Store revisions alongside the original data in the same atomic preferences
// edit. Unversioned records from older APKs have revision zero and survive.
internal fun SharedPreferences.Editor.stamp(key: String): SharedPreferences.Editor {
    val now = Instant.now()
    return putLong(REV + key, now.epochSecond * 1_000_000_000 + now.nano)
}

internal fun SharedPreferences.hasDeckRevision(key: String) = contains(REV + key)
internal fun SharedPreferences.queueRevision() = getLong(REV + QUEUE, 0)

// The provider is read-only. Neither edition depends on the other's process.
// Stream full catalogues over a pipe instead of exceeding Binder's size limit.
class DeckProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val app = requireNotNull(context)
        if (mode != "r" || callingPackage != app.peer ||
            app.packageManager.checkSignatures(Binder.getCallingUid(), app.applicationInfo.uid) != PackageManager.SIGNATURE_MATCH ||
            app.checkCallingPermission(Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            app.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException("LF-1 companion with audio access required")

        val key = uri.pathSegments.singleOrNull() ?: throw FileNotFoundException()
        if (key.matches(Regex("[a-f0-9]{32}"))) {
            return ParcelFileDescriptor.open(File(app.cacheDir, "analysis_$key.json.gz"), ParcelFileDescriptor.MODE_READ_ONLY)
        }
        if (key != "v1") throw FileNotFoundException()
        return openPipeHelper(uri, "application/octet-stream", null, Unit) { fd, _, _, _, _ ->
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(fd).bufferedWriter().use { writer ->
                    stores.forEach { name ->
                        val all = app.getSharedPreferences(name, Context.MODE_PRIVATE).all
                        val groups = if (name == PREFERENCES_FILE) settings + QUEUE else
                            all.keys.mapTo(mutableSetOf()) { it.removePrefix(REV) }
                        for (key in groups) {
                            val keys = if (key == QUEUE) queueKeys else listOf(key)
                            if (REV + key !in all && keys.none { it in all }) continue
                            val row = JSONArray().put(name).put(key).put(all[REV + key] ?: 0L)
                            keys.forEach { row.put(all[it] ?: org.json.JSONObject.NULL) }
                            writer.appendLine(row.toString())
                        }
                    }
                    writer.appendLine(END)
                }
            } catch (_: java.io.IOException) { /* Reader was closed during handoff. */ }
        }
    }

    override fun getType(uri: Uri) = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

object DeckLink {
    private fun open(context: Context, key: String): InputStream? {
        if (!context.trustedPeer()) return null
        return context.contentResolver.openInputStream(Uri.parse("content://${context.peer}.deck/$key"))
    }

    fun analysis(context: Context, key: String) = runCatching { open(context, key) }.getOrNull()

    private fun newer(prefs: SharedPreferences, key: String, rev: Long): Boolean {
        val field = if (key == QUEUE) queueKeys.first() else key
        val baseline = if (prefs.contains(field)) 0L else -1L
        return rev > prefs.getLong(REV + key, baseline)
    }

    // Pull on a handoff. A queue is a single record, so its playhead, current
    // item and pending rail can never come from different revisions.
    @Synchronized
    fun pull(context: Context, includeQueue: Boolean = true): Boolean {
        try {
            val pending = mutableMapOf<SharedPreferences, MutableList<JSONArray>>()
            val reader = open(context, "v1")?.bufferedReader() ?: return false
            reader.use {
                while (true) {
                    val line = it.readLine() ?: return false // Never apply a truncated snapshot.
                    if (line == END) break
                    val row = JSONArray(line)
                    val store = row.getString(0)
                    val key = row.getString(1)
                    if (store !in stores || key.startsWith(REV)) continue
                    if (store == PREFERENCES_FILE && key !in settings && !(key == QUEUE && includeQueue)) continue
                    val prefs = context.getSharedPreferences(store, Context.MODE_PRIVATE)
                    if (newer(prefs, key, row.getLong(2))) pending.getOrPut(prefs) { mutableListOf() }.add(row)
                }
            }
            // A local seek or settings edit may have completed while the
            // companion was streaming the rest of a large library.
            pending.forEach { (prefs, rows) ->
                val editor = prefs.edit()
                for (row in rows) {
                    val key = row.getString(1)
                    val rev = row.getLong(2)
                    if (!newer(prefs, key, rev)) continue
                    editor.putLong(REV + key, rev)
                    val keys = if (key == QUEUE) queueKeys else listOf(key)
                    keys.forEachIndexed { i, field ->
                        val value = row.get(3 + i)
                        when {
                            row.isNull(3 + i) -> editor.remove(field)
                            value is Boolean -> editor.putBoolean(field, value)
                            value is Number && field == "theme_mode" -> editor.putInt(field, value.toInt())
                            value is Number -> editor.putLong(field, value.toLong())
                            value is String -> editor.putString(field, value)
                        }
                    }
                }
                editor.apply()
            }
            return pending.isNotEmpty()
        } catch (_: Exception) {
            // Companion uninstalled, updating, permission revoked or pipe closed.
            // Keep using the local copy.
            return false
        }
    }
}
