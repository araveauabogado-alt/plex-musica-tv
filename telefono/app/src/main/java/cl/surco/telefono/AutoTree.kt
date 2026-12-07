package cl.surco.telefono

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

/**
 * Biblioteca para Android Auto: Inicio, Listas, Álbumes y Descargado (máximo 4 pestañas).
 * Ids: «album:<id>», «playlist:<id>», «dlalbum:<id>»; canciones «t|<padre>|<id>».
 */
class AutoTree(private val context: Context) {
    companion object {
        const val ROOT = "root"
        fun isAutoTrack(id: String) = id.startsWith("t|")
    }

    private val lists = HashMap<String, List<PlexItem>>() // padre → canciones
    private val tracks = HashMap<String, PlexItem>()       // id de Auto → canción
    private val searches = HashMap<String, List<MediaItem>>()

    fun root(): MediaItem = PlaybackService.folder(ROOT, "Surco", null, null, MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)

    private fun tabs() = listOf(
        PlaybackService.folder("home", "Inicio", null, null, MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
        PlaybackService.folder("playlists", "Listas", null, null, MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
        PlaybackService.folder("albums", "Álbumes", null, null, MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
        PlaybackService.folder("downloads", "Descargado", null, null, MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
    )

    private fun albumFolder(a: PlexItem, prefix: String = "album") =
        PlaybackService.folder("$prefix:${a.ratingKey}", a.title, a.artist.ifEmpty { a.subtitle }, a.thumb, MediaMetadata.MEDIA_TYPE_ALBUM)

    private fun trackItem(parent: String, t: PlexItem): MediaItem {
        val id = "t|$parent|${t.ratingKey}"
        tracks[id] = t
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(PlayerConnection.metadataOf(t)).build()
    }

    fun track(id: String): PlexItem? = tracks[id]

    suspend fun item(id: String): MediaItem? = when {
        id == ROOT -> root()
        isAutoTrack(id) -> tracks[id]?.let { trackItem(id.substringAfter("|").substringBeforeLast("|"), it) }
        else -> tabs().firstOrNull { it.mediaId == id }
    }

    suspend fun children(id: String): List<MediaItem> = when {
        id == ROOT -> tabs()
        id == "home" -> {
            val sec = Plex.section()
            val played = runCatching { Plex.recentlyPlayed(sec) }.getOrDefault(emptyList())
            val added = runCatching { Plex.recentlyAdded(sec) }.getOrDefault(emptyList())
            (played.take(12) + added).distinctBy { it.ratingKey }.map { albumFolder(it) }
        }
        id == "playlists" -> Plex.playlists().map {
            PlaybackService.folder("playlist:${it.ratingKey}", it.title, it.subtitle, it.thumb, MediaMetadata.MEDIA_TYPE_PLAYLIST)
        }
        id == "albums" -> Plex.albums().map { albumFolder(it) }
        id == "downloads" -> Downloads.completed()
            .groupBy { it.parentRatingKey }
            .map { (k, ts) ->
                val t = ts.first()
                PlaybackService.folder("dlalbum:$k", t.album, t.artist, t.parentThumb ?: t.thumb, MediaMetadata.MEDIA_TYPE_ALBUM)
            }
        else -> tracksOf(id).map { trackItem(id, it) }
    }

    private suspend fun tracksOf(parent: String): List<PlexItem> {
        lists[parent]?.let { return it }
        val kind = parent.substringBefore(":")
        val key = parent.substringAfter(":")
        val list = when (kind) {
            "album" -> Plex.items("/library/metadata/$key/children").filter { it.type == "track" }
            "playlist" -> Plex.items("/playlists/$key/items").filter { it.type == "track" }
            "dlalbum" -> Downloads.completed().filter { it.parentRatingKey == key }
                .sortedWith(compareBy<PlexItem> { it.parentIndex }.thenBy { it.index })
            "search" -> lists[parent] ?: emptyList()
            else -> emptyList()
        }
        lists[parent] = list
        return list
    }

    /** Canción tocada en Auto → todas las de su álbum o lista, empezando por ella. */
    suspend fun expand(id: String): Pair<List<PlexItem>, Int> {
        val parent = id.substringAfter("|").substringBeforeLast("|")
        val key = id.substringAfterLast("|")
        val list = try { tracksOf(parent) } catch (e: Exception) { emptyList() }
        val idx = list.indexOfFirst { it.ratingKey == key }
        if (idx < 0) return (tracks[id]?.let { listOf(it) } ?: emptyList()) to 0
        return list to idx
    }

    suspend fun search(query: String): List<MediaItem> {
        searches[query]?.let { return it }
        val res = Plex.search(query, Plex.prefs.sectionId)
        val parent = "search:$query"
        val songs = res.filter { it.type == "track" }
        lists[parent] = songs
        val out = res.mapNotNull {
            when (it.type) {
                "album" -> albumFolder(it)
                "playlist" -> PlaybackService.folder("playlist:${it.ratingKey}", it.title, it.subtitle, it.thumb, MediaMetadata.MEDIA_TYPE_PLAYLIST)
                "track" -> trackItem(parent, it)
                else -> null
            }
        }
        searches[query] = out
        return out
    }

    /** Pedido por voz: el primer resultado que se pueda reproducir. */
    suspend fun voice(query: String): List<PlexItem> {
        val res = Plex.search(query, Plex.prefs.sectionId)
        val first = res.firstOrNull() ?: return emptyList()
        return when (first.type) {
            "artist" -> Plex.artistTracks(first.ratingKey).shuffled()
            "album", "playlist" -> Plex.items(first.key).filter { it.type == "track" }
            else -> res.filter { it.type == "track" }
        }
    }
}
