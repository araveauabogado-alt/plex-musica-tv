package cl.surco.telefono

import android.os.Bundle
import android.view.View
import android.widget.PopupMenu
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Cola: orden real de reproducción. Tocar salta; arrastrar reordena; deslizar al costado quita. */
class QueueActivity : ListScreen() {
    private var controller: MediaController? = null
    private lateinit var adapter: ItemAdapter
    private var order: List<Int> = emptyList() // posición en la lista → índice en el reproductor
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        barTitle.text = "Cola de reproducción"
        barTitle.alpha = 1f
        list.clearOnScrollListeners()
        mini = null
        findViewById<View>(R.id.miniPlayer)?.visibility = View.GONE
        adapter = ItemAdapter(ItemAdapter.ROW, { _, pos -> order.getOrNull(pos)?.let { controller?.seekToDefaultPosition(it) } }, more@{ _, v ->
            val pos = list.findContainingViewHolder(v)?.bindingAdapterPosition ?: return@more
            val idx = order.getOrNull(pos) ?: return@more
            val menu = PopupMenu(this, v)
            menu.menu.add(0, 0, 0, "Reproducir ahora")
            menu.menu.add(0, 1, 1, "Quitar de la cola")
            menu.setOnMenuItemClickListener { mi ->
                if (mi.itemId == 0) controller?.seekToDefaultPosition(idx) else controller?.removeMediaItem(idx)
                true
            }
            menu.show()
        })
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        findViewById<View>(R.id.barMore).setOnClickListener { v ->
            val menu = PopupMenu(this, v)
            menu.menu.add(0, 0, 0, "Vaciar lo que sigue")
            menu.setOnMenuItemClickListener {
                controller?.let { c ->
                    val cur = c.currentMediaItemIndex
                    if (c.shuffleModeEnabled) {
                        val rest = order.drop(1).sortedDescending()
                        for (i in rest) c.removeMediaItem(i)
                    } else if (cur + 1 < c.mediaItemCount) c.removeMediaItems(cur + 1, c.mediaItemCount)
                }
                true
            }
            menu.show()
        }
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.START or ItemTouchHelper.END) {
            override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
                val c = controller
                // En aleatorio no se reordena (el orden lo decide el reproductor).
                val drag = if (c != null && !c.shuffleModeEnabled && vh.bindingAdapterPosition > 0) ItemTouchHelper.UP or ItemTouchHelper.DOWN else 0
                val swipe = if (vh.bindingAdapterPosition > 0) ItemTouchHelper.START or ItemTouchHelper.END else 0
                return makeMovementFlags(drag, swipe)
            }

            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val c = controller ?: return false
                val a = order.getOrNull(from.bindingAdapterPosition) ?: return false
                val b = order.getOrNull(to.bindingAdapterPosition) ?: return false
                if (to.bindingAdapterPosition == 0) return false
                c.moveMediaItem(a, b)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val idx = order.getOrNull(vh.bindingAdapterPosition) ?: return
                controller?.removeMediaItem(idx)
            }
        }).attachToRecyclerView(list)
    }

    override fun onStart() {
        super.onStart()
        PlayerConnection.get(this) { c ->
            controller = c
            c.addListener(listener)
            refresh()
        }
    }

    override fun onStop() {
        controller?.removeListener(listener)
        controller = null
        super.onStop()
    }

    /** Desde la canción actual hacia adelante, en el orden en que van a sonar. */
    private fun refresh() {
        val c = controller ?: return
        val tl = c.currentTimeline
        if (tl.isEmpty) {
            order = emptyList()
            adapter.items = emptyList()
            showMessage("La cola está vacía.")
            return
        }
        showMessage(null)
        val out = mutableListOf<Int>()
        var i = c.currentMediaItemIndex
        val shuffle = c.shuffleModeEnabled
        while (i != C_INDEX_UNSET && out.size < 1000 && i !in out) {
            out += i
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffle)
        }
        order = out
        adapter.items = out.map { idx ->
            val md = c.getMediaItemAt(idx).mediaMetadata
            val e = md.extras
            PlexItem(
                ratingKey = c.getMediaItemAt(idx).mediaId, key = "", type = "track",
                title = md.title?.toString() ?: "", subtitle = md.artist?.toString() ?: "",
                thumb = e?.getString("thumb"), partKey = null, duration = e?.getLong("duration") ?: 0,
                album = md.albumTitle?.toString() ?: "", artist = md.artist?.toString() ?: "",
            )
        }
        adapter.playingKey = c.currentMediaItem?.mediaId
    }

    companion object {
        private const val C_INDEX_UNSET = androidx.media3.common.C.INDEX_UNSET
    }

    @Suppress("unused")
    private fun timeline(): Timeline? = controller?.currentTimeline
}
