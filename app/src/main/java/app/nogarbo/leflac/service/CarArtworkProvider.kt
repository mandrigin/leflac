package app.nogarbo.leflac.service

import android.content.ContentProvider
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.nogarbo.leflac.R
import java.io.File
import java.io.FileNotFoundException

/**
 * Legacy controllers and Media3's notification bitmap loader can't decode
 * compiled vector XML. Serve the two public faceplates as small local PNGs.
 * The client supplies neither a path nor a resource ID.
 */
class CarArtworkProvider : ContentProvider() {
    override fun onCreate() = true

    @Synchronized
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException()
        val drawable = when (uri.path) {
            "/pocket" -> R.drawable.car_art_pocket
            "/field" -> R.drawable.car_art_field
            else -> throw FileNotFoundException()
        }
        val app = requireNotNull(context)
        val file = File(app.cacheDir, "car-art-$drawable.png")
        if (!file.exists()) {
            val bitmap = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888)
            requireNotNull(app.getDrawable(drawable)).run {
                setBounds(0, 0, bitmap.width, bitmap.height)
                draw(Canvas(bitmap))
            }
            val image = android.util.AtomicFile(file)
            val out = image.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                image.finishWrite(out)
            } catch (failure: Exception) {
                image.failWrite(out)
                throw failure
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/png"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
