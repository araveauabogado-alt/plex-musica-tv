package cl.surco.telefono

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Servicio de reproducción: sigue sonando con la pantalla apagada, muestra la notificación
 * y expone la biblioteca a Android Auto (MediaLibraryService).
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private lateinit var fader: ExoPlayer
    private var castPlayer: androidx.media3.cast.CastPlayer? = null
    /** Elementos originales (con datos de Surco) de lo que se mandó al Chromecast. */
    private val castOriginals = HashMap<String, MediaItem>()
    private val warmed = HashSet<String>()
    private val scope = MainScope()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var tree: AutoTree

    // ---------- Scrobble: la mitad de la canción o 4 minutos ----------
    private var trackedId: String? = null
    private var trackedIndex = -1
    private var scrobbled = false
    private val scrobbleCheck = object : Runnable {
        override fun run() {
            checkScrobble()
            handler.postDelayed(this, 5000)
        }
    }

    /** El reproductor activo: el del teléfono o el Chromecast. */
    private val active: Player get() = session?.player ?: player
    private val casting: Boolean get() = castPlayer != null && session?.player === castPlayer

    private fun checkScrobble() {
        val player = active
        val item = player.currentMediaItem ?: return
        if (item.mediaId != trackedId || player.currentMediaItemIndex != trackedIndex) {
            trackedId = item.mediaId
            trackedIndex = player.currentMediaItemIndex
            scrobbled = false
        }
        if (scrobbled) return
        val dur = player.duration
        val pos = player.currentPosition
        if (dur <= 0 || dur == C.TIME_UNSET) return
        if (pos >= dur / 2 || pos >= 4 * 60_000L) {
            scrobbled = true
            val key = item.mediaId
            scope.launch {
                try {
                    Plex.scrobble(key)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // sin conexión: se pierde solo esta marca
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val sources = Downloads.playerDataSource(this)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(sources))
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        fader = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(sources))
            .setAudioAttributes(attrs, false)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        tree = AutoTree(this)
        AudioFx.loader = { loadLoudness(it) }
        AudioFx.attach(player)
        AudioFx.attach(fader)

        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra("nowPlaying", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(open)
            .build()
        setupCast()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId("reproduccion")
                .setChannelName(R.string.np_channel)
                .build().apply { setSmallIcon(R.drawable.ic_notif) }
        )

        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    trackedId = null
                    if (fade.active) fade.handover()
                } else if (reason == Player.DISCONTINUITY_REASON_SEEK && fade.active && !fade.handingOver) {
                    fade.cancel()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                AudioFx.setTrack(player, mediaItem?.mediaId)
                preparePlans()
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) = AudioFx.refresh()

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && fade.handingOver) fade.finish()
                else if (!isPlaying && !player.playWhenReady && fade.active) fade.cancel()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED && fade.active && !fade.handingOver) fade.cancel()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (fade.active) fade.cancel()
            }
        })
        fader.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) = AudioFx.refresh()

            override fun onPlayerError(error: PlaybackException) {
                if (fade.active && !fade.handingOver) fade.cancel()
            }
        })
        handler.post(scrobbleCheck)
        handler.post(fadeTick)
    }

    // ---------- Google Cast ----------

    private fun setupCast() {
        try {
            val ctx = com.google.android.gms.cast.framework.CastContext.getSharedInstance(this)
            val cp = androidx.media3.cast.CastPlayer(ctx)
            cp.setSessionAvailabilityListener(object : androidx.media3.cast.SessionAvailabilityListener {
                override fun onCastSessionAvailable() = switchTo(cp)
                override fun onCastSessionUnavailable() = switchTo(player)
            })
            castPlayer = cp
            if (cp.isCastSessionAvailable) switchTo(cp)
        } catch (e: Exception) {
            android.util.Log.w("Surco", "Cast no disponible: ${e.message}")
        }
    }

    /** Pasa la cola, la canción y la posición de un reproductor al otro (teléfono ⇄ Chromecast). */
    private fun switchTo(target: Player) {
        val s = session ?: return
        val from = s.player
        if (from === target) return
        if (fade.active) fade.cancel()
        val items = (0 until from.mediaItemCount).map { from.getMediaItemAt(it) }
        val index = from.currentMediaItemIndex
        val pos = from.currentPosition.coerceAtLeast(0)
        val play = from.playWhenReady
        val shuffle = from.shuffleModeEnabled
        val repeat = from.repeatMode
        from.stop()
        from.clearMediaItems()
        val mapped = if (target === castPlayer) items.map { castItem(it) }
        else items.map { resolve(castOriginals[it.mediaId] ?: it) }
        target.shuffleModeEnabled = shuffle
        target.repeatMode = repeat
        if (mapped.isNotEmpty()) {
            target.setMediaItems(mapped, index.coerceIn(0, mapped.size - 1), pos)
            target.prepare()
            target.playWhenReady = play
        }
        s.player = target
        if (target === player) castOriginals.clear()
    }

    /**
     * Elemento para el Chromecast: la URL directa de Plex (el equipo la pide él mismo), el tipo
     * de audio y la carátula como dirección http (la del teléfono es interna).
     */
    private fun castItem(item: MediaItem): MediaItem {
        val original = castOriginals[item.mediaId] ?: item
        castOriginals[item.mediaId] = original
        val base = resolve(original)
        val extras = original.mediaMetadata.extras
        val artUrl = Plex.castArtUrl(extras?.getString("thumb"))
        artUrl?.let { u -> if (warmed.size < 200 && warmed.add(u)) scope.launch { Plex.warm(u) } }
        val art = artUrl?.let { Uri.parse(it) }
        return base.buildUpon()
            .setMimeType(mimeOf(extras?.getString("codec")))
            .setMediaMetadata(original.mediaMetadata.buildUpon().setArtworkUri(art).build())
            .build()
    }

    private fun mimeOf(codec: String?): String = when (codec?.lowercase()) {
        "flac" -> "audio/flac"
        "aac", "alac", "mp4a" -> "audio/mp4"
        "opus", "vorbis", "ogg" -> "audio/ogg"
        "pcm", "wav" -> "audio/wav"
        else -> "audio/mpeg"
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!active.playWhenReady || active.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(scrobbleCheck)
        handler.removeCallbacks(fadeTick)
        scope.cancel()
        AudioFx.detach(player)
        AudioFx.detach(fader)
        AudioFx.loader = null
        castPlayer?.setSessionAvailabilityListener(null)
        castPlayer?.release()
        fader.release()
        session?.release()
        player.release()
        session = null
        super.onDestroy()
    }

    // ---------- Fundido automático entre álbumes ----------

    /** Dentro del mismo álbum, la pista siguiente del disco va sin corte; lo demás se funde. */
    private fun followsOnAlbum(cur: MediaItem, next: MediaItem): Boolean {
        val a = cur.mediaMetadata.extras ?: return false
        val b = next.mediaMetadata.extras ?: return false
        val album = a.getString("album") ?: ""
        if (album.isEmpty() || album != b.getString("album")) return false
        val ci = a.getInt("index")
        val ni = b.getInt("index")
        if (ci <= 0 || ni <= 0) return true
        val cd = a.getInt("disc")
        val nd = b.getInt("disc")
        return (cd == nd && ni == ci + 1) || (nd == cd + 1 && ni == 1)
    }

    private fun durationOf(item: MediaItem): Long = item.mediaMetadata.extras?.getLong("duration") ?: 0L

    private fun preparePlans() {
        val cur = player.currentMediaItem ?: return
        loadLoudness(cur.mediaId)
        if (player.nextMediaItemIndex != C.INDEX_UNSET) loadLoudness(player.getMediaItemAt(player.nextMediaItemIndex).mediaId)
        if (!Plex.prefs.fade) return
        scope.launch { Fade.load(cur.mediaId, durationOf(cur)) }
        val n = player.nextMediaItemIndex
        if (n != C.INDEX_UNSET) {
            val next = player.getMediaItemAt(n)
            scope.launch { Fade.load(next.mediaId, durationOf(next)) }
        }
    }

    private val loudnessLoading = HashSet<String>()

    /** Trae la sonoridad de Plex para el normalizador y la aplica si esa canción ya suena. */
    private fun loadLoudness(key: String) {
        if (AudioFx.norm == "off" || Loudness.cached(key) != null || !loudnessLoading.add(key)) return
        scope.launch {
            try {
                Loudness.load(key)
            } catch (_: Exception) {
                return@launch
            } finally {
                loudnessLoading.remove(key)
            }
            AudioFx.refresh()
        }
    }

    private val fadeTick = object : Runnable {
        override fun run() {
            try {
                fade.tick()
            } catch (e: Exception) {
                // nunca debe cortar la reproducción
            }
            handler.postDelayed(this, if (fade.active) 40 else 250)
        }
    }

    private val fade = Crossfade()

    private inner class Crossfade {
        var active = false
        var handingOver = false
        private var target = C.INDEX_UNSET
        private var fadeMs = Fade.DEFAULT_MS
        private var startedAt = 0L
        private var fadeStarted = false

        fun tick() {
            if (active) {
                step()
                return
            }
            if (casting || !Plex.prefs.fade || !player.isPlaying) return
            if (player.repeatMode == Player.REPEAT_MODE_ONE) return
            val next = player.nextMediaItemIndex
            if (next == C.INDEX_UNSET) return
            val cur = player.currentMediaItem ?: return
            val nextItem = player.getMediaItemAt(next)
            if (followsOnAlbum(cur, nextItem)) return
            val dur = player.duration
            if (dur <= 20_000 || dur == C.TIME_UNSET) return
            val pc = Fade.cached(cur.mediaId) ?: Fade.fallback(dur)
            val pn = Fade.cached(nextItem.mediaId) ?: Fade.fallback(durationOf(nextItem))
            var f = pc.fadeMs
            if (pn.strongStart) f = minOf(f, Fade.STRONG_MS)
            val tailEnd = minOf(pc.tailEndMs, dur)
            val pos = player.currentPosition
            if (pos >= tailEnd - f && pos < tailEnd - 500) start(next, nextItem, f, pn.headSkipMs)
        }

        private fun start(index: Int, item: MediaItem, ms: Long, headSkip: Long) {
            active = true
            handingOver = false
            fadeStarted = false
            target = index
            fadeMs = ms
            fader.volume = 0f
            AudioFx.setTrack(fader, item.mediaId)
            fader.setMediaItem(resolve(item), headSkip)
            fader.prepare()
            fader.play()
        }

        private fun step() {
            if (handingOver) {
                if (player.isPlaying && player.currentMediaItemIndex == target) finish()
                return
            }
            // El fundido empieza cuando la siguiente ya suena (si tarda en cargar, se espera).
            if (!fadeStarted) {
                if (!fader.isPlaying) return
                fadeStarted = true
                startedAt = SystemClock.elapsedRealtime()
            }
            val t = ((SystemClock.elapsedRealtime() - startedAt).toFloat() / fadeMs).coerceIn(0f, 1f)
            player.volume = cos(t * PI / 2).toFloat()
            fader.volume = sin(t * PI / 2).toFloat()
            if (t >= 1f) handover()
        }

        /** Pasa la canción siguiente al reproductor principal, en el mismo punto que va sonando. */
        fun handover() {
            if (handingOver) return
            if (!fadeStarted || target == C.INDEX_UNSET || target >= player.mediaItemCount) {
                cancel()
                return
            }
            handingOver = true
            player.volume = 0f
            player.seekTo(target, fader.currentPosition + 120)
            if (!player.playWhenReady) player.play()
        }

        fun finish() {
            player.volume = 1f
            fader.stop()
            fader.clearMediaItems()
            active = false
            handingOver = false
            target = C.INDEX_UNSET
        }

        fun cancel() {
            fader.stop()
            fader.clearMediaItems()
            player.volume = 1f
            active = false
            handingOver = false
            target = C.INDEX_UNSET
        }
    }

    // ---------- Elementos que llegan desde la app o desde Android Auto ----------

    /** Arma el MediaItem reproducible: URI del servidor y clave de la descarga. */
    fun resolve(item: MediaItem): MediaItem {
        val uri = item.requestMetadata.mediaUri ?: item.localConfiguration?.uri
        if (uri != null) {
            return item.buildUpon().setUri(uri).setCustomCacheKey(Downloads.cacheKey(item.mediaId)).build()
        }
        val json = item.requestMetadata.extras?.getString("json")
        val t = json?.let { PlexItem.fromJson(JSONObject(it)) } ?: tree.track(item.mediaId) ?: return item
        return PlayerConnection.toMediaItem(t)
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val extras = Bundle().apply {
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            }
            val p = LibraryParams.Builder().setExtras(extras).build()
            return com.google.common.util.concurrent.Futures.immediateFuture(LibraryResult.ofItem(tree.root(), p))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val all = try {
                tree.children(parentId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val from = (page * pageSize).coerceAtMost(all.size)
            val to = (from + pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(all.subList(from, to), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            val item = tree.item(mediaId)
            if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError<MediaItem>(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = scope.future {
            val n = try {
                tree.search(query).size
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                0
            }
            session.notifySearchResultChanged(browser, query, n, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val all = try {
                tree.search(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val from = (page * pageSize).coerceAtMost(all.size)
            val to = (from + pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(all.subList(from, to), params)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future {
            mediaItems.map { if (casting) castItem(resolve(it)) else resolve(it) }.toMutableList()
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val single = mediaItems.singleOrNull()
            // Android Auto: tocar una canción reproduce todo su álbum o lista desde ahí.
            if (single != null && AutoTree.isAutoTrack(single.mediaId)) {
                val (list, idx) = tree.expand(single.mediaId)
                if (list.isNotEmpty()) {
                    return@future MediaSession.MediaItemsWithStartPosition(list.map { PlayerConnection.toMediaItem(it) }, idx, 0L)
                }
            }
            // Asistente de voz («pon … en Surco»).
            val query = single?.requestMetadata?.searchQuery
            if (single != null && single.mediaId.isEmpty() && !query.isNullOrBlank()) {
                val tracks = try { tree.voice(query) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
                return@future MediaSession.MediaItemsWithStartPosition(tracks.map { PlayerConnection.toMediaItem(it) }, 0, 0L)
            }
            MediaSession.MediaItemsWithStartPosition(mediaItems.map { if (casting) castItem(resolve(it)) else resolve(it) }, startIndex, startPositionMs)
        }
    }

    companion object {
        fun folder(id: String, title: String, subtitle: String?, thumb: String?, type: Int): MediaItem =
            MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setArtist(subtitle)
                        .setSubtitle(subtitle)
                        .setArtworkUri(ArtProvider.uri(thumb))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(type)
                        .build()
                )
                .build()
    }
}
