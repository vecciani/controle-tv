package com.controletv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/**
 * "Só a música": a tela toda preta e a música continua. A Fire TV não consegue desligar o
 * painel da TV sem cortar o som do HDMI, então o jeito é não acender nenhum pixel (numa TV
 * OLED fica apagada de verdade). Qualquer tecla volta, menos volume e as de música, que
 * continuam controlando o som. O descanso não entra por cima. Sem música por 15 minutos,
 * a TV pode dormir sozinha.
 */
class MusicOnlyActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var silentSince = 0L

    private val watch = object : Runnable {
        override fun run() {
            val playing = MediaListener.current(this@MusicOnlyActivity)?.playbackState?.state == PlaybackState.STATE_PLAYING
            val now = System.currentTimeMillis()
            if (playing) {
                silentSince = 0
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                if (silentSince == 0L) silentSince = now
                if (now - silentSince > SILENCE_MS) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            handler.postDelayed(this, 5_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // O mínimo de luz que a tela permite
        window.attributes = window.attributes.apply { screenBrightness = 0f }
        setContentView(View(this).apply {
            setBackgroundColor(Color.BLACK)
            @Suppress("DEPRECATION")
            systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        })
    }

    override fun onResume() {
        super.onResume()
        visible = true
        handler.post(watch)
    }

    override fun onPause() {
        visible = false
        handler.removeCallbacks(watch)
        super.onPause()
        // Saiu por qualquer motivo (tecla, outro app): acaba
        finish()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode in PASS_THROUGH) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) finish()
        ScreenSaver.touch()
        return true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        finish()
        return true
    }

    companion object {
        private const val SILENCE_MS = 15 * 60_000L
        private val PASS_THROUGH = setOf(
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND,
        )

        @Volatile
        var visible = false
            private set

        fun open(context: Context) {
            context.startActivity(Intent(context, MusicOnlyActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
