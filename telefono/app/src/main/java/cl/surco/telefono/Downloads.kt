package cl.surco.telefono

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Descargas sin conexión (calidad original, el archivo tal cual está en Plex).
 * Cada canción se guarda con la clave «track:<ratingKey>», así se reproduce desde el teléfono
 * aunque cambie la dirección del servidor o no haya conexión. La ficha de la canción va en
 * los datos de la descarga: la pestaña Descargas funciona sin servidor.
 */
@OptIn(UnstableApi::class)
object Downloads {
    const val CHANNEL = "descargas"
    private lateinit var app: Context
    private val db by lazy { StandaloneDatabaseProvider(app) }
    val cache: SimpleCache by lazy { SimpleCache(File(app.getExternalFilesDir(null) ?: app.filesDir, "descargas"), NoOpCacheEvictor(), db) }

    private val httpFactory by lazy {
        DefaultHttpDataSource.Factory()
            .setUserAgent("Surco/Android")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(30_000)
    }

    val manager: DownloadManager by lazy {
        DownloadManager(app, db, cache, httpFactory, Executors.newFixedThreadPool(2)).apply {
            maxParallelDownloads = 2
            requirements = requirementsNow()
        }
    }

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    fun cacheKey(ratingKey: String) = "track:$ratingKey"

    fun requirementsNow() = Requirements(if (Plex.prefs.wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)

    fun updateRequirements() {
        manager.requirements = requirementsNow()
    }

    /** Fuente de datos del reproductor: lee lo descargado y, si no está, va al servidor (sin guardar). */
    fun playerDataSource(ctx: Context): DataSource.Factory =
        CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(ctx, httpFactory))
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    fun add(ctx: Context, tracks: List<PlexItem>) {
        for (t in tracks) {
            val part = t.partKey ?: continue
            val req = DownloadRequest.Builder(t.ratingKey, Uri.parse(Plex.streamUrl(part)))
                .setCustomCacheKey(cacheKey(t.ratingKey))
                .setData(t.toJson().toString().toByteArray())
                .build()
            DownloadService.sendAddDownload(ctx, SurcoDownloadService::class.java, req, false)
            prefetch(t)
        }
    }

    /**
     * La canción descargada como MediaDataSource (para calcular su forma de onda sin red).
     * null si no está completa en el teléfono.
     */
    fun mediaDataSource(ratingKey: String): android.media.MediaDataSource? {
        val key = cacheKey(ratingKey)
        val length = androidx.media3.datasource.cache.ContentMetadata.getContentLength(cache.getContentMetadata(key))
        if (length <= 0 || !cache.isCached(key, 0, length)) return null
        return object : android.media.MediaDataSource() {
            private var src: CacheDataSource? = null
            private var pos = -1L

            override fun getSize() = length

            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position >= length) return -1
                if (src == null || position != pos) {
                    src?.close()
                    val s = CacheDataSource(cache, null)
                    s.open(androidx.media3.datasource.DataSpec.Builder()
                        .setUri(Uri.parse("surco://$key")).setKey(key).setPosition(position).build())
                    src = s
                    pos = position
                }
                val n = src!!.read(buffer, offset, minOf(size.toLong(), length - position).toInt())
                if (n > 0) pos += n
                return if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) -1 else n
            }

            override fun close() {
                src?.close()
                src = null
            }
        }
    }

    /** Deja guardadas la forma de onda y la sonoridad, para que funcionen sin conexión. */
    private fun prefetch(t: PlexItem) {
        kotlinx.coroutines.GlobalScope.launch {
            try {
                if (LocalWaveform.cached(t.ratingKey) == null) Plex.waveform(t.ratingKey)?.let { LocalWaveform.store(t.ratingKey, it) }
            } catch (_: Exception) {
            }
            try {
                Loudness.load(t.ratingKey)
            } catch (_: Exception) {
            }
        }
    }

    fun remove(ctx: Context, ratingKeys: Collection<String>) {
        for (k in ratingKeys) DownloadService.sendRemoveDownload(ctx, SurcoDownloadService::class.java, k, false)
    }

    data class Entry(val track: PlexItem, val state: Int, val percent: Float, val bytes: Long)

    /** Todas las descargas (terminadas y en curso). */
    suspend fun all(): List<Entry> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Entry>()
        manager.downloadIndex.getDownloads().use { cur ->
            while (cur.moveToNext()) {
                val d = cur.download
                val t = try { PlexItem.fromJson(JSONObject(String(d.request.data))) } catch (e: Exception) { null }
                if (t != null) out += Entry(t, d.state, d.percentDownloaded, d.bytesDownloaded)
            }
        }
        out
    }

    suspend fun completed(): List<PlexItem> = all().filter { it.state == Download.STATE_COMPLETED }.map { it.track }

    suspend fun completedKeys(): Set<String> = completed().map { it.ratingKey }.toSet()

    suspend fun isCompleted(ratingKey: String): Boolean = withContext(Dispatchers.IO) {
        manager.downloadIndex.getDownload(ratingKey)?.state == Download.STATE_COMPLETED
    }

    /** Espacio usado por las descargas. */
    suspend fun bytesUsed(): Long = withContext(Dispatchers.IO) { cache.cacheSpace }
}

@OptIn(UnstableApi::class)
class SurcoDownloadService : DownloadService(
    1001, DownloadService.DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, Downloads.CHANNEL, R.string.dl_channel, 0,
) {
    private val helper by lazy { DownloadNotificationHelper(this, Downloads.CHANNEL) }

    override fun getDownloadManager(): DownloadManager = Downloads.manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra("tab", 3),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val msg = if (notMetRequirements != 0) "Esperando Wi-Fi" else "Descargando ${downloads.size} canciones"
        return helper.buildProgressNotification(this, R.drawable.ic_notif, open, msg, downloads, notMetRequirements)
    }
}
