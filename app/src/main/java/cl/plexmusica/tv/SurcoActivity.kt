package cl.plexmusica.tv

import androidx.appcompat.app.AppCompatActivity

/**
 * Base de todas las pantallas: aplica el color de reflejos al contenido y,
 * si cambió en Ajustes mientras la pantalla estaba abierta, la recrea al volver.
 */
open class SurcoActivity : AppCompatActivity() {
    private var accentVersion = Accent.version

    override fun onContentChanged() {
        super.onContentChanged()
        accentVersion = Accent.version
        Accent.apply(findViewById(android.R.id.content))
    }

    /** Vuelve a pintar esta pantalla con el color actual sin recrearla (lo usa Ajustes). */
    protected fun refreshAccent() {
        accentVersion = Accent.version
        Accent.apply(findViewById(android.R.id.content))
    }

    override fun onResume() {
        super.onResume()
        if (accentVersion != Accent.version) recreate()
    }
}
