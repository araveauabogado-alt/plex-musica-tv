package cl.surco.telefono

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.exoplayer.offline.Download
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : BaseActivity() {
    private val prefs get() = Plex.prefs
    private var tab = 0
    private var connected = false
    private var offline = false

    private lateinit var pages: List<View>
    private lateinit var navs: List<LinearLayout>
    private lateinit var message: TextView
    private lateinit var loading: ProgressBar
    private lateinit var banner: TextView

    private val shelfAdapter = ShelfAdapter()
    private lateinit var libraryAdapter: ItemAdapter
    private lateinit var libraryList: RecyclerView
    private lateinit var letters: LinearLayout
    private var libraryKind = 1 // 0 artistas, 1 álbumes, 2 listas
    private val libraryCache = HashMap<String, List<PlexItem>>()
    private lateinit var searchAdapter: ItemAdapter
    private lateinit var dlAdapter: ItemAdapter
    private lateinit var dlSummary: TextView
    private var homeLoaded = false
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!prefs.loggedIn) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        message = findViewById(R.id.message)
        loading = findViewById(R.id.loading)
        banner = findViewById(R.id.banner)
        pages = listOf(findViewById(R.id.home), findViewById(R.id.library), findViewById(R.id.search), findViewById(R.id.downloads))
        navs = listOf(findViewById(R.id.nav0), findViewById(R.id.nav1), findViewById(R.id.nav2), findViewById(R.id.nav3))
        navs.forEachIndexed { i, v -> v.setOnClickListener { showTab(i) } }
        Ui.setupCast(findViewById(R.id.cast))
        findViewById<View>(R.id.settings).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        findViewById<TextView>(R.id.server).text = prefs.serverName ?: ""

        // Inicio
        findViewById<RecyclerView>(R.id.home).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = shelfAdapter
        }

        // Biblioteca
        libraryKind = prefs.libraryTab
        libraryList = findViewById(R.id.libraryList)
        letters = findViewById(R.id.letters)
        libraryAdapter = ItemAdapter(ItemAdapter.CARD, { it, _ -> Ui.open(this, it) }, { it, v -> Ui.itemMenu(this, v, it) })
        libraryList.layoutManager = GridLayoutManager(this, 3)
        libraryList.adapter = libraryAdapter
        buildChips()

        // Buscar
        searchAdapter = ItemAdapter(ItemAdapter.ROW, { it, _ -> onSearchClick(it) }, { it, v -> Ui.itemMenu(this, v, it) })
        findViewById<RecyclerView>(R.id.searchList).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = searchAdapter
        }
        val query = findViewById<EditText>(R.id.query)
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = search(s?.toString() ?: "", 400)
        })
        query.setOnEditorActionListener { v, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) {
                search(v.text.toString(), 0)
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                true
            } else false
        }

        // Descargas
        dlSummary = findViewById(R.id.dlSummary)
        dlAdapter = ItemAdapter(ItemAdapter.ROW, { it, _ -> openDownloaded(it) }, { it, v -> downloadMenu(it, v) })
        findViewById<RecyclerView>(R.id.dlList).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = dlAdapter
        }

        askNotifications()
        showTab(intent.getIntExtra("tab", 0))
        handleIntent(intent)
        // Si la vez anterior hubo un error, primero se muestra (sin cargar nada que pueda repetirlo).
        if (hasPendingError()) waitingError = true else lifecycleScope.launch { connect() }
    }

    private var waitingError = false

    override fun onErrorDialogClosed() {
        if (waitingError) {
            waitingError = false
            lifecycleScope.launch { connect() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra("tab")) showTab(intent.getIntExtra("tab", 0))
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.getBooleanExtra("nowPlaying", false) == true) {
            i.removeExtra("nowPlaying")
            startActivity(Intent(this, NowPlayingActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        if (tab == 3) loadDownloads()
        updateNotifBanner()
    }

    /** Sin permiso de notificaciones no aparece el reproductor en la pantalla de bloqueo ni en la cortina. */
    private fun notificationsOff(): Boolean =
        !androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun updateNotifBanner() {
        if (offline) return
        if (notificationsOff()) {
            banner.text = "Las notificaciones de Surco están desactivadas: sin ellas no aparece el reproductor en la pantalla de bloqueo ni en la cortina. Toca aquí para activarlas."
            banner.visibility = View.VISIBLE
            banner.setOnClickListener { openNotificationSettings() }
        } else if (banner.visibility == View.VISIBLE) {
            banner.visibility = View.GONE
            banner.setOnClickListener(null)
        }
    }

    private fun openNotificationSettings() {
        startActivity(
            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    // ---------- Conexión ----------

    private suspend fun connect() {
        setLoading(true)
        val ok = try {
            ensureConnected()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        setLoading(false)
        if (!ok) {
            offline = true
            banner.setOnClickListener(null)
            banner.text = "Sin conexión con el servidor. Lo descargado se puede escuchar."
            banner.visibility = View.VISIBLE
            if (tab != 3 && tabEmpty()) showTab(3)
            return
        }
        offline = false
        banner.visibility = View.GONE
        updateNotifBanner()
        showTab(tab)
    }

    private suspend fun ensureConnected() {
        if (connected) return
        // Primero la última dirección que funcionó (rápido); si no, se vuelve a buscar.
        val saved = prefs.serverUri
        var alive = false
        if (saved != null) {
            alive = try {
                Plex.items("/library/sections", 1)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
        }
        if (!alive) {
            val server = Plex.servers().firstOrNull { it.id == prefs.serverId }
                ?: throw IllegalStateException("El servidor ya no aparece en tu cuenta")
            prefs.serverToken = server.token
            prefs.serverUri = Plex.findConnection(server) ?: throw IllegalStateException("No responde")
        }
        if (prefs.sectionId == null) {
            val sections = Plex.musicSections()
            prefs.sectionId = sections.firstOrNull()?.first ?: throw IllegalStateException("Sin bibliotecas de música")
        }
        connected = true
    }

    private fun setLoading(on: Boolean) {
        loading.visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun showMessage(text: String?) {
        message.text = text ?: ""
        message.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    // ---------- Pestañas ----------

    private fun showTab(i: Int) {
        tab = i.coerceIn(0, 3)
        pages.forEachIndexed { idx, v -> v.visibility = if (idx == tab) View.VISIBLE else View.GONE }
        navs.forEachIndexed { idx, n ->
            val color = if (idx == tab) Accent.color else 0xFFA9B0B8.toInt()
            (n.getChildAt(0) as ImageView).setColorFilter(color)
            (n.getChildAt(1) as TextView).setTextColor(color)
        }
        showMessage(null)
        when (tab) {
            0 -> if (!homeLoaded) loadHome()
            1 -> loadLibrary()
            2 -> {}
            3 -> loadDownloads()
        }
    }

    private fun launchOnline(block: suspend () -> Unit) {
        lifecycleScope.launch {
            if (!connected) {
                if (offline) {
                    if (tabEmpty()) showMessage("Sin conexión con el servidor.")
                    return@launch
                }
                return@launch // connect() vuelve a llamar a showTab al terminar
            }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setLoading(false)
                showMessage("No se pudo cargar: ${e.message}")
            }
        }
    }

    // ---------- Inicio ----------

    /** La pestaña actual no tiene nada a la vista (ni siquiera lo guardado de la última vez). */
    private fun tabEmpty() = when (tab) {
        0 -> shelfAdapter.shelves.isEmpty()
        1 -> libraryAdapter.items.isEmpty()
        else -> true
    }

    private fun loadHome() {
        lifecycleScope.launch {
            // Primero lo de la última vez, al instante; luego se actualiza desde Plex.
            if (shelfAdapter.shelves.isEmpty()) Snapshot.shelves(prefs.snap("inicio"))?.let { shelfAdapter.shelves = it }
            refreshHome()
        }
    }

    private fun refreshHome() = launchOnline {
        val showing = shelfAdapter.shelves.isNotEmpty()
        if (!showing) setLoading(true)
        val sec = Plex.section()
        val shelves = mutableListOf<Shelf>()
        suspend fun add(title: String, load: suspend () -> List<PlexItem>) {
            val items = try { load() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            if (items.isNotEmpty()) {
                shelves += Shelf(title, items)
                if (!showing) shelfAdapter.shelves = shelves.toList()
            }
        }
        add("Escuchado recientemente") { Plex.recentlyPlayed(sec) }
        add("Agregados recientemente") { Plex.recentlyAdded(sec) }
        add("Lanzamientos recientes") { Plex.recentReleases(sec) }
        add("Aniversarios de esta semana") { Plex.anniversaries(sec) }
        add("Listas") { Plex.playlists() }
        setLoading(false)
        homeLoaded = true
        if (shelves.isNotEmpty()) {
            if (shelves != shelfAdapter.shelves) shelfAdapter.shelves = shelves.toList()
            Snapshot.saveShelves(prefs.snap("inicio"), shelves)
        } else if (!showing) showMessage("No hay nada aquí todavía.")
    }

    private inner class ShelfAdapter : RecyclerView.Adapter<ShelfAdapter.VH>() {
        var shelves: List<Shelf> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val title: TextView = v.findViewById(R.id.title)
            val list: RecyclerView = v.findViewById(R.id.list)
            val adapter = ItemAdapter(ItemAdapter.SHELF, { it, _ -> Ui.open(this@MainActivity, it) }, { it, v2 -> Ui.itemMenu(this@MainActivity, v2, it) })

            init {
                list.layoutManager = LinearLayoutManager(v.context, LinearLayoutManager.HORIZONTAL, false)
                list.adapter = adapter
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_shelf, parent, false).also { Accent.apply(it) })

        override fun getItemCount() = shelves.size

        override fun onBindViewHolder(h: VH, position: Int) {
            h.title.text = shelves[position].title
            h.adapter.items = shelves[position].items
        }
    }

    // ---------- Biblioteca ----------

    private fun sortLabel() = when (prefs.albumSort) {
        "addedAt:desc" -> "Recientes"
        "year:desc" -> "Año"
        else -> "A–Z"
    }

    private fun buildChips() {
        val box = findViewById<LinearLayout>(R.id.chips)
        box.removeAllViews()
        val names = listOf("Artistas", "Álbumes", "Listas")
        names.forEachIndexed { i, n ->
            box.addView(chip(n, i == libraryKind) {
                libraryKind = i
                prefs.libraryTab = i
                buildChips()
                loadLibrary()
            })
        }
        if (libraryKind != 2) {
            box.addView(chip("Orden: ${sortLabel()}", false) { v ->
                val menu = PopupMenu(this, v)
                menu.menu.add(0, 0, 0, "A–Z")
                menu.menu.add(0, 1, 1, "Agregados recientemente")
                if (libraryKind == 1) menu.menu.add(0, 2, 2, "Año")
                menu.setOnMenuItemClickListener { mi ->
                    prefs.albumSort = when (mi.itemId) {
                        1 -> "addedAt:desc"
                        2 -> "year:desc"
                        else -> "titleSort"
                    }
                    buildChips()
                    loadLibrary()
                    true
                }
                menu.show()
            })
        }
    }

    private fun chip(text: String, selected: Boolean, onClick: (View) -> Unit): TextView =
        (layoutInflater.inflate(R.layout.item_chip, null, false) as TextView).apply {
            this.text = text
            isSelected = selected
            setOnClickListener { onClick(it) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this@MainActivity, 34)).apply {
                marginEnd = Ui.dp(this@MainActivity, 8)
            }
        }

    private fun librarySort() = if (libraryKind == 0 && prefs.albumSort == "year:desc") "titleSort" else prefs.albumSort

    private fun loadLibrary() {
        val sort = librarySort()
        val key = "$libraryKind|$sort"
        libraryCache[key]?.let {
            showLibrary(it, sort, top = true)
            return
        }
        lifecycleScope.launch {
            // Lo de la última vez al instante; Plex lo actualiza detrás.
            val saved = Snapshot.items(prefs.snap("biblioteca-$libraryKind-$sort"))
            if (saved != null) showLibrary(saved, sort, top = true) else libraryAdapter.items = emptyList()
            refreshLibrary(key, sort, saved != null)
        }
    }

    private fun refreshLibrary(key: String, sort: String, showing: Boolean) = launchOnline {
        val kind = libraryKind
        if (!showing) setLoading(true)
        val items = when (kind) {
            0 -> Plex.artists(sort)
            1 -> Plex.albums(sort)
            else -> Plex.playlists()
        }
        libraryCache[key] = items
        Snapshot.saveItems(prefs.snap("biblioteca-$kind-$sort"), items)
        setLoading(false)
        if (kind != libraryKind || sort != librarySort()) return@launchOnline
        if (items != libraryAdapter.items) showLibrary(items, sort, top = !showing)
    }

    private fun showLibrary(items: List<PlexItem>, sort: String, top: Boolean) {
        showMessage(null)
        libraryAdapter.items = items
        if (top) libraryList.scrollToPosition(0)
        buildLetters(items, sort == "titleSort" && libraryKind != 2)
        if (items.isEmpty()) showMessage("No hay nada aquí.")
    }

    private fun letterOf(item: PlexItem): String {
        val c = (item.titleSort.ifEmpty { item.title }).trim().firstOrNull()?.uppercaseChar() ?: return "#"
        return when {
            c in 'A'..'Z' -> c.toString()
            c.isDigit() || c.code < 128 -> "#"
            else -> "あ"
        }
    }

    private fun buildLetters(items: List<PlexItem>, show: Boolean) {
        letters.removeAllViews()
        if (!show || items.size < 30) {
            letters.visibility = View.GONE
            return
        }
        letters.visibility = View.VISIBLE
        val first = LinkedHashMap<String, Int>()
        items.forEachIndexed { i, it -> first.putIfAbsent(letterOf(it), i) }
        val order = listOf("#") + ('A'..'Z').map { it.toString() } + listOf("あ")
        val present = order.filter { first.containsKey(it) }
        for (l in present) {
            letters.addView(TextView(this).apply {
                text = l
                textSize = 10f
                setTextColor(0xFFA9B0B8.toInt())
                gravity = android.view.Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            })
        }
        letters.setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                val idx = ((e.y / v.height) * present.size).toInt().coerceIn(0, present.size - 1)
                val pos = first[present[idx]] ?: 0
                (libraryList.layoutManager as GridLayoutManager).scrollToPositionWithOffset(pos, 0)
            }
            if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            true
        }
    }

    // ---------- Buscar ----------

    private fun search(text: String, wait: Long) {
        searchJob?.cancel()
        if (text.isBlank()) {
            searchAdapter.items = emptyList()
            return
        }
        searchJob = lifecycleScope.launch {
            delay(wait)
            if (!connected) {
                showMessage("Sin conexión con el servidor.")
                return@launch
            }
            try {
                val res = Plex.search(text, prefs.sectionId)
                val out = mutableListOf<PlexItem>()
                val names = mapOf("artist" to "Artistas", "album" to "Álbumes", "playlist" to "Listas", "track" to "Canciones")
                for ((type, title) in names) {
                    val part = res.filter { it.type == type }
                    if (part.isEmpty()) continue
                    out += header(title)
                    out += part
                }
                searchAdapter.items = out
                showMessage(if (out.isEmpty()) "Sin resultados." else null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("No se pudo buscar: ${e.message}")
            }
        }
    }

    private fun onSearchClick(item: PlexItem) {
        if (item.type == "track") {
            val tracks = searchAdapter.items.filter { it.type == "track" }
            PlayerConnection.play(this, tracks, tracks.indexOf(item).coerceAtLeast(0))
        } else Ui.open(this, item)
    }

    // ---------- Descargas ----------

    private fun loadDownloads() {
        lifecycleScope.launch {
            val all = Downloads.all()
            val done = all.filter { it.state == Download.STATE_COMPLETED }
            val pending = all.filter { it.state == Download.STATE_QUEUED || it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_RESTARTING }
            val failed = all.count { it.state == Download.STATE_FAILED }
            val mb = Downloads.bytesUsed() / (1024.0 * 1024.0)
            val size = if (mb >= 1024) String.format("%.1f GB", mb / 1024) else String.format("%.0f MB", mb)
            val parts = mutableListOf("${done.size} canciones · $size")
            if (pending.isNotEmpty()) parts += "${pending.size} en cola" + if (prefs.wifiOnly) " (solo Wi-Fi)" else ""
            if (failed > 0) parts += "$failed con error"
            dlSummary.text = parts.joinToString(" · ")
            val albums = all.filter { it.state != Download.STATE_REMOVING }
                .groupBy { it.track.parentRatingKey }
                .map { (k, es) ->
                    val t = es.first().track
                    val ready = es.count { it.state == Download.STATE_COMPLETED }
                    PlexItem(
                        ratingKey = k, key = "", type = "dlalbum", title = t.album.ifEmpty { t.title },
                        subtitle = if (ready == es.size) "${t.artist} · ${es.size} canciones" else "${t.artist} · $ready de ${es.size} descargadas",
                        thumb = t.parentThumb ?: t.thumb, partKey = null, duration = 0, album = t.album, artist = t.artist,
                    )
                }
                .sortedBy { it.title.lowercase() }
            dlAdapter.items = albums
            if (tab == 3) showMessage(if (albums.isEmpty()) "Aún no hay descargas. Usa «⋮ › Descargar» en un álbum o lista." else null)
            if (pending.isNotEmpty() && tab == 3) {
                delay(3000)
                if (tab == 3 && !isFinishing) loadDownloads()
            }
        }
    }

    private fun openDownloaded(item: PlexItem) {
        startActivity(Intent(this, AlbumActivity::class.java).putExtra("downloaded", item.ratingKey).putExtra("item", item.toJson().toString()))
    }

    private fun downloadMenu(item: PlexItem, anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, "Reproducir")
        menu.menu.add(0, 1, 1, "Borrar descarga")
        menu.setOnMenuItemClickListener { mi ->
            lifecycleScope.launch {
                val tracks = Downloads.all().map { it.track }.filter { it.parentRatingKey == item.ratingKey }
                if (mi.itemId == 0) {
                    PlayerConnection.play(this@MainActivity, tracks.sortedWith(compareBy<PlexItem> { it.parentIndex }.thenBy { it.index }), 0)
                } else {
                    Downloads.remove(this@MainActivity, tracks.map { it.ratingKey })
                    delay(600)
                    loadDownloads()
                }
            }
            true
        }
        menu.show()
    }

    companion object {
        fun header(title: String) = PlexItem("", "", "header", title, "", null, null, 0, "", "")
    }
}
