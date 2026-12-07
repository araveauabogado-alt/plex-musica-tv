package cl.surco.telefono

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Vinculación con plex.tv/link (código de 4 caracteres) y elección del servidor. */
class LoginActivity : BaseActivity() {
    private lateinit var code: TextView
    private lateinit var status: TextView
    private lateinit var linkBox: View
    private lateinit var servers: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        code = findViewById(R.id.code)
        status = findViewById(R.id.status)
        linkBox = findViewById(R.id.linkBox)
        servers = findViewById(R.id.servers)
        findViewById<View>(R.id.openLink).setOnClickListener {
            val c = code.text.toString()
            if (c.length == 4) {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Código Plex", c))
            }
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://plex.tv/link")))
        }
        lifecycleScope.launch { linkLoop() }
    }

    private suspend fun linkLoop() {
        if (Plex.prefs.userToken != null) {
            loadServers()
            return
        }
        while (true) {
            val pin = try {
                Plex.createPin()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.text = "Sin conexión (${e.message}). Reintentando…"
                delay(5000)
                continue
            }
            code.text = pin.code
            status.text = "Esperando que ingreses el código… (se copia al tocar el botón)"
            val deadline = System.currentTimeMillis() + 10 * 60_000L
            while (System.currentTimeMillis() < deadline) {
                delay(2000)
                val token = try {
                    Plex.checkPin(pin.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (token != null) {
                    Plex.prefs.userToken = token
                    loadServers()
                    return
                }
            }
        }
    }

    private suspend fun loadServers() {
        linkBox.visibility = View.GONE
        while (true) {
            status.text = "Buscando tus servidores…"
            val list = try {
                Plex.servers()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.text = "Error: ${e.message}. Reintentando…"
                delay(5000)
                continue
            }
            when {
                list.isEmpty() -> status.text = "No se encontró ningún servidor Plex en tu cuenta."
                list.size == 1 -> choose(list[0])
                else -> {
                    status.text = "Elige el servidor con tu música:"
                    servers.removeAllViews()
                    for (s in list) {
                        val b = layoutInflater.inflate(R.layout.item_option, servers, false) as TextView
                        b.text = s.name + if (s.owned) "" else " (compartido)"
                        b.setOnClickListener { choose(s) }
                        servers.addView(b)
                    }
                }
            }
            return
        }
    }

    private fun choose(server: PlexServer) {
        val p = Plex.prefs
        p.serverId = server.id
        p.serverName = server.name
        p.serverToken = server.token
        p.serverUri = null
        p.sectionId = null
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
