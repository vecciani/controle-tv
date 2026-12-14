package com.controletv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * "Tocando agora" na tela toda: capa, nome, a letra no tempo da música (letra.html, servida
 * pelo próprio app). OK pausa/toca, esquerda/direita trocam de música, Voltar fecha.
 */
class LyricsActivity : Activity() {
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val key = Pairing(this).localKey
        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0B10"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            loadUrl("http://127.0.0.1:${ControlServer.PORT}/letra.html?key=$key")
        }
        setContentView(web)
    }

    override fun onResume() {
        super.onResume()
        visible = true
    }

    override fun onPause() {
        super.onPause()
        visible = false
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val action = when (keyCode) {
            KeyEvent.KEYCODE_BACK -> { finish(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> "playpause"
            KeyEvent.KEYCODE_DPAD_LEFT -> "prev"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "next"
            else -> return super.onKeyDown(keyCode, event)
        }
        runCatching { MusicBridge.control(this, action, 0) }
        return true
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var visible = false
            private set

        fun open(context: Context) {
            context.startActivity(Intent(context, LyricsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
