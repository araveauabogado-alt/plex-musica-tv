package cl.surco.telefono

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.CircleCropTransformation
import coil.transform.RoundedCornersTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

object Ui {
    private val months = arrayOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sept", "oct", "nov", "dic")

    fun prettyDate(iso: String): String {
        if (iso.length < 10) return iso
        val y = iso.substring(0, 4)
        val m = iso.substring(5, 7).toIntOrNull() ?: return iso
        val d = iso.substring(8, 10).toIntOrNull() ?: return iso
        return "$d ${months.getOrElse(m - 1) { "" }} $y"
    }

    fun time(ms: Long): String {
        if (ms <= 0) return "0:00"
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
        else "%d:%02d".format(s / 60, s % 60)
    }

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun loadArt(view: ImageView, thumb: String?, size: Int = 300, round: Boolean = false) {
        val url = Plex.thumbUrl(thumb, size)
        if (url == null) {
            view.setImageResource(R.drawable.ic_music_dim)
            view.scaleType = ImageView.ScaleType.CENTER
            return
        }
        view.scaleType = ImageView.ScaleType.CENTER_CROP
        // Clave fija (sin la dirección del servidor ni el token): la caché sirve aunque cambie la conexión.
        val cacheKey = "art:$thumb@$size"
        view.load(url) {
            memoryCacheKey(cacheKey)
            diskCacheKey(cacheKey)
            crossfade(150)
            if (round) transformations(CircleCropTransformation())
            else transformations(RoundedCornersTransformation(dp(view.context, 10).toFloat()))
            error(R.drawable.ic_music_dim)
        }
    }

    /** Botón de Google Cast (se oculta si el teléfono no tiene los servicios de Google). */
    fun setupCast(button: androidx.mediarouter.app.MediaRouteButton?) {
        button ?: return
        try {
            com.google.android.gms.cast.framework.CastButtonFactory.setUpMediaRouteButton(button.context.applicationContext, button)
            button.visibility = android.view.View.VISIBLE
        } catch (e: Exception) {
            button.visibility = android.view.View.GONE
        }
    }

    fun toast(ctx: Context, text: String) = Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()

    /** Abre artista, álbum o lista; una canción suelta se reproduce. */
    fun open(activity: Activity, item: PlexItem) {
        when (item.type) {
            "artist" -> activity.startActivity(
                Intent(activity, ArtistActivity::class.java)
                    .putExtra("ratingKey", item.ratingKey).putExtra("title", item.title).putExtra("thumb", item.thumb)
            )
            "album", "playlist" -> activity.startActivity(
                Intent(activity, AlbumActivity::class.java).putExtra("item", item.toJson().toString())
            )
            "track" -> PlayerConnection.play(activity, listOf(item), 0)
        }
    }

