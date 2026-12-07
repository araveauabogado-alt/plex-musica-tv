package cl.surco.telefono

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat

/** Ecualizador de 10 bandas, igual al de Surco para Windows. */
class EqualizerActivity : BaseActivity() {
    private lateinit var onSwitch: SwitchCompat
    private lateinit var curve: EqCurveView
    private lateinit var presetBox: LinearLayout
    private val bars = ArrayList<SeekBar>()
    private val values = ArrayList<TextView>()
    private lateinit var preBar: SeekBar
    private lateinit var preValue: TextView
    private var syncing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_equalizer)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        onSwitch = findViewById(R.id.eqOn)
        curve = findViewById(R.id.curve)
        presetBox = findViewById(R.id.presets)

        val bandBox = findViewById<LinearLayout>(R.id.bands)
        for (i in 0 until 10) {
            val (row, bar, value) = sliderRow(AudioFx.LABELS[i] + (if (i < 5) " Hz" else ""), 48) { p ->
                AudioFx.gains[i] = p / 2f - 12f
                edited()
            }
            value.setOnClickListener {
                AudioFx.gains[i] = 0f
                edited()
                sync()
            }
            bars += bar
            values += value
            bandBox.addView(row)
        }
        val (preRow, pb, pv) = sliderRow("Pre", 24) { p ->
            AudioFx.preamp = p / 2f - 12f
            edited()
        }
        preBar = pb
        preValue = pv
        pv.setOnClickListener {
            AudioFx.preamp = 0f
            edited()
            sync()
        }
        findViewById<LinearLayout>(R.id.preampRow).addView(preRow)

        onSwitch.setOnCheckedChangeListener { _, on ->
            if (syncing) return@setOnCheckedChangeListener
            AudioFx.eqOn = on
            AudioFx.save()
            sync()
        }
        findViewById<View>(R.id.reset).setOnClickListener { pick(AudioFx.PRESETS[0].key) }
        findViewById<View>(R.id.savePreset).setOnClickListener { askName() }
        tint()
        sync()
    }

    override fun onResume() {
        super.onResume()
        tint()
    }

    private fun tint() {
        val c = ColorStateList.valueOf(Accent.color)
        for (b in bars + preBar) {
            b.progressTintList = c
            b.thumbTintList = c
        }
        onSwitch.thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Accent.color, 0xFFA9B0B8.toInt()),
        )
        onSwitch.trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Accent.withAlpha(Accent.color, 0x80), 0xFF2A2E33.toInt()),
        )
        curve.invalidate()
    }

    private fun edited() {
        if (syncing) return
        AudioFx.preset = "custom"
        AudioFx.eqOn = true
        AudioFx.save()
        syncing = true
        onSwitch.isChecked = true
        syncing = false
        for (i in 0 until 10) values[i].text = fmt(AudioFx.gains[i])
        preValue.text = fmt(AudioFx.preamp)
        curve.invalidate()
        buildPresets()
    }

    private fun pick(key: String) {
        val builtin = AudioFx.PRESETS.firstOrNull { it.key == key }
        if (builtin != null) {
            AudioFx.gains = builtin.gains.copyOf()
            AudioFx.preamp = builtin.preamp
        } else {
            val c = AudioFx.custom[key.removePrefix("user:")] ?: return
            AudioFx.gains = c.first.copyOf()
            AudioFx.preamp = c.second
        }
        AudioFx.preset = key
        AudioFx.eqOn = true
        AudioFx.save()
        sync()
    }

    private fun sync() {
        syncing = true
        onSwitch.isChecked = AudioFx.eqOn
        onSwitch.text = if (AudioFx.eqOn) "Activado " else "Desactivado "
        for (i in 0 until 10) {
            bars[i].progress = ((AudioFx.gains[i] + 12f) * 2f).toInt()
            values[i].text = fmt(AudioFx.gains[i])
        }
        preBar.progress = ((AudioFx.preamp + 12f) * 2f).toInt()
        preValue.text = fmt(AudioFx.preamp)
        val alpha = if (AudioFx.eqOn) 1f else 0.5f
        findViewById<View>(R.id.bands).alpha = alpha
        findViewById<View>(R.id.preampRow).alpha = alpha
        curve.invalidate()
        buildPresets()
        syncing = false
    }

    private fun buildPresets() {
        presetBox.removeAllViews()
        for (p in AudioFx.PRESETS) presetBox.addView(chip(p.name, AudioFx.preset == p.key) { pick(p.key) })
        for (name in AudioFx.custom.keys) {
            presetBox.addView(chip(name, AudioFx.preset == "user:$name") { pick("user:$name") }.apply {
                setOnLongClickListener {
                    AlertDialog.Builder(this@EqualizerActivity)
                        .setMessage("¿Borrar el preset «$name»?")
                        .setPositiveButton("Borrar") { _, _ ->
                            AudioFx.custom.remove(name)
                            if (AudioFx.preset == "user:$name") AudioFx.preset = "custom"
                            AudioFx.save()
                            buildPresets()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                    true
                }
            })
        }
        if (AudioFx.preset == "custom") presetBox.addView(chip("Personalizado", true) {})
        Accent.apply(presetBox)
    }

    private fun askName() {
        val input = EditText(this).apply {
            hint = "Nombre del preset"
            setSingleLine()
            setTextColor(0xFFF0F2F4.toInt())
            setHintTextColor(0xFF8A929B.toInt())
        }
        val box = LinearLayout(this).apply {
            setPadding(Ui.dp(context, 20), Ui.dp(context, 8), Ui.dp(context, 20), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle("Guardar preset")
            .setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                AudioFx.custom[name] = AudioFx.gains.copyOf() to AudioFx.preamp
                AudioFx.preset = "user:$name"
                AudioFx.save()
                buildPresets()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun chip(text: String, selected: Boolean, onClick: (View) -> Unit): TextView =
        (layoutInflater.inflate(R.layout.item_chip, null, false) as TextView).apply {
            this.text = text
            isSelected = selected
            setOnClickListener { onClick(it) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this@EqualizerActivity, 34)).apply {
                marginEnd = Ui.dp(this@EqualizerActivity, 8)
            }
        }

    private fun sliderRow(label: String, max: Int, onChange: (Int) -> Unit): Triple<View, SeekBar, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = Ui.dp(context, 40)
        }
        val name = TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.sub))
            typeface = ResourcesCompat.getFont(context, R.font.biz_regular)
        }
        val bar = SeekBar(this).apply { this.max = max }
        val value = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setTextColor(ContextCompat.getColor(context, R.color.text))
            typeface = ResourcesCompat.getFont(context, R.font.biz_bold)
            minHeight = Ui.dp(context, 40)
            maxLines = 1
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) onChange(p)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        row.addView(name, LinearLayout.LayoutParams(Ui.dp(this, 58), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(value, LinearLayout.LayoutParams(Ui.dp(this, 66), ViewGroup.LayoutParams.WRAP_CONTENT))
        return Triple(row, bar, value)
    }

    private fun fmt(v: Float): String {
        val s = if (v % 1f == 0f) "%.0f".format(v) else "%.1f".format(v).replace('.', ',')
        return (if (v > 0) "+" else "") + s + " dB"
    }
}

