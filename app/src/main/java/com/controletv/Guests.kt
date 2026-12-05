package com.controletv

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Visitas: a página /visita que qualquer celular da rede abre (sem parear) para pedir músicas
 * e clipes, a fila desses pedidos e a tela de boas-vindas da TV.
 *
 * A fila não interrompe ninguém: um pedido começa quando a tela inicial ou o descanso estão
 * na tela, ou quando a música que já estava tocando acaba. Filme passando, espera.
 * Músicas tocam no app de música escolhido (AuraMusic ou SmartTube); clipes, no SmartTube.
 */
object Guests {
    const val MAX_QUEUE = 30
    const val MAX_PER_GUEST = 3
    private const val WIIMOTE_APP = "com.vecciani.wiimote"
    private const val WIIMOTE_PORT = 8443

    data class Request(
        val id: Long,
        val videoId: String,
        /** "musica" ou "clipe". */
        val kind: String,
        val title: String,
        val subtitle: String,
        val thumb: String,
        /** Duração em segundos, 0 se não se sabe. */
        val length: Int,
        val who: String,
        /** Identificador aleatório do celular da visita, para ela poder cancelar o próprio pedido. */
        val guest: String,
    ) {
        fun json(forGuest: String? = null): JSONObject = JSONObject()
            .put("id", id).put("videoId", videoId).put("kind", kind).put("title", title)
            .put("subtitle", subtitle).put("thumb", thumb).put("who", who)
            .put("mine", forGuest != null && forGuest == guest)
    }

    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayList<Request>()
    private var nextId = 1L

    @Volatile var current: Request? = null
        private set
    private var startedAt = 0L
    private var sawPlaying = false
    private var sessionTitle: String? = null

    private fun prefs(context: Context) = context.getSharedPreferences("guests", Context.MODE_PRIVATE)

    // ---------- ajustes (pelo celular pareado) ----------

    fun enabled(context: Context) = prefs(context).getBoolean("enabled", true)
    fun wifiName(context: Context) = prefs(context).getString("wifiName", "").orEmpty()
    private fun wifiPassword(context: Context) = prefs(context).getString("wifiPassword", "").orEmpty()

    /** A página do controle de Wii/emuladores: a central no próprio Fire TV, se instalada; senão a configurada. */
    fun wiiUrl(context: Context): String? {
        val installed = runCatching { context.packageManager.getApplicationInfo(WIIMOTE_APP, 0) }.isSuccess
        if (installed) Net.localIp()?.let { return "https://$it:$WIIMOTE_PORT/" }
        return prefs(context).getString("wiiUrl", "").orEmpty().ifEmpty { null }
    }

    fun settings(context: Context): JSONObject = JSONObject()
        .put("enabled", enabled(context))
        .put("wifiName", wifiName(context))
        .put("wifiPassword", wifiPassword(context))
        .put("wiiUrl", prefs(context).getString("wiiUrl", ""))
        .put("wiiOnTv", runCatching { context.packageManager.getApplicationInfo(WIIMOTE_APP, 0) }.isSuccess)
        .put("pageUrl", pageUrl())

    fun configure(context: Context, body: JSONObject) {
        val e = prefs(context).edit()
        if (body.has("enabled")) e.putBoolean("enabled", body.getBoolean("enabled"))
        if (body.has("wifiName")) e.putString("wifiName", body.getString("wifiName").trim().take(32))
        if (body.has("wifiPassword")) e.putString("wifiPassword", body.getString("wifiPassword").take(63))
        if (body.has("wiiUrl")) {
            val url = body.getString("wiiUrl").trim()
            if (url.isNotEmpty() && !url.startsWith("http://") && !url.startsWith("https://")) throw IllegalArgumentException("Link do controle inválido")
            e.putString("wiiUrl", url)
        }
        e.apply()
    }

    fun pageUrl(): String? = Net.url()?.let { "$it/visita" }

    /**
     * Texto do QR code do Wi-Fi (padrão que as câmeras do iPhone e do Android entendem).
     * Caracteres especiais do nome e da senha vão escapados.
     */
    fun wifiQr(context: Context): String? {
        val name = wifiName(context).ifEmpty { return null }
        val pass = wifiPassword(context)
        fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")
        return if (pass.isEmpty()) "WIFI:T:nopass;S:${esc(name)};;" else "WIFI:T:WPA;S:${esc(name)};P:${esc(pass)};;"
    }

    // ---------- fila ----------

    /** O que a página das visitas mostra. */
    fun info(context: Context, guest: String?): JSONObject {
        val list = JSONArray()
        synchronized(queue) { queue.forEach { list.put(it.json(guest)) } }
        return JSONObject()
            .put("home", HomePrefs.name(context))
            .put("enabled", enabled(context))
            .put("wifiName", wifiName(context))
            .put("wii", wiiUrl(context))
            .put("page", pageUrl())
            .put("now", current?.json(guest))
            .put("queue", list)
    }

