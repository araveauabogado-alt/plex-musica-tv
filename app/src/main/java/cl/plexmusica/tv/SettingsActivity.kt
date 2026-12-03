package cl.plexmusica.tv

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * Ajustes › Reflejos: ámbar por omisión o un color HEX propio, ingresado con un teclado
 * hexadecimal en pantalla (0–9, A–F, Borrar) que se maneja con el control.
 */
class SettingsActivity : TvActivity() {
    private lateinit var optAmber: Button
    private lateinit var optCustom: Button
    private lateinit var hexShown: TextView
    private lateinit var msg: TextView
    private var digits = ""
    private var custom = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        custom = Accent.mode == "custom"
        digits = Accent.hex.removePrefix("#").uppercase().take(6)
        setContentView(R.layout.activity_settings)
        optAmber = findViewById(R.id.optAmber)
        optCustom = findViewById(R.id.optCustom)
        hexShown = findViewById(R.id.hexShown)
        msg = findViewById(R.id.accentMsg)

        optAmber.setOnClickListener { custom = false; commit() }
        optCustom.setOnClickListener { custom = true; commit() }

        val pad = findViewById<GridLayout>(R.id.keypad)
        val gap = (6 * resources.displayMetrics.density).toInt()
        fun key(label: String, span: Int, onClick: () -> Unit) {
            val b = Button(this, null, 0, R.style.TvButton)
            b.text = label
            b.minHeight = 0
            b.minimumHeight = 0
            b.setPadding(0, 0, 0, 0)
            b.typeface = android.graphics.Typeface.MONOSPACE
            b.setOnClickListener { onClick() }
            b.layoutParams = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, span, 1f)
            ).apply {
                width = 0
                height = (36 * resources.displayMetrics.density).toInt()
                setMargins(0, 0, gap, gap)
            }
            pad.addView(b)
        }
        for (c in "0123456789ABCDEF") key(c.toString(), 1) {
            custom = true
            digits = if (digits.length >= 6) c.toString() else digits + c
            commit()
        }
        key(getString(R.string.accent_delete), 2) {
            custom = true
            digits = digits.dropLast(1)
            commit()
        }

        refreshAccent()
        render()
        (if (custom) optCustom else optAmber).requestFocus()
    }

    /** Guarda si el color está completo (o si se eligió ámbar) y vuelve a pintar la pantalla. */
    private fun commit() {
        val valid = Accent.parse(digits)
        if (!custom) Accent.save(this, "amber", if (valid != null) "#$digits" else Accent.hex)
        else if (valid != null) Accent.save(this, "custom", "#$digits")
        refreshAccent()
        render()
    }

    private fun swatch(color: Int) = GradientDrawable().apply {
        val px = (18 * resources.displayMetrics.density).toInt()
        setSize(px, px)
        cornerRadius = 5 * resources.displayMetrics.density
        setColor(color)
    }

    private fun render() {
        val valid = Accent.parse(digits)
        val acc = Accent.color
        optAmber.text = getString(R.string.accent_amber) + "  ·  " + getString(R.string.accent_amber_note)
        optAmber.setCompoundDrawablesRelativeWithIntrinsicBounds(swatch(Accent.AMBER), null, null, null)
        optAmber.isSelected = !custom
        optCustom.text = getString(R.string.accent_custom) + "  " + (if (valid != null) "#$digits" else "#" + digits)
        optCustom.setCompoundDrawablesRelativeWithIntrinsicBounds(swatch(valid ?: 0xFF2A2E33.toInt()), null, null, null)
        optCustom.isSelected = custom

        hexShown.text = "#" + digits + "······".drop(digits.length)
        findViewById<TextView>(R.id.forPlex).text = Accent.forPlex(this)

        val d = resources.displayMetrics.density
        findViewById<ImageView>(R.id.prevPlay).apply {
            background = GradientDrawable().apply { cornerRadius = 10 * d; setColor(acc) }
            imageTintList = ColorStateList.valueOf(0xFF0E0F11.toInt())
        }
        findViewById<TextView>(R.id.prevChip).background = GradientDrawable().apply { cornerRadius = 999f; setColor(acc) }
        findViewById<View>(R.id.prevBar).setBackgroundColor(acc)

        msg.text = getString(
            when {
                !custom -> R.string.accent_using_amber
                valid == null -> R.string.accent_missing
                Accent.luminance(valid) < 0.25 -> R.string.accent_dark
                else -> R.string.accent_applied
            }
        )
        msg.setTextColor(if (custom && valid != null && Accent.luminance(valid) < 0.25) Accent.AMBER else getColor(R.color.sub))
    }
}
