package cl.surco.telefono

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Base de las pantallas: dibuja de borde a borde (Android 15+) dejando espacio a las barras
 * del sistema, aplica el color de reflejos y maneja el mini reproductor si la pantalla lo tiene.
 */
open class BaseActivity : AppCompatActivity() {
    private var accentVersion = Accent.version
    protected var mini: MiniPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        super.onCreate(savedInstanceState)
    }

    override fun onContentChanged() {
        super.onContentChanged()
        accentVersion = Accent.version
        val content = findViewById<View>(android.R.id.content)
        Accent.apply(content)
        val root = (content as? android.view.ViewGroup)?.getChildAt(0) ?: return
        if (applyInsets()) {
            val l = root.paddingLeft
            val t = root.paddingTop
            val r = root.paddingRight
            val b = root.paddingBottom
            ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
                v.setPadding(l + bars.left, t + bars.top, r + bars.right, b + maxOf(bars.bottom, ime.bottom))
                insets
            }
        }
        if (root.findViewById<View>(R.id.miniPlayer) != null) mini = MiniPlayer(this, root)
    }

    /** Las pantallas con fondo a sangre (Reproduciendo) manejan los márgenes por su cuenta. */
    protected open fun applyInsets() = true

    protected fun refreshAccent() {
        accentVersion = Accent.version
        Accent.apply(findViewById(android.R.id.content))
    }

    override fun onStart() {
        super.onStart()
        mini?.start()
    }

    override fun onStop() {
        mini?.stop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (accentVersion != Accent.version) recreate()
    }
}
