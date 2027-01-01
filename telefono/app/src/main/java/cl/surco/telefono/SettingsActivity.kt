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

        // Tipografía
        val fonts = mapOf(R.id.fontApp to "app", R.id.fontSystem to "system", R.id.fontMixed to "mixed")
        for ((id, value) in fonts) {
            val v = findViewById<View>(id)
            v.isSelected = Plex.prefs.font == value
            v.setOnClickListener {
                if (Plex.prefs.font != value) {
                    Plex.prefs.font = value
                    Accent.touch()
                    recreate()
                }
            }
        }
        // La muestra de cada opción va siempre en su propia fuente.
        (findViewById<android.view.ViewGroup>(R.id.fontApp)).let { g ->
            for (i in 0 until g.childCount) (g.getChildAt(i) as? TextView)?.typeface =
                androidx.core.content.res.ResourcesCompat.getFont(this, if (i == 0) R.font.biz_bold else R.font.biz_regular)
        }
        (findViewById<android.view.ViewGroup>(R.id.fontSystem)).let { g ->
            for (i in 0 until g.childCount) (g.getChildAt(i) as? TextView)?.typeface =
                if (i == 0) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
        (findViewById<android.view.ViewGroup>(R.id.fontMixed)).let { g ->
            for (i in 0 until g.childCount) (g.getChildAt(i) as? TextView)?.typeface =
                if (i == 0) androidx.core.content.res.ResourcesCompat.getFont(this, R.font.biz_bold) else android.graphics.Typeface.DEFAULT
        }

        // Notificaciones
        findViewById<View>(R.id.notifOpen).setOnClickListener {
            startActivity(
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }

        // Reproducción
        findViewById<SwitchCompat>(R.id.fade).apply {
            isChecked = Plex.prefs.fade
            setOnCheckedChangeListener { _, on -> Plex.prefs.fade = on }
        }

        // Normalizar volumen y ecualizador
        val norms = mapOf(R.id.normAlbum to "album", R.id.normTrack to "track", R.id.normOff to "off")
        for ((id, value) in norms) findViewById<View>(id).setOnClickListener {
            AudioFx.norm = value
            AudioFx.save()
            for ((i, v) in norms) findViewById<View>(i).isSelected = AudioFx.norm == v
        }
        for ((i, v) in norms) findViewById<View>(i).isSelected = AudioFx.norm == v
        findViewById<View>(R.id.eqOpen).setOnClickListener { startActivity(Intent(this, EqualizerActivity::class.java)) }

        // Chromecast: receptor propio o estándar
        val casts = mapOf(R.id.castSurco to "surco", R.id.castStd to "standard")
        for ((id, value) in casts) findViewById<View>(id).setOnClickListener {
            CastOptionsProvider.setMode(this, value)
            for ((i, v) in casts) findViewById<View>(i).isSelected = CastOptionsProvider.mode(this) == v
        }
        for ((i, v) in casts) findViewById<View>(i).isSelected = CastOptionsProvider.mode(this) == v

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

        // Caché (carátulas y última vista guardada)
        findViewById<View>(R.id.cacheClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("¿Borrar la caché? Las carátulas y pantallas se volverán a cargar desde Plex. Las descargas, ondas y ajustes se mantienen.")
                .setPositiveButton("Borrar") { _, _ ->
                    lifecycleScope.launch {
                        Cache.clear(this@SettingsActivity)
                        loadCacheInfo()
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        loadCacheInfo()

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

    override fun onResume() {
        super.onResume()
        findViewById<TextView>(R.id.eqInfo).text = if (!AudioFx.eqOn) "Desactivado" else
            "Activado · " + (AudioFx.PRESETS.firstOrNull { it.key == AudioFx.preset }?.name
                ?: AudioFx.preset.removePrefix("user:").let { if (it == "custom") "Personalizado" else it })
        val on = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
        findViewById<TextView>(R.id.notifInfo).text = if (on)
            "Activadas: mientras suena, el reproductor aparece en la cortina y en la pantalla de bloqueo."
        else "Desactivadas: sin ellas no aparece el reproductor en la cortina ni en la pantalla de bloqueo."
    }

    private fun loadCacheInfo() {
        lifecycleScope.launch {
            val mb = Cache.bytes(this@SettingsActivity) / (1024.0 * 1024.0)
            findViewById<TextView>(R.id.cacheInfo).text =
                "Carátulas y pantallas guardadas para abrir al instante: " + if (mb >= 1024) String.format("%.1f GB", mb / 1024) else String.format("%.1f MB", mb)
        }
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
