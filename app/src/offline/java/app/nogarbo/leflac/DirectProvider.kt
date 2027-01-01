package app.nogarbo.leflac

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.EAGAIN
import app.nogarbo.direct.PcmPort
import app.nogarbo.leflac.service.AudioService
import java.io.FileNotFoundException
import java.nio.ByteBuffer

class DirectProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val pm = requireNotNull(context).packageManager
        val uid = Binder.getCallingUid()
        if (mode != "r" || callingPackage != PcmPort.TX ||
            pm.getPackagesForUid(uid)?.singleOrNull() != PcmPort.TX ||
            pm.checkSignatures(uid, android.os.Process.myUid()) != PackageManager.SIGNATURE_MATCH)
            throw SecurityException("LF-1 TX required")
        val live = uri.pathSegments.getOrNull(1) == "live"
        val mixed = uri.lastPathSegment == "mix"
        if (uri != PcmPort.uri(live, mixed)) throw FileNotFoundException()
        val (local, remote) = PcmPort.pair()
        DirectLink.open(DirectLink(local, live, mixed))
        return remote
    }
    override fun getType(uri: Uri) = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

internal class DirectLink(private val local: ParcelFileDescriptor, val live: Boolean, val mixed: Boolean) {
    private val packet = PcmPort.packet()
    private val checkByte = ByteArray(1)
    @Volatile private var failed = false
    private fun connected(): Boolean {
        if (failed) return false
        return try {
            Os.read(local.fileDescriptor, checkByte, 0, 1)
            false // EOF or unexpected inbound data
        } catch (e: ErrnoException) { e.errno == EAGAIN }
    }

    // One playback-thread writer. A full socket backpressures a direct output.
    // In preview, the phone remains the clock and the meter may skip a packet.
    fun send(buffer: ByteBuffer, rate: Int, channels: Int, bytes: Int): Int {
        if (failed) return 0
        val frame = channels * bytes
        val count = minOf(buffer.remaining(), PcmPort.LIMIT) / frame * frame
        if (count == 0) return 0
        val end = buffer.position() + count
        packet.clear()
        packet.putInt(PcmPort.MAGIC).putInt(rate).putInt(channels).putInt(bytes)
        packet.put(buffer.duplicate().apply { limit(end) })
        packet.flip()
        try {
            if (Os.write(local.fileDescriptor, packet) == count + PcmPort.HEADER) return count
            failed = true
        } catch (e: ErrnoException) { failed = e.errno != EAGAIN }
        catch (_: java.io.IOException) { failed = true }
        return 0
    }

    companion object {
        private val main = Handler(Looper.getMainLooper())
        @Volatile var current: DirectLink? = null
            private set

        fun open(link: DirectLink) {
            main.post {
                val old = current
                current = link
                old?.local?.close()
                AudioService.instance?.outputs?.route(link)
                monitor(link)
            }
        }

        private fun monitor(link: DirectLink) {
            main.postDelayed({
                if (current !== link) return@postDelayed
                if (runCatching { link.connected() }.getOrDefault(false)) monitor(link)
                else {
                    current = null
                    link.local.close()
                    AudioService.instance?.outputs?.route(null)
                }
            }, 150)
        }
    }
}
