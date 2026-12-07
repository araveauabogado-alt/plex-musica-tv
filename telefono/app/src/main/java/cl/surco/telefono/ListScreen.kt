package cl.surco.telefono

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.recyclerview.widget.RecyclerView

/** Vista fija como primer elemento de una lista (cabecera de álbum o artista). */
class HeaderAdapter(private val view: View) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        (view.parent as? ViewGroup)?.removeView(view)
        view.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return object : RecyclerView.ViewHolder(view) {}
    }

    override fun getItemCount() = 1
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
    override fun getItemViewType(position: Int) = 777
}

/** Base de Álbum y Artista: barra superior, lista, mensaje y marca de la canción que suena. */
abstract class ListScreen : BaseActivity() {
    protected lateinit var list: RecyclerView
    protected lateinit var barTitle: TextView
    protected lateinit var message: TextView
    protected lateinit var loading: ProgressBar
    private var controller: MediaController? = null
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = onPlaying(player.currentMediaItem?.mediaId)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        list = findViewById(R.id.list)
        barTitle = findViewById(R.id.barTitle)
        message = findViewById(R.id.message)
        loading = findViewById(R.id.loading)
        // La cabecera se infla con la lista como padre: necesita un LayoutManager desde ya.
        list.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        // El título aparece en la barra al pasar la cabecera.
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val first = rv.getChildAt(0)
                val headerGone = rv.getChildAdapterPosition(first ?: return) > 0 || first.bottom < Ui.dp(this@ListScreen, 120)
                barTitle.alpha = if (headerGone) 1f else 0f
            }
        })
        barTitle.alpha = 0f
    }

    open fun onPlaying(mediaId: String?) {}

    protected fun showMessage(text: String?) {
        message.text = text ?: ""
        message.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    override fun onStart() {
        super.onStart()
        PlayerConnection.get(this) { c ->
            controller = c
            c.addListener(listener)
            onPlaying(c.currentMediaItem?.mediaId)
        }
    }

    override fun onStop() {
        controller?.removeListener(listener)
        controller = null
        super.onStop()
    }
}
