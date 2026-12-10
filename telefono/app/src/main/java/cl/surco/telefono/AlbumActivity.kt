package cl.surco.telefono

import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Álbum o lista: carátula, Reproducir / Aleatorio / Descargar y canciones. También lo descargado sin conexión. */
class AlbumActivity : ListScreen() {
    private lateinit var item: PlexItem
    private var tracks: List<PlexItem> = emptyList()
    private lateinit var adapter: ItemAdapter
    private var downloadedKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        item = PlexItem.fromJson(JSONObject(intent.getStringExtra("item") ?: "{}"))
        downloadedKey = intent.getStringExtra("downloaded")
        val header = layoutInflater.inflate(R.layout.header_album, list, false)
        Accent.apply(header)
        header.findViewById<TextView>(R.id.title).text = item.title
        barTitle.text = item.title
        val artist = header.findViewById<TextView>(R.id.artist)
        artist.text = if (item.type == "playlist") "Lista" else item.artist
        if (item.type == "album" && item.parentRatingKey.isNotEmpty()) {
            artist.setOnClickListener {
                startActivity(
                    android.content.Intent(this, ArtistActivity::class.java)
                        .putExtra("ratingKey", item.parentRatingKey).putExtra("title", item.artist)
                )
            }
        }
        val art = header.findViewById<ImageView>(R.id.art)
        art.clipToOutline = true
        Ui.loadArt(art, item.thumb, 720)
        header.findViewById<View>(R.id.play).setOnClickListener { PlayerConnection.play(this, tracks, 0) }
        header.findViewById<View>(R.id.shuffle).setOnClickListener { PlayerConnection.play(this, tracks, 0, shuffle = true) }
        val dl = header.findViewById<ImageView>(R.id.download)
        dl.setOnClickListener {
            Downloads.add(this, tracks)
            Ui.toast(this, if (Plex.prefs.wifiOnly) "Descargando ${tracks.size} canciones (solo con Wi-Fi)…" else "Descargando ${tracks.size} canciones…")
        }
        findViewById<View>(R.id.barMore).setOnClickListener { v -> Ui.itemMenu(this, v, item) }
        if (downloadedKey != null) findViewById<View>(R.id.barMore).visibility = View.GONE

        adapter = ItemAdapter(
            if (item.type == "playlist") ItemAdapter.ROW else ItemAdapter.NUMBERED,
            { _, pos -> PlayerConnection.play(this, tracks, pos) },
            { t, v -> Ui.itemMenu(this, v, t) },
        )
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = ConcatAdapter(HeaderAdapter(header), adapter)
        load(header)
    }

    private fun load(header: View) {
        lifecycleScope.launch {
            val snap = Plex.prefs.snap("album-${item.ratingKey.ifEmpty { item.key }}")
            // La última vez que se abrió, al instante (también sin conexión).
            if (downloadedKey == null) Snapshot.items(snap)?.takeIf { it.isNotEmpty() }?.let { render(header, it) }
            if (tracks.isEmpty()) loading.visibility = View.VISIBLE
            try {
                val fresh = if (downloadedKey != null) {
                    Downloads.completed().filter { it.parentRatingKey == downloadedKey }
                        .sortedWith(compareBy<PlexItem> { it.parentIndex }.thenBy { it.index })
                } else {
                    Plex.items(item.key).filter { it.type == "track" }
                }
                if (fresh != tracks || tracks.isEmpty()) render(header, fresh)
                if (downloadedKey == null && fresh.isNotEmpty()) Snapshot.saveItems(snap, fresh)
                if (fresh.isEmpty()) showMessage("No hay canciones.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (tracks.isEmpty()) showMessage("No se pudo cargar: ${e.message}")
            }
            loading.visibility = View.GONE
        }
    }

    private suspend fun render(header: View, list: List<PlexItem>) {
        tracks = list
        adapter.items = tracks
        adapter.downloaded = Downloads.completedKeys()
        val total = tracks.sumOf { it.duration }
        val first = tracks.firstOrNull()
        val parts = mutableListOf<String>()
        if (item.year.isNotEmpty()) parts += item.year
        parts += "${tracks.size} canciones"
        if (total > 0) parts += Ui.time(total)
        if (first != null && first.codec.isNotEmpty()) parts += Plex.formatAudio(first.codec, 0)
        header.findViewById<TextView>(R.id.info).text = parts.joinToString(" · ")
        val allDown = tracks.isNotEmpty() && tracks.all { it.ratingKey in adapter.downloaded }
        header.findViewById<ImageView>(R.id.download).apply {
            setImageResource(if (allDown) R.drawable.ic_downloaded else R.drawable.ic_download)
            if (allDown) imageTintList = android.content.res.ColorStateList.valueOf(Accent.color)
        }
    }

    override fun onPlaying(mediaId: String?) {
        if (::adapter.isInitialized) adapter.playingKey = mediaId
    }
}