/** Curva del ecualizador: una línea suave con las 10 bandas, sobre la línea de 0 dB. */
class EqCurveView(ctx: Context, attrs: AttributeSet?) : View(ctx, attrs) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 2.5f
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint().apply { color = 0xFF2A2E33.toInt(); strokeWidth = resources.displayMetrics.density }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF16181B.toInt() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = resources.displayMetrics.density * 8
        c.drawRoundRect(0f, 0f, w, h, r, r, bg)
        val pad = h * 0.12f
        fun y(db: Float) = h / 2 - db / 12f * (h / 2 - pad)
        c.drawLine(0f, h / 2, w, h / 2, grid)
        val on = AudioFx.eqOn
        val g = AudioFx.gains
        val xs = FloatArray(10) { w * (it + 0.5f) / 10f }
        for (x in xs) c.drawLine(x, h / 2 - 4 * resources.displayMetrics.density, x, h / 2 + 4 * resources.displayMetrics.density, grid)
        val path = Path()
        path.moveTo(0f, y(g[0]))
        path.lineTo(xs[0], y(g[0]))
        for (i in 0 until 9) {
            val mx = (xs[i] + xs[i + 1]) / 2
            path.cubicTo(mx, y(g[i]), mx, y(g[i + 1]), xs[i + 1], y(g[i + 1]))
        }
        path.lineTo(w, y(g[9]))
        val area = Path(path).apply {
            lineTo(w, h / 2)
            lineTo(0f, h / 2)
            close()
        }
        val col = if (on) Accent.color else 0xFF8A929B.toInt()
        fill.color = Accent.withAlpha(col, 0x30)
        line.color = col
        c.drawPath(area, fill)
        c.drawPath(path, line)
    }
}