    /** Menú de «⋮» y de mantener presionado. [context] = canciones vecinas (para «Reproducir desde aquí»). */
    fun itemMenu(activity: AppCompatActivity, anchor: View, item: PlexItem) {
        val menu = PopupMenu(activity, anchor)
        val m = menu.menu
        m.add(0, 1, 0, "Reproducir a continuación")
        m.add(0, 2, 1, "Agregar a la cola")
        if (item.type == "track" && item.parentRatingKey.isNotEmpty()) m.add(0, 3, 2, "Ir al álbum")
        if ((item.type == "track" || item.type == "album") && item.grandparentRatingKey.isNotEmpty() ||
            item.type == "album" && item.parentRatingKey.isNotEmpty()
        ) m.add(0, 4, 3, "Ir al artista")
        if (item.type != "artist") m.add(0, 5, 4, "Descargar")
        menu.setOnMenuItemClickListener { mi ->
            activity.lifecycleScope.launch {
                try {
                    when (mi.itemId) {
                        1, 2 -> {
                            val tracks = tracksOf(item)
                            PlayerConnection.enqueue(activity, tracks, next = mi.itemId == 1) { n ->
                                toast(activity, if (n == 1) "1 canción agregada a la cola" else "$n canciones agregadas a la cola")
                            }
                        }
                        3 -> Plex.metadata(item.parentRatingKey)?.let { open(activity, it) }
                        4 -> {
                            val key = if (item.type == "album") item.parentRatingKey.ifEmpty { item.grandparentRatingKey }
                            else item.grandparentRatingKey
                            activity.startActivity(
                                Intent(activity, ArtistActivity::class.java).putExtra("ratingKey", key).putExtra("title", item.artist)
                            )
                        }
                        5 -> {
                            val tracks = tracksOf(item)
                            Downloads.add(activity, tracks)
                            toast(activity, if (Plex.prefs.wifiOnly) "Descargando (solo con Wi-Fi)…" else "Descargando…")
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(activity, "Sin conexión con el servidor")
                }
            }
            true
        }
        menu.show()
    }

    /** Canciones de un elemento (la canción misma, o las del álbum, lista o artista). */
    suspend fun tracksOf(item: PlexItem): List<PlexItem> = when (item.type) {
        "track" -> listOf(item)
        "artist" -> Plex.artistTracks(item.ratingKey)
        else -> Plex.items(item.key).filter { it.type == "track" }
    }
}

/**
 * Lista genérica: tarjetas (cuadrícula o estante), filas con carátula o filas numeradas (álbum).
 * Los elementos de tipo "header" se muestran como títulos de sección.
 */
class ItemAdapter(
    private val mode: Int,
    private val onClick: (PlexItem, Int) -> Unit,
    private val onMore: ((PlexItem, View) -> Unit)? = null,
) : RecyclerView.Adapter<ItemAdapter.VH>() {
    companion object {
        const val CARD = 0
        const val ROW = 1
        const val NUMBERED = 2
        const val SHELF = 3
        private const val HEADER = 9
    }

    var items: List<PlexItem> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    var playingKey: String? = null
        set(value) {
            if (field == value) return
            field = value
            notifyDataSetChanged()
        }

    var downloaded: Set<String> = emptySet()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val art: ImageView? = v.findViewById(R.id.art)
        val title: TextView = v.findViewById(R.id.title)
        val subtitle: TextView? = v.findViewById(R.id.subtitle)
        val num: TextView? = v.findViewById(R.id.num)
        val duration: TextView? = v.findViewById(R.id.duration)
        val more: View? = v.findViewById(R.id.more)
        val downloaded: View? = v.findViewById(R.id.downloaded)
    }

    fun isHeader(pos: Int) = items.getOrNull(pos)?.type == "header"

    override fun getItemViewType(position: Int): Int = if (isHeader(position)) HEADER else mode

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val inf = LayoutInflater.from(parent.context)
        val v = when (viewType) {
            HEADER -> inf.inflate(R.layout.item_header, parent, false)
            CARD, SHELF -> inf.inflate(R.layout.item_card, parent, false)
            else -> inf.inflate(R.layout.item_row, parent, false)
        }
        if (viewType == SHELF) v.layoutParams = v.layoutParams.apply { width = Ui.dp(parent.context, 148) }
        Accent.apply(v)
        return VH(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val it = items[position]
        h.title.text = it.title
        if (getItemViewType(position) == HEADER) return
        h.subtitle?.text = it.subtitle
        h.subtitle?.visibility = if (it.subtitle.isEmpty()) View.GONE else View.VISIBLE
        val playing = it.type == "track" && it.ratingKey == playingKey
        h.title.setTextColor(if (playing) Accent.color else 0xFFF0F2F4.toInt())
        if (mode == NUMBERED) {
            h.art?.visibility = View.GONE
            h.num?.visibility = View.VISIBLE
            h.num?.text = if (playing) "▶" else if (it.index > 0) it.index.toString() else "·"
            h.num?.setTextColor(if (playing) Accent.color else 0xFF8A929B.toInt())
        } else {
            h.num?.visibility = View.GONE
            h.art?.let { a ->
                a.visibility = View.VISIBLE
                Ui.loadArt(a, it.thumb, if (mode == ROW) 160 else 400, round = it.type == "artist")
                a.background = a.context.getDrawable(if (it.type == "artist") R.drawable.art_round_bg else R.drawable.art_bg)
            }
        }
        h.duration?.text = if (it.type == "track" && it.duration > 0) Ui.time(it.duration) else ""
        h.downloaded?.visibility = if (it.type == "track" && it.ratingKey in downloaded) View.VISIBLE else View.GONE
        h.itemView.setOnClickListener { _ -> onClick(it, h.bindingAdapterPosition) }
        val more = onMore
        if (more != null && it.type != "artist") {
            h.more?.visibility = View.VISIBLE
            h.more?.setOnClickListener { v -> more(it, v) }
            h.itemView.setOnLongClickListener { v -> more(it, h.more ?: v); true }
        } else {
            h.more?.visibility = View.GONE
            h.itemView.setOnLongClickListener(null)
        }
    }
}
