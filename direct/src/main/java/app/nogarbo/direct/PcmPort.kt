package app.nogarbo.direct

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants.*
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One complete header and an integral number of interleaved frames per local datagram. */
internal object PcmPort {
    const val DECK = "app.nogarbo.leflac.offline"
    const val TX = "app.nogarbo.tx"
    const val AUTHORITY = "$DECK.pcm"
    const val MAGIC = 0x4c463101
    const val HEADER = 16
    const val LIMIT = 16384
    fun packet(): ByteBuffer = ByteBuffer.allocateDirect(HEADER + LIMIT).order(ByteOrder.LITTLE_ENDIAN)
    fun uri(live: Boolean, mixed: Boolean): Uri = Uri.Builder()
        .scheme("content").authority(AUTHORITY).appendPath("v1")
        .appendPath(if (live) "live" else "preview")
        .appendPath(if (mixed) "mix" else "solo").build()

    fun available(context: Context): Boolean {
        val pm = context.packageManager
        return pm.resolveContentProvider(AUTHORITY, 0)?.packageName == DECK &&
            pm.checkSignatures(context.packageName, DECK) == PackageManager.SIGNATURE_MATCH &&
            context.checkSelfPermission("$DECK.permission.PCM") == PackageManager.PERMISSION_GRANTED
    }

    // SOCK_SEQPACKET keeps frame boundaries and reports peer death. Use the local
    // Unix domain exclusively. Neither end can block the renderer or network pump.
    fun pair(): Pair<ParcelFileDescriptor, ParcelFileDescriptor> {
        val a = FileDescriptor()
        val b = FileDescriptor()
        Os.socketpair(AF_UNIX, SOCK_SEQPACKET or SOCK_NONBLOCK or SOCK_CLOEXEC, 0, a, b)
        try {
            Os.setsockoptInt(a, SOL_SOCKET, SO_SNDBUF, 512 * 1024)
            val writer = ParcelFileDescriptor.dup(a)
            return try { writer to ParcelFileDescriptor.dup(b) }
            catch (ex: Exception) { writer.close(); throw ex }
        } finally {
            Os.close(a)
            Os.close(b)
        }
    }
}
