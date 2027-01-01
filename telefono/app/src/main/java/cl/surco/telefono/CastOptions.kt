package cl.surco.telefono

import android.content.Context
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider

/** Receptor de Chromecast: el de Surco si ya tiene ID (strings.xml), si no el estándar de ExoPlayer. */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        val id = receiverId(context)
        return CastOptions.Builder().setResumeSavedSession(false).setEnableReconnectionService(false).setReceiverApplicationId(id).build()
    }

    companion object {
        const val STANDARD = "A12D4273"

        /** «surco» (pantalla propia, requiere el equipo registrado) o «standard». */
        fun mode(ctx: Context) = ctx.getSharedPreferences("surco", Context.MODE_PRIVATE).getString("castReceiver", "surco") ?: "surco"

        fun receiverId(ctx: Context): String {
            val own = ctx.getString(R.string.cast_app_id)
            return if (mode(ctx) == "surco" && own.isNotBlank()) own else STANDARD
        }

        /** Cambia el receptor al tiro (sin reiniciar la app). */
        fun setMode(ctx: Context, mode: String) {
            ctx.getSharedPreferences("surco", Context.MODE_PRIVATE).edit().putString("castReceiver", mode).apply()
            try {
                com.google.android.gms.cast.framework.CastContext.getSharedInstance(ctx.applicationContext)
                    .setReceiverApplicationId(receiverId(ctx))
            } catch (_: Exception) {
            }
        }
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
