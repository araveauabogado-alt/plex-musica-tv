package cl.surco.telefono

import kotlinx.coroutines.CancellationException

/**
 * Fundido automático entre temas, como en Surco para Windows (sin tiempos fijos):
 * superposición de 3 a 8 s calculada según la canción con los niveles de volumen de Plex.
 * - Se salta el silencio final de la que termina y el silencio inicial de la que empieza.
 * - Si la canción ya termina con su propio fade-out, el fundido lo sigue (hasta 8 s).
 * - Si termina de golpe, fundido corto (3 s). Si la siguiente entra fuerte, máximo 4 s.
 * Sin niveles en Plex (servidor sin análisis de volumen o sin conexión): 5 s.
 */
object Fade {
    const val MIN_MS = 3000L
    const val MAX_MS = 8000L
    const val STRONG_MS = 4000L
    const val DEFAULT_MS = 5000L
    private const val SILENCE_DB = -50f

    data class Plan(
        val tailEndMs: Long,     // dónde termina el sonido (sin el silencio final)
        val fadeMs: Long,        // largo del fundido de salida
        val headSkipMs: Long,    // silencio inicial que se salta al entrar
        val strongStart: Boolean // entra fuerte
    )

    private val plans = HashMap<String, Plan>()
    private val loading = HashSet<String>()

    fun fallback(durationMs: Long) = Plan(durationMs, DEFAULT_MS, 0, false)

    fun cached(key: String): Plan? = synchronized(plans) { plans[key] }

    /** Calcula (una vez por canción) el plan de fundido. */
    suspend fun load(key: String, durationMs: Long) {
        synchronized(plans) {
            if (plans.containsKey(key) || !loading.add(key)) return
        }
        val plan = try {
            compute(key, durationMs)
        } catch (e: CancellationException) {
            synchronized(plans) { loading.remove(key) }
            throw e
        } catch (e: Exception) {
            null
        }
        synchronized(plans) {
            loading.remove(key)
            // Sin conexión no se guarda: se vuelve a intentar la próxima vez.
            if (plan != null) plans[key] = plan
        }
    }

    private suspend fun compute(key: String, durationMs: Long): Plan {
        if (durationMs < 20_000) return fallback(durationMs)
        val count = (durationMs / 500).toInt().coerceIn(64, 1500)
        val lv = Plex.levelsDb(key, count) ?: return fallback(durationMs)
        val n = lv.size
        val step = durationMs.toDouble() / n

        // Final: saltar silencio.
        var end = n - 1
        while (end > 0 && lv[end] < SILENCE_DB) end--
        val tailEnd = ((end + 1) * step).toLong().coerceAtMost(durationMs)

        // Nivel normal: mediana de los ~25 s antes de los últimos 5 s.
        val w5 = (5000 / step).toInt().coerceAtLeast(1)
        val w25 = (25000 / step).toInt().coerceAtLeast(w5 + 1)
        val from = (end - w25).coerceAtLeast(0)
        val to = (end - w5).coerceAtLeast(from + 1)
        val normal = lv.copyOfRange(from, to).sorted().let { it[it.size / 2] }

        // Fade-out propio: tramo final por debajo del nivel normal −2 dB.
        var j = end
        while (j > 0 && lv[j] < normal - 2f && (end - j) * step < MAX_MS) j--
        val own = ((end - j) * step).toLong()
        val fade = if (own < 1000) MIN_MS else own.coerceIn(MIN_MS, MAX_MS)

        // Comienzo: saltar silencio inicial de hasta 4 s.
        var k = 0
        while (k < n && lv[k] < SILENCE_DB) k++
        val headSkip = (k * step).toLong().let { if (it > 4000) 0L else it }

        // ¿Entra fuerte? El primer medio segundo con sonido ya está cerca de su nivel normal.
        val headNormal = lv.copyOfRange(k.coerceAtMost(n - 1), (k + w25).coerceAtMost(n)).sorted().let { it[it.size / 2] }
        val strong = lv[k.coerceAtMost(n - 1)] >= headNormal - 3f

        return Plan(tailEnd, fade, headSkip, strong)
    }
}
