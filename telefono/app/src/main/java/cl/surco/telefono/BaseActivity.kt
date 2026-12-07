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
    private var miniDeferred = false

    override fun onCreate(savedInstanceState: Bundle?) {
        if (Plex.prefs.font != "app") setTheme(R.style.AppTheme_System)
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
        if (!hasPendingError()) mini?.start() else miniDeferred = true
    }

    override fun onStop() {
        mini?.stop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (accentVersion != Accent.version) recreate()
        showLastError()
    }

    /** Muestra el error que cerró la app la última vez (para poder enviarlo). */
    private fun showLastError() {
        val f = java.io.File(filesDir, "ultimo-error.txt")
        if (!f.exists()) return
        val text = try { f.readText() } catch (e: Exception) { "" }
        f.delete()
        if (text.isEmpty()) return
        val tv = android.widget.TextView(this).apply {
            this.text = text
            textSize = 11f
            setTextIsSelectable(true)
            setPadding(Ui.dp(context, 20), Ui.dp(context, 12), Ui.dp(context, 20), 0)
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Surco se cerró por un error")
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Copiar") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Error de Surco", text))
            }
            .setNegativeButton("Cerrar", null)
            .setOnDismissListener {
                if (miniDeferred) {
                    miniDeferred = false
                    mini?.start()
                }
                onErrorDialogClosed()
            }
            .show()
    }

    /** Hay un error guardado que todavía no se mostró. */
    protected fun hasPendingError() = java.io.File(filesDir, "ultimo-error.txt").exists()

    protected open fun onErrorDialogClosed() {}
}