    fun add(context: Context, body: JSONObject): Request {
        if (!enabled(context)) throw IllegalStateException("Os pedidos estão desligados agora")
        val videoId = body.getString("id")
        if (!Regex("[A-Za-z0-9_-]{11}").matches(videoId)) throw IllegalArgumentException("Música inválida")
        val guest = body.optString("guest").take(40).ifEmpty { throw IllegalArgumentException("Recarregue a página") }
        val who = body.optString("name").trim().take(24).ifEmpty { "Visita" }
        val kind = if (body.optString("kind") == "clipe") "clipe" else "musica"
        val request = synchronized(queue) {
            if (queue.size >= MAX_QUEUE) throw IllegalStateException("A fila está cheia. Espere umas músicas tocarem.")
            if (queue.count { it.guest == guest } >= MAX_PER_GUEST) throw IllegalStateException("Você já tem $MAX_PER_GUEST pedidos na fila. Espere um tocar.")
            if (queue.any { it.videoId == videoId } || current?.videoId == videoId) throw IllegalStateException("Essa já está na fila")
            Request(
                id = nextId++, videoId = videoId, kind = kind,
                title = body.optString("title").take(120).ifEmpty { "Sem título" },
                subtitle = body.optString("subtitle").take(120),
                thumb = body.optString("thumb").takeIf { it.startsWith("https://") }.orEmpty(),
                length = parseLength(body.optString("length")),
                who = who, guest = guest,
            ).also { queue += it }
        }
        val position = synchronized(queue) { queue.indexOf(request) + 1 }
        toast(context, if (current == null && position == 1) "🎵 $who pediu: ${request.title}" else "🎵 $who pediu: ${request.title} (${position}º na fila)")
        return request
    }

    /** A visita tira o próprio pedido; o dono (pareado) tira qualquer um. */
    fun remove(id: Long, guest: String?): Boolean = synchronized(queue) {
        queue.removeAll { it.id == id && (guest == null || it.guest == guest) }
    }

    fun clear() = synchronized(queue) { queue.clear() }

    /** Pula o pedido tocando agora: o próximo da fila começa no próximo passo. */
    fun skip(context: Context) {
        current = null
        synchronized(queue) { queue.firstOrNull() }?.let { start(context, it, force = true) }
    }

    /** "3:45" ou "1:02:03" em segundos. */
    private fun parseLength(text: String): Int = text.split(':').mapNotNull { it.trim().toIntOrNull() }
        .takeIf { it.isNotEmpty() && it.size <= 3 }?.fold(0) { acc, n -> acc * 60 + n } ?: 0

    /** Chamado a cada segundo pelo serviço. */
    fun tick(context: Context) {
        val cur = current
        if (cur != null && !finished(context, cur)) return
        if (cur != null) current = null
        val next = synchronized(queue) { queue.firstOrNull() } ?: return
        if (canStart(context)) start(context, next, force = false)
    }

    private fun start(context: Context, r: Request, force: Boolean) {
        synchronized(queue) { if (!queue.remove(r) && !force) return }
        current = r
        startedAt = SystemClock.elapsedRealtime()
        sawPlaying = false
        sessionTitle = null
        main.post {
            runCatching {
                if (r.kind == "clipe") YouTube.open(context, r.videoId) else MusicBridge.playSong(context, r.videoId)
            }.onFailure {
                toast(context, "Não consegui tocar o pedido de ${r.who}: ${it.message}")
                current = null
                return@post
            }
            toast(context, "▶ Pedido de ${r.who}: ${r.title}")
        }
    }

    /**
     * Pode começar um pedido agora? Na tela inicial ou no descanso, sim. Com música tocando,
     * quando ela estiver acabando. Com um filme ou outro app, espera.
     */
    private fun canStart(context: Context): Boolean {
        val c = MediaListener.current(context)
        val playing = c?.playbackState?.state == PlaybackState.STATE_PLAYING
        val musicApp = c != null && (c.packageName == MusicBridge.AURA || c.packageName == YouTube.smartTube(context))
        if (playing && musicApp) {
            val dur = c!!.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
            return dur > 0 && position(c) >= dur - 2_500
        }
        if (playing) return false
        return MainActivity.visible || ScreenSaverActivity.visible || WelcomeActivity.visible || musicApp
    }

    private fun position(c: android.media.session.MediaController): Long {
        val p = c.playbackState ?: return 0
        return if (p.state == PlaybackState.STATE_PLAYING)
            p.position + ((SystemClock.elapsedRealtime() - p.lastPositionUpdateTime) * p.playbackSpeed).toLong()
        else p.position
    }

    /** O pedido em curso terminou (a música acabou, o app passou para outra ou fechou). */
    private fun finished(context: Context, r: Request): Boolean {
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        val c = MediaListener.current(context)
        if (c == null) {
            // Sem acesso ao que está tocando: pelo tempo da música
            return if (r.length > 0) elapsed > (r.length + 8) * 1000L else elapsed > 5 * 60_000L
        }
        val state = c.playbackState?.state
        val title = c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        if (!sawPlaying) {
            if (state == PlaybackState.STATE_PLAYING && elapsed > 2_500) {
                sawPlaying = true
                sessionTitle = title
            }
            // Nunca começou a tocar
            return elapsed > 60_000
        }
        if (title != sessionTitle) return true
        if (state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_NONE || state == PlaybackState.STATE_ERROR) return true
        val dur = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
        return dur > 0 && state == PlaybackState.STATE_PLAYING && position(c) >= dur - 2_500
    }

    fun openWelcome(context: Context) {
        context.startActivity(Intent(context, WelcomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun toast(context: Context, text: String) {
        main.post { Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show() }
    }
}
