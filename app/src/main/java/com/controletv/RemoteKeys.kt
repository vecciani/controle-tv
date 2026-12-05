package com.controletv

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.widget.Toast

/**
 * Atalhos nos botões do controle da TV que o Fire OS deixa sem uso (os quatro coloridos, o de
 * apps e o Info). Chegam pelo [HomeWatcher], antes de qualquer app: o botão é consumido aqui.
 *
 *  vermelho → Xbox (entrada HDMI)       verde → central dos controles (app Wii Remote)
 *  amarelo  → tocar/pausar (segurar: próxima)   azul → boas-vindas das visitas
 *  apps     → Stremio                    Info  → YouTube (SmartTube)
 */
object RemoteKeys {
    // Códigos do kernel (o "apps" não tem tecla Android neste Fire OS: só o scan code o identifica)
    private const val SCAN_RED = 398
    private const val SCAN_GREEN = 399
    private const val SCAN_YELLOW = 400
    private const val SCAN_BLUE = 401
    private const val SCAN_APPS = 577
    private const val SCAN_INFO = 358
    private val SCANS = setOf(SCAN_RED, SCAN_GREEN, SCAN_YELLOW, SCAN_BLUE, SCAN_APPS, SCAN_INFO)

    private const val HOLD_MS = 600L
    private const val WIIMOTE = "com.vecciani.wiimote"
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var downAt = 0L

    /** true: o botão é um atalho e foi usado (o sistema não o recebe). */
    fun handle(context: Context, event: KeyEvent): Boolean {
        val scan = event.scanCode
        if (scan !in SCANS) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) downAt = event.eventTime
            KeyEvent.ACTION_UP -> {
                val held = event.eventTime - downAt >= HOLD_MS
                Thread { runCatching { run(context, scan, held) }.onFailure { toast(context, it.message ?: "Atalho falhou") } }.start()
            }
        }
        return true
    }

    private fun run(context: Context, scan: Int, held: Boolean) {
        when (scan) {
            SCAN_RED -> xbox(context)
            SCAN_GREEN -> launch(context, WIIMOTE) ?: toast(context, "Instale o app Wii Remote na TV")
            SCAN_YELLOW -> MusicBridge.control(context, if (held) "next" else "playpause", 0)
            SCAN_BLUE -> Guests.openWelcome(context)
            SCAN_APPS -> launch(context, "com.stremio.one") ?: toast(context, "Instale o Stremio na TV")
            SCAN_INFO -> YouTube.smartTube(context)?.let { launch(context, it) } ?: toast(context, "Instale o SmartTube na TV")
        }
    }

    /**
     * Vai para a entrada HDMI do Xbox. O Fire OS só deixa apps da Amazon trocarem de entrada;
     * a tecla "HDMI n" funciona pelo ADB (o do celular, já que o da TV é bloqueado).
     */
    private fun xbox(context: Context) {
        if (Adb.state != Adb.State.OK) {
            toast(context, "Para ir ao Xbox, abra o app Controle TV no celular (ele libera o ADB)")
            return
        }
        val port = context.getSharedPreferences("shortcuts", Context.MODE_PRIVATE).getInt("xboxHdmi", 3).coerceIn(1, 4)
        Adb.shell("input keyevent ${KeyEvent.KEYCODE_TV_INPUT_HDMI_1 + port - 1}")
    }

    private fun launch(context: Context, pkg: String): Unit? {
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return null
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return Unit
    }

    private fun toast(context: Context, text: String) {
        main.post { Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show() }
    }
}
