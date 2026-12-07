package cl.surco.telefono

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Carátulas para Android Auto y la notificación: Android Auto solo acepta imágenes content://.
 * Baja la carátula de Plex una vez y la guarda en el teléfono (también sirve sin conexión).
 */
class ArtProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "cl.surco.telefono.art"
        private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

        fun uri(thumb: String?): Uri? {
            if (thumb.isNullOrEmpty()) return null
            return Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("art")
                .appendQueryParameter("t", thumb).build()
        }

        fun hash(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val thumb = uri.getQueryParameter("t") ?: throw FileNotFoundException()
        val ctx = context ?: throw FileNotFoundException()
        val dir = File(ctx.filesDir, "caratulas").apply { mkdirs() }
        val file = File(dir, hash(thumb) + ".jpg")
        if (!file.exists() || file.length() == 0L) {
            val url = Plex.thumbUrl(thumb, 600) ?: throw FileNotFoundException()
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw FileNotFoundException()
                    val tmp = File(dir, file.name + ".tmp")
                    r.body?.byteStream()?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    tmp.renameTo(file)
                }
            } catch (e: Exception) {
                throw FileNotFoundException(e.message)
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
