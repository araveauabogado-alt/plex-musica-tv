package cl.surco.telefono

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** Conexión compartida al reproductor desde las pantallas. */
object PlayerConnection {
    private var future: ListenableFuture<MediaController>? = null

    fun get(context: Context, onReady: (MediaController) -> Unit) {
        val app = context.applicationContext
        var existing = future
        if (existing != null && existing.isDone) {
            val ok = try { existing.get().isConnected } catch (e: Exception) { false }
            if (!ok) existing = null
        }
        val ready: ListenableFuture<MediaController> = existing
            ?: MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
                .buildAsync()
                .also { future = it }
        ready.addListener({
            try {
                onReady(ready.get())
            } catch (e: Exception) {
                future = null
            }
        }, ContextCompat.getMainExecutor(app))
    }

    fun current(): MediaController? {
        val f = future ?: return null
        if (!f.isDone) return null
        return try {
            f.get().takeIf { it.isConnected }
        } catch (e: Exception) {
            null
        }
    }

    fun play(context: Context, tracks: List<PlexItem>, startIndex: Int, shuffle: Boolean = false) {
        val start = tracks.getOrNull(startIndex)
        val playable = tracks.filter { it.partKey != null }
        if (playable.isEmpty()) return
        val idx = if (shuffle) playable.indices.random()
        else (start?.let { playable.indexOf(it) } ?: 0).coerceAtLeast(0)
        val items = playable.map { toMediaItem(it) }
        get(context) { c ->
            c.shuffleModeEnabled = shuffle
            c.setMediaItems(items, idx, 0L)
            c.prepare()
            c.play()
        }
    }

    fun enqueue(context: Context, tracks: List<PlexItem>, next: Boolean, onDone: (Int) -> Unit = {}) {
        val items = tracks.filter { it.partKey != null }.map { toMediaItem(it) }
        if (items.isEmpty()) return
        get(context) { c ->
            if (c.mediaItemCount == 0) {
                c.setMediaItems(items)
                c.prepare()
                c.play()
            } else {
                val at = if (next) c.currentMediaItemIndex + 1 else c.mediaItemCount
                c.addMediaItems(at, items)
            }
            onDone(items.size)
        }
    }

    /**
     * MediaItem de una canción. La URI va también en requestMetadata para que el servicio la
     * reconstruya; la clave de caché fija permite reproducir lo descargado sin conexión.
     */
    fun toMediaItem(t: PlexItem): MediaItem {
        val url = Plex.streamUrl(t.partKey ?: "")
        return MediaItem.Builder()
            .setMediaId(t.ratingKey)
            .setUri(url)
            .setCustomCacheKey(Downloads.cacheKey(t.ratingKey))
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setMediaUri(Uri.parse(url))
                    .setExtras(Bundle().apply { putString("json", t.toJson().toString()) })
                    .build()
            )
            .setMediaMetadata(metadataOf(t))
            .build()
    }

    fun metadataOf(t: PlexItem): MediaMetadata = MediaMetadata.Builder()
        .setTitle(t.title)
        .setArtist(t.artist)
        .setAlbumTitle(t.album)
        .setArtworkUri(ArtProvider.uri(t.parentThumb ?: t.thumb))
        .setTrackNumber(t.index.takeIf { it > 0 })
        .setDiscNumber(t.parentIndex.takeIf { it > 0 })
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .setExtras(
            Bundle().apply {
                putLong("duration", t.duration)
                putString("codec", t.codec)
                putInt("bitrate", t.bitrate)
                putString("album", t.parentRatingKey)
                putString("artistKey", t.grandparentRatingKey)
                putInt("index", t.index)
                putInt("disc", t.parentIndex)
                putString("thumb", t.parentThumb ?: t.thumb)
            }
        )
        .build()
}
