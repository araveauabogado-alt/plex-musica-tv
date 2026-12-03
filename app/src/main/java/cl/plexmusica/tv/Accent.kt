package cl.plexmusica.tv

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.pow

/**
 * Color de reflejos (acento) de Surco: ámbar por omisión o un HEX elegido en Ajustes › Reflejos.
 * Los fondos con foco y selección se arman aquí en código para poder usar cualquier color.
 * En las vistas se marcan con android:tag:
 *  acc:btn (botón píldora + texto), acc:round (botón de ícono), acc:card, acc:row,
 *  acc:artfocus (foreground de la carátula de la barra), acc:text (texto en acento), acc:progress.
 */
object Accent {
    const val AMBER = 0xFFE5A00D.toInt()
    private const val PREFS = "surco"   // aparte de "plex": cerrar sesión no borra la preferencia

    /** Color en uso (ya aclarado si hacía falta). */
    var color = AMBER
        private set
    /** "amber" o "custom". */
    var mode = "amber"
        private set
    var hex = ""
        private set
    /** Sube cada vez que cambia el color; las pantallas abiertas lo comparan para recrearse. */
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

    /** Aclara el color hasta que el ícono oscuro del botón y el texto se lean bien sobre el fondo. */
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

    // ---- fondos ----

    private fun shape(ctx: Context, fill: Int, radiusDp: Float, strokeDp: Float = 0f, stroke: Int = 0) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * ctx.resources.displayMetrics.density
            setColor(fill)
            if (strokeDp > 0) setStroke((strokeDp * ctx.resources.displayMetrics.density).toInt(), stroke)
        }

    private fun states(focused: Drawable, selected: Drawable?, normal: Drawable) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), focused)
        if (selected != null) addState(intArrayOf(android.R.attr.state_selected), selected)
        addState(intArrayOf(), normal)
    }

    /** Botón píldora (pestañas, letras, botones de texto). */
    fun btnBg(ctx: Context) = states(
        shape(ctx, color, 999f), shape(ctx, withAlpha(color, 0x33), 999f), shape(ctx, 0x26FFFFFF, 999f)
    )

    /** Botón de ícono: cuadrado redondeado de 10 dp, como el play de los mockups. */
    fun roundBg(ctx: Context) = states(shape(ctx, color, 10f), null, shape(ctx, 0x26FFFFFF, 10f))

    fun cardBg(ctx: Context) = states(shape(ctx, 0xFF1E2124.toInt(), 10f, 3f, color), null, shape(ctx, 0, 10f))

    fun rowBg(ctx: Context) = states(shape(ctx, withAlpha(color, 0x33), 8f, 2f, color), null, shape(ctx, 0, 8f))

    fun artFocus(ctx: Context) = states(shape(ctx, 0, 10f, 3f, color), null, shape(ctx, 0, 10f))

    /** Texto/ícono: negro con foco (sobre el acento), acento si está seleccionado, blanco si no. */
    fun onAccentList() = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_selected), intArrayOf()),
        intArrayOf(0xFF0E0F11.toInt(), color, Color.WHITE)
    )

    /** «para PLEX»: «para» en gris, «PLEX» en el color de reflejos. */
    fun forPlex(ctx: Context): CharSequence {
        val pre = ctx.getString(R.string.for_plex_prefix)
        return android.text.SpannableString(pre + "PLEX").apply {
            setSpan(android.text.style.ForegroundColorSpan(color), pre.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** Aplica el acento a todas las vistas marcadas dentro de [root]. */
    fun apply(root: View?) {
        root ?: return
        val ctx = root.context
        when (root.tag) {
            "acc:btn" -> {
                root.background = btnBg(ctx)
                (root as? TextView)?.setTextColor(onAccentList())
            }
            "acc:round" -> {
                root.background = roundBg(ctx)
                (root as? ImageView)?.imageTintList = onAccentList()
            }
            "acc:card" -> root.background = cardBg(ctx)
            "acc:row" -> root.background = rowBg(ctx)
            "acc:artfocus" -> root.foreground = artFocus(ctx)
            "acc:text" -> (root as? TextView)?.setTextColor(color)
            "acc:progress" -> (root as? ProgressBar)?.progressTintList = ColorStateList.valueOf(color)
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) apply(root.getChildAt(i))
    }
}
