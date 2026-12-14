package com.controletv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * The home's playlist shortcuts, chosen on the phone. An entry is one of:
 *  - a mood with a [Entry.pool] of hand-picked YouTube Music playlists (each press takes another);
 *  - a fixed playlist [Entry.id] (from a search or a pasted link);
 *  - a [Entry.query] looked up on YouTube Music (one of the top results, kept for a week).
 * Every press starts on a random song and turns the music app's shuffle on, so it never
 * begins with the same songs.
 */
object MusicPlaylists {
    data class Entry(val title: String, val id: String? = null, val query: String? = null, val pool: List<String> = emptyList()) {
        fun toJson(): JSONObject = JSONObject().put("title", title).put("id", id).put("query", query)
            .apply { if (pool.isNotEmpty()) put("pool", JSONArray(pool)) }
    }

    /** Moods to pick from on the phone: official YouTube Music playlists, checked by hand. */
    val SUGGESTIONS = listOf(
        Entry("Bossa & MPB", pool = listOf("RDCLAK5uy_n3QuG8R7-PdIR0VmWV_yUIPtwbDDmlMqg", "RDCLAK5uy_nYz3jTDAp6YoWk9UiwNt0MGHP4kP3VJWg", "RDCLAK5uy_lIvK11Uic1aglAcuCW1syYeMSWxkJCPug", "RDCLAK5uy_kM0gsKsNA4sifQ38fxJtnomFFavfteKQQ")),
        Entry("Pagode", pool = listOf("RDCLAK5uy_kLOhgRkzYpO9kV7vD6EyEsGcuM_lxxfcM", "RDCLAK5uy_l3s4Q5jYhWRQvtT6U1lFkX2ruLBLk06Ws", "RDCLAK5uy_l9Qw11eDkPAlLBB1xlZdxG-u0sXffJhy0", "RDCLAK5uy_nKMe0pfVZXSxbOU2TySCu3VgAKpviEUX0")),
        Entry("Samba", pool = listOf("RDCLAK5uy_nBxF3K38GQfa1hDgWdZQPEW1rRRLxUBi8", "RDCLAK5uy_lvFH0QOipIBy7eD-bKRQmuZ_0hwgGD09E", "RDCLAK5uy_kIdpFaxjS9NA9LHyEkIigjQo-dmn9qxwI")),
        Entry("Sertanejo", pool = listOf("RDCLAK5uy_k5faEHND0iXJljeASESqJ3A8UtRr2FL00", "RDCLAK5uy_lXMXFB4VDNh5Ng6dfOobmF9pqCQUGITEM", "RDCLAK5uy_lxq0S7Z2LBePbSsLw0MXBzTl3NHMcOgJI", "RDCLAK5uy_nTnqah_CdeOdgJqrTGspJoN7YwiKEtTyU")),
        Entry("Churrasco", pool = listOf("RDCLAK5uy_n4o1gvEy_EseiwwMZO1TSddVpntjidQcI", "RDCLAK5uy_mG4e0qrPPQG9ukBuGbMRNtZ-jh_UKdhNQ", "RDCLAK5uy_l3s4Q5jYhWRQvtT6U1lFkX2ruLBLk06Ws", "RDCLAK5uy_k5faEHND0iXJljeASESqJ3A8UtRr2FL00")),
        Entry("Forró", pool = listOf("RDCLAK5uy_l6cGXwv53tfYGxVgG_yM4YA9yqXK4nWJc", "RDCLAK5uy_n0COhN_xYbYY9RGEPF1oa3annopsPfkH0", "RDCLAK5uy_lvhp2kvD9QMWasSg2zQE2h6jNGMU7fcB8")),
        Entry("Brega", pool = listOf("RDCLAK5uy_ke-UzSJqSULaCdMGUkhlXZ2pE8DczrA9w", "RDCLAK5uy_nJjLIncOVciF8O03S-7ZqAcpROzJy_5MA", "RDCLAK5uy_nAMDVvzaakREoCZIcHQea0ZCehS7EpSP4")),
        Entry("Anos 80", pool = listOf("RDCLAK5uy_lYCMj4UbGQ2YjTxwGSiF43bnQRUH9yBeA", "RDCLAK5uy_lMzHW51iFg1Kx0d_2EHpzbOgCrwtu8cgI", "RDCLAK5uy_kWY1uQTlRBFFurxxaaGVdgTXNKHEt6cyo")),
        Entry("Anos 2000", pool = listOf("RDCLAK5uy_mVQsicmiGWIirrcMMQO4g7QL3BQKuKCSM", "RDCLAK5uy_nwiihKFMxWvkwG-hJlHX0VxKYFlbL3Muk", "RDCLAK5uy_kdvxMsHE0RUWzsMvo_HxpFf4eYX0WdhxU", "RDCLAK5uy_lnCm_XtFBPLTWRpMKfqiemrdBkBM7OtPc")),
        Entry("Rock", pool = listOf("RDCLAK5uy_lWhQBQ0lm7E8qb_GqV_S6060iaVQICGEQ", "RDCLAK5uy_nNGk2yOsNF2AWjk3FbtO8FjvQhT1FUi_c", "RDCLAK5uy_nZiG9ehz_MQoWQxY5yElsLHCcG0tv9PRg", "RDCLAK5uy_m_h-nx7OCFaq9AlyXv78lG0AuloqW_NUA")),
        Entry("Indie", pool = listOf("RDCLAK5uy_m9Rw_g5eCJtMhuRgP1eqU3H-XW7UL6uWQ", "RDCLAK5uy_nwv9WTWpCNUphjwSIg0sQLlPqGZQ7pfnA", "RDCLAK5uy_nDr_XE0yMia3wba_v4QN4OlDUoOVxwsGY")),
        Entry("Bom humor", pool = listOf("RDCLAK5uy_mfdqvCAl8wodlx2P2_Ai2gNkiRDAufkkI", "RDCLAK5uy_l5vsK_hF93SboJt2sqZ94fLp-aE8aO9Tw", "RDCLAK5uy_kcSOH_w5RMm3AajF6coCvLtwKNkZ7GeOg", "RDCLAK5uy_lGEZwG4gR8OEKC55Ofj-bLT0IDkr8b6BY")),
        Entry("Acústico", pool = listOf("RDCLAK5uy_mk6FCBl094c5801bL5c0BU3mR5TqbrNDc", "RDCLAK5uy_lRBNioWYoqYggiksoVk9YLZypqTgZzJj4", "RDCLAK5uy_njvsGKIUycy_a4h7zTS8upbKhHcMVzHFM")),
        Entry("Relaxar", pool = listOf("RDCLAK5uy_nmRqLTBPvgULha6UBF6m1PEB8IHJCIcRI", "RDCLAK5uy_m3bF5-eHO_vIUFnJkclyxJzcUed0ytWf0", "RDCLAK5uy_nBOvRANXhyfsK6oGe_wTHNwOW-0kSMB8w")),
        Entry("Foco", pool = listOf("RDCLAK5uy_kb7EBi6y3GrtJri4_ZH56Ms786DFEimbM", "RDCLAK5uy_nZJzoZEBYRptA2XXskbxGTvKkevapT_F4", "RDCLAK5uy_nVGlSRAJGpBoC9aVGFGOLC0aWnEFenoQs")),
        Entry("Jantar", pool = listOf("RDCLAK5uy_l_2hw6aZpjgIxEsMFWku27S5_WJDv9m1E", "RDCLAK5uy_neriXH6JbZPr7Pf4LOi5bGQP-_lWRZXs4", "RDCLAK5uy_kfocULaE1ZmVD0lO2WZS1iTkDyo0SpxVw")),
        Entry("Romântica", pool = listOf("RDCLAK5uy_kW-moSFMAFOKAIVYn9IDrZKWEJA3cP9UU", "RDCLAK5uy_n8uk1Fcot716E7mchDmOSViUixZn-FwlQ", "RDCLAK5uy_km8j1Msn0n8FTLRIw0krI9k2sf-t1Z4hg")),
        Entry("Cinema", pool = listOf("RDCLAK5uy_lwuEBboC99qPJNGXs0Um80VvHYNtxSTFg", "RDCLAK5uy_nixo3rhrzllo_TPCR0bOGV_Sw-dZdkuHU")),
        Entry("Treino", pool = listOf("RDCLAK5uy_mzsD-JGeST8vqNlEDCc-pDqcZ8EqMzF_M", "RDCLAK5uy_lzB6nj0ob7hek-ioXrT29KKMrjqyTDN5w", "RDCLAK5uy_mAiu_4JIbOqKmeMkAu2T3OWtXMyZk_0EI")),
        Entry("Gospel", pool = listOf("RDCLAK5uy_nOriQwB32kkwqUE_8AmSvO0koFPVvbaOo", "RDCLAK5uy_lJJ_tIQ2KklmnTSpQ2dWTcARr2jR6YBE4")),
        Entry("Baile funk", pool = listOf("RDCLAK5uy_mT83Azg90Paotlpt3foUZFYeK1x4Rkylk", "RDCLAK5uy_mzsD-JGeST8vqNlEDCc-pDqcZ8EqMzF_M")),
        Entry("Dormir", pool = listOf("RDCLAK5uy_k2csipDOuQwX6-GGZd4ys5MM5bueEqkrE", "RDCLAK5uy_ngY0Zg-BcF081qMSWi95ivcqWoVlLRun0")),
    )

