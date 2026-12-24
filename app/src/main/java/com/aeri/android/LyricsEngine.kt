package com.aeri.android

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

data class LyricsResult(
    val timedLines: List<TimedLyric>,
    val plainText: String,
    val sourceLabel: String,
    val statusMessage: String,
    val isSynced: Boolean
) {
    val hasContent: Boolean get() = timedLines.isNotEmpty() || plainText.isNotBlank()

    companion object {
        val Empty = LyricsResult(
            timedLines = emptyList(),
            plainText = "",
            sourceLabel = "",
            statusMessage = "No lyrics found yet. Tap Edit to paste LRC or plain lyrics.",
            isSynced = false
        )
    }
}

/**
 * Original multi-source lyrics fetcher with persistent per-track caching,
 * smart title/artist normalization, duration-scored matching, and clean fallback:
 *   1. LRCLIB exact match (synced preferred)
 *   2. LRCLIB fuzzy search (scored by title overlap, artist match, duration proximity)
 *   3. YouTube timed captions (human-written preferred over ASR, noise stripped)
 *   4. lyrics.ovh plain lyrics fallback
 */
object LyricsEngine {
    private const val PREFS_CACHE = "auralis_lyrics_cache"
    private const val KEY_OFFSET_MAP = "lyrics_offsets_v1"
    private const val KEY_CACHE_MAP = "lyrics_entries_v1"
    private const val MAX_DISK_ENTRIES = 36

    private val memoryCache = LruTtlCache<String, LyricsResult>(
        maxEntries = 64,
        ttlMs = 12 * 60 * 60 * 1000L
    )

    private val noiseCaptionRegex = Regex(
        "(?i)^[\\[(](?:music|applause|laughter|cheering|singing|instrumental|silence|intro|outro|beats?|vocalizing|humming)[\\])]$"
    )

    fun cacheKey(trackUri: String, title: String, artist: String): String {
        val uriKey = canonicalTrackKey(trackUri)
        return "${uriKey}|${normalize(title)}|${normalize(artist)}"
    }

    fun getSavedOffsetMs(context: Context, trackUri: String): Long {
        val key = canonicalTrackKey(trackUri)
        if (key.isBlank()) return 0L
        return runCatching {
            val raw = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                .getString(KEY_OFFSET_MAP, "{}") ?: "{}"
            JSONObject(raw).optLong(key, 0L)
        }.getOrDefault(0L)
    }

