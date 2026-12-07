package cl.surco.telefono

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class SettingsActivity : BaseActivity() {
    private lateinit var optAmber: View
    private lateinit var optCustom: View
    private lateinit var hex: EditText
    private lateinit var hexMsg: TextView
    private lateinit var swatch: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        optAmber = findViewById(R.id.optAmber)
        optCustom = findViewById(R.id.optCustom)
        hex = findViewById(R.id.hex)
        hexMsg = findViewById(R.id.hexMsg)
        swatch = findViewById(R.id.customSwatch)

        // Reflejos
        hex.setText(Accent.hex)
        optAmber.setOnClickListener { saveAccent("amber") }
        optCustom.setOnClickListener { hex.requestFocus() }
        hex.setOnFocusChangeListener { _, has -> if (has) saveAccent("custom") }
        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (hex.hasFocus()) saveAccent("custom")
            }
        })
        showAccent()

        // Reproducción
        findViewById<SwitchCompat>(R.id.fade).apply {
            isChecked = Plex.prefs.fade
            setOnCheckedChangeListener { _, on -> Plex.prefs.fade = on }
        }

        // Descargas
        findViewById<SwitchCompat>(R.id.wifi).apply {
            isChecked = Plex.prefs.wifiOnly
            setOnCheckedChangeListener { _, on ->
                Plex.prefs.wifiOnly = on
                Downloads.updateRequirements()
            }
        }
        findViewById<View>(R.id.dlClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("¿Borrar todas las descargas del teléfono?")
                .setPositiveButton("Borrar") { _, _ ->
                    lifecycleScope.launch {
                        Downloads.remove(this@SettingsActivity, Downloads.all().map { it.track.ratingKey })
                        kotlinx.coroutines.delay(800)
                        loadDownloadInfo()
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        loadDownloadInfo()

        // Plex
        findViewById<TextView>(R.id.serverInfo).text = "Servidor: ${Plex.prefs.serverName ?: "—"}"
        findViewById<View>(R.id.changeLibrary).setOnClickListener { v -> pickLibrary(v) }
        findViewById<View>(R.id.changeServer).setOnClickListener {
            Plex.prefs.serverId = null
            startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        findViewById<View>(R.id.logout).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("¿Cerrar sesión de Plex? Las descargas se mantienen.")
                .setPositiveButton("Cerrar sesión") { _, _ ->
                    PlayerConnection.current()?.run { stop(); clearMediaItems() }
                    Plex.prefs.logout()
                    startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        findViewById<TextView>(R.id.version).text = "Versión ${BuildConfig.VERSION_NAME}"
    }

    private fun loadDownloadInfo() {
        lifecycleScope.launch {
            val n = Downloads.completed().size
            val mb = Downloads.bytesUsed() / (1024.0 * 1024.0)
            val size = if (mb >= 1024) String.format("%.1f GB", mb / 1024) else String.format("%.0f MB", mb)
            findViewById<TextView>(R.id.dlInfo).text = "$n canciones descargadas · $size · calidad original"
        }
    }

    private fun pickLibrary(anchor: View) {
        lifecycleScope.launch {
            val secs = try {
                Plex.musicSections()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Ui.toast(this@SettingsActivity, "Sin conexión con el servidor")
                return@launch
            }
            val menu = PopupMenu(this@SettingsActivity, anchor)
            secs.forEachIndexed { i, s -> menu.menu.add(0, i, i, s.second + if (s.first == Plex.prefs.sectionId) "  ✓" else "") }
            menu.setOnMenuItemClickListener { mi ->
                Plex.prefs.sectionId = secs[mi.itemId].first
                startActivity(Intent(this@SettingsActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }
            menu.show()
        }
    }

    private fun saveAccent(mode: String) {
        val text = hex.text.toString().trim()
        val h = if (text.isEmpty() || text.startsWith("#")) text else "#$text"
        if (mode != Accent.mode || h != Accent.hex) Accent.save(this, mode, h)
        showAccent()
        refreshAccent()
    }

    private fun showAccent() {
        val custom = Accent.mode == "custom"
        optAmber.isSelected = !custom
        optCustom.isSelected = custom
        val parsed = Accent.parse(Accent.hex)
        swatch.backgroundTintList = ColorStateList.valueOf(parsed ?: 0xFF2A2E33.toInt())
        hexMsg.text = when {
            !custom -> ""
            parsed == null -> "Formato: #RRGGBB. Mientras tanto se usa ámbar."
            Accent.luminance(parsed) < 0.25 -> "Poco contraste: se aclarará para los botones."
            else -> "Color aplicado."
        }
    }
}
