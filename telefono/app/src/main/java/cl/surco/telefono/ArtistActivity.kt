package cl.surco.telefono

import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Artista: Reproducir / Aleatorio, más escuchadas y álbumes. */
class ArtistActivity : ListScreen() {
    private lateinit var popular: ItemAdapter
    private lateinit var albums: ItemAdapter
    private var key = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        key = intent.getStringExtra("ratingKey") ?: ""
        val name = intent.getStringExtra("title") ?: ""
        barTitle.text = name
        findViewById<View>(R.id.barMore).visibility = View.GONE
        val header = layoutInflater.inflate(R.layout.header_album, list, false)
        Accent.apply(header)
        header.findViewById<TextView>(R.id.title).text = name
        header.findViewById<TextView>(R.id.artist).visibility = View.GONE
        header.findViewById<View>(R.id.download).visibility = View.GONE
        val art = header.findViewById<ImageView>(R.id.art)
        art.setBackgroundResource(R.drawable.art_round_bg)
        art.clipToOutline = true
        Ui.loadArt(art, intent.getStringExtra("thumb"), 600, round = true)
        header.findViewById<View>(R.id.play).setOnClickListener { playAll(false) }
        header.findViewById<View>(R.id.shuffle).setOnClickListener { playAll(true) }

        popular = ItemAdapter(ItemAdapter.ROW, { _, pos ->
            val ts = popular.items.filter { it.type == "track" }
            PlayerConnection.play(this, ts, (pos - 1).coerceAtLeast(0))
        }, { t, v -> Ui.itemMenu(this, v, t) })
        albums = ItemAdapter(ItemAdapter.CARD, { a, _ -> Ui.open(this, a) }, { a, v -> Ui.itemMenu(this, v, a) })
        val grid = GridLayoutManager(this, 2)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                val p = position - 1 - popular.itemCount
                return if (p < 0 || albums.isHeader(p)) 2 else 1
            }
        }
        list.layoutManager = grid
        list.adapter = ConcatAdapter(HeaderAdapter(header), popular, albums)
        load(header)
    }

    private fun load(header: View) {
        loading.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val alb = Plex.items("/library/metadata/$key/children").filter { it.type == "album" }
                    .sortedByDescending { it.year }
                albums.items = if (alb.isEmpty()) emptyList() else listOf(MainActivity.header("Álbumes")) + alb
                header.findViewById<TextView>(R.id.info).text = if (alb.size == 1) "1 álbum" else "${alb.size} álbumes"
                loading.visibility = View.GONE
                val pop = try { Plex.popularTracks(key) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
                popular.items = if (pop.isEmpty()) emptyList() else listOf(MainActivity.header("Más escuchadas")) + pop.take(5)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading.visibility = View.GONE
                showMessage("No se pudo cargar: ${e.message}")
            }
        }
    }

    private fun playAll(shuffle: Boolean) {
        lifecycleScope.launch {
            try {
                val ts = Plex.artistTracks(key)
                PlayerConnection.play(this@ArtistActivity, ts, 0, shuffle)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Ui.toast(this@ArtistActivity, "Sin conexión con el servidor")
            }
        }
    }

    override fun onPlaying(mediaId: String?) {
        if (::popular.isInitialized) popular.playingKey = mediaId
    }
}