    fun saveOffsetMs(context: Context, trackUri: String, offsetMs: Long) {
        val key = canonicalTrackKey(trackUri)
        if (key.isBlank()) return
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            val json = JSONObject(prefs.getString(KEY_OFFSET_MAP, "{}") ?: "{}")
            if (offsetMs == 0L) json.remove(key) else json.put(key, offsetMs.coerceIn(-15_000L, 15_000L))
            prefs.edit().putString(KEY_OFFSET_MAP, json.toString()).apply()
        }
    }

    fun clearMemoryCache() {
        memoryCache.clear()
    }

    fun invalidate(trackUri: String, title: String, artist: String) {
        memoryCache.remove(cacheKey(trackUri, title, artist))
    }

    fun saveManualLyrics(context: Context, trackUri: String, title: String, artist: String, raw: String): LyricsResult {
        val trimmed = raw.replace("\u0000", "").take(ImportValidation.MAX_LYRICS_CHARS).trim()
        val parsed = if (trimmed.contains('[')) LyricParser.parseSyncedLyrics(trimmed) else emptyList()
        val result = if (parsed.isNotEmpty()) {
            LyricsResult(
                timedLines = parsed,
                plainText = "",
                sourceLabel = "Custom · LRC",
                statusMessage = "Custom synced lyrics saved",
                isSynced = true
            )
        } else if (trimmed.isNotBlank()) {
            LyricsResult(
                timedLines = emptyList(),
                plainText = trimmed,
                sourceLabel = "Custom · Text",
                statusMessage = "Custom lyrics saved",
                isSynced = false
            )
        } else {
            LyricsResult.Empty
        }
        val key = cacheKey(trackUri, title, artist)
        if (result.hasContent) {
            memoryCache.put(key, result)
            persistToDisk(context, key, result)
        } else {
            memoryCache.remove(key)
        }
        return result
    }

    suspend fun fetch(
        context: Context,
        title: String,
        artist: String,
        durationSeconds: Long,
        trackUri: String = "",
        forceRefresh: Boolean = false
    ): LyricsResult = withContext(Dispatchers.IO) {
        val key = cacheKey(trackUri, title, artist)
        if (!forceRefresh) {
            memoryCache.get(key)?.let { return@withContext it }
            readFromDisk(context, key)?.let {
                memoryCache.put(key, it)
                return@withContext it
            }
        }

        val cleanTitle = cleanTitle(title)
        val cleanArtist = cleanArtist(artist)
        val primaryArtist = cleanArtist
            .substringBefore(",")
            .substringBefore(" & ")
            .substringBefore(" x ")
            .substringBefore(" X ")
            .trim()

        val dashParts = cleanTitle.split(Regex("\\s+[-–—|]\\s+"), limit = 2)
        val altArtistFromTitle = if (dashParts.size == 2) this@LyricsEngine.cleanArtist(dashParts[0]) else ""
        val altTitleFromTitle = if (dashParts.size == 2) this@LyricsEngine.cleanTitle(dashParts[1]) else ""
        val flippedArtistFromTitle = if (dashParts.size == 2) this@LyricsEngine.cleanArtist(dashParts[1]) else ""
        val flippedTitleFromTitle = if (dashParts.size == 2) this@LyricsEngine.cleanTitle(dashParts[0]) else ""

        val titleCandidates = linkedSetOf(
            cleanTitle,
            altTitleFromTitle,
            flippedTitleFromTitle,
            title.trim()
        ).filter { it.isNotBlank() }

        val artistCandidates = linkedSetOf(
            cleanArtist,
            primaryArtist,
            altArtistFromTitle,
            flippedArtistFromTitle,
            artist.trim()
        ).filter { it.isNotBlank() }

        val lrclibBase = "https://lrclib.net/api"

        // 1) LRCLIB exact match (fast path, duration-matched first)
        for (cTitle in titleCandidates.take(3)) {
            for (cArtist in artistCandidates.take(3)) {
                if (durationSeconds > 0L) {
                    val url = "$lrclibBase/get?track_name=${enc(cTitle)}&artist_name=${enc(cArtist)}&duration=$durationSeconds"
                    val body = requestText(url)
                    if (body != null) {
                        val parsed = runCatching { fromLrcLibRecord(JSONObject(body)) }.getOrNull()
                        if (parsed != null && parsed.isSynced) {
                            return@withContext storeAndReturn(context, key, parsed)
                        }
                    }
                }
            }
        }

        // 2) LRCLIB fuzzy search with strict title/artist/duration scoring
        var bestPlainFallback: LyricsResult? = null
        val queries = linkedSetOf(
            listOf(cleanTitle, primaryArtist).filter { it.isNotBlank() }.joinToString(" "),
            listOf(altTitleFromTitle, altArtistFromTitle).filter { it.isNotBlank() }.joinToString(" "),
            listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" "),
            altTitleFromTitle,
            cleanTitle,
            title.trim()
        ).filter { it.isNotBlank() }

        val wantedTitles = titleCandidates.map(::normalize).filter { it.isNotBlank() }
        val wantedArtists = artistCandidates.map(::normalize).filter { it.isNotBlank() }

        for (q in queries.take(4)) {
            val body = requestText("$lrclibBase/search?q=${enc(q)}") ?: continue
            val records = runCatching { JSONArray(body) }.getOrNull() ?: continue
            val scored = (0 until records.length())
                .mapNotNull { records.optJSONObject(it) }
                .mapNotNull { record ->
                    val rTitle = normalize(record.optString("trackName", record.optString("name")))
                    val rArtist = normalize(record.optString("artistName"))
                    val hasSynced = cleanJsonText(record, "syncedLyrics") != null
                    val hasPlain = cleanJsonText(record, "plainLyrics") != null
                    if (!hasSynced && !hasPlain) return@mapNotNull null

                    val exactTitle = wantedTitles.any { it == rTitle }
                    val containsTitle = wantedTitles.any { w -> w.length >= 3 && (rTitle.contains(w) || w.contains(rTitle)) }
                    val overlap = wantedTitles.maxOfOrNull { w ->
                        val wt = w.split(" ").filter { it.length > 1 }.toSet()
                        val rt = rTitle.split(" ").toSet()
                        if (wt.isEmpty()) 0.0 else wt.intersect(rt).size.toDouble() / wt.size.toDouble()
                    } ?: 0.0

                    if (!exactTitle && !containsTitle && overlap < 0.5) return@mapNotNull null

                    val artistScore = when {
                        wantedArtists.isEmpty() -> 0.5
                        wantedArtists.any { it == rArtist } -> 2.0
                        wantedArtists.any { w -> w.length >= 3 && (rArtist.contains(w) || w.contains(rArtist)) } -> 1.4
                        wantedArtists.any { w -> w.split(" ").any { tok -> tok.length > 2 && rArtist.contains(tok) } } -> 0.8
                        else -> -0.6
                    }

                    val rDuration = record.optDouble("duration", -1.0)
                    val durationDiff = if (durationSeconds > 0L && rDuration > 0.0) abs(rDuration - durationSeconds) else -1.0
                    val durationScore = when {
                        durationDiff < 0.0 -> 0.0
                        durationDiff <= 3.0 -> 2.0
                        durationDiff <= 8.0 -> 1.2
                        durationDiff <= 20.0 -> 0.4
                        durationDiff <= 45.0 -> -0.8
                        else -> -2.2
                    }

                    val total = (if (exactTitle) 3.5 else if (containsTitle) 2.5 else overlap * 2.0) +
                        artistScore +
                        durationScore +
                        (if (hasSynced) 1.6 else 0.0)

                    record to total
                }
                .sortedByDescending { it.second }

            val top = scored.firstOrNull()
            if (top != null && top.second >= 2.2) {
                val candidate = fromLrcLibRecord(top.first)
                if (candidate != null) {
                    if (candidate.isSynced) {
                        return@withContext storeAndReturn(context, key, candidate)
                    } else if (bestPlainFallback == null) {
                        bestPlainFallback = candidate
                    }
                }
            }
        }

        // 3) LRCLIB exact without duration (if no synced match found above)
        for (cTitle in titleCandidates.take(2)) {
            for (cArtist in artistCandidates.take(2)) {
                val body = requestText("$lrclibBase/get?track_name=${enc(cTitle)}&artist_name=${enc(cArtist)}") ?: continue
                val parsed = runCatching { fromLrcLibRecord(JSONObject(body)) }.getOrNull()
                if (parsed != null) {
                    if (parsed.isSynced) return@withContext storeAndReturn(context, key, parsed)
                    if (bestPlainFallback == null) bestPlainFallback = parsed
                }
            }
        }

        // 4) YouTube timed captions (great for live sessions, remixes, indie/regional songs)
        if (trackUri.isNotBlank()) {
            fetchYouTubeCaptions(trackUri)?.let {
                return@withContext storeAndReturn(context, key, it)
            }
        }

        // 5) Return best plain LRCLIB lyrics if we had one
        bestPlainFallback?.let {
            return@withContext storeAndReturn(context, key, it)
        }

        // 6) Final fallback: lyrics.ovh plain text
        fetchLyricsOvh(artistCandidates, titleCandidates)?.let {
            return@withContext storeAndReturn(context, key, it)
        }

        val miss = LyricsResult.Empty
        memoryCache.put(key, miss, customTtlMs = 4 * 60 * 1000L)
        miss
    }

    private fun storeAndReturn(context: Context, key: String, result: LyricsResult): LyricsResult {
        memoryCache.put(key, result)
        persistToDisk(context, key, result)
        return result
    }

    private fun fromLrcLibRecord(json: JSONObject): LyricsResult? {
        val syncedRaw = cleanJsonText(json, "syncedLyrics")
        if (syncedRaw != null) {
            val parsed = LyricParser.parseSyncedLyrics(syncedRaw)
            if (parsed.isNotEmpty()) {
                return LyricsResult(
                    timedLines = parsed,
                    plainText = "",
                    sourceLabel = "LRCLIB · Synced",
                    statusMessage = "Synced lyrics · LRCLIB",
                    isSynced = true
                )
            }
        }
        val plainRaw = cleanJsonText(json, "plainLyrics")
        if (plainRaw != null) {
            return LyricsResult(
                timedLines = emptyList(),
                plainText = plainRaw.replace("\r\n", "\n").trim(),
                sourceLabel = "LRCLIB · Plain",
                statusMessage = "Lyrics · LRCLIB",
                isSynced = false
            )
        }
        return null
    }

    private fun fetchYouTubeCaptions(trackUri: String): LyricsResult? {
        val videoId = extractYouTubeVideoId(trackUri) ?: return null
        val html = requestText("https://www.youtube.com/watch?v=$videoId") ?: return null
        val match = Regex("\"captionTracks\":(\\[.*?\\])(?:,\"audioTracks\"|,\"translationLanguages\"|})", RegexOption.DOT_MATCHES_ALL)
            .find(html) ?: return null
        val tracks = runCatching { JSONArray(match.groupValues[1]) }.getOrNull() ?: return null
        if (tracks.length() == 0) return null

        val preferredLang = Locale.getDefault().language.lowercase(Locale.ROOT)
        val bestTrack = (0 until tracks.length())
            .mapNotNull { tracks.optJSONObject(it) }
            .maxByOrNull { obj ->
                val lang = obj.optString("languageCode").lowercase(Locale.ROOT)
                val kind = obj.optString("kind").lowercase(Locale.ROOT)
                var score = 0
                if (lang.startsWith(preferredLang)) score += 3
                if (lang.startsWith("en")) score += 4
                if (lang.startsWith("hi")) score += 3
                if (kind != "asr") score += 4 // human-written captions strongly preferred
                score
            } ?: return null

        val baseUrl = bestTrack.optString("baseUrl").replace("\\u0026", "&").replace("&amp;", "&")
        if (!baseUrl.startsWith("https://")) return null

        val jsonUrl = if (baseUrl.contains("fmt=")) {
            baseUrl.replace(Regex("fmt=[^&]+"), "fmt=json3")
        } else {
            "$baseUrl&fmt=json3"
        }
        val body = requestText(jsonUrl) ?: return null
        val events = runCatching { JSONObject(body).optJSONArray("events") }.getOrNull() ?: return null
        val lines = buildList<TimedLyric> {
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val startMs = ev.optLong("tStartMs", -1L)
                if (startMs < 0L) continue
                val segs = ev.optJSONArray("segs") ?: continue
                val line = buildString {
                    for (j in 0 until segs.length()) {
                        append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
                    }
                }
                    .replace('\n', ' ')
                    .replace("♪", "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (line.isBlank() || noiseCaptionRegex.matches(line)) continue
                if (lastOrNull()?.text.equals(line, ignoreCase = true)) continue
                add(TimedLyric(startMs, line))
            }
        }
        if (lines.size < 4) return null
        return LyricsResult(
            timedLines = lines,
            plainText = "",
            sourceLabel = "YouTube · Captions",
            statusMessage = "Synced captions · YouTube",
            isSynced = true
        )
    }

    private fun fetchLyricsOvh(artists: List<String>, titles: List<String>): LyricsResult? {
        fun encPath(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        for (a in artists.take(2)) {
            for (t in titles.take(2)) {
                if (a.isBlank() || t.isBlank()) continue
                val body = requestText("https://api.lyrics.ovh/v1/${encPath(a)}/${encPath(t)}") ?: continue
                val text = runCatching { JSONObject(body).optString("lyrics") }.getOrNull()
                    ?.replace("\r\n", "\n")
                    ?.trim()
                if (!text.isNullOrBlank()) {
                    return LyricsResult(
                        timedLines = emptyList(),
                        plainText = text,
                        sourceLabel = "lyrics.ovh · Plain",
                        statusMessage = "Lyrics · lyrics.ovh",
                        isSynced = false
                    )
                }
            }
        }
        return null
    }

    private fun requestText(url: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 7_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Auralis/0.3.4 (https://github.com/vansh12125/Auralis-Android)")
                setRequestProperty("Accept", "*/*")
            }
            if (connection.responseCode !in 200..299) null
            else connection.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun persistToDisk(context: Context, key: String, result: LyricsResult) {
        if (!result.hasContent) return
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            val root = runCatching {
                JSONObject(prefs.getString(KEY_CACHE_MAP, "{}") ?: "{}")
            }.getOrDefault(JSONObject())

            val linesArr = JSONArray()
            result.timedLines.forEach { line ->
                linesArr.put(JSONObject().put("t", line.timeMs).put("s", line.text))
            }
            val entry = JSONObject()
                .put("timed", linesArr)
                .put("plain", result.plainText)
                .put("source", result.sourceLabel)
                .put("status", result.statusMessage)
                .put("synced", result.isSynced)
                .put("ts", System.currentTimeMillis())

            root.put(key, entry)
            // Trim oldest entries beyond MAX_DISK_ENTRIES
            if (root.length() > MAX_DISK_ENTRIES) {
                val keys = buildList {
                    val it = root.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        add(k to (root.optJSONObject(k)?.optLong("ts", 0L) ?: 0L))
                    }
                }.sortedBy { it.second }
                keys.take(root.length() - MAX_DISK_ENTRIES).forEach { root.remove(it.first) }
            }
            prefs.edit().putString(KEY_CACHE_MAP, root.toString()).apply()
        }
    }

    private fun readFromDisk(context: Context, key: String): LyricsResult? = runCatching {
        val prefs = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
        val root = JSONObject(prefs.getString(KEY_CACHE_MAP, "{}") ?: "{}")
        val entry = root.optJSONObject(key) ?: return null
        val arr = entry.optJSONArray("timed") ?: JSONArray()
        val timed = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("s")
                if (text.isNotBlank()) add(TimedLyric(obj.optLong("t", 0L), text))
            }
        }
        val plain = entry.optString("plain")
        if (timed.isEmpty() && plain.isBlank()) return null
        LyricsResult(
            timedLines = timed,
            plainText = plain,
            sourceLabel = entry.optString("source", "Cached"),
            statusMessage = entry.optString("status", "Cached lyrics"),
            isSynced = entry.optBoolean("synced", timed.isNotEmpty())
        )
    }.getOrNull()

    private fun cleanJsonText(json: JSONObject, key: String): String? =
        json.optString(key).takeIf { it.isNotBlank() && it != "null" && it != "undefined" }

    private fun cleanTitle(raw: String): String = raw
        .replace(Regex("(?i)\\s*\\((?:from|official|lyrics?|audio|video|visualizer|hd|4k|8k|remaster(?:ed)?|live|slowed|reverb|sped up|feat\\.?|ft\\.?|music video|full song)[^)]*\\)"), "")
        .replace(Regex("(?i)\\s*\\[(?:official|lyrics?|audio|video|visualizer|hd|4k|8k|remaster(?:ed)?|live|full song|music video|lyric video)[^]]*]"), "")
        .replace(Regex("(?i)\\s*[-–—|]\\s*(?:official\\s+)?(?:music\\s+)?(?:video|lyrics?|audio|visualizer|full\\s+(?:song|video)|hd|4k|8k).*$"), "")
        .replace(Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|prod\\.?)\\s+.*$"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun cleanArtist(raw: String): String = raw
        .substringBefore(" • ")
        .substringBefore(" | ")
        .replace(Regex("(?i)\\s*-\\s*topic$"), "")
        .replace(Regex("(?i)\\s*vevo$"), "")
        .replace(Regex("(?i)\\s*official$"), "")
        .replace(Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|with)\\s+.*$"), "")
        .trim()

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun extractYouTubeVideoId(trackUri: String): String? {
        val raw = when {
            trackUri.startsWith("youtube:") -> trackUri.removePrefix("youtube:")
            trackUri.startsWith("online:0:") -> trackUri.removePrefix("online:0:")
            else -> trackUri
        }
        val patterns = listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("/embed/([A-Za-z0-9_-]{11})")
        )
        for (p in patterns) {
            p.find(raw)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }
}
