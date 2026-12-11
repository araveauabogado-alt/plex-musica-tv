package cl.surco.telefono

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import coil.load
import coil.transform.RoundedCornersTransformation

/** Mini reproductor fijo abajo: toca para abrir Reproduciendo, desliza hacia arriba también. */
class MiniPlayer(private val activity: Activity, root: View) {
    private val box: View = root.findViewById(R.id.miniPlayer)
    private val card: View = root.findViewById(R.id.miniCard)
    private val art: ImageView = root.findViewById(R.id.miniArt)
    private val title: TextView = root.findViewById(R.id.miniTitle)
    private val artist: TextView = root.findViewById(R.id.miniArtist)
    private val play: ImageView = root.findViewById(R.id.miniPlay)
    private val next: ImageView = root.findViewById(R.id.miniNext)
    private val progress: ProgressBar = root.findViewById(R.id.miniProgress)
    private var controller: MediaController? = null
    private var lastArt: android.net.Uri? = null
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = update()
    }

    init {
        card.setOnClickListener { openNowPlaying() }
        var downY = 0f
        var downX = 0f
        card.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY
                    downX = e.rawX
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - downX
                    val dy = downY - e.rawY
                    if (dy > Ui.dp(activity, 40) && kotlin.math.abs(dx) < dy) {
                        openNowPlaying()
                        v.isPressed = false
                        return@setOnTouchListener true
                    }
                    // Deslizar a la izquierda: siguiente; a la derecha: anterior.
                    if (kotlin.math.abs(dx) > Ui.dp(activity, 60) && kotlin.math.abs(dy) < kotlin.math.abs(dx) / 2) {
                        val c = controller
                        if (c != null) {
                            if (dx < 0) { if (c.hasNextMediaItem()) c.seekToNextMediaItem() }
                            else if (c.hasPreviousMediaItem()) c.seekToPreviousMediaItem() else c.seekTo(0)
                        }
                        v.isPressed = false
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
        play.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.isPlaying) c.pause() else {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
                c.play()
            }
        }
        next.setOnClickListener { controller?.seekToNext() }
    }

    private fun openNowPlaying() {
        activity.startActivity(Intent(activity, NowPlayingActivity::class.java))
        activity.overridePendingTransition(R.anim.slide_up, R.anim.stay)
    }

    fun start() {
        PlayerConnection.get(activity) { c ->
            controller = c
            c.addListener(listener)
            update()
        }
        handler.post(ticker)
    }

    fun stop() {
        handler.removeCallbacks(ticker)
        controller?.removeListener(listener)
        controller = null
    }

    private fun update() {
        val c = controller ?: return
        if (c.mediaItemCount == 0) {
            box.visibility = View.GONE
            return
        }
        box.visibility = View.VISIBLE
        val md = c.mediaMetadata
        title.text = md.title ?: ""
        artist.text = md.artist ?: ""
        if (md.artworkUri != lastArt) {
            lastArt = md.artworkUri
            art.load(md.artworkUri) {
                transformations(RoundedCornersTransformation(Ui.dp(activity, 8).toFloat()))
                error(R.drawable.ic_music_dim)
            }
        }
        play.setImageResource(if (c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING)) R.drawable.ic_pause else R.drawable.ic_play)
        updateProgress()
    }

    private fun updateProgress() {
        val c = controller ?: return
        val d = c.duration
        progress.progress = if (d > 0 && d != C.TIME_UNSET) ((c.currentPosition * 1000) / d).toInt() else 0
    }
}
