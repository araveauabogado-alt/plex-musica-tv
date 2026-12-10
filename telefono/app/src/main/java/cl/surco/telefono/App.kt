package cl.surco.telefono

import android.app.Application
import android.content.Context
import java.util.UUID

class App : Application(), coil.ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // Si la app se cierra por un error, se guarda para mostrarlo al volver a abrirla.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                java.io.File(filesDir, "ultimo-error.txt").writeText(
                    "Surco ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}\n\n" +
                        android.util.Log.getStackTraceString(e)
                )
            } catch (_: Exception) {
            }
            previous?.uncaughtException(t, e)
        }
        Plex.prefs = Prefs(this)
        Accent.load(this)
        LocalWaveform.init(this)
        Downloads.init(this)
        AudioFx.init(this)
        Loudness.init(this)
        Snapshot.init(this)
    }

    override fun newImageLoader(): coil.ImageLoader = buildImageLoader()
}

/**
 * Carátulas: caché en disco grande y sin respetar las cabeceras de Plex (que no dejan guardar),
 * así al abrir se ven al instante y también sin conexión.
 */
fun App.buildImageLoader() = coil.ImageLoader.Builder(this)
    .respectCacheHeaders(false)
    .diskCache {
        coil.disk.DiskCache.Builder()
            .directory(java.io.File(filesDir, "caratulas-cache"))
            .maxSizeBytes(400L * 1024 * 1024)
            .build()
    }
    .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(0.25).build() }
    .build()

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("plex", Context.MODE_PRIVATE)
    private val opts = context.getSharedPreferences("surco", Context.MODE_PRIVATE)

    val clientId: String
        get() {
            val existing = sp.getString("clientId", null)
            if (existing != null) return existing
            val id = UUID.randomUUID().toString()
            sp.edit().putString("clientId", id).apply()
            return id
        }

    var userToken: String?
        get() = sp.getString("userToken", null)
        set(value) { sp.edit().putString("userToken", value).apply() }

    var serverId: String?
        get() = sp.getString("serverId", null)
        set(value) { sp.edit().putString("serverId", value).apply() }

    var serverName: String?
        get() = sp.getString("serverName", null)
        set(value) { sp.edit().putString("serverName", value).apply() }

    var serverToken: String?
        get() = sp.getString("serverToken", null)
        set(value) { sp.edit().putString("serverToken", value).apply() }

    var serverUri: String?
        get() = sp.getString("serverUri", null)
        set(value) { sp.edit().putString("serverUri", value).apply() }

    var sectionId: String?
        get() = sp.getString("sectionId", null)
        set(value) { sp.edit().putString("sectionId", value).apply() }

    /** Fundido entre temas (automático): encendido por omisión. Cerrar sesión no lo borra. */
    var fade: Boolean
        get() = opts.getBoolean("fade", true)
        set(value) { opts.edit().putBoolean("fade", value).apply() }

    /** Tipografía: "app" (BIZ UDPGothic), "system" (la del teléfono) o "mixed" (títulos Surco, texto del sistema). */
    var font: String
        get() = opts.getString("font", "app") ?: "app"
        set(value) { opts.edit().putString("font", value).apply() }

    /** Descargar solo con Wi-Fi. */
    var wifiOnly: Boolean
        get() = opts.getBoolean("wifiOnly", true)
        set(value) { opts.edit().putBoolean("wifiOnly", value).apply() }

    /** Biblioteca: pestaña y orden recordados. */
    var libraryTab: Int
        get() = opts.getInt("libraryTab", 0)
        set(value) { opts.edit().putInt("libraryTab", value).apply() }

    var albumSort: String
        get() = opts.getString("albumSort", "titleSort") ?: "titleSort"
        set(value) { opts.edit().putString("albumSort", value).apply() }

    val loggedIn: Boolean get() = !userToken.isNullOrEmpty() && !serverId.isNullOrEmpty()

    fun logout() {
        val id = clientId
        sp.edit().clear().putString("clientId", id).apply()
        Snapshot.clear()
    }

    /** Prefijo de la vista guardada: cada servidor y biblioteca tiene la suya. */
    fun snap(name: String) = "$serverId-$sectionId-$name"
}
