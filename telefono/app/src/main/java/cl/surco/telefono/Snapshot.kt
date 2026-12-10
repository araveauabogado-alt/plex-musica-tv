package cl.surco.telefono

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Última vista conocida de cada pantalla (Inicio, Biblioteca, álbumes, artistas), guardada en el
 * teléfono. Al abrir se muestra al instante, aunque no haya conexión, y luego se actualiza.
 */
object Snapshot {
    private var dir: File? = null
    private val memory = HashMap<String, List<Shelf>>()

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "vistas").apply { mkdirs() }
    }

    private fun file(key: String) = dir?.let { File(it, key.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json") }

    /** Secciones (título + elementos). Para listas simples se usa una sola sección sin título. */
    suspend fun shelves(key: String): List<Shelf>? {
        synchronized(memory) { memory[key] }?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val f = file(key) ?: return@withContext null
                if (!f.exists()) return@withContext null
                val arr = JSONArray(f.readText())
                List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    val items = o.getJSONArray("items")
                    Shelf(o.optString("title"), List(items.length()) { PlexItem.fromJson(items.getJSONObject(it)) })
                }.also { synchronized(memory) { memory[key] = it } }
            } catch (_: Exception) {
                null
            }
        }
    }

    suspend fun items(key: String): List<PlexItem>? = shelves(key)?.firstOrNull()?.items

    suspend fun saveShelves(key: String, shelves: List<Shelf>) {
        synchronized(memory) { memory[key] = shelves }
        withContext(Dispatchers.IO) {
            try {
                val arr = JSONArray()
                for (s in shelves) arr.put(JSONObject().put("title", s.title).put("items", JSONArray().apply { s.items.forEach { put(it.toJson()) } }))
                val f = file(key) ?: return@withContext
                val tmp = File(f.path + ".tmp")
                tmp.writeText(arr.toString())
                tmp.renameTo(f)
            } catch (_: Exception) {
            }
        }
    }

    suspend fun saveItems(key: String, items: List<PlexItem>) = saveShelves(key, listOf(Shelf("", items)))

    fun clear() {
        synchronized(memory) { memory.clear() }
        dir?.listFiles()?.forEach { it.delete() }
    }
}
