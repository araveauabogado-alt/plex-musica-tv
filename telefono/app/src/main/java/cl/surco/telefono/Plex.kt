package cl.surco.telefono

import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Un elemento de la biblioteca: artista, álbum, playlist o canción. */
data class PlexItem(
    val ratingKey: String,
    val key: String,
    val type: String,
    val title: String,
    val subtitle: String,
    val thumb: String?,
    val partKey: String?,
    val duration: Long,
    val album: String,
    val artist: String,
    val titleSort: String = title,
    val addedAt: Long = 0,
    val lastViewedAt: Long = 0,
    val released: String = "",
    val parentRatingKey: String = "",
    val parentThumb: String? = null,
    val codec: String = "",
    val bitrate: Int = 0,
    val index: Int = 0,
    val parentIndex: Int = 0,
    val grandparentRatingKey: String = "",
    val year: String = "",
) {
    /** Para guardar la ficha de una canción descargada (funciona sin servidor). */
    fun toJson(): JSONObject = JSONObject().apply {
        put("ratingKey", ratingKey); put("key", key); put("type", type); put("title", title)
        put("subtitle", subtitle); put("thumb", thumb ?: ""); put("partKey", partKey ?: "")
        put("duration", duration); put("album", album); put("artist", artist)
        put("parentRatingKey", parentRatingKey); put("parentThumb", parentThumb ?: "")
        put("codec", codec); put("bitrate", bitrate); put("index", index); put("parentIndex", parentIndex)
        put("grandparentRatingKey", grandparentRatingKey); put("year", year)
    }

    companion object {
        fun fromJson(o: JSONObject) = PlexItem(
            ratingKey = o.optString("ratingKey"), key = o.optString("key"), type = o.optString("type"),
            title = o.optString("title"), subtitle = o.optString("subtitle"),
            thumb = o.optString("thumb").ifEmpty { null }, partKey = o.optString("partKey").ifEmpty { null },
            duration = o.optLong("duration"), album = o.optString("album"), artist = o.optString("artist"),
            parentRatingKey = o.optString("parentRatingKey"), parentThumb = o.optString("parentThumb").ifEmpty { null },
            codec = o.optString("codec"), bitrate = o.optInt("bitrate"), index = o.optInt("index"),
            parentIndex = o.optInt("parentIndex"), grandparentRatingKey = o.optString("grandparentRatingKey"),
            year = o.optString("year"),
        )
    }
}

data class Shelf(val title: String, val items: List<PlexItem>)

data class PlexServer(
    val id: String,
    val name: String,
    val token: String,
    val owned: Boolean,
    val candidates: List<String>,
)

data class PlexPin(val id: Long, val code: String)

fun JSONObject.str(name: String): String? =
    if (has(name) && !isNull(name)) getString(name) else null

object Plex {
    private const val PRODUCT = "Surco"
    lateinit var prefs: Prefs

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // Cliente rápido para probar qué dirección del servidor responde.
    private val quick = http.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private fun request(url: String, token: String?): Request.Builder {
        val b = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("X-Plex-Product", PRODUCT)
            .header("X-Plex-Version", "1.0")
            .header("X-Plex-Client-Identifier", prefs.clientId)
            .header("X-Plex-Platform", "Android")
            .header("X-Plex-Device", "Android")
            .header("X-Plex-Device-Name", Build.MODEL ?: "Teléfono")
        if (!token.isNullOrEmpty()) b.header("X-Plex-Token", token)
        return b
    }

    private suspend fun fetch(client: OkHttpClient, req: Request): String = withContext(Dispatchers.IO) {
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
    }

    // ---------- Vinculación con plex.tv/link ----------

    suspend fun createPin(): PlexPin {
        val req = request("https://plex.tv/api/v2/pins?strong=false", null)
            .post(FormBody.Builder().build())
            .build()
        val o = JSONObject(fetch(http, req))
        return PlexPin(o.getLong("id"), o.getString("code"))
    }

    suspend fun checkPin(id: Long): String? {
        val o = JSONObject(fetch(http, request("https://plex.tv/api/v2/pins/$id", null).build()))
        return o.str("authToken")?.takeIf { it.isNotEmpty() }
    }

    // ---------- Servidores ----------

