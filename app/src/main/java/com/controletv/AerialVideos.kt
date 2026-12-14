package com.controletv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONArray
import java.util.Calendar

/**
 * Vídeos aéreos para a tela de descanso, no estilo do Apple TV: os da Apple (os mesmos do
 * Apple TV) e os da Amazon (do descanso da Fire TV), em 1080p, sem som (a música continua).
 * Lista em assets/aerials.json (tirada do projeto AerialViews). À noite, mais vídeos noturnos.
 */
object AerialVideos {
    data class Video(val url: String, val scene: String, val time: String, val name: String)

    @Volatile private var all: List<Video>? = null
    private val recent = ArrayDeque<String>()

    fun list(context: Context): List<Video> = all ?: runCatching {
        val a = JSONArray(context.assets.open("aerials.json").use { it.readBytes().decodeToString() })
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            Video(o.getString("u"), o.optString("s"), o.optString("t"), o.optString("n"))
        }
    }.getOrDefault(emptyList()).also { all = it }

    /** O próximo: nunca um dos últimos 30; de noite, dois terços das vezes um vídeo noturno ou de pôr do sol. */
    fun next(context: Context): Video? {
        val videos = list(context).filter { it.url !in recent }.ifEmpty { list(context) }
        if (videos.isEmpty()) return null
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val night = hour >= 19 || hour < 6
        val pool = if (night && Math.random() < 0.67) videos.filter { it.time == "night" || it.time == "sunset" }.ifEmpty { videos } else videos
        val v = pool.random()
        recent.addLast(v.url)
        while (recent.size > 30) recent.removeFirst()
        return v
    }
}

/**
 * Dois players que se revezam: enquanto um toca, o próximo vídeo já carrega por baixo, e a
 * troca é um esmaecer lento. Se os vídeos não carregarem (sem internet), chama [onFail].
 */
class AerialLayer(private val context: Context, private val onFail: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    val view = FrameLayout(context)
    private val views = arrayOf(TextureView(context), TextureView(context))
    private val players = arrayOfNulls<ExoPlayer>(2)
    private var current = 0
    private var startedAt = 0L
    private var nextReady = false
    private var failures = 0
    private var running = false
    private val smooth = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    init {
        views.forEach { view.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        views[1].alpha = 0f
    }

    fun start() {
        if (running) return
        running = true
        load(current, play = true)
        main.postDelayed(watch, 1_000)
    }

    fun stop() {
        running = false
        main.removeCallbacksAndMessages(null)
        players.forEachIndexed { i, p -> p?.release(); players[i] = null }
    }

    private fun player(slot: Int): ExoPlayer = players[slot] ?: ExoPlayer.Builder(context).build().also { p ->
        p.volume = 0f
        p.setVideoTextureView(views[slot])
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (!running) return
                if (++failures >= 4) { stop(); onFail(); return }
                if (slot == current) main.post { switch() } else nextReady = false
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && slot == current) failures = 0
                if (state == Player.STATE_ENDED && slot == current && running) main.post { switch() }
            }
        })
        players[slot] = p
    }

    private fun load(slot: Int, play: Boolean) {
        val v = AerialVideos.next(context) ?: run { stop(); onFail(); return }
        player(slot).apply {
            setMediaItem(MediaItem.fromUri(v.url))
            prepare()
            playWhenReady = play
        }
        if (play) startedAt = System.currentTimeMillis() else nextReady = true
    }

    /** A cada segundo: perto do fim (ou depois de [MAX_MS]), carrega o próximo e troca. */
    private val watch = object : Runnable {
        override fun run() {
            if (!running) return
            val p = players[current]
            val elapsed = System.currentTimeMillis() - startedAt
            val left = p?.let { if (it.duration > 0) it.duration - it.currentPosition else Long.MAX_VALUE } ?: Long.MAX_VALUE
            val remaining = minOf(left, MAX_MS - elapsed)
            if (remaining < PRELOAD_MS && !nextReady) load(1 - current, play = false)
            if (remaining < FADE_MS) switch()
            main.postDelayed(this, 500)
        }
    }

    private fun switch() {
        if (!running) return
        val old = current
        val next = 1 - old
        if (!nextReady) load(next, play = false)
        nextReady = false
        current = next
        startedAt = System.currentTimeMillis()
        players[next]?.playWhenReady = true
        views[next].bringToFront()
        views[next].alpha = 0f
        views[next].animate().alpha(1f).setDuration(FADE_MS).setInterpolator(smooth).withEndAction {
            players[old]?.let { it.stop(); it.clearMediaItems() }
            views[old].alpha = 0f
        }.start()
    }

    companion object {
        private const val MAX_MS = 4 * 60_000L
        private const val PRELOAD_MS = 12_000L
        private const val FADE_MS = 2_500L
    }
}
