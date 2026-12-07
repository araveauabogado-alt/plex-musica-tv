package cl.surco.telefono

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.pow

/**
 * Color de reflejos (acento): ámbar #E5A00D por omisión o un HEX propio (Ajustes › Reflejos).
 * Vistas marcadas con android:tag: acc:fill (fondo con el acento), acc:text, acc:tint, acc:progress.
 */
object Accent {
    const val AMBER = 0xFFE5A00D.toInt()
    private const val PREFS = "surco"

    var color = AMBER
        private set
    var mode = "amber"
        private set
    var hex = ""
        private set
    var version = 0
        private set

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mode = sp.getString("accentMode", "amber") ?: "amber"
        hex = sp.getString("accentHex", "") ?: ""
        color = resolve(mode, hex)
    }

    fun save(ctx: Context, newMode: String, newHex: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("accentMode", newMode).putString("accentHex", newHex).apply()
        mode = newMode
        hex = newHex
        color = resolve(newMode, newHex)
        version++
    }

    /** Fuerza que las pantallas abiertas se vuelvan a crear (p. ej. al cambiar la tipografía). */
    fun touch() {
        version++
    }

    private fun isBold(tv: TextView): Boolean {
        val tf = tv.typeface ?: return false
        return if (android.os.Build.VERSION.SDK_INT >= 28) tf.weight >= 600 else tf.isBold
    }

    /** Tipografía elegida en Ajustes: Surco (la del diseño), Sistema o Mixta. */
    fun applyFont(tv: TextView) {
        if (tv.getTag(R.id.font_scaled) == true) return
        val bold = isBold(tv)
        val system = when (Plex.prefs.font) {
            "system" -> true
            "mixed" -> !bold
            else -> false
        }
        if (!system) return
        tv.typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        // La fuente del sistema se ve más chica que BIZ UDPGothic: se agranda un poco (12 %).
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tv.textSize * SYSTEM_SCALE)
        tv.setTag(R.id.font_scaled, true)
    }

    private const val SYSTEM_SCALE = 1.12f

    fun resolve(mode: String, hex: String): Int {
        val c = if (mode == "custom") parse(hex) ?: AMBER else AMBER
        return readable(c)
    }

    fun parse(hex: String): Int? {
        val h = hex.trim().removePrefix("#")
        if (h.length != 6 || !h.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) return null
        return (0xFF000000 or h.toLong(16)).toInt()
    }

    fun luminance(c: Int): Double {
        fun ch(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
    }

    /** Aclara el color hasta que el ícono oscuro del botón se lea bien. */
    fun readable(c: Int): Int {
        var x = c
        repeat(20) {
            if (luminance(x) >= 0.25) return x
            x = mix(x, Color.WHITE, 0.08f)
        }
        return x
    }

    fun mix(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt()
    )

    fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

    fun toHex(c: Int) = String.format("#%06X", c and 0xFFFFFF)

    /** «para PLEX»: «para» en gris, «PLEX» en el color de reflejos. */
    fun forPlex(): CharSequence {
        val pre = "para "
        return SpannableString(pre + "PLEX").apply {
            setSpan(ForegroundColorSpan(color), pre.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun apply(root: View?) {
        root ?: return
        when (root.tag) {
            "acc:fill" -> root.backgroundTintList = ColorStateList.valueOf(color)
            "acc:text" -> (root as? TextView)?.setTextColor(color)
            "acc:tint" -> (root as? ImageView)?.imageTintList = ColorStateList.valueOf(color)
            "acc:progress" -> (root as? ProgressBar)?.let {
                it.progressTintList = ColorStateList.valueOf(color)
                it.indeterminateTintList = ColorStateList.valueOf(color)
            }
            "acc:plex" -> (root as? TextView)?.text = forPlex()
        }
        if (root is TextView) applyFont(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) apply(root.getChildAt(i))
    }
}