    suspend fun servers(): List<PlexServer> {
        val url = "https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1"
        val arr = JSONArray(fetch(http, request(url, prefs.userToken).build()))
        val out = mutableListOf<PlexServer>()
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (!(r.str("provides") ?: "").contains("server")) continue
            val conns = r.optJSONArray("connections") ?: JSONArray()
            val local = mutableListOf<String>()
            val remote = mutableListOf<String>()
            val relay = mutableListOf<String>()
            for (j in 0 until conns.length()) {
                val c = conns.getJSONObject(j)
                val uri = c.str("uri") ?: continue
                when {
                    c.optBoolean("relay") -> relay += uri
                    c.optBoolean("local") -> {
                        local += uri
                        // Alternativa por IP directa, por si el router bloquea los dominios plex.direct.
                        val addr = c.str("address")
                        val port = c.optInt("port", 32400)
                        if (addr != null) {
                            val host = if (addr.contains(":")) "[$addr]" else addr
                            local += "http://$host:$port"
                        }
                    }
                    else -> remote += uri
                }
            }
            out += PlexServer(
                id = r.getString("clientIdentifier"),
                name = r.str("name") ?: "Servidor",
                token = r.str("accessToken") ?: prefs.userToken ?: "",
                owned = r.optBoolean("owned"),
                candidates = (local + remote + relay).distinct(),
            )
        }
        return out
    }

    /** Prueba las direcciones del servidor (local primero) y devuelve la primera que responde. */
    suspend fun findConnection(server: PlexServer): String? {
        for (uri in server.candidates) {
            try {
                fetch(quick, request("$uri/identity", server.token).build())
                return uri
            } catch (e: Exception) {
                // probar la siguiente
            }
        }
        return null
    }

    // ---------- Biblioteca ----------

    private suspend fun container(path: String, size: Int = 10000): JSONObject {
        val req = request((prefs.serverUri ?: "") + path, prefs.serverToken)
            .header("X-Plex-Container-Start", "0")
            .header("X-Plex-Container-Size", size.toString())
            .build()
        return JSONObject(fetch(http, req)).getJSONObject("MediaContainer")
    }

    /** Bibliotecas de música: lista de (id, nombre). */
    suspend fun musicSections(): List<Pair<String, String>> {
        val dirs = container("/library/sections").optJSONArray("Directory") ?: return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until dirs.length()) {
            val d = dirs.getJSONObject(i)
            if (d.str("type") == "artist") out += (d.str("key") ?: continue) to (d.str("title") ?: "Música")
        }
        return out
    }

    suspend fun items(path: String, size: Int = 10000): List<PlexItem> {
        val arr = container(path, size).optJSONArray("Metadata") ?: return emptyList()
        return (0 until arr.length()).map { parse(arr.getJSONObject(it)) }
    }

    suspend fun search(query: String, sectionId: String?): List<PlexItem> {
        val path = "/hubs/search?query=${Uri.encode(query)}&limit=30" +
            (sectionId?.let { "&sectionId=$it" } ?: "")
        val hubs = container(path).optJSONArray("Hub") ?: return emptyList()
        val byType = mutableMapOf<String, MutableList<PlexItem>>()
        for (i in 0 until hubs.length()) {
            val hub = hubs.getJSONObject(i)
            val type = hub.str("type") ?: continue
            if (type !in listOf("artist", "album", "track", "playlist")) continue
            val md = hub.optJSONArray("Metadata") ?: continue
            for (j in 0 until md.length()) byType.getOrPut(type) { mutableListOf() } += parse(md.getJSONObject(j))
        }
        return listOf("artist", "album", "playlist", "track").flatMap { byType[it] ?: emptyList() }
    }

    // ---------- Inicio ----------

    suspend fun recentReleases(sec: String): List<PlexItem> =
        items("/library/sections/$sec/all?type=9&sort=originallyAvailableAt:desc", 24)
            .filter { it.released.isNotEmpty() }
            .map { it.copy(subtitle = listOf(it.artist, Ui.prettyDate(it.released)).filter { s -> s.isNotEmpty() }.joinToString(" · ")) }

    suspend fun recentlyAdded(sec: String): List<PlexItem> =
        items("/library/sections/$sec/all?type=9&sort=addedAt:desc", 24)

    /** Álbumes de las últimas canciones escuchadas (en cualquier app de Plex, incluida esta). */
    suspend fun recentlyPlayed(sec: String): List<PlexItem> =
        items("/library/sections/$sec/all?type=10&sort=lastViewedAt:desc", 120)
            .filter { it.lastViewedAt > 0 && it.parentRatingKey.isNotEmpty() }
            .distinctBy { it.parentRatingKey }
            .take(24)
            .map { t ->
                PlexItem(
                    ratingKey = t.parentRatingKey,
                    key = "/library/metadata/${t.parentRatingKey}/children",
                    type = "album",
                    title = t.album,
                    subtitle = t.artist,
                    thumb = t.parentThumb ?: t.thumb,
                    partKey = null,
                    duration = 0,
                    album = "",
                    artist = t.artist,
                )
            }

    /** Álbumes que esta semana (lunes a domingo) cumplen 10, 25 o 50 años desde su lanzamiento. */
    suspend fun anniversaries(sec: String): List<PlexItem> {
        val today = Calendar.getInstance()
        val monday = (today.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, -((get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7))
        }
        val dayNames = arrayOf("Dom", "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb")
        // "MM-dd" de cada día de la semana → (año de ese día, posición en la semana, etiqueta)
        val week = HashMap<String, Triple<Int, Int, String>>()
        for (i in 0 until 7) {
            val c = (monday.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) }
            val key = "%02d-%02d".format(c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
            val sameDay = c.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
                c.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
            val label = if (sameDay) "Hoy" else "${dayNames[c.get(Calendar.DAY_OF_WEEK) - 1]} ${c.get(Calendar.DAY_OF_MONTH)}"
            week[key] = Triple(c.get(Calendar.YEAR), i, label)
        }
        return items("/library/sections/$sec/all?type=9")
            .mapNotNull { a ->
                val r = a.released
                if (r.length < 10) return@mapNotNull null
                val (year, pos, label) = week[r.substring(5, 10)] ?: return@mapNotNull null
                val age = year - (r.substring(0, 4).toIntOrNull() ?: return@mapNotNull null)
                if (age !in listOf(10, 25, 50)) return@mapNotNull null
                Triple(a.copy(subtitle = "$label · $age años · ${a.artist}"), pos, age)
            }
            .sortedWith(compareBy<Triple<PlexItem, Int, Int>> { it.second }.thenByDescending { it.third })
            .map { it.first }
    }

    /** Marca una canción como escuchada en Plex (cuenta para "Reproducciones recientes"). */
    suspend fun scrobble(ratingKey: String) {
        val req = request(
            "${prefs.serverUri}/:/scrobble?identifier=com.plexapp.plugins.library&key=$ratingKey",
            prefs.serverToken,
        ).build()
        fetch(http, req)
    }

    private val audioInfoCache = android.util.LruCache<String, String>(200)

    /**
     * Ficha técnica del archivo: "FLAC · 24 bit · 96 kHz · 4.608 kbps".
     * La profundidad de bits y la frecuencia vienen en el detalle de la pista.
     */
    suspend fun audioInfo(ratingKey: String): String? {
        audioInfoCache.get(ratingKey)?.let { return it }
        val md = container("/library/metadata/$ratingKey").optJSONArray("Metadata")?.optJSONObject(0) ?: return null
        val media = md.optJSONArray("Media")?.optJSONObject(0) ?: return null
        val streams = media.optJSONArray("Part")?.optJSONObject(0)?.optJSONArray("Stream")
        var audio: JSONObject? = null
        if (streams != null) {
            for (i in 0 until streams.length()) {
                val s = streams.getJSONObject(i)
                if (s.optInt("streamType") == 2) {
                    audio = s
                    break
                }
            }
        }
        val codec = audio?.str("codec") ?: media.str("audioCodec") ?: ""
        val bits = audio?.optInt("bitDepth") ?: 0
        val rate = audio?.optInt("samplingRate") ?: 0
        val kbps = audio?.optInt("bitrate")?.takeIf { it > 0 } ?: media.optInt("bitrate")
        val text = formatAudio(codec, kbps, bits, rate)
        if (text.isNotEmpty()) audioInfoCache.put(ratingKey, text)
        return text.ifEmpty { null }
    }

    fun formatAudio(codec: String, kbps: Int, bits: Int = 0, rate: Int = 0): String {
        val es = java.util.Locale("es")
        val name = when (codec.lowercase()) {
            "" -> ""
            "vorbis" -> "OGG Vorbis"
            else -> codec.uppercase()
        }
        val parts = mutableListOf<String>()
        if (name.isNotEmpty()) parts += name
        if (bits > 0) parts += "$bits bit"
        if (rate > 0) parts += if (rate % 1000 == 0) "${rate / 1000} kHz" else String.format(es, "%.1f kHz", rate / 1000.0)
        if (kbps > 0) parts += String.format(es, "%,d kbps", kbps)
        return parts.joinToString(" · ")
    }

    /**
     * Niveles de volumen de la canción para dibujar la forma de onda.
     * Plex solo los tiene si el servidor analizó el volumen (loudness) de la pista; si no, devuelve null.
     */
    suspend fun waveform(ratingKey: String, bars: Int = 72): FloatArray? {
        val md = container("/library/metadata/$ratingKey").optJSONArray("Metadata")?.optJSONObject(0) ?: return null
        val streams = md.optJSONArray("Media")?.optJSONObject(0)
            ?.optJSONArray("Part")?.optJSONObject(0)
            ?.optJSONArray("Stream") ?: return null
        var streamId: String? = null
        for (i in 0 until streams.length()) {
            val s = streams.getJSONObject(i)
            if (s.optInt("streamType") == 2) {
                streamId = s.str("id")
                break
            }
        }
        if (streamId == null) return null
        val lv = container("/library/streams/$streamId/levels?subsample=$bars").optJSONArray("Level") ?: return null
        if (lv.length() < 8) return null
        val raw = FloatArray(lv.length()) { lv.getJSONObject(it).optDouble("v", -60.0).toFloat() }
        val hi = raw.maxOrNull() ?: return null
        val lo = maxOf(raw.minOrNull() ?: -60f, hi - 40f)
        val range = (hi - lo).takeIf { it > 0.5f } ?: return null
        return FloatArray(raw.size) { ((raw[it] - lo) / range).coerceIn(0.08f, 1f) }
    }

    /** Id del stream de audio de la pista (para pedir sus niveles). */
    private suspend fun audioStreamId(ratingKey: String): String? {
        val md = container("/library/metadata/$ratingKey").optJSONArray("Metadata")?.optJSONObject(0) ?: return null
        val streams = md.optJSONArray("Media")?.optJSONObject(0)
            ?.optJSONArray("Part")?.optJSONObject(0)
            ?.optJSONArray("Stream") ?: return null
        for (i in 0 until streams.length()) {
            val s = streams.getJSONObject(i)
            if (s.optInt("streamType") == 2) return s.str("id")
        }
        return null
    }

    /**
     * Ganancias de sonoridad que Plex calculó (pista y álbum, en dB, referencia −18 LUFS).
     * Gains(null, null) si el servidor no analizó esa pista.
     */
    suspend fun loudness(ratingKey: String): Loudness.Gains? {
        val md = container("/library/metadata/$ratingKey").optJSONArray("Metadata")?.optJSONObject(0) ?: return null
        val streams = md.optJSONArray("Media")?.optJSONObject(0)
            ?.optJSONArray("Part")?.optJSONObject(0)
            ?.optJSONArray("Stream") ?: return Loudness.Gains(null, null)
        for (i in 0 until streams.length()) {
            val s = streams.getJSONObject(i)
            if (s.optInt("streamType") != 2) continue
            fun num(name: String): Float? = if (s.has(name)) s.optDouble(name).takeIf { !it.isNaN() }?.toFloat() else null
            val track = num("gain") ?: num("loudness")?.let { -18f - it }
            val album = num("albumGain")
            return Loudness.Gains(track, album)
        }
        return Loudness.Gains(null, null)
    }

    /** Volumen de la pista en dB, en [count] tramos iguales (para el fundido automático). */
    suspend fun levelsDb(ratingKey: String, count: Int): FloatArray? {
        val id = audioStreamId(ratingKey) ?: return null
        val lv = container("/library/streams/$id/levels?subsample=$count").optJSONArray("Level") ?: return null
        if (lv.length() < 16) return null
        return FloatArray(lv.length()) { lv.getJSONObject(it).optDouble("v", -60.0).toFloat() }
    }

    // ---------- Biblioteca (teléfono) ----------

    fun section(): String = prefs.sectionId ?: ""

    suspend fun artists(sort: String = "titleSort"): List<PlexItem> =
        items("/library/sections/${section()}/all?type=8&sort=$sort")

    suspend fun albums(sort: String = "titleSort"): List<PlexItem> =
        items("/library/sections/${section()}/all?type=9&sort=$sort")

    suspend fun playlists(): List<PlexItem> =
        items("/playlists?playlistType=audio").filter { it.type == "playlist" }

    /** Todas las canciones de un artista (para Reproducir/Aleatorio). */
    suspend fun artistTracks(artistKey: String): List<PlexItem> =
        items("/library/metadata/$artistKey/allLeaves")

    /** Canciones más escuchadas del artista según Plex. */
    suspend fun popularTracks(artistKey: String): List<PlexItem> =
        items("/library/sections/${section()}/all?type=10&artist.id=$artistKey&sort=viewCount:desc&limit=8", 8)
            .take(8)

    suspend fun metadata(ratingKey: String): PlexItem? =
        container("/library/metadata/$ratingKey").optJSONArray("Metadata")?.optJSONObject(0)?.let { parse(it) }

    private fun parse(o: JSONObject): PlexItem {
        val type = o.str("type") ?: ""
        val artist = when (type) {
            "track" -> o.str("originalTitle") ?: o.str("grandparentTitle")
            "album" -> o.str("parentTitle")
            else -> null
        } ?: ""
        val subtitle = when (type) {
            "album" -> listOfNotNull(artist.ifEmpty { null }, o.str("year")).joinToString(" · ")
            "track" -> artist
            "playlist" -> "${o.optInt("leafCount")} canciones"
            "artist" -> "Artista"
            else -> ""
        }
        val thumb = o.str("thumb") ?: o.str("composite") ?: o.str("parentThumb") ?: o.str("grandparentThumb")
        val part = o.optJSONArray("Media")?.optJSONObject(0)
            ?.optJSONArray("Part")?.optJSONObject(0)?.str("key")
        return PlexItem(
            ratingKey = o.str("ratingKey") ?: "",
            key = o.str("key") ?: "",
            type = type,
            title = o.str("title") ?: "",
            subtitle = subtitle,
            thumb = thumb,
            partKey = part,
            duration = o.optLong("duration"),
            album = if (type == "track") o.str("parentTitle") ?: "" else "",
            artist = artist,
            titleSort = o.str("titleSort") ?: o.str("title") ?: "",
            addedAt = o.optLong("addedAt"),
            lastViewedAt = o.optLong("lastViewedAt"),
            released = o.str("originallyAvailableAt") ?: "",
            parentRatingKey = o.str("parentRatingKey") ?: "",
            parentThumb = o.str("parentThumb"),
            codec = o.optJSONArray("Media")?.optJSONObject(0)?.str("audioCodec") ?: "",
            bitrate = o.optJSONArray("Media")?.optJSONObject(0)?.optInt("bitrate") ?: 0,
            index = o.optInt("index"),
            parentIndex = o.optInt("parentIndex"),
            grandparentRatingKey = o.str("grandparentRatingKey") ?: "",
            year = o.str("year") ?: "",
        )
    }

    // ---------- URLs ----------

    fun thumbUrl(thumb: String?, size: Int = 300): String? {
        if (thumb.isNullOrEmpty()) return null
        return "${prefs.serverUri}/photo/:/transcode?width=$size&height=$size&minSize=1&upscale=1" +
            "&url=${Uri.encode(thumb)}&X-Plex-Token=${prefs.serverToken}"
    }

    /**
     * Carátula para el Chromecast: JPEG de tamaño moderado. Las carátulas incrustadas en FLAC
     * suelen ser PNG enormes y el Chromecast se demora o no alcanza a mostrarlas.
     */
    fun castArtUrl(thumb: String?): String? = thumbUrl(thumb, 500)?.let { "$it&format=jpeg&quality=90" }

    /** Pide la carátula una vez para que Plex la deje preparada antes de que la pida el Chromecast. */
    suspend fun warm(url: String) = withContext(Dispatchers.IO) {
        try {
            http.newCall(Request.Builder().url(url).build()).execute().close()
        } catch (_: Exception) {
        }
    }

    fun streamUrl(partKey: String): String =
        "${prefs.serverUri}$partKey?X-Plex-Token=${prefs.serverToken}"
}