    private val DEFAULT_TITLES = listOf("Bossa & MPB", "Pagode", "Sertanejo", "Bom humor", "Anos 80", "Rock", "Relaxar", "Foco", "Jantar")
    private val DEFAULTS = DEFAULT_TITLES.mapNotNull { t -> SUGGESTIONS.firstOrNull { it.title == t } }

    /** The old built-in moods (a search each) and the suggestion that replaces them. */
    private val OLD_MOODS = mapOf(
        "Relaxar" to "Relaxar", "Animada" to "Bom humor", "Foco" to "Foco", "MPB" to "Bossa & MPB",
        "Sertanejo" to "Sertanejo", "Pop" to "Bom humor", "Rock" to "Rock", "Anos 80" to "Anos 80", "Jantar" to "Jantar",
    )

    /** Goes up when the list changes, so the TV home rebuilds the row. */
    @Volatile var version = 0
        private set

    fun saved(context: Context): List<Entry> {
        val raw = prefs(context).getString("list", null) ?: return DEFAULTS
        return runCatching {
            val a = JSONArray(raw)
            List(a.length()) { i -> upgrade(parse(a.getJSONObject(i))) }.filterNotNull()
        }.getOrDefault(DEFAULTS)
    }

    private fun parse(o: JSONObject): Entry? {
        val title = o.optString("title").trim().take(40)
        val id = o.optString("id").trim().takeIf { VALID_ID.matches(it) }
        val query = o.optString("query").trim().take(80).takeIf { it.isNotEmpty() && it != "null" }
        val pool = o.optJSONArray("pool")?.let { p -> List(p.length()) { p.optString(it) }.filter { VALID_ID.matches(it) }.take(8) }.orEmpty()
        if (title.isEmpty() || (id == null && query == null && pool.isEmpty())) return null
        return Entry(title, id, query, pool)
    }

