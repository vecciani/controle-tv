package com.controletv

import android.content.Context
import android.net.Uri
import android.util.Base64
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject

/**
 * HTTP server the phone (and the TV's own screen) talks to. Serves the pages
 * and a small JSON API under /api.
 */
class ControlServer(
    private val context: Context,
    private val pairing: Pairing,
) : NanoHTTPD(PORT) {

    @Volatile
    private var foregroundCache: Pair<Long, String?> = 0L to null

    override fun serve(session: IHTTPSession): Response = try {
        route(session)
    } catch (e: Adb.Unavailable) {
        error(Response.Status.CONFLICT, e.message)
    } catch (e: IllegalStateException) {
        error(Response.Status.CONFLICT, e.message)
    } catch (e: IllegalArgumentException) {
        error(Response.Status.BAD_REQUEST, e.message)
    } catch (e: Exception) {
        error(Response.Status.INTERNAL_ERROR, e.message ?: e.javaClass.simpleName)
    }

    private fun route(session: IHTTPSession): Response {
        val path = session.uri
        if (!path.startsWith("/api/")) return page(path)

        // Lets the phone app find the TV on the network
        if (path == "/api/hello") return ok(JSONObject().put("app", "controle-tv").put("name", deviceName(context)).put("kind", deviceKind(context)))

        // Visitas: qualquer celular da rede, sem parear (só pedidos de música e a fila)
        if (path.startsWith("/api/guest/")) return guest(session, path)

        if (path == "/api/pair" && session.method == Method.POST) {
            val token = pairing.pair(body(session).optString("pin"))
                ?: return error(Response.Status.FORBIDDEN, "PIN errado")
            return ok(JSONObject().put("token", token))
        }

        // <img> tags can't send headers, so the token may also come in the query string
        val token = session.headers["x-token"] ?: session.parameters["token"]?.firstOrNull()
        if (!pairing.isValid(token)) return error(Response.Status.UNAUTHORIZED, "Não pareado")
        val local = token == pairing.localKey
        if (!local) lastPhoneRequest = System.currentTimeMillis()

        val post = session.method == Method.POST
        // Commands from the phone count as using the TV (status polling doesn't)
        if (post) ScreenSaver.touch()
        return when {
            path == "/api/status" -> ok(status(local))

            path == "/api/settings" && post -> {
                val body = body(session)
                if (body.has("requirePin")) pairing.requirePin = body.getBoolean("requirePin")
                if (body.has("homeLauncher")) HomeWatcher.setRedirectHome(context, body.getBoolean("homeLauncher"))
                if (body.has("screensaver") || body.has("screensaverMinutes") || body.has("screensaverDim")) {
                    ScreenSaver.configure(
                        context,
                        if (body.has("screensaver")) body.getBoolean("screensaver") else null,
                        if (body.has("screensaverMinutes")) body.getInt("screensaverMinutes") else null,
                        if (body.has("screensaverDim")) body.getDouble("screensaverDim").toFloat() else null,
                    )
                    if (ScreenSaver.enabled(context)) HomeWatcher.enableForScreensaver(context)
                }
                if (body.has("screensaverSource")) ScreenSaver.setSource(context, body.getString("screensaverSource"))
                if (body.has("homeName")) HomePrefs.setName(context, body.getString("homeName"))
                if (body.has("musicClip")) MusicClip.setEnabled(context, body.getBoolean("musicClip"))
                if (body.has("musicApp")) MusicBridge.setChoice(context, body.getString("musicApp"))
                if (body.has("player")) PlayerActivity.setPreferred(context, body.optString("player").ifEmpty { null })
                if (body.has("subtitleLanguage")) {
                    val language = body.getString("subtitleLanguage")
                    PlayerActivity.setSubtitleLanguage(context, language)
                    // Get the speech model ready ahead of the next video
                    if (language == "auto") AutoCaptions.recognizerOrPrepare(context) {}
                }
                ok()
            }

            path == "/api/apps" -> {
                val favorites = Apps.favorites(context)
                val running = if (Adb.state == Adb.State.OK) runCatching { Remote.running(context) }.getOrDefault(emptyList()) else emptyList()
                val apps = JSONArray()
                Apps.list(context).forEach {
                    apps.put(
                        JSONObject().put("pkg", it.pkg).put("label", it.label)
                            .put("system", it.system).put("favorite", it.pkg in favorites)
                    )
                }
                ok(
                    JSONObject().put("apps", apps)
                        .put("favorites", JSONArray(favorites))
                        .put("running", JSONArray(running))
                )
            }

            path == "/api/icon" -> {
                val png = session.parameters["pkg"]?.firstOrNull()?.let { Apps.icon(context, it) }
                    ?: return error(Response.Status.NOT_FOUND, "Sem ícone")
                newFixedLengthResponse(Response.Status.OK, "image/png", png.inputStream(), png.size.toLong())
                    .apply { addHeader("Cache-Control", "max-age=86400") }
            }

            path == "/api/launch" && post -> {
                ok(JSONObject().put("ok", Apps.launch(context, body(session).optString("pkg"))))
            }

            path == "/api/key" && post -> {
                val body = body(session)
                Remote.key(body.optString("key"), body.optInt("times", 1))
                ok()
            }

            path == "/api/mouse/move" && post -> {
                val body = body(session)
                MouseCursor.move(context, body.optDouble("x").toFloat(), body.optDouble("y").toFloat())
                ok()
            }

            path == "/api/mouse/click" && post -> {
                MouseCursor.click(context, body(session).optBoolean("long"))
                ok()
            }

            path == "/api/mouse/scroll" && post -> {
                val body = body(session)
                MouseCursor.scroll(context, body.optDouble("x", 0.0).toFloat(), body.optDouble("y", 0.0).toFloat())
                ok()
            }

            path == "/api/text" && post -> {
                val body = body(session)
                Remote.type(body.optInt("backspaces"), body.optString("text"), body.optBoolean("enter"))
                ok()
            }

            path == "/api/keyboard" && post -> {
                Remote.useOurKeyboard(context, body(session).optBoolean("active"))
                ok()
            }

            path == "/api/stop" && post -> {
                Remote.stop(body(session).optString("pkg"))
                ok()
            }

            path == "/api/uninstall" && post -> {
                Remote.uninstall(context, body(session).optString("pkg"))
                ok()
            }

            path == "/api/favorites" && post -> {
                val array = body(session).optJSONArray("pkgs") ?: JSONArray()
                Apps.setFavorites(context, List(array.length()) { array.getString(it) })
                ok()
            }

            path == "/api/play" && post -> {
                val body = body(session)
                val url = body.getString("url")
                val local = url.startsWith("file:///sdcard/") || url.startsWith("file:///storage/")
                if (!local && !url.startsWith("http://") && !url.startsWith("https://")) throw IllegalArgumentException("Só links http(s) ou arquivos da TV podem tocar")
                val headers = body.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } } ?: emptyMap()
                // Subtitle links, plus subtitle files the phone read from its own storage
                val subtitles = mutableListOf<String>()
                val names = mutableListOf<String>()
                body.optJSONArray("subtitles")?.let { list ->
                    for (i in 0 until list.length()) {
                        val sub = list.getJSONObject(i)
                        val url = sub.optString("url")
                        val data = sub.optString("data")
                        val name = sub.optString("name")
                        when {
                            data.isNotEmpty() -> subtitles += Uri.fromFile(Subtitles.save(context, name.ifEmpty { "legenda.srt" }, Base64.decode(data, Base64.DEFAULT))).toString()
                            url.startsWith("http") -> subtitles += url
                            else -> continue
                        }
                        names += name
                    }
                }
                body.optString("subtitle").takeIf { it.startsWith("http") }?.let { subtitles += it; names += "" }
                PlayerActivity.open(
                    context, url, body.optString("title").ifEmpty { null }, body.optString("type").ifEmpty { null },
                    subtitles, names, body.optLong("position"), headers,
                )
                PlayerActivity.noteFields(body.optString("fields"))
                ok()
            }

            path == "/api/player" -> ok(PlayerActivity.state() ?: JSONObject().put("closed", true))

            path == "/api/player/subtitle" && post -> {
                if (!PlayerActivity.selectSubtitle(body(session).getString("id"))) throw IllegalStateException("Nenhum vídeo tocando")
                ok()
            }

            path == "/api/player/seek" && post -> {
                val body = body(session)
                val delta = if (body.has("deltaMs")) body.getLong("deltaMs") else null
                val position = if (body.has("positionMs")) body.getLong("positionMs") else null
                if (!PlayerActivity.seekTo(delta, position)) throw IllegalStateException("Nenhum vídeo tocando")
                ok()
            }

            path == "/api/player/quality" && post -> {
                val policy = body(session).getString("quality")
                if (!Regex("auto|max|h\\d{3,4}").matches(policy)) throw IllegalArgumentException("Qualidade inválida")
                PlayerActivity.changeQuality(context, policy)
                ok()
            }

            path == "/api/player/sync" && post -> {
                val body = body(session)
                val delta = if (body.has("deltaMs")) body.getLong("deltaMs") else null
                if (!PlayerActivity.shiftSubtitle(delta, body.optBoolean("reset"))) throw IllegalStateException("Nenhum vídeo tocando")
                ok()
            }

            path == "/api/player/subtitle-file" && post -> {
                val body = body(session)
                val name = body.optString("name").ifEmpty { "legenda.srt" }
                val file = Subtitles.save(context, name, Base64.decode(body.getString("data"), Base64.DEFAULT))
                when (PlayerActivity.addSubtitle(file, name.substringBeforeLast('.'))) {
                    null -> throw IllegalStateException("Nenhum vídeo tocando")
                    false -> throw IllegalArgumentException("Não consegui ler esse arquivo de legenda")
                    true -> {}
                }
                ok()
            }

            // A shared Google Photos album for the screensaver ("" removes it)
            // One photo shared from a phone app (raw JPEG body, already at TV size)
            path == "/api/screensaver/photo" && post -> {
                val length = session.headers["content-length"]?.toIntOrNull() ?: throw IllegalArgumentException("Foto sem tamanho")
                if (length > 15_000_000) throw IllegalArgumentException("Foto grande demais")
                val bytes = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = session.inputStream.read(bytes, read, length - read)
                    if (n < 0) break
                    read += n
                }
                ok(JSONObject().put("photos", ScreenSaver.saveShared(bytes.copyOf(read))))
            }

            path == "/api/screensaver/shared/clear" && post -> {
                ScreenSaver.clearShared()
                ok()
            }

            path == "/api/screensaver/album" && post -> {
                GooglePhotos.setAlbum(context, body(session).optString("url"))
                ok(GooglePhotos.status(context))
            }

            path == "/api/screensaver/start" && post -> {
                ScreenSaver.start(context)
                ok()
            }

            path == "/api/debug/system" -> ok(SystemShortcuts.report(context))
            path == "/api/bench" && post -> {
                if (!Benchmark.running) Thread { runCatching { Benchmark.run(context) } }.start()
                ok()
            }
            path == "/api/bench" -> ok(JSONObject().put("running", Benchmark.running).put("step", Benchmark.step).put("result", Benchmark.last))

            // Experiment: waking the Xbox over HDMI-CEC (see CecProbe)
            path == "/api/debug/cec" -> ok(CecProbe.report())

            path == "/api/debug/cec/try" && post -> ok(JSONObject().put("output", CecProbe.attempt(body(session).getString("id"))))

            path == "/api/stremio" -> ok(Stremio.status(context))

            path == "/api/stremio/login" && post -> {
                val body = body(session)
                Stremio.login(context, body.getString("email").trim(), body.getString("password"))
                ok(Stremio.status(context))
            }

            path == "/api/stremio/logout" && post -> {
                Stremio.logout(context)
                ok()
            }

            path == "/api/stremio/library" -> ok(JSONObject().put("items", Stremio.library(context)))

            path == "/api/stremio/catalog" -> {
                val type = session.parameters["type"]?.firstOrNull() ?: "movie"
                ok(JSONObject().put("metas", Stremio.catalog(type, session.parameters["q"]?.firstOrNull())))
            }

            // Projector: brightness and Bluetooth
            path == "/api/projector" -> ok(Projector.status(context))

            path == "/api/projector/brightness" && post -> {
                val body = body(session)
                val target = if (body.has("delta")) Projector.brightnessPercent(context) + body.getInt("delta") else body.getInt("value")
                ok(JSONObject().put("brightness", Projector.setBrightness(context, target)))
            }

            path == "/api/projector/bluetooth" && post -> {
                Projector.setBluetooth(body(session).getBoolean("on"))
                ok(Projector.status(context))
            }

            path == "/api/projector/bluetooth/settings" && post -> {
                Projector.openBluetoothSettings(context)
                ok()
            }

            // "Sugestões da semana": the free AI's weekly picks for the user's taste
            path == "/api/ai" -> ok(AiWeekly.status(context))

            path == "/api/ai/settings" && post -> {
                val body = body(session)
                AiWeekly.configure(context, body.optString("key").ifEmpty { null }, if (body.has("taste")) body.getString("taste") else null)
                ok(AiWeekly.status(context))
            }

            path == "/api/ai/generate" && post -> {
                // Takes up to a minute: answers right away, the phone follows "generating"
                if (!AiWeekly.generating) Thread { runCatching { AiWeekly.generate(context) } }.start()
                Thread.sleep(300)
                ok(AiWeekly.status(context))
            }

            // The home's playlist shortcuts: list, save, search YouTube Music, read a pasted link
            path == "/api/playlists" && !post -> ok(JSONObject().put("playlists", MusicPlaylists.json(context)).put("suggestions", MusicPlaylists.suggestions()))

            path == "/api/playlists" && post -> {
                MusicPlaylists.save(context, body(session).getJSONArray("playlists"))
                ok(JSONObject().put("playlists", MusicPlaylists.json(context)))
            }

            path == "/api/playlists/search" ->
                ok(JSONObject().put("results", MusicPlaylists.search(session.parameters["q"]?.firstOrNull().orEmpty())))

            path == "/api/playlists/link" -> {
                val id = MusicPlaylists.idFromLink(session.parameters["url"]?.firstOrNull().orEmpty())
                    ?: throw IllegalArgumentException("Não achei uma playlist nesse link")
                ok(JSONObject().put("id", id).put("title", MusicPlaylists.title(id) ?: "Minha playlist"))
            }

            // "Não sei o que ver": hidden gems for a mood, time, company and place
            path == "/api/discover" -> {
                fun p(name: String, default: String) = session.parameters[name]?.firstOrNull()?.ifEmpty { null } ?: default
                ok(JSONObject().put("titles", Discover.suggest(context, Discover.Choice(
                    mood = p("mood", "qualquer"), time = p("time", "qualquer"), company = p("with", "sozinho"),
                    // "far=1" from older phone screens means outside the US
                    region = p("region", if (p("far", "0") == "1") "fora" else "qualquer"), type = p("type", "movie"),
                    era = p("era", "qualquer"), minRating = p("rating", "7").toDoubleOrNull() ?: 7.0, depth = p("depth", "pouco"),
                ))))
            }

            // Photos shared from the phone's gallery, shown full screen straight from the phone
            path == "/api/photos" && post -> {
                val array = body(session).getJSONArray("urls")
                val urls = List(array.length()) { array.getString(it) }.filter { it.startsWith("http://") || it.startsWith("https://") }
                if (urls.isEmpty()) throw IllegalArgumentException("Nenhuma foto")
                PhotoShowActivity.open(context, urls)
                ok()
            }

            // Second screen: cast with photos and a summary of a title; an actor's bio and films
            path == "/api/film" -> {
                val id = session.parameters["id"]?.firstOrNull().orEmpty()
                val type = session.parameters["type"]?.firstOrNull() ?: "movie"
                val meta = runCatching { Stremio.meta(type, id) }.getOrNull()
                val order = meta?.optJSONArray("cast")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
                ok(FilmInfo.title(id, order).put("meta", meta))
            }

            path == "/api/person" -> {
                val nm = session.parameters["nm"]?.firstOrNull().orEmpty()
                val name = session.parameters["name"]?.firstOrNull().orEmpty()
                // Without Wikidata's id (or when it doesn't answer): Wikipedia by name
                ok(if (nm.isNotEmpty()) runCatching { FilmInfo.person(nm) }.getOrElse { FilmInfo.personByName(name) } else FilmInfo.personByName(name))
            }

            // A genre of Stremio's catalog (the projector's phone screen has many genre rows)
            path == "/api/stremio/genre" -> ok(JSONObject().put("metas", JSONArray(Stremio.genre(
                session.parameters["type"]?.firstOrNull() ?: "movie", session.parameters["genre"]?.firstOrNull().orEmpty(),
            ))))

            // YouTube without ads: channels picked on the phone, videos opened in SmartTube
            path == "/api/youtube" -> ok(YouTube.status(context))
            // Music videos of the home's playlists (the TV's "Clipes" tab)
            path == "/api/clips" -> ok(JSONObject().put("rows", MusicClips.json(context)).put("smartTube", YouTube.smartTube(context) != null))

            path == "/api/youtube/channels" ->
                ok(JSONObject().put("channels", YouTube.searchChannels(session.parameters["q"]?.firstOrNull().orEmpty())))

            path == "/api/youtube/search" ->
                ok(JSONObject().put("videos", JSONArray(YouTube.searchVideos(session.parameters["q"]?.firstOrNull().orEmpty()).map { it.toJson() })))

            path == "/api/youtube/videos" ->
                ok(JSONObject().put("videos", JSONArray(YouTube.channelVideos(session.parameters["channel"]?.firstOrNull().orEmpty()).map { it.toJson() })))

            path == "/api/youtube/channel" && post -> {
                val body = body(session)
                YouTube.addChannel(context, body.getString("id"), body.optString("name", "Canal"), body.optString("thumb").ifEmpty { null })
                ok(YouTube.status(context))
            }

            path == "/api/youtube/channel/remove" && post -> {
                YouTube.removeChannel(context, body(session).getString("id"))
                ok(YouTube.status(context))
            }

            path == "/api/youtube/open" && post -> {
                YouTube.open(context, body(session).getString("id"))
                ok()
            }

            path == "/api/stremio/meta" -> {
                val type = session.parameters["type"]?.firstOrNull() ?: "movie"
                ok(JSONObject().put("meta", Stremio.meta(type, session.parameters["id"]?.firstOrNull().orEmpty())))
            }

            path == "/api/stremio/open" && post -> {
                val body = body(session)
                Stremio.openOnTv(context, body.optString("type"), body.getString("id"), body.optString("videoId").ifEmpty { null }, body.optString("name").ifEmpty { null })
                ok()
            }

            // Avisos por cima de qualquer app e timers (celular, Home Assistant, scripts)
            path == "/api/notify" && post -> {
                val body = body(session)
                TvNotice.show(context, body.optString("title"), body.optString("text"), body.optString("kind").ifEmpty { "message" },
                    body.optInt("seconds", 8), body.optBoolean("sound", true))
                ok(JSONObject().put("ok", true).put("overlay", HomeWatcher.instance != null))
            }
            path == "/api/timers" -> ok(JSONObject().put("timers", TvTimers.json()))
            path == "/api/timer" && post -> {
                val body = body(session)
                TvTimers.add(context, body.getDouble("minutes"), body.optString("label"))
                ok(JSONObject().put("timers", TvTimers.json()))
            }
            path == "/api/timer/cancel" && post -> {
                TvTimers.cancel(body(session).getLong("id"))
                ok(JSONObject().put("timers", TvTimers.json()))
            }
            path == "/api/media" -> ok(MusicBridge.state(context))
            // The lyrics of what's playing, timed line by line (the TV's "Tocando agora" screen)
            path == "/api/media/lyrics" && !post -> {
                val state = MusicBridge.state(context)
                val title = state.optString("title").takeIf { it.isNotEmpty() && it != "null" }
                    ?: return ok(JSONObject().put("lines", JSONArray()))
                val artist = state.optString("artist").takeIf { it != "null" }.orEmpty()
                ok(Lyrics.find(artist, title, state.optLong("duration")).toJson().put("title", title).put("artist", artist))
            }
            // "Só a música": tela preta, a música continua
            path == "/api/screen/musiconly" && post -> {
                MusicOnlyActivity.open(context)
                ok(JSONObject().put("ok", true))
            }
            path == "/api/media/lyrics/show" && post -> {
                LyricsActivity.open(context)
                ok(JSONObject().put("ok", true))
            }

            path == "/api/media/art" -> {
                val jpg = MusicBridge.artPng(context) ?: return error(Response.Status.NOT_FOUND, "Sem capa")
                newFixedLengthResponse(Response.Status.OK, "image/jpeg", jpg.inputStream(), jpg.size.toLong())
            }

            path == "/api/media/control" && post -> {
                val body = body(session)
                MusicBridge.control(context, body.getString("action"), body.optLong("value"))
                ok()
            }

            path == "/api/media/search" && post -> {
                val body = body(session)
                val query = body.optString("query").trim()
                if (query.isEmpty()) throw IllegalArgumentException("Digite o que quer ouvir")
                val songs = MusicBridge.search(context, query, body.optBoolean("play", true))
                val list = JSONArray()
                songs.forEach { list.put(JSONObject().put("id", it.videoId).put("title", it.title).put("subtitle", it.subtitle).put("thumb", it.thumbnail)) }
                ok(JSONObject().put("songs", list))
            }

            path == "/api/media/song" && post -> {
                MusicBridge.playSong(context, body(session).getString("id"))
                ok()
            }

            path == "/api/home/lock" && post -> {
                val on = body(session).getBoolean("on")
                val message = runCatching { HomeWatcher.setFullLock(context, on) }.getOrElse { "Precisa do controle completo (ADB) ativo: ${it.message}" }
                ok(JSONObject().put("message", message).put("locked", HomeWatcher.fullLock(context)))
            }
            path == "/api/home/layout" && !post -> ok(HomePrefs.describe(context))

            path == "/api/home/layout" && post -> {
                HomePrefs.apply(context, body(session))
                ok()
            }

            path == "/api/players" -> {
                val list = JSONArray()
                PlayerActivity.installedPlayers(context).forEach { (pkg, label) ->
                    list.put(JSONObject().put("pkg", pkg).put("label", label))
                }
                ok(JSONObject().put("players", list).put("preferred", PlayerActivity.preferred(context) ?: ""))
            }

            path == "/api/open-url" && post -> {
                val url = body(session).getString("url")
                if (!url.startsWith("http://") && !url.startsWith("https://")) throw IllegalArgumentException("Link inválido")
                context.startActivity(
                    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                ok()
            }

            path == "/api/mirror" && post -> ok(JSONObject().put("opened", Remote.mirror(context)))

            path == "/api/mirror/candidates" -> ok(JSONObject().put("candidates", JSONArray(Remote.mirrorCandidates())))

            path == "/api/mirror/try" && post -> {
                ok(JSONObject().put("output", Remote.tryMirror(context, body(session).optString("component"))))
            }

            path == "/api/abi" -> ok(JSONObject().put("abis", Adb.shell("getprop ro.product.cpu.abilist").trim()))

            path == "/api/update" && post -> ok(JSONObject().put("result", Updater.check(context)))

            path == "/api/update/install" && post -> {
                Updater.installPending(context)
                ok()
            }

            path == "/api/relay/next" -> {
                val state = runCatching { Adb.State.valueOf(session.parameters["adb"]?.firstOrNull()?.uppercase() ?: "OFF") }
                    .getOrDefault(Adb.State.OFF)
                val job = PhoneRelay.next(state, session.parameters["error"]?.firstOrNull())
                ok(if (job == null) JSONObject() else JSONObject().put("id", job.first).put("command", job.second))
            }

            path == "/api/relay/result" && post -> {
                val body = body(session)
                PhoneRelay.result(body.getLong("id"), body.optString("output", null), body.optString("error", null))
                ok()
            }

            // Visitas: ajustes, fila (tirar, pular) e a tela de boas-vindas na TV
            path == "/api/guests" -> ok(Guests.info(context, null).put("settings", Guests.settings(context)))

            path == "/api/guests/settings" && post -> {
                Guests.configure(context, body(session))
                ok(Guests.info(context, null).put("settings", Guests.settings(context)))
            }

            path == "/api/guests/remove" && post -> {
                Guests.remove(body(session).getLong("id"), null)
                ok(Guests.info(context, null))
            }

            path == "/api/guests/skip" && post -> {
                Guests.skip(context)
                ok(Guests.info(context, null))
            }

            path == "/api/guests/clear" && post -> {
                Guests.clear()
                ok(Guests.info(context, null))
            }

            path == "/api/guests/welcome" && post -> {
                Guests.openWelcome(context)
                ok()
            }

            path == "/api/adb/probe" && post -> ok(JSONObject().put("report", AdbProbe.run(context)))

            path == "/api/adb/retry" && post -> {
                Adb.retryNow()
                ok()
            }

            else -> error(Response.Status.NOT_FOUND, "Rota desconhecida")
        }
    }

    /** As rotas abertas às visitas. O QR do Wi-Fi (tem a senha) só sai para a TV e os celulares pareados. */
    private fun guest(session: IHTTPSession, path: String): Response {
        val post = session.method == Method.POST
        fun param(name: String) = session.parameters[name]?.firstOrNull().orEmpty()
        return when {
            path == "/api/guest/info" -> ok(Guests.info(context, param("guest").ifEmpty { null }))

            path == "/api/guest/search" -> {
                if (!Guests.enabled(context)) throw IllegalStateException("Os pedidos estão desligados agora")
                val q = param("q").trim().take(100)
                if (q.isEmpty()) throw IllegalArgumentException("Digite o que quer ouvir")
                val list = JSONArray()
                if (param("kind") == "clipe") {
                    YouTube.searchVideos(q).take(12).forEach {
                        list.put(JSONObject().put("id", it.id).put("title", it.title).put("subtitle", it.channel)
                            .put("thumb", "https://i.ytimg.com/vi/${it.id}/mqdefault.jpg").put("length", it.length ?: ""))
                    }
                } else {
                    YtMusicSearch.songs(q, 12).forEach {
                        list.put(JSONObject().put("id", it.videoId).put("title", it.title).put("subtitle", it.subtitle).put("thumb", it.thumbnail))
                    }
                }
                ok(JSONObject().put("results", list))
            }

            path == "/api/guest/request" && post -> {
                Guests.add(context, body(session))
                ok(Guests.info(context, null))
            }

            path == "/api/guest/cancel" && post -> {
                val body = body(session)
                Guests.remove(body.getLong("id"), body.getString("guest"))
                ok()
            }

            path == "/api/guest/qr" -> {
                val content = when (param("what")) {
                    "wifi" -> {
                        val token = session.headers["x-token"] ?: param("token")
                        if (!pairing.isValid(token)) return error(Response.Status.UNAUTHORIZED, "Não pareado")
                        Guests.wifiQr(context) ?: return error(Response.Status.NOT_FOUND, "Wi-Fi não configurado")
                    }
                    else -> Guests.pageUrl() ?: return error(Response.Status.NOT_FOUND, "Sem rede")
                }
                val png = Qr.png(content, 480)
                newFixedLengthResponse(Response.Status.OK, "image/png", png.inputStream(), png.size.toLong())
                    .apply { addHeader("Cache-Control", "no-store") }
            }

            else -> error(Response.Status.NOT_FOUND, "Rota desconhecida")
        }
    }

    private fun status(local: Boolean): JSONObject {
        val json = JSONObject()
            .put("adb", Adb.state.name.lowercase())
            .put("via", Adb.via)
            .put("version", BuildConfig.VERSION_CODE)
            .put("webVersion", WebFiles.version(context))
            .put("update", Updater.lastResult)
            .put("updatePending", Updater.pending != null)
            .put("adbError", Adb.lastError)
            .put("lastPlay", PlayerActivity.lastPlay)
            .put("lastFields", PlayerActivity.lastFields)
            .put("homeLauncher", HomeWatcher.running && HomeWatcher.redirectHome(context))
            .put("fullLock", HomeWatcher.fullLock(context))
            .put("lockRefused", HomeWatcher.lockRefused(context))
            .put("screensaver", JSONObject()
                .put("enabled", ScreenSaver.enabled(context))
                .put("minutes", ScreenSaver.minutes(context))
                .put("dim", ScreenSaver.dim(context).toDouble())
                .put("source", ScreenSaver.source(context))
                .put("photos", runCatching { ScreenSaver.photos().size }.getOrDefault(0))
                .put("folder", ScreenSaver.FOLDER)
                .put("album", GooglePhotos.status(context)))
            .put("homeName", HomePrefs.name(context))
            .put("musicClip", MusicClip.enabled(context))
            .put("musicApp", MusicBridge.choice(context))
            .put("smartTube", YouTube.smartTube(context) != null)
            .put("airReceived", AirMouseReceiver.received)
            .put("airRejected", AirMouseReceiver.rejected)
            .put("pointerProblem", MouseCursor.problem)
            .put("requirePin", pairing.requirePin)
            .put("subtitleLanguage", PlayerActivity.subtitleLanguage(context))
            .put("autoCc", AutoCaptions.json())
            .put("device", "${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            .put("name", deviceName(context))
            .put("kind", deviceKind(context))
        foreground()?.let { pkg ->
            json.put("foreground", JSONObject().put("pkg", pkg).put("label", Apps.label(context, pkg)))
            // Stremio on screen and opened from here: the phone can show that title's cast and info
            val last = Stremio.lastOpened
            if (pkg.startsWith("com.stremio") && last != null && System.currentTimeMillis() - last.optLong("at") < 8 * 3600_000L) {
                json.put("watching", last)
            }
        }
        if (local) {
            json.put("url", Net.url())
                .put("pin", pairing.pin)
                .put("paired", pairing.hasPhones())
                .put("phoneActive", System.currentTimeMillis() - lastPhoneRequest < PHONE_ACTIVE_MS)
        }
        return json
    }

    /** Cached briefly because every open phone asks for it every few seconds. */
    private fun foreground(): String? {
        if (Adb.state != Adb.State.OK) return null
        val (at, pkg) = foregroundCache
        if (System.currentTimeMillis() - at < 1500) return pkg
        val fresh = runCatching { Remote.foreground(context) }.getOrNull()
        foregroundCache = System.currentTimeMillis() to fresh
        return fresh
    }

    /**
     * The request's JSON, read as UTF-8. NanoHTTPD's parseBody decodes a body without a charset
     * as US-ASCII, which turned every accent into "�" (and the phone saved it back, so a
     * playlist called "músicas…" grew into "m����…").
     */
    private fun body(session: IHTTPSession): JSONObject {
        val length = session.headers["content-length"]?.toIntOrNull() ?: return JSONObject()
        if (length <= 0) return JSONObject()
        if (length > 4 shl 20) throw IllegalArgumentException("Pedido grande demais")
        val bytes = ByteArray(length)
        val input = session.inputStream
        var read = 0
        while (read < length) {
            val n = input.read(bytes, read, length - read)
            if (n < 0) break
            read += n
        }
        val text = String(bytes, 0, read, Charsets.UTF_8).trim()
        return if (text.isEmpty()) JSONObject() else JSONObject(text)
    }

    private fun page(path: String): Response {
        val name = when (path) {
            "/", "" -> "index.html"
            "/visita", "/visitas" -> "visita.html"
            else -> path.trimStart('/')
        }
        if (".." in name) return error(Response.Status.FORBIDDEN, "")
        val bytes = WebFiles.read(context, name)
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Não encontrado")
        return newFixedLengthResponse(Response.Status.OK, mimeFor(name), bytes.inputStream(), bytes.size.toLong())
            .apply { addHeader("Cache-Control", "no-cache") }
    }

    private fun mimeFor(name: String) = when (name.substringAfterLast('.')) {
        "html" -> "text/html; charset=utf-8"
        "js" -> "application/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "json", "webmanifest" -> "application/json; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }

    private fun ok(body: JSONObject = JSONObject().put("ok", true)) =
        newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", body.toString())

    private fun error(status: Response.Status, message: String?) =
        newFixedLengthResponse(status, "application/json; charset=utf-8", JSONObject().put("error", message ?: "Erro").toString())

    companion object {
        const val PORT = 8765

        /** When a phone last talked to us, so the TV home can show "phone connected". */
        @Volatile
        var lastPhoneRequest = 0L
            private set
        private const val PHONE_ACTIVE_MS = 15_000L
    }
}
