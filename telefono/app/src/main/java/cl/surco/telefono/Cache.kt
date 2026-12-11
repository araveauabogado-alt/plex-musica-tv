package cl.surco.telefono

import android.content.Context
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Caché para abrir al instante: carátulas (lista y notificación) y última vista de cada pantalla. */
object Cache {
    private fun dirs(ctx: Context) = listOf("caratulas-cache", "caratulas", "vistas").map { File(ctx.filesDir, it) }

    private fun size(f: File): Long = if (f.isDirectory) f.listFiles()?.sumOf { size(it) } ?: 0 else f.length()

    suspend fun bytes(ctx: Context): Long = withContext(Dispatchers.IO) { dirs(ctx).sumOf { size(it) } }

    suspend fun clear(ctx: Context) {
        ctx.imageLoader.memoryCache?.clear()
        withContext(Dispatchers.IO) {
            ctx.imageLoader.diskCache?.clear()
            Snapshot.clear()
            File(ctx.filesDir, "caratulas").listFiles()?.forEach { it.delete() }
        }
    }
}
