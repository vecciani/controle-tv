package com.controletv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Music videos for the "Clipes" tab (TV home and phone): one row per playlist of the home,
 * with the official clips found in its YouTube Music playlists, shuffled. They open in
 * SmartTube like any YouTube video.
 */
object MusicClips {
    private const val PER_ROW = 20
    private const val MAX_ROWS = 12

    private val clipCache = ConcurrentHashMap<String, Pair<Long, List<YtMusicSearch.Song>>>()

    /** (playlist title, clips as YouTube video JSON) for every playlist of the home. Blocking. */
    fun rows(context: Context): List<Pair<String, List<JSONObject>>> =
        MusicPlaylists.saved(context).take(MAX_ROWS).mapNotNull { entry ->
            val clips = runCatching { MusicPlaylists.playlistsOf(entry) }.getOrDefault(emptyList())
                .flatMap { id -> runCatching { clipsOf(id) }.getOrDefault(emptyList()) }
                .distinctBy { it.videoId }
                .shuffled()
                .take(PER_ROW)
            if (clips.isEmpty()) null else entry.title to clips.map { video(it) }
        }

    fun json(context: Context): JSONArray = JSONArray(rows(context).map { (title, videos) ->
        JSONObject().put("title", title).put("videos", JSONArray(videos))
    })

    /** A playlist's clips, kept for 12 hours. */
    private fun clipsOf(playlistId: String): List<YtMusicSearch.Song> {
        clipCache[playlistId]?.let { (at, list) -> if (System.currentTimeMillis() - at < 12 * 3600_000L) return list }
        val list = YtMusicSearch.playlistClips(playlistId)
        clipCache[playlistId] = System.currentTimeMillis() to list
        return list
    }

    /** The same shape as [YouTube.Video.toJson], so the TV and the phone show it like any video. */
    private fun video(s: YtMusicSearch.Song): JSONObject {
        // "artist • 4:04" (see YtMusicSearch.playlistClips)
        val artist = s.subtitle.substringBefore(" • ").trim()
        val length = s.subtitle.substringAfter(" • ", "").trim().takeIf { Regex("\\d+:\\d{2}(:\\d{2})?").matches(it) }
        return JSONObject()
            .put("yt", true)
            .put("clip", true)
            .put("id", s.videoId)
            .put("name", s.title)
            .put("channel", artist)
            .put("length", length)
            .put("thumb", "https://i.ytimg.com/vi/${s.videoId}/hq720.jpg")
            .put("thumbSmall", "https://i.ytimg.com/vi/${s.videoId}/mqdefault.jpg")
            .put("backdrop", "https://i.ytimg.com/vi/${s.videoId}/maxresdefault.jpg")
    }
}
