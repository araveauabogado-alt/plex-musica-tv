package cl.surco.telefono

import android.content.Context
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider

/** Receptor de Chromecast: el de Surco si ya tiene ID (strings.xml), si no el estándar de ExoPlayer. */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        val id = context.getString(R.string.cast_app_id).ifBlank { "A12D4273" }
        return CastOptions.Builder().setResumeSavedSession(false).setEnableReconnectionService(false).setReceiverApplicationId(id).build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