    /**
     * A mood saved as a plain search becomes its hand-picked pool. Also repairs searches that an
     * old server bug saved with every accent turned into "�".
     */
    private fun upgrade(e: Entry?): Entry? {
        if (e == null || e.id != null || e.pool.isNotEmpty()) return e
        val match = OLD_MOODS[e.title] ?: e.title
        SUGGESTIONS.firstOrNull { it.title == match }?.let { return Entry(e.title, pool = it.pool) }
        if (e.query?.contains('\uFFFD') == true) return Entry(e.title, query = e.title)
        return e
    }

    fun save(context: Context, list: JSONArray) {
        val clean = JSONArray()
        for (i in 0 until minOf(list.length(), 20)) parse(list.getJSONObject(i))?.let { clean.put(it.toJson()) }
        prefs(context).edit().putString("list", clean.toString()).apply()
        version++
    }

    fun json(context: Context): JSONArray = JSONArray(saved(context).map { it.toJson() })

    fun suggestions(): JSONArray = JSONArray(SUGGESTIONS.map { it.toJson() })

    /** Plays [entry]: another playlist of its pool, from a random song, with shuffle on. Blocking. */
    fun play(context: Context, entry: Entry) {
        val id = pick(entry)
        val start = runCatching { songs(id).randomOrNull() }.getOrNull()
        MusicBridge.playPlaylist(context, id, start, shuffle = true)
    }

