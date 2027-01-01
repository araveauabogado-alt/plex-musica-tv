package cl.surco.telefono

import android.animation.ValueAnimator
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.transform.RoundedCornersTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Reproduciendo: carátula protagonista, fondo con sus colores y forma de onda como barra de avance. */
class NowPlayingActivity : BaseActivity() {
    private var controller: MediaController? = null
    private lateinit var root: View
    private lateinit var cover: ImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var from: TextView
    private lateinit var audioInfo: TextView
    private lateinit var waveform: WaveformView
    private lateinit var seek: SeekBar
    private lateinit var position: TextView
    private lateinit var duration: TextView
    private lateinit var btnPlay: ImageView
    private lateinit var btnShuffle: ImageView
    private lateinit var btnRepeat: ImageView
    private val gradient = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(ArtColors.DEFAULT_BG, ArtColors.DEFAULT_BG2))
    private var currentBg = ArtColors.DEFAULT_BG
    private var currentBg2 = ArtColors.DEFAULT_BG2
    private var currentAccent = 0xFFF0F2F4.toInt()
    private var colorAnimator: ValueAnimator? = null
    private var lastArt: Uri? = null
    private var waveKey: String? = null
    private var infoKey: String? = null
    private var waveJob: Job? = null
    private var infoJob: Job? = null
    private var seeking = false
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 250)
        }
    }
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = updateAll()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_now_playing)
        root = findViewById(R.id.npRoot)
        root.background = gradient
        Ui.setupCast(findViewById(R.id.cast))
        cover = findViewById(R.id.cover)
        cover.clipToOutline = true
        title = findViewById(R.id.title)
        artist = findViewById(R.id.artist)
        from = findViewById(R.id.from)
        audioInfo = findViewById(R.id.audioInfo)
        waveform = findViewById(R.id.waveform)
        seek = findViewById(R.id.seek)
        position = findViewById(R.id.position)
        duration = findViewById(R.id.duration)
        btnPlay = findViewById(R.id.play)
        btnShuffle = findViewById(R.id.shuffle)
        btnRepeat = findViewById(R.id.repeat)
        btnPlay.backgroundTintList = ColorStateList.valueOf(Accent.color)
        waveform.playedColor = Accent.color
        seek.progressTintList = ColorStateList.valueOf(Accent.color)
        seek.thumbTintList = ColorStateList.valueOf(Accent.color)

        findViewById<View>(R.id.close).setOnClickListener { close() }
        btnPlay.setOnClickListener { togglePlay() }
        findViewById<View>(R.id.prev).setOnClickListener { controller?.seekToPrevious() }
        findViewById<View>(R.id.next).setOnClickListener { controller?.seekToNext() }
        btnShuffle.setOnClickListener { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
        btnRepeat.setOnClickListener {
            controller?.let {
                it.repeatMode = when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }
        }
        findViewById<View>(R.id.queue).setOnClickListener { startActivity(Intent(this, QueueActivity::class.java)) }
        findViewById<View>(R.id.more).setOnClickListener { v -> showMenu(v) }
        waveform.onSeek = { f -> seekTo(f) }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) position.text = Ui.time(((controller?.duration ?: 0L) * p) / 1000)
            }
            override fun onStartTrackingTouch(s: SeekBar?) { seeking = true }
            override fun onStopTrackingTouch(s: SeekBar?) {
                seeking = false
                seekTo((s?.progress ?: 0) / 1000f)
            }
        })
    }

    private fun close() {
        finish()
        overridePendingTransition(R.anim.stay, R.anim.slide_down)
    }

    // Deslizar hacia abajo sobre la carátula o el título cierra la pantalla.
    private var downY = 0f
    private var downX = 0f
    private var downOnWave = false
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = ev.rawY
                downX = ev.rawX
                val loc = IntArray(2)
                waveform.getLocationOnScreen(loc)
                downOnWave = ev.rawY >= loc[1] - Ui.dp(this, 24) && ev.rawY <= loc[1] + waveform.height + Ui.dp(this, 120)
            }
            MotionEvent.ACTION_UP -> {
                val dy = ev.rawY - downY
                val dx = kotlin.math.abs(ev.rawX - downX)
                if (!downOnWave && dy > Ui.dp(this, 140) && dx < dy / 2) {
                    close()
                    return true
                }
                // Deslizar a la izquierda o a la derecha (fuera de la onda) cambia de canción.
                val sx = ev.rawX - downX
                if (!downOnWave && dx > Ui.dp(this, 90) && kotlin.math.abs(dy) < dx / 2) {
                    swipeTrack(sx < 0)
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun swipeTrack(next: Boolean) {
        val c = controller ?: return
        if (next && !c.hasNextMediaItem()) return
        val w = cover.width.toFloat().coerceAtLeast(1f)
        cover.animate().translationX(if (next) -w else w).alpha(0f).setDuration(140).withEndAction {
            if (next) c.seekToNextMediaItem()
            else if (c.hasPreviousMediaItem()) c.seekToPreviousMediaItem() else c.seekTo(0)
            cover.translationX = if (next) w * 0.4f else -w * 0.4f
            cover.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }.start()
    }

    override fun onStart() {
        super.onStart()
        PlayerConnection.get(this) { c ->
            controller = c
            c.addListener(listener)
            updateAll()
        }
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        controller?.removeListener(listener)
        controller = null
        super.onStop()
    }

    private fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
            c.play()
        }
    }

    private fun seekTo(f: Float) {
        val c = controller ?: return
        val d = c.duration
        if (d > 0 && d != C.TIME_UNSET) c.seekTo((d * f).toLong())
    }

    private fun currentTrack(): PlexItem? {
        val c = controller ?: return null
        val item = c.currentMediaItem ?: return null
        item.requestMetadata.extras?.getString("json")?.let { return PlexItem.fromJson(JSONObject(it)) }
        val e = item.mediaMetadata.extras
        return PlexItem(
            ratingKey = item.mediaId, key = "", type = "track", title = item.mediaMetadata.title?.toString() ?: "",
            subtitle = "", thumb = e?.getString("thumb"), partKey = null, duration = e?.getLong("duration") ?: 0,
            album = item.mediaMetadata.albumTitle?.toString() ?: "", artist = item.mediaMetadata.artist?.toString() ?: "",
            parentRatingKey = e?.getString("album") ?: "", grandparentRatingKey = e?.getString("artistKey") ?: "",
        )
    }

    private fun showMenu(anchor: View) {
        val t = currentTrack() ?: return
        val menu = PopupMenu(this, anchor)
        if (t.parentRatingKey.isNotEmpty()) menu.menu.add(0, 1, 0, "Ir al álbum")
        if (t.grandparentRatingKey.isNotEmpty()) menu.menu.add(0, 2, 1, "Ir al artista")
        menu.menu.add(0, 3, 2, "Cola de reproducción")
        menu.menu.add(0, 4, 3, "Ecualizador")
        menu.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                1 -> lifecycleScope.launch {
                    try {
                        Plex.metadata(t.parentRatingKey)?.let { Ui.open(this@NowPlayingActivity, it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Ui.toast(this@NowPlayingActivity, "Sin conexión con el servidor")
                    }
                }
                2 -> startActivity(
                    Intent(this, ArtistActivity::class.java).putExtra("ratingKey", t.grandparentRatingKey).putExtra("title", t.artist)
                )
                3 -> startActivity(Intent(this, QueueActivity::class.java))
                4 -> startActivity(Intent(this, EqualizerActivity::class.java))
            }
            true
        }
        menu.show()
    }

    private fun updateAll() {
        val c = controller ?: return
        val md = c.mediaMetadata
        if (c.mediaItemCount == 0) {
            title.text = "Nada en reproducción"
            artist.text = ""
            from.text = ""
        } else {
            title.text = md.title ?: ""
            artist.text = md.artist ?: ""
            from.text = md.albumTitle?.let { "Reproduciendo de $it" } ?: ""
        }
        val item = c.currentMediaItem
        if (item?.mediaId != infoKey) {
            infoKey = item?.mediaId
            loadAudioInfo(item)
        }
        if (item?.mediaId != waveKey) {
            waveKey = item?.mediaId
            loadWaveform(item)
        }
        if (md.artworkUri != lastArt || lastArt == null) {
            lastArt = md.artworkUri
            applyArtwork(md.artworkUri)
        }
        val playing = c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING)
        btnPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnShuffle.imageTintList = ColorStateList.valueOf(if (c.shuffleModeEnabled) Accent.color else 0x99F0F2F4.toInt())
        btnRepeat.setImageResource(if (c.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
        btnRepeat.imageTintList = ColorStateList.valueOf(if (c.repeatMode != Player.REPEAT_MODE_OFF) Accent.color else 0x99F0F2F4.toInt())
        waveform.playing = c.isPlaying
        updateProgress()
    }

    // ---------- Forma de onda ----------

    private fun loadWaveform(item: MediaItem?) {
        waveJob?.cancel()
        if (item == null || item.mediaId.isEmpty()) {
            waveform.visibility = View.INVISIBLE
            return
        }
        val key = item.mediaId
        waveJob = lifecycleScope.launch {
            val ready = LocalWaveform.cached(key)
            if (ready != null) {
                showWave(ready)
                return@launch
            }
            waveform.showLoading()
            waveform.visibility = View.VISIBLE
            seek.visibility = View.GONE
            val levels = levelsFor(item)
            if (waveKey == key) {
                if (levels != null) showWave(levels) else {
                    waveform.visibility = View.GONE
                    seek.visibility = View.VISIBLE
                }
            }
        }
    }

    /** Niveles de Plex si los tiene analizados; si no, calculados en el teléfono. */
    private suspend fun levelsFor(item: MediaItem): FloatArray? {
        val key = item.mediaId
        LocalWaveform.cached(key)?.let { return it }
        val dur = item.mediaMetadata.extras?.getLong("duration") ?: 0L
        // Descargada: se calcula desde el archivo del teléfono, sin depender de la conexión.
        try {
            LocalWaveform.computeDownloaded(key, dur)?.let { return it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
        val fromPlex = try {
            Plex.waveform(key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (fromPlex != null) {
            LocalWaveform.store(key, fromPlex)
            return fromPlex
        }
        val url = (item.requestMetadata.mediaUri ?: item.localConfiguration?.uri)?.toString() ?: return null
        return try {
            LocalWaveform.compute(key, url, dur)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun showWave(levels: FloatArray) {
        waveform.setLevels(levels)
        waveform.visibility = View.VISIBLE
        seek.visibility = View.GONE
    }

    private fun loadAudioInfo(item: MediaItem?) {
        infoJob?.cancel()
        if (item == null) {
            audioInfo.visibility = View.INVISIBLE
            return
        }
        val extras = item.mediaMetadata.extras
        val quick = Plex.formatAudio(extras?.getString("codec") ?: "", 0)
        audioInfo.text = quick
        audioInfo.visibility = if (quick.isEmpty()) View.INVISIBLE else View.VISIBLE
        val key = item.mediaId
        infoJob = lifecycleScope.launch {
            val full = try {
                Plex.audioInfo(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (full != null && infoKey == key) {
                // Ficha corta: formato y bits/kHz (sin kbps) para que quepa junto al título.
                audioInfo.text = full.split(" · ").filter { !it.endsWith("kbps") }.joinToString(" · ")
                audioInfo.visibility = View.VISIBLE
            }
        }
    }

    // ---------- Colores de la carátula ----------

    private fun applyArtwork(uri: Uri?) {
        if (uri == null) {
            cover.setImageResource(R.drawable.ic_music_dim)
            animateColors(ArtColors.DEFAULT_BG, ArtColors.DEFAULT_BG2, 0xFFF0F2F4.toInt())
            return
        }
        val request = ImageRequest.Builder(this)
            .data(uri)
            .allowHardware(false)
            .target(
                onError = {
                    cover.scaleType = ImageView.ScaleType.CENTER
                    cover.setImageResource(R.drawable.ic_music_dim)
                    animateColors(ArtColors.DEFAULT_BG, ArtColors.DEFAULT_BG2, 0xFFF0F2F4.toInt())
                },
                onSuccess = { drawable ->
                    cover.scaleType = ImageView.ScaleType.CENTER_CROP
                    cover.setImageDrawable(drawable)
                    val bmp = (drawable as? BitmapDrawable)?.bitmap
                    if (bmp != null) {
                        Palette.from(bmp).generate { p ->
                            if (p == null) return@generate
                            val sc = ArtColors.from(p)
                            animateColors(sc.bg1, sc.bg2, sc.accent)
                        }
                    }
                },
            )
            .build()
        imageLoader.enqueue(request)
    }

    private fun animateColors(toBg: Int, toBg2: Int, toAccent: Int) {
        val fromBg = currentBg
        val fromBg2 = currentBg2
        val fromAccent = currentAccent
        colorAnimator?.cancel()
        colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 700
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                currentBg = ColorUtils.blendARGB(fromBg, toBg, f)
                currentBg2 = ColorUtils.blendARGB(fromBg2, toBg2, f)
                currentAccent = ColorUtils.blendARGB(fromAccent, toAccent, f)
                gradient.colors = ArtColors.gradient(currentBg, currentBg2)
                artist.setTextColor(currentAccent)
            }
            start()
        }
    }

    private fun updateProgress() {
        val c = controller ?: return
        val dur = c.duration
        val pos = c.currentPosition
        if (dur > 0 && dur != C.TIME_UNSET) {
            waveform.setPlayerProgress(pos.toFloat() / dur)
            if (!seeking) seek.progress = ((pos * 1000) / dur).toInt()
            duration.text = Ui.time(dur)
        } else {
            waveform.setPlayerProgress(0f)
            duration.text = ""
        }
        if (!seeking) position.text = Ui.time(pos)
    }
}
