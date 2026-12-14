package com.controletv

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Song lyrics timed line by line, from LRCLIB (free, no key). Used by the TV's lyrics screen
 * (letra.html): each line has the millisecond it starts at.
 */
object Lyrics {
    data class Result(val lines: List<Pair<Long, String>>, val plain: String?) {
        fun toJson(): JSONObject = JSONObject()
            .put("lines", JSONArray(lines.map { (t, text) -> JSONObject().put("t", t).put("text", text) }))
            .put("plain", plain)
    }

    private val cache = ConcurrentHashMap<String, Result>()
    private val NONE = Result(emptyList(), null)

    /** The lyrics of a song; an empty result when there are none. Blocking, cached. */
    fun find(artist: String, title: String, durationMs: Long): Result {
        val cleanTitle = clean(title)
        val cleanArtist = artist.split(Regex(",| & | e | feat\\.? | ft\\.? ")).first().trim()
        if (cleanTitle.isEmpty()) return NONE
        val key = "$cleanArtist|$cleanTitle".lowercase()
        cache[key]?.let { return it }
        val result = runCatching { exact(cleanArtist, cleanTitle, durationMs) }.getOrNull()
            ?: runCatching { search("$cleanArtist $cleanTitle", durationMs) }.getOrNull()
            ?: NONE
        cache[key] = result
        return result
    }

    /** "Song (Ao Vivo) - Remastered 2011 [Official Video]" → "Song". */
    private fun clean(title: String): String = title
        .replace(Regex("\\s*[(\\[][^)\\]]*(ao vivo|live|remaster|official|oficial|clipe|video|vídeo|audio|áudio|feat|part\\.|ft\\.|version|versão)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+-\\s+.*(remaster|live|ao vivo|version|versão|mix).*$", RegexOption.IGNORE_CASE), "")
        .trim()

    private fun exact(artist: String, title: String, durationMs: Long): Result? {
        val q = "artist_name=${enc(artist)}&track_name=${enc(title)}" + if (durationMs > 0) "&duration=${durationMs / 1000}" else ""
        val o = JSONObject(get("https://lrclib.net/api/get?$q") ?: return null)
        return parse(o)
    }

    private fun search(query: String, durationMs: Long): Result? {
        val a = JSONArray(get("https://lrclib.net/api/search?q=${enc(query)}") ?: return null)
        val items = List(a.length()) { a.getJSONObject(it) }
        // Prefer timed lyrics of about the same length
        val best = items.filter { it.optString("syncedLyrics").isNotEmpty() }
            .minByOrNull { if (durationMs > 0) kotlin.math.abs(it.optDouble("duration") * 1000 - durationMs) else 0.0 }
            ?: items.firstOrNull { it.optString("plainLyrics").isNotEmpty() }
        return best?.let { parse(it) }
    }

    private fun parse(o: JSONObject): Result? {
        val synced = o.optString("syncedLyrics").takeIf { it.isNotEmpty() && it != "null" }
        val plain = o.optString("plainLyrics").takeIf { it.isNotEmpty() && it != "null" }
        if (synced == null && plain == null) return null
        val stamp = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]")
        val lines = synced?.lineSequence()?.flatMap { line ->
            val text = line.replace(stamp, "").trim()
            stamp.findAll(line).map { m ->
                val frac = m.groupValues[3]
                val ms = if (frac.isEmpty()) 0L else frac.padEnd(3, '0').take(3).toLong()
                (m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + ms) to text
            }
        }?.sortedBy { it.first }?.toList().orEmpty()
        return Result(lines, plain)
    }

    private fun get(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 12_000
        conn.setRequestProperty("User-Agent", "ControleTV/1.0")
        return try {
            if (conn.responseCode != 200) null else conn.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