    private val lastPick = ConcurrentHashMap<String, String>()

    /** Every playlist behind an entry (its pool, its fixed id, or the search's top results). Blocking. */
    fun playlistsOf(entry: Entry): List<String> = when {
        entry.pool.isNotEmpty() -> entry.pool
        entry.id != null -> listOf(entry.id)
        else -> searched(entry)
    }

    /** The playlist for this press: never the one played last time, when there's a choice. */
    private fun pick(entry: Entry): String {
        val options = playlistsOf(entry)
        val last = lastPick[entry.title]
        val id = options.filter { it != last }.ifEmpty { options }.random()
        lastPick[entry.title] = id
        return id
    }

    private val found = ConcurrentHashMap<String, Pair<Long, List<String>>>()

    /** The top YouTube Music playlists for a search, kept for a week. */
    private fun searched(entry: Entry): List<String> {
        val query = entry.query ?: throw IllegalStateException("Playlist sem endereço")
        found[query]?.let { (at, ids) -> if (System.currentTimeMillis() - at < 7 * 24 * 3600_000L) return ids }
        val ids = YtMusicSearch.playlists(query, 3).map { it.id }
        if (ids.isEmpty()) throw IllegalStateException("Não achei uma playlist de ${entry.title}")
        found[query] = System.currentTimeMillis() to ids
        return ids
    }

    private val songCache = ConcurrentHashMap<String, Pair<Long, List<String>>>()

    /** The playlist's song ids (first page), kept for a day. */
    private fun songs(id: String): List<String> {
        songCache[id]?.let { (at, ids) -> if (System.currentTimeMillis() - at < 24 * 3600_000L) return ids }
        val ids = YtMusicSearch.playlistSongs(id)
        if (ids.isNotEmpty()) songCache[id] = System.currentTimeMillis() to ids
        return ids
    }

    /** Playlists for the phone's search: YouTube Music's own first, then the community's. */
    fun search(query: String): JSONArray {
        val own = runCatching { YtMusicSearch.playlists(query, 6) }.getOrDefault(emptyList())
        val community = runCatching { YtMusicSearch.playlists(query, 6, community = true) }.getOrDefault(emptyList())
        return JSONArray((own + community).distinctBy { it.id }.take(12).map {
            JSONObject().put("id", it.id).put("title", it.title).put("subtitle", it.subtitle).put("thumb", it.thumbnail)
        })
    }

    /** A public playlist's name (YouTube's oEmbed), or null. Blocking. */
    fun title(id: String): String? = runCatching {
        val url = java.net.URL("https://www.youtube.com/oembed?format=json&url=" +
            java.net.URLEncoder.encode("https://www.youtube.com/playlist?list=$id", "UTF-8"))
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 10_000
        JSONObject(conn.inputStream.use { it.readBytes().decodeToString() }).also { conn.disconnect() }.optString("title").ifEmpty { null }
    }.getOrNull()

    /** The playlist id inside a YouTube or YouTube Music link ("…?list=PL…"), or null. */
    fun idFromLink(link: String): String? =
        Regex("[?&]list=([\\w-]{10,64})").find(link)?.groupValues?.get(1)

    private val VALID_ID = Regex("[\\w-]{10,64}")

    private fun prefs(context: Context) = context.getSharedPreferences("playlists", Context.MODE_PRIVATE)
}
