package cl.surco.telefono

import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject

/**
 * Ecualizador de 10 bandas (igual al de Surco para Windows) y normalizador de volumen con la
 * sonoridad que mide Plex. Ambos van en un DynamicsProcessing por reproductor (Android 9+):
 * ganancia de entrada (normalizador + preamplificador), pre-EQ de 10 bandas y un limitador
 * a −1 dB para que nada distorsione al subir el volumen o las bandas.
 */
@OptIn(UnstableApi::class)
object AudioFx {
    val FREQS = floatArrayOf(32f, 64f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val LABELS = arrayOf("32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    class Preset(val key: String, val name: String, val gains: FloatArray, val preamp: Float)

    val PRESETS = listOf(
        Preset("flat", "Plano", floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), 0f),
        Preset("bass", "Graves", floatArrayOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f), -6f),
        Preset("vocal", "Voces", floatArrayOf(-2f, -1f, 0f, 2f, 4f, 4f, 3f, 1f, 0f, -1f), -4f),
        Preset("rock", "Rock", floatArrayOf(4f, 3f, 1.5f, -0.5f, -1.5f, -1f, 1f, 3f, 4f, 4.5f), -4.5f),
        Preset("classical", "Clásica", floatArrayOf(3f, 2f, 1f, 0f, 0f, 0f, -1f, -1f, 1f, 2f), -3f),
        Preset("electronic", "Electrónica", floatArrayOf(5f, 4f, 1f, 0f, -2f, 1f, 0f, 1f, 4f, 5f), -5f),
        Preset("treble", "Agudos", floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 2f, 4f, 5f, 6f), -6f),
    )

    private lateinit var sp: android.content.SharedPreferences

    var eqOn = false
    var preset = "flat"
    var gains = FloatArray(10)
    var preamp = 0f
    /** Presets propios: nombre → (bandas, preamplificador). */
    val custom = LinkedHashMap<String, Pair<FloatArray, Float>>()
    /** Normalizador: "off", "album" (por omisión) o "track". */
    var norm = "album"

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("surco", Context.MODE_PRIVATE)
        eqOn = sp.getBoolean("eqOn", false)
        preset = sp.getString("eqPreset", "flat") ?: "flat"
        preamp = sp.getFloat("eqPreamp", 0f)
        norm = sp.getString("norm", "album") ?: "album"
        val g = sp.getString("eqGains", "")?.split(",")?.mapNotNull { it.toFloatOrNull() }
        if (g != null && g.size == 10) gains = g.toFloatArray()
        try {
            val o = JSONObject(sp.getString("eqCustom", "{}") ?: "{}")
            for (k in o.keys()) {
                val p = o.getJSONObject(k)
                val a = p.getJSONArray("g")
                custom[k] = FloatArray(10) { a.optDouble(it, 0.0).toFloat() } to p.optDouble("p", 0.0).toFloat()
            }
        } catch (_: Exception) {
        }
    }

    fun save() {
        val o = JSONObject()
        for ((k, v) in custom) o.put(k, JSONObject().put("g", org.json.JSONArray(v.first.map { it.toDouble() })).put("p", v.second.toDouble()))
        sp.edit()
            .putBoolean("eqOn", eqOn).putString("eqPreset", preset).putFloat("eqPreamp", preamp)
            .putString("eqGains", gains.joinToString(",")).putString("eqCustom", o.toString())
            .putString("norm", norm)
            .apply()
        refresh()
    }

    // ---------- Procesadores (uno por reproductor) ----------

    private class Fx(val player: ExoPlayer) {
        var dp: DynamicsProcessing? = null
        var session = 0
        var key: String? = null
    }

    private val units = mutableListOf<Fx>()

    /** Lo pone el servicio: trae de Plex la sonoridad de una canción que aún no la tiene. */
    var loader: ((String) -> Unit)? = null

    fun attach(player: ExoPlayer) {
        units += Fx(player)
        refresh()
    }

    fun detach(player: ExoPlayer) {
        units.filter { it.player === player }.forEach { u ->
            try { u.dp?.release() } catch (_: Exception) {}
            units.remove(u)
        }
    }

    /** Canción que suena en [player] (su ratingKey), para la ganancia del normalizador. */
    fun setTrack(player: ExoPlayer, key: String?) {
        val u = units.firstOrNull { it.player === player } ?: return
        u.key = key
        apply(u)
    }

    fun refresh() {
        for (u in units) apply(u)
    }

    private fun active() = eqOn || norm != "off"

    private fun apply(u: Fx) {
        if (Build.VERSION.SDK_INT < 28) return
        try {
            val session = u.player.audioSessionId
            if (session == 0) return
            if (u.dp != null && u.session != session) {
                u.dp?.release()
                u.dp = null
            }
            if (!active()) {
                u.dp?.setEnabled(false)
                return
            }
            val dp = u.dp ?: create(session).also {
                u.dp = it
                u.session = session
            }
            if (norm != "off") u.key?.let { if (Loudness.cached(it) == null) loader?.invoke(it) }
            val input = (if (norm != "off") u.key?.let { Loudness.dbFor(it) } ?: 0f else 0f) + (if (eqOn) preamp else 0f)
            dp.setInputGainAllChannelsTo(input.coerceIn(-24f, 15f))
            for (i in 0 until 10) {
                val cut = if (i == 9) 20000f else kotlin.math.sqrt(FREQS[i] * FREQS[i + 1])
                dp.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, cut, if (eqOn) gains[i] else 0f))
            }
            dp.setEnabled(true)
        } catch (e: Exception) {
            Log.w("Surco", "AudioFx: ${e.message}")
        }
    }

    @androidx.annotation.RequiresApi(28)
    private fun create(session: Int): DynamicsProcessing {
        val cfg = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, 10, false, 0, false, 0, true,
        ).build()
        val dp = DynamicsProcessing(0, session, cfg)
        dp.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
        return dp
    }
}

/**
 * Sonoridad de cada canción según el análisis de Plex («Analizar el volumen de las pistas»).
 * Se guarda en el teléfono para que lo descargado también suene nivelado sin conexión.
 */
object Loudness {
    data class Gains(val track: Float?, val album: Float?)

    private val cache = HashMap<String, Gains>()
    private var file: java.io.File? = null

    fun init(ctx: Context) {
        file = java.io.File(ctx.filesDir, "sonoridad.json")
        try {
            val o = JSONObject(file!!.readText())
            for (k in o.keys()) {
                val g = o.getJSONObject(k)
                cache[k] = Gains(
                    g.optDouble("t").takeIf { !it.isNaN() }?.toFloat(),
                    g.optDouble("a").takeIf { !it.isNaN() }?.toFloat(),
                )
            }
        } catch (_: Exception) {
        }
    }

    fun cached(key: String): Gains? = synchronized(cache) { cache[key] }

    /** dB a aplicar según el modo (por álbum usa la del álbum si existe). 0 si no hay análisis. */
    fun dbFor(key: String): Float? {
        val g = cached(key) ?: return null
        return when (AudioFx.norm) {
            "track" -> g.track ?: g.album
            else -> g.album ?: g.track
        } ?: 0f
    }

    suspend fun load(key: String) {
        if (cached(key) != null) return
        val g = Plex.loudness(key) ?: return
        synchronized(cache) {
            cache[key] = g
            try {
                val o = JSONObject()
                for ((k, v) in cache) o.put(k, JSONObject().apply {
                    v.track?.let { put("t", it.toDouble()) }
                    v.album?.let { put("a", it.toDouble()) }
                })
                file?.writeText(o.toString())
            } catch (_: Exception) {
            }
        }
    }
}
