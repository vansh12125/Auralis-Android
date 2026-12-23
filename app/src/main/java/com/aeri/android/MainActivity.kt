package com.aeri.android

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.text.Html
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn as AndroidxOptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

private const val PREFS_NAME = "aeri_player"
private const val KEY_LOCAL_TRACKS = "local_tracks"
private const val KEY_DOWNLOADS = "downloads"
private const val KEY_FAVORITES = "favorites"
private const val HOME_CACHE_TTL_MS = 15 * 60 * 1000L

private val artworkAccentCache = LruTtlCache<String, Color>(
    maxEntries = 48,
    ttlMs = 60 * 60 * 1000L
)

private fun lyricText(json: JSONObject, key: String): String? =
    json.optString(key).takeIf { it.isNotBlank() && it != "null" && it != "undefined" }

private fun lyricsFromRecord(json: JSONObject): Pair<List<TimedLyric>, String>? {
    val synced = lyricText(json, "syncedLyrics")
    if (synced != null) {
        val parsed = LyricParser.parseSyncedLyrics(synced)
        if (parsed.isNotEmpty()) return parsed to "Synced lyrics · LRCLIB"
    }
    val plain = lyricText(json, "plainLyrics")
    if (plain != null) return emptyList<TimedLyric>() to "PLAIN:$plain"
    return null
}

private fun cleanLyricsTitle(raw: String): String = raw
    .replace(Regex("(?i)\\s*\\((?:from|official|lyrics?|audio|video|visualizer|hd|4k|remaster(?:ed)?|live|slowed|reverb|sped up|feat\\.?|ft\\.?)[^)]*\\)"), "")
    .replace(Regex("(?i)\\s*\\[(?:official|lyrics?|audio|video|visualizer|hd|4k|remaster(?:ed)?|live|full song|music video)[^]]*]"), "")
    .replace(Regex("(?i)\\s*[-–|]\\s*(?:official\\s+)?(?:music\\s+)?(?:video|lyrics?|audio|visualizer|full\\s+song|hd|4k).*$"), "")
    .replace(Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|prod\\.?)\\s+.*$"), "")
    .trim()

private fun cleanLyricsArtist(raw: String): String = raw
    .substringBefore(" • ")
    .substringBefore(" | ")
    .replace(Regex("(?i)\\s*-\\s*topic$"), "")
    .replace(Regex("(?i)\\s*vevo$"), "")
    .replace(Regex("(?i)\\s*official$"), "")
    .replace(Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|with)\\s+.*$"), "")
    .trim()

private val lyricsCache = LruTtlCache<String, Pair<List<TimedLyric>, String>>(
    maxEntries = 48,
    ttlMs = 6 * 60 * 60 * 1000L
)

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
    for (pattern in patterns) {
        pattern.find(raw)?.groupValues?.getOrNull(1)?.let { return it }
    }
    return null
}

private suspend fun fetchYouTubeSubtitleLyrics(
    trackUri: String,
    requestText: suspend (String) -> String?
): Pair<List<TimedLyric>, String>? = withContext(Dispatchers.IO) {
    val videoId = extractYouTubeVideoId(trackUri) ?: return@withContext null
    val watchHtml = requestText("https://www.youtube.com/watch?v=$videoId") ?: return@withContext null

    // Extract captionTracks JSON array from ytInitialPlayerResponse embedded in the watch page.
    val match = Regex("\"captionTracks\":(\\[.*?\\])(?:,\"audioTracks\"|,\"translationLanguages\"|})", RegexOption.DOT_MATCHES_ALL)
        .find(watchHtml) ?: return@withContext null
    val tracks = runCatching { JSONArray(match.groupValues[1]) }.getOrNull() ?: return@withContext null
    if (tracks.length() == 0) return@withContext null

    val candidates = (0 until tracks.length()).mapNotNull { tracks.optJSONObject(it) }
    val preferred = candidates.sortedByDescending { obj ->
        val lang = obj.optString("languageCode").lowercase(Locale.ROOT)
        val kind = obj.optString("kind").lowercase(Locale.ROOT)
        var score = 0
        if (lang.startsWith("en")) score += 4
        if (lang.startsWith("hi")) score += 3
        if (kind != "asr") score += 2 // prefer human-written captions over auto-generated
        score
    }.firstOrNull() ?: return@withContext null

    val baseUrl = preferred.optString("baseUrl").replace("\\u0026", "&").replace("&amp;", "&")
    if (!baseUrl.startsWith("https://")) return@withContext null

    val jsonUrl = if (baseUrl.contains("fmt=")) {
        baseUrl.replace(Regex("fmt=[^&]+"), "fmt=json3")
    } else {
        "$baseUrl&fmt=json3"
    }
    val jsonBody = requestText(jsonUrl) ?: return@withContext null
    val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return@withContext null
    val events = root.optJSONArray("events") ?: return@withContext null

    val noiseRegex = Regex("(?i)^[\\[(](?:music|applause|laughter|cheering|singing|instrumental|silence|intro|outro|beats?)[\\])]$")
    val parsed = buildList<TimedLyric> {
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
                .replace(Regex("\\s+"), " ")
                .replace("♪", "")
                .trim()
            if (line.isBlank() || noiseRegex.matches(line)) continue
            if (lastOrNull()?.text == line) continue
            add(TimedLyric(startMs, line))
        }
    }
    if (parsed.size < 3) return@withContext null
    parsed to "Synced subtitles · YouTube"
}

private suspend fun fetchLyricsOvh(
    artistCandidates: List<String>,
    titleCandidates: List<String>,
    requestJson: suspend (String) -> String?
): Pair<List<TimedLyric>, String>? = withContext(Dispatchers.IO) {
    fun encPath(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    for (artist in artistCandidates.take(2)) {
        for (title in titleCandidates.take(2)) {
            if (artist.isBlank() || title.isBlank()) continue
            val body = requestJson("https://api.lyrics.ovh/v1/${encPath(artist)}/${encPath(title)}") ?: continue
            val text = runCatching { JSONObject(body).optString("lyrics") }.getOrNull()
                ?.replace("\r\n", "\n")
                ?.trim()
            if (!text.isNullOrBlank()) {
                return@withContext emptyList<TimedLyric>() to "PLAIN:SOURCE=lyrics.ovh\n$text"
            }
        }
    }
    null
}

private suspend fun fetchTrackLyrics(
    title: String,
    artist: String,
    durationSeconds: Long,
    trackUri: String = ""
): Pair<List<TimedLyric>, String> = withContext(Dispatchers.IO) {
    val cacheKey = "${canonicalTrackKey(trackUri)}|${title.lowercase(Locale.ROOT)}|${artist.lowercase(Locale.ROOT)}"
    lyricsCache.get(cacheKey)?.let { return@withContext it }

    val cleanTitle = cleanLyricsTitle(title)
    val cleanArtist = cleanLyricsArtist(artist)
    val primaryArtist = cleanArtist
        .substringBefore(",")
        .substringBefore(" & ")
        .substringBefore(" x ")
        .substringBefore(" X ")
        .trim()

    // Many YouTube music tracks store "Artist - Song Title" inside the title field.
    val dashParts = cleanTitle.split(Regex("\\s+[-–—]\\s+"), limit = 2)
    val altArtistFromTitle = if (dashParts.size == 2) cleanLyricsArtist(dashParts[0]) else ""
    val altTitleFromTitle = if (dashParts.size == 2) cleanLyricsTitle(dashParts[1]) else ""

    val base = "https://lrclib.net/api"
    val clientAgent = "Auralis/0.3.4 (https://github.com/vansh12125/Auralis-Android)"

    suspend fun requestText(url: String): String? = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 7_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", clientAgent)
            setRequestProperty("Accept", "*/*")
        }
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            connection.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
    val titleCandidates = linkedSetOf(cleanTitle, altTitleFromTitle, title.trim()).filter { it.isNotBlank() }
    val artistCandidates = linkedSetOf(cleanArtist, primaryArtist, altArtistFromTitle, artist.trim()).filter { it.isNotBlank() }

    // 1) Primary source: LRCLIB exact match
    for (candidateTitle in titleCandidates.take(3)) {
        for (candidateArtist in artistCandidates.take(3)) {
            if (durationSeconds > 0L) {
                val exact = requestText("$base/get?track_name=${enc(candidateTitle)}&artist_name=${enc(candidateArtist)}&duration=$durationSeconds")
                if (exact != null) runCatching { lyricsFromRecord(JSONObject(exact)) }.getOrNull()?.let {
                    lyricsCache.put(cacheKey, it)
                    return@withContext it
                }
            }
            val withoutDuration = requestText("$base/get?track_name=${enc(candidateTitle)}&artist_name=${enc(candidateArtist)}")
            if (withoutDuration != null) runCatching { lyricsFromRecord(JSONObject(withoutDuration)) }.getOrNull()?.let {
                lyricsCache.put(cacheKey, it)
                return@withContext it
            }
        }
    }

    // 2) Secondary source: LRCLIB fuzzy search (prefers synced lyrics)
    val queries = linkedSetOf(
        listOf(cleanTitle, primaryArtist).filter { it.isNotBlank() }.joinToString(" "),
        listOf(altTitleFromTitle, altArtistFromTitle).filter { it.isNotBlank() }.joinToString(" "),
        listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" "),
        altTitleFromTitle,
        cleanTitle,
        title.trim()
    ).filter { it.isNotBlank() }

    fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    val wantedTitles = titleCandidates.map(::normalize).filter { it.isNotBlank() }
    val wantedArtists = artistCandidates.map(::normalize).filter { it.isNotBlank() }
    for (query in queries) {
        val body = requestText("$base/search?q=${enc(query)}") ?: continue
        val records = runCatching { JSONArray(body) }.getOrNull() ?: continue
        val candidates = (0 until records.length()).mapNotNull { records.optJSONObject(it) }
            .mapNotNull { record ->
                val recordTitle = normalize(record.optString("trackName", record.optString("name")))
                val recordArtist = normalize(record.optString("artistName"))
                val hasSynced = lyricText(record, "syncedLyrics") != null
                val titleMatch = wantedTitles.any { wanted ->
                    recordTitle == wanted || (wanted.isNotBlank() && (recordTitle.contains(wanted) || wanted.contains(recordTitle)))
                }
                val bestOverlap = wantedTitles.maxOfOrNull { wanted ->
                    val titleTokens = wanted.split(" ").filter { it.length > 1 }.toSet()
                    val recordTokens = recordTitle.split(" ").toSet()
                    if (titleTokens.isEmpty()) 0.0 else titleTokens.intersect(recordTokens).size.toDouble() / titleTokens.size
                } ?: 0.0
                val artistMatch = wantedArtists.isEmpty() || wantedArtists.any { wanted ->
                    recordArtist.contains(wanted) || wanted.contains(recordArtist) ||
                        wanted.split(" ").any { it.length > 2 && it in recordArtist }
                }
                val duration = record.optDouble("duration", -1.0)
                val durationPenalty = if (durationSeconds > 0L && duration > 0) kotlin.math.abs(duration - durationSeconds) / 90.0 else 0.0
                val syncedBonus = if (hasSynced) 0.75 else 0.0
                val score = (if (titleMatch) 3.0 else bestOverlap * 2.2) +
                    (if (artistMatch) 1.5 else 0.0) +
                    syncedBonus - durationPenalty
                if (bestOverlap >= 0.45 || titleMatch) record to score else null
            }.sortedByDescending { it.second }
        for (entry in candidates.take(3)) {
            val result = lyricsFromRecord(entry.first)
            if (result != null) {
                lyricsCache.put(cacheKey, result)
                return@withContext result
            }
        }
    }

    // 3) Third source: YouTube timed subtitles / captions (great for remixes, live, indie tracks)
    if (trackUri.isNotBlank()) {
        fetchYouTubeSubtitleLyrics(trackUri) { url -> requestText(url) }?.let {
            lyricsCache.put(cacheKey, it)
            return@withContext it
        }
    }

    // 4) Fourth source: lyrics.ovh public plain-lyrics API
    fetchLyricsOvh(artistCandidates, titleCandidates) { url -> requestText(url) }?.let {
        lyricsCache.put(cacheKey, it)
        return@withContext it
    }

    val fallback = emptyList<TimedLyric>() to "No lyrics or subtitles found yet. Tap Edit to paste LRC or plain lyrics."
    lyricsCache.put(cacheKey, fallback, customTtlMs = 5 * 60 * 1000L)
    fallback
}

private suspend fun extractArtworkAccent(imageUrl: String): Color? = withContext(Dispatchers.IO) {
    if (imageUrl.isBlank()) return@withContext null
    artworkAccentCache.get(imageUrl)?.let { return@withContext it }
    runCatching {
        val connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 7_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Auralis/0.3.4")
        }
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            val options = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bitmap = connection.inputStream.use { BitmapFactory.decodeStream(it, null, options) }
                ?: return@withContext null
            try {
                val palette = Palette.from(bitmap).maximumColorCount(12).clearFilters().generate()
                val rgb = palette.vibrantSwatch?.rgb
                    ?: palette.mutedSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                rgb?.let { Color(it) }?.also { artworkAccentCache.put(imageUrl, it) }
            } finally {
                bitmap.recycle()
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}

// Unified dark-only obsidian palette (light mode and multi-theme switcher removed).
private val AuralisBg = Color(0xFF0D0E12)
private val AuralisNavBg = Color(0xFF101218)
private val AuralisSurface = Color(0xFF161820)
private val AuralisSurfaceElevated = Color(0xFF1E212B)
private val AuralisTextPrimary = Color(0xFFF5F6FA)
private val AuralisTextSecondary = Color(0xFF989DB0)
private val AuralisDefaultAccent = Color(0xFFA992FF)
private val AuralisHairline = Color.White.copy(alpha = 0.06f)

private data class DownloadRecord(
    val id: Long,
    val fileName: String,
    val title: String,
    val artist: String,
    val pageUrl: String,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val status: Int = DownloadManager.STATUS_PENDING,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L
)

class MainActivity : ComponentActivity() {
    companion object {
        val openPlayerRequests = MutableStateFlow(0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Enforce dark obsidian system bars with crisp light icons across Android versions.
        runCatching {
            window.statusBarColor = 0xFF0D0E12.toInt()
            window.navigationBarColor = 0xFF101218.toInt()
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.isAppearanceLightStatusBars = false
            insetsController.isAppearanceLightNavigationBars = false
        }
        if (intent.getBooleanExtra("open_player", false)) openPlayerRequests.value++
        setContent { AeriApp() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_player", false)) openPlayerRequests.value++
    }
}

private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

private fun readLocalTracks(context: Context): List<AeriTrack> {
    val raw = prefs(context).getString(KEY_LOCAL_TRACKS, "[]") ?: "[]"
    return runCatching {
        val json = JSONArray(raw)
        buildList {
            for (index in 0 until json.length()) {
                val item = json.optJSONObject(index) ?: continue
                val uri = item.optString("uri")
                if (uri.isNotBlank()) add(
                    AeriTrack(
                        title = item.optString("title", "Audio"),
                        artist = "On this device",
                        uri = uri,
                        sourceLabel = "On this device"
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

private fun saveLocalTracks(context: Context, tracks: List<AeriTrack>) {
    val json = JSONArray()
    tracks.forEach { track ->
        json.put(JSONObject().put("title", track.title).put("uri", track.uri))
    }
    prefs(context).edit().putString(KEY_LOCAL_TRACKS, json.toString()).apply()
}

private fun readFavoriteTracks(context: Context): List<AeriTrack> {
    val raw = prefs(context).getString(KEY_FAVORITES, "[]") ?: "[]"
    return runCatching {
        val json = JSONArray(raw)
        buildList {
            for (index in 0 until json.length()) {
                val item = json.optJSONObject(index) ?: continue
                val uri = item.optString("uri")
                if (uri.isBlank()) continue
                add(
                    AeriTrack(
                        title = item.optString("title", "Audio"),
                        artist = item.optString("artist", "Unknown artist"),
                        uri = uri,
                        thumbnailUrl = item.optString("thumbnailUrl"),
                        durationSeconds = item.optLong("durationSeconds", 0L),
                        viewCount = item.optLong("viewCount", -1L),
                        likeCount = item.optLong("likeCount", -1L),
                        uploadDate = item.optString("uploadDate"),
                        description = item.optString("description"),
                        uploaderUrl = item.optString("uploaderUrl"),
                        uploaderVerified = item.optBoolean("uploaderVerified", false),
                        sourceLabel = item.optString("sourceLabel", "YouTube")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

private fun saveFavoriteTracks(context: Context, tracks: List<AeriTrack>) {
    val json = JSONArray()
    tracks.forEach { track ->
        json.put(
            JSONObject()
                .put("title", track.title)
                .put("artist", track.artist)
                .put("uri", track.uri)
                .put("thumbnailUrl", track.thumbnailUrl)
                .put("durationSeconds", track.durationSeconds)
                .put("viewCount", track.viewCount)
                .put("likeCount", track.likeCount)
                .put("uploadDate", track.uploadDate)
                .put("description", track.description)
                .put("uploaderUrl", track.uploaderUrl)
                .put("uploaderVerified", track.uploaderVerified)
                .put("sourceLabel", track.sourceLabel)
        )
    }
    prefs(context).edit().putString(KEY_FAVORITES, json.toString()).apply()
    FavoritesCache.update(tracks.map { it.uri })
}

private fun queryDownload(context: Context, id: Long): Triple<Int, Long, Long> {
    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    val cursor = manager.query(DownloadManager.Query().setFilterById(id)) ?: return Triple(-1, 0L, -1L)
    cursor.use {
        if (!it.moveToFirst()) return Triple(-1, 0L, -1L)
        val statusIdx = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
        val dlIdx = it.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
        val totalIdx = it.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
        val status = if (statusIdx >= 0) it.getInt(statusIdx) else -1
        val downloaded = if (dlIdx >= 0) it.getLong(dlIdx) else 0L
        val total = if (totalIdx >= 0) it.getLong(totalIdx) else -1L
        return Triple(status, downloaded, total)
    }
}

private fun loadDownloadRecords(context: Context): List<DownloadRecord> {
    val raw = prefs(context).getString(KEY_DOWNLOADS, "[]") ?: "[]"
    return runCatching {
        val json = JSONArray(raw)
        buildList {
            for (index in 0 until json.length()) {
                val item = json.optJSONObject(index) ?: continue
                val id = item.optLong("id", -1L)
                if (id <= 0L) continue
                val state = queryDownload(context, id)
                add(
                    DownloadRecord(
                        id = id,
                        fileName = item.optString("fileName"),
                        title = item.optString("title", "Audio"),
                        artist = item.optString("artist", "Unknown artist"),
                        pageUrl = item.optString("pageUrl"),
                        thumbnailUrl = item.optString("thumbnailUrl"),
                        durationSeconds = item.optLong("durationSeconds", 0L),
                        status = state.first,
                        downloadedBytes = state.second,
                        totalBytes = state.third
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

private fun saveDownloadRecords(context: Context, records: List<DownloadRecord>) {
    val json = JSONArray()
    records.forEach { item ->
        json.put(
            JSONObject()
                .put("id", item.id)
                .put("fileName", item.fileName)
                .put("title", item.title)
                .put("artist", item.artist)
                .put("pageUrl", item.pageUrl)
                .put("thumbnailUrl", item.thumbnailUrl)
                .put("durationSeconds", item.durationSeconds)
        )
    }
    prefs(context).edit().putString(KEY_DOWNLOADS, json.toString()).apply()
}

private fun enqueueAudioDownload(context: Context, track: AeriTrack): DownloadRecord {
    require(track.streamUrl.startsWith("https://") || track.streamUrl.startsWith("http://")) {
        "This track does not have a resolved audio URL yet."
    }
    val safeName = track.title.lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
        .take(48)
        .ifBlank { "auralis_track" }
    val fileName = safeName + "_" + System.currentTimeMillis() + ".m4a"
    val request = DownloadManager.Request(Uri.parse(track.streamUrl))
        .setTitle(track.title)
        .setDescription(track.artist + " · Auralis offline music")
        .setMimeType("audio/mp4")
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setAllowedOverMetered(true)
        .setAllowedOverRoaming(false)
        .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_MUSIC, fileName)
        .addRequestHeader("User-Agent", NewPipeSource.USER_AGENT)
    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    val id = manager.enqueue(request)
    return DownloadRecord(
        id = id,
        fileName = fileName,
        title = track.title,
        artist = track.artist,
        pageUrl = onlineTrackReference(track.uri)?.second ?: track.uri,
        thumbnailUrl = track.thumbnailUrl,
        durationSeconds = track.durationSeconds,
        status = DownloadManager.STATUS_PENDING
    )
}

private fun onlineTrackReference(uri: String): Pair<Int, String>? {
    if (uri.startsWith("youtube:")) return 0 to uri.removePrefix("youtube:")
    if (!uri.startsWith("online:")) return null
    val value = uri.removePrefix("online:")
    val separator = value.indexOf(':')
    if (separator <= 0 || separator == value.lastIndex) return null
    val serviceId = value.substring(0, separator).toIntOrNull() ?: return null
    return serviceId to value.substring(separator + 1)
}

private fun onlineTrackUri(track: OnlineTrack): String =
    if (track.serviceId == 0) "youtube:${track.pageUrl}"
    else "online:${track.serviceId}:${track.pageUrl}"

private fun toAeriTrack(item: OnlineTrack): AeriTrack = AeriTrack(
    title = item.title,
    artist = item.artist,
    uri = onlineTrackUri(item),
    thumbnailUrl = item.thumbnailUrl,
    durationSeconds = item.durationSeconds,
    viewCount = item.viewCount,
    uploadDate = item.uploadDate,
    description = item.shortDescription,
    uploaderUrl = item.uploaderUrl,
    uploaderVerified = item.uploaderVerified,
    sourceLabel = item.sourceLabel
)

private fun formatCount(value: Long): String {
    if (value < 0L) return "—"
    return when {
        value >= 1_000_000_000L -> String.format(Locale.US, "%.1fB", value / 1_000_000_000.0)
        value >= 1_000_000L -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
        value >= 1_000L -> String.format(Locale.US, "%.1fK", value / 1_000.0)
        else -> value.toString()
    }
}

private fun formatDuration(seconds: Long): String {
    if (seconds <= 0L) return "—"
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val remaining = seconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remaining)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, remaining)
    }
}

private fun formatTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0L) / 1000L)
    return formatDuration(seconds).let { if (it == "—") "0:00" else it }
}

private fun downloadStatusLabel(status: Int): String = when (status) {
    DownloadManager.STATUS_PENDING -> "Waiting"
    DownloadManager.STATUS_RUNNING -> "Downloading"
    DownloadManager.STATUS_PAUSED -> "Paused · waiting for network"
    DownloadManager.STATUS_SUCCESSFUL -> "Saved offline"
    DownloadManager.STATUS_FAILED -> "Download failed"
    else -> "Checking download"
}

@AndroidxOptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AeriApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val openPlayerRequest by MainActivity.openPlayerRequests.collectAsState()

    // Single authoritative queue, playback metadata, and equalizer state
    val queueState by QueueCoordinator.queueState.collectAsState()
    val statusMessage by QueueCoordinator.statusMessage.collectAsState()
    val isResolving by QueueCoordinator.isResolving.collectAsState()
    val coordinatorNotice by QueueCoordinator.notice.collectAsState()
    val eqState by EqualizerEngine.state.collectAsState()
    val playlists by PlaylistStore.playlists.collectAsState()

    val currentTrack = queueState.currentTrack

    val activityManager = remember(context) {
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    }
    var liteMode by remember {
        mutableStateOf(prefs(context).getBoolean("lite_mode", activityManager.isLowRamDevice))
    }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var searchResults by remember { mutableStateOf(emptyList<AeriTrack>()) }
    var homeSections by remember { mutableStateOf(emptyList<Pair<String, List<AeriTrack>>>()) }
    var homeLoaded by remember { mutableStateOf(false) }
    var homeLoadedAtMs by remember { mutableLongStateOf(0L) }
    var homeRefreshTrigger by remember { mutableIntStateOf(0) }

    var localTracks by remember { mutableStateOf(emptyList<AeriTrack>()) }
    var downloads by remember { mutableStateOf(emptyList<DownloadRecord>()) }
    var favoriteTracks by remember { mutableStateOf(emptyList<AeriTrack>()) }
    val favoriteKeys by remember {
        derivedStateOf { favoriteTracks.map { canonicalTrackKey(it.uri) }.toSet() }
    }

    var query by remember { mutableStateOf("") }
    var suggestionTracks by remember { mutableStateOf(emptyList<AeriTrack>()) }
    var suggestionQuery by remember { mutableStateOf("") }
    var isSuggesting by remember { mutableStateOf(false) }
    var hasSubmittedSearch by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var isDownloadingTrack by remember { mutableStateOf(false) }
    var searchStatus by remember { mutableStateOf("Search songs, artists, albums and mixes.") }
    var isPlaying by remember { mutableStateOf(false) }
    var isVideoMode by remember { mutableStateOf(false) }

    // Clean, unambiguous navigation state
    var tab by remember { mutableIntStateOf(0) } // 0 Home, 1 Search, 2 Library
    var showAbout by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf("main") } // main, equalizer, display, offline, lyrics
    var showFullPlayer by remember { mutableStateOf(false) }
    var showLyricsOverlay by remember { mutableStateOf(false) }
    var showEqualizerOverlay by remember { mutableStateOf(false) }
    var showDescription by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }

    // Playlist UI & import/export state
    var openPlaylistId by remember { mutableStateOf<String?>(null) }
    var addToPlaylistTrack by remember { mutableStateOf<AeriTrack?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var pendingTrackForNewPlaylist by remember { mutableStateOf<AeriTrack?>(null) }
    var editingPlaylist by remember { mutableStateOf<UserPlaylist?>(null) }
    var deletingPlaylist by remember { mutableStateOf<UserPlaylist?>(null) }
    var showImportJsonDialog by remember { mutableStateOf(false) }
    var isImportingJson by remember { mutableStateOf(false) }
    var jsonImportError by remember { mutableStateOf("") }
    var showImportSpotifyDialog by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf("") }
    var spotifyImportJob by remember { mutableStateOf<Job?>(null) }
    var spotifyProgressText by remember { mutableStateOf("") }
    var spotifyProgressFraction by remember { mutableFloatStateOf(0f) }
    var spotifyError by remember { mutableStateOf("") }

    var autoUpdate by remember { mutableStateOf(prefs(context).getBoolean("auto_update", true)) }
    var updateStatus by remember { mutableStateOf("Updates are checked using GitHub Releases.") }
    var availableUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }

    var showStats by remember { mutableStateOf(prefs(context).getBoolean("stats", true)) }
    var compactRows by remember { mutableStateOf(prefs(context).getBoolean("compact", false)) }
    var useLargeArtwork by remember { mutableStateOf(prefs(context).getBoolean("artwork", true)) }
    var lyrics by remember { mutableStateOf(prefs(context).getString("lyrics", "") ?: "") }
    var timedLyrics by remember { mutableStateOf(emptyList<TimedLyric>()) }
    var lyricsStatus by remember { mutableStateOf("Lyrics will appear here when available.") }

    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxDeviceVolume = remember(audioManager) { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var deviceVolume by remember(audioManager) {
        mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxDeviceVolume)
    }
    var songVolume by remember { mutableFloatStateOf(1f) }
    var libraryFilter by remember { mutableIntStateOf(2) } // 2 Playlists, 0 On device, 1 Favourites
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) } // 0 off, 1 all, 2 one
    var playbackSpeed by remember { mutableFloatStateOf(1f) }

    // Leaf-scoped progress state — never read directly inside AeriApp's body!
    val positionMsState = remember { mutableLongStateOf(0L) }
    val durationMsState = remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    val scrubPositionState = remember { mutableFloatStateOf(0f) }
    var localNotice by remember { mutableStateOf("") }

    // Load persisted local tracks, favourites, downloads, playlists, and equalizer settings off the main thread.
    LaunchedEffect(context) {
        EqualizerEngine.ensureLoaded(context)
        PlaylistStore.ensureLoaded(context)
        val loadedLocal = withContext(Dispatchers.IO) { readLocalTracks(context) }
        val loadedFavorites = withContext(Dispatchers.IO) { readFavoriteTracks(context) }
        val loadedDownloads = withContext(Dispatchers.IO) { loadDownloadRecords(context) }
        localTracks = loadedLocal
        favoriteTracks = loadedFavorites
        FavoritesCache.update(loadedFavorites.map { it.uri })
        downloads = loadedDownloads
    }

    var artworkAccent by remember { mutableStateOf(AuralisDefaultAccent) }
    val ambientAccent by animateColorAsState(
        targetValue = artworkAccent,
        animationSpec = tween(durationMillis = if (liteMode) 220 else 700),
        label = "Auralis ambient accent"
    )

    val currentThumbUrl = currentTrack?.thumbnailUrl.orEmpty()
    LaunchedEffect(currentThumbUrl) {
        artworkAccent = AuralisDefaultAccent
        if (currentThumbUrl.isNotBlank()) {
            val extracted = extractArtworkAccent(currentThumbUrl)
            if (currentTrack?.thumbnailUrl == currentThumbUrl && extracted != null) {
                artworkAccent = extracted
            }
        }
    }

    val colorScheme = remember(ambientAccent) {
        darkColorScheme(
            primary = ambientAccent,
            secondary = AuralisDefaultAccent,
            background = AuralisBg,
            surface = AuralisSurface,
            surfaceVariant = AuralisSurfaceElevated,
            onPrimary = Color(0xFF0D0E12),
            onBackground = AuralisTextPrimary,
            onSurface = AuralisTextPrimary,
            onSurfaceVariant = AuralisTextSecondary,
            outlineVariant = Color.White.copy(alpha = 0.08f)
        )
    }

    // Connect lightweight MediaController (QueueCoordinator remains the single source of truth).
    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, MusicService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            {
                val connected = runCatching { future.get() }.getOrNull()
                controller = connected
                connected?.let { mediaController ->
                    repeatMode = when (mediaController.repeatMode) {
                        Player.REPEAT_MODE_ONE -> 2
                        Player.REPEAT_MODE_ALL -> 1
                        else -> 0
                    }
                    shuffleEnabled = mediaController.shuffleModeEnabled
                    isPlaying = mediaController.isPlaying
                    positionMsState.longValue = mediaController.currentPosition.coerceAtLeast(0L)
                        .takeIf { it > 0L } ?: QueueCoordinator.restoredPositionMs.value
                    durationMsState.longValue = mediaController.duration.coerceAtLeast(0L)
                }
            },
            MoreExecutors.directExecutor()
        )
        onDispose { MediaController.releaseFuture(future) }
    }

    // Sync basic playback flags only (error recovery & queue transitions live exclusively in MusicService).
    DisposableEffect(controller) {
        val mediaController = controller ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlayingNow: Boolean) {
                isPlaying = isPlayingNow
            }
            override fun onRepeatModeChanged(mode: Int) {
                repeatMode = when (mode) {
                    Player.REPEAT_MODE_ONE -> 2
                    Player.REPEAT_MODE_ALL -> 1
                    else -> 0
                }
            }
            override fun onShuffleModeEnabledChanged(enabled: Boolean) {
                shuffleEnabled = enabled
            }
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                isVideoMode = false
                positionMsState.longValue = mediaController.currentPosition.coerceAtLeast(0L)
                val realDur = mediaController.duration
                if (realDur > 0L) durationMsState.longValue = realDur
            }
        }
        mediaController.addListener(listener)
        onDispose { mediaController.removeListener(listener) }
    }

    // React to hardware volume changes only while Full Player is visible (zero 100ms polling!).
    DisposableEffect(context, showFullPlayer) {
        if (!showFullPlayer) return@DisposableEffect onDispose {}
        deviceVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxDeviceVolume
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val updated = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxDeviceVolume
                if (kotlin.math.abs(updated - deviceVolume) > 0.01f) deviceVolume = updated
            }
        }
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    // Poll playback position ONLY while actively playing and not scrubbing.
    LaunchedEffect(controller, isPlaying, isScrubbing, liteMode) {
        val mediaController = controller ?: return@LaunchedEffect
        if (!isPlaying || isScrubbing) {
            val dur = mediaController.duration
            durationMsState.longValue = if (dur > 0L) dur else (currentTrack?.durationSeconds ?: 0L) * 1000L
            return@LaunchedEffect
        }
        while (true) {
            val pos = mediaController.currentPosition.coerceAtLeast(0L)
            if (pos != positionMsState.longValue) positionMsState.longValue = pos
            val realDur = mediaController.duration
            val nextDur = if (realDur > 0L) realDur else (currentTrack?.durationSeconds ?: 0L) * 1000L
            if (nextDur != durationMsState.longValue) durationMsState.longValue = nextDur
            delay(if (liteMode) 450L else 220L)
        }
    }

    // Sync duration immediately whenever the active track changes.
    LaunchedEffect(currentTrack?.uri, currentTrack?.durationSeconds) {
        val trackDur = (currentTrack?.durationSeconds ?: 0L) * 1000L
        val realDur = controller?.duration ?: 0L
        durationMsState.longValue = if (realDur > 0L) realDur else trackDur
    }

    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest > 0 && currentTrack != null) {
            showFullPlayer = true
        }
    }

    fun refreshDownloads() {
        scope.launch {
            val latest = withContext(Dispatchers.IO) { loadDownloadRecords(context) }
            if (latest != downloads) downloads = latest
        }
    }

    // Smart download polling: runs ONLY when Downloads screen is open OR active downloads exist.
    val hasActiveDownloads by remember {
        derivedStateOf {
            downloads.any {
                it.status == DownloadManager.STATUS_PENDING ||
                    it.status == DownloadManager.STATUS_RUNNING ||
                    it.status == DownloadManager.STATUS_PAUSED
            }
        }
    }
    val viewingDownloads = showSettings && settingsPage == "offline"
    LaunchedEffect(hasActiveDownloads, viewingDownloads, liteMode) {
        if (!hasActiveDownloads && !viewingDownloads) return@LaunchedEffect
        while (true) {
            refreshDownloads()
            delay(if (liteMode) 4_500L else 2_500L)
        }
    }

    // Fetch synced lyrics once per active track change.
    val activeTrackUri = currentTrack?.uri
    val activeTrackTitle = currentTrack?.title.orEmpty()
    val activeTrackArtist = currentTrack?.artist.orEmpty()
    val activeTrackDuration = currentTrack?.durationSeconds ?: 0L
    LaunchedEffect(activeTrackUri) {
        if (activeTrackUri.isNullOrBlank()) {
            timedLyrics = emptyList()
            lyrics = ""
            lyricsStatus = "Lyrics will appear here when available."
            return@LaunchedEffect
        }
        timedLyrics = emptyList()
        lyrics = ""
        lyricsStatus = "Finding lyrics…"
        val result = runCatching {
            fetchTrackLyrics(activeTrackTitle, activeTrackArtist, activeTrackDuration, activeTrackUri)
        }
        if (QueueCoordinator.queueState.value.currentTrack?.uri == activeTrackUri) {
            timedLyrics = result.getOrNull()?.first.orEmpty()
            val fetchedStatus = result.getOrNull()?.second ?: "Lyrics could not be loaded. Check your connection."
            if (fetchedStatus.startsWith("PLAIN:")) {
                val payload = fetchedStatus.removePrefix("PLAIN:")
                if (payload.startsWith("SOURCE=")) {
                    val sourceName = payload.substringBefore('\n').removePrefix("SOURCE=")
                    lyrics = payload.substringAfter('\n', "")
                    lyricsStatus = "Lyrics · $sourceName"
                } else {
                    lyrics = payload
                    lyricsStatus = "Lyrics available · not time-synced"
                }
            } else {
                lyrics = ""
                lyricsStatus = fetchedStatus
            }
        }
    }

    // TTL-cached Home sections — never re-fetches on favourite toggles or every track skip!
    LaunchedEffect(homeRefreshTrigger) {
        val now = System.currentTimeMillis()
        if (homeSections.isNotEmpty() && now - homeLoadedAtMs < HOME_CACHE_TTL_MS && homeRefreshTrigger == 0) {
            homeLoaded = true
            return@LaunchedEffect
        }
        homeLoaded = false
        val seeds = (listOfNotNull(currentTrack) + favoriteTracks.asReversed()).distinctBy { canonicalTrackKey(it.uri) }.take(3)
        val loaded = mutableListOf<Pair<String, List<AeriTrack>>>()
        try {
            if (seeds.isNotEmpty()) {
                val lead = seeds.first()
                val related = onlineTrackReference(lead.uri)?.let { ref ->
                    if (ref.first == 0) {
                        runCatching {
                            MusicProviderManager.relatedYouTubeTracks(ref.second, 18).map(::toAeriTrack)
                        }.getOrDefault(emptyList())
                    } else emptyList()
                }.orEmpty()
                if (related.isNotEmpty()) {
                    loaded += ("Inspired by ${lead.title}" to related.distinctBy { canonicalTrackKey(it.uri) }.take(15))
                }
                val artists = seeds.map { it.artist.trim() }.filter { it.isNotBlank() }.distinct().take(2)
                loaded += coroutineScope {
                    artists.map { artist ->
                        async {
                            val tracks = runCatching {
                                MusicProviderManager.search("$artist songs").map(::toAeriTrack)
                            }.getOrDefault(emptyList())
                            "More from $artist" to tracks.take(12)
                        }
                    }.awaitAll()
                }
                if (loaded.all { it.second.isEmpty() }) {
                    loaded += ("Picked for your next listen" to runCatching {
                        MusicProviderManager.search("${lead.title} similar songs").map(::toAeriTrack).take(15)
                    }.getOrDefault(emptyList()))
                }
            } else {
                val (popular, fresh) = coroutineScope {
                    val p = async { runCatching { MusicProviderManager.search("popular Hindi songs").map(::toAeriTrack).take(15) }.getOrDefault(emptyList()) }
                    val f = async { runCatching { MusicProviderManager.search("latest Hindi music").map(::toAeriTrack).take(15) }.getOrDefault(emptyList()) }
                    p.await() to f.await()
                }
                loaded += ("Start with something popular" to popular)
                loaded += ("Fresh music to explore" to fresh)
            }
        } catch (_: Exception) {
        }
        homeSections = loaded.filter { it.second.isNotEmpty() }.distinctBy { it.first }
        homeLoadedAtMs = System.currentTimeMillis()
        homeLoaded = true
    }

    // Debounced quick search suggestions (strictly when on Search tab and typing).
    LaunchedEffect(query, tab, showFullPlayer, hasSubmittedSearch, liteMode) {
        val normalized = query.trim()
        if (tab != 1 || showFullPlayer || hasSubmittedSearch || normalized.length < 2) {
            isSuggesting = false
            return@LaunchedEffect
        }
        delay(if (liteMode) 520L else 380L)
        isSuggesting = true
        try {
            val found = MusicProviderManager.search(normalized).map(::toAeriTrack)
            if (query.trim().equals(normalized, ignoreCase = true)) {
                suggestionTracks = found
                suggestionQuery = normalized
            }
        } catch (_: Exception) {
            suggestionTracks = emptyList()
            suggestionQuery = normalized
        } finally {
            isSuggesting = false
        }
    }

    // Check GitHub Releases safely when autoUpdate is enabled (does NOT silently install APKs on launch).
    LaunchedEffect(autoUpdate) {
        if (autoUpdate) {
            isCheckingUpdate = true
            updateStatus = "Checking for updates…"
            val release = runCatching { checkLatestAuralisRelease(context) }.getOrNull()
            isCheckingUpdate = false
            availableUpdate = release?.takeIf { it.isNewerThanInstalled }
            updateStatus = when {
                release == null -> "Could not check for updates. Try again later."
                release.isNewerThanInstalled -> "Auralis ${release.versionName} is available. Open About to install."
                else -> "You're using the latest version."
            }
        }
    }

    // Playback helpers routing strictly through QueueCoordinator.
    fun playSeedFromDiscovery(track: AeriTrack) {
        QueueCoordinator.replaceWithSeedAndPlay(track)
        showFullPlayer = true
    }

    fun playCollection(tracks: List<AeriTrack>, index: Int) {
        if (tracks.isEmpty() || index !in tracks.indices) return
        QueueCoordinator.replaceQueueAndPlay(tracks, index)
        showFullPlayer = true
    }

    fun toggleFavorite(track: AeriTrack) {
        val key = canonicalTrackKey(track.uri)
        val updated = if (favoriteKeys.contains(key)) {
            favoriteTracks.filterNot { canonicalTrackKey(it.uri) == key }
        } else {
            favoriteTracks + track.copy(streamUrl = "")
        }
        favoriteTracks = updated
        FavoritesCache.update(updated.map { it.uri })
        QueueCoordinator.notifyFavoritesChanged()
        scope.launch(Dispatchers.IO) { saveFavoriteTracks(context, updated) }
    }

    fun seekBy(deltaMs: Long) {
        val mediaController = controller ?: return
        val upperBound = durationMsState.longValue.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (mediaController.currentPosition + deltaMs).coerceIn(0L, upperBound)
        mediaController.seekTo(target)
        positionMsState.longValue = target
    }

    fun enqueueDownload(track: AeriTrack) {
        if (track.sourceLabel.startsWith("Downloaded")) {
            localNotice = "This track is already saved offline."
            return
        }
        scope.launch {
            isDownloadingTrack = true
            try {
                val ref = onlineTrackReference(track.uri)
                val resolved = if (ref != null) {
                    val audio = MusicProviderManager.resolve(ref.second, ref.first)
                    track.copy(
                        streamUrl = audio.audioUrl,
                        title = audio.title.ifBlank { track.title },
                        artist = audio.artist.ifBlank { track.artist },
                        thumbnailUrl = audio.thumbnailUrl.ifBlank { track.thumbnailUrl },
                        durationSeconds = audio.durationSeconds.takeIf { it > 0L } ?: track.durationSeconds
                    )
                } else track
                val record = withContext(Dispatchers.IO) { enqueueAudioDownload(context, resolved) }
                val updated = downloads + record
                downloads = updated
                withContext(Dispatchers.IO) { saveDownloadRecords(context, updated) }
                localNotice = "Download added to the queue. Android will show its progress."
            } catch (error: Exception) {
                localNotice = error.message?.take(140) ?: "Could not start the download."
            } finally {
                isDownloadingTrack = false
            }
        }
    }

    fun removeDownload(item: DownloadRecord) {
        val updated = downloads.filterNot { it.id == item.id }
        downloads = updated
        scope.launch(Dispatchers.IO) {
            runCatching {
                val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                manager.remove(item.id)
                val folder = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                if (folder != null) File(folder, item.fileName).delete()
            }
            saveDownloadRecords(context, updated)
        }
    }

    // Off-main-thread validated import for device audio files (prevents ANR, races, and bad URIs).
    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val capped = uris.take(ImportValidation.MAX_AUDIO_FILES_PER_IMPORT)
            val truncatedCount = (uris.size - capped.size).coerceAtLeast(0)
            val seenBatch = mutableSetOf<String>()
            val added = mutableListOf<AeriTrack>()
            var skippedInvalid = 0
            for (uri in capped) {
                val uriStr = uri.toString().trim()
                if (!ImportValidation.isSafeTrackUri(uriStr) || !seenBatch.add(canonicalTrackKey(uriStr))) {
                    skippedInvalid++
                    continue
                }
                val meta = runCatching {
                    val mime = context.contentResolver.getType(uri)
                    val displayName = context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameCol >= 0 && cursor.moveToFirst()) cursor.getString(nameCol) else null
                    }
                    mime to displayName
                }.getOrNull()
                val mimeType = meta?.first
                val rawName = meta?.second
                if (!ImportValidation.isLikelyAudioFile(mimeType, rawName)) {
                    skippedInvalid++
                    continue
                }
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                val safeTitle = ImportValidation.sanitizeSingleLine(rawName, 160).ifBlank { "Audio" }
                added += AeriTrack(
                    title = safeTitle,
                    artist = "On this device",
                    uri = uriStr,
                    sourceLabel = "On this device"
                )
            }
            withContext(Dispatchers.Main) {
                val existingKeys = localTracks.map { canonicalTrackKey(it.uri) }.toSet()
                val fresh = added.filter { canonicalTrackKey(it.uri) !in existingKeys }
                val duplicates = added.size - fresh.size
                if (fresh.isNotEmpty()) {
                    val merged = localTracks + fresh
                    localTracks = merged
                    withContext(Dispatchers.IO) { saveLocalTracks(context, merged) }
                }
                localNotice = buildString {
                    if (fresh.isEmpty()) {
                        append("No new audio files were imported.")
                    } else {
                        append("Imported ${fresh.size} ${if (fresh.size == 1) "audio file" else "audio files"}.")
                    }
                    val totalSkipped = skippedInvalid + duplicates
                    if (totalSkipped > 0) append(" Skipped $totalSkipped duplicate or unsupported.")
                    if (truncatedCount > 0) append(" Limit is ${ImportValidation.MAX_AUDIO_FILES_PER_IMPORT} files per import.")
                }
            }
        }
    }

    fun updatePlaylists(transform: (List<UserPlaylist>) -> List<UserPlaylist>) {
        scope.launch { PlaylistStore.update(context, transform) }
    }

    fun savePlaylists(updated: List<UserPlaylist>) {
        scope.launch { PlaylistStore.replaceAndSave(context, updated) }
    }

    fun queryOpenableSizeBytes(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val col = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (col >= 0 && cursor.moveToFirst() && !cursor.isNull(col)) cursor.getLong(col) else -1L
        } ?: -1L
    }.getOrDefault(-1L)

    fun importPlaylistsFromJson(rawJson: String) {
        if (isImportingJson) return
        scope.launch {
            isImportingJson = true
            jsonImportError = ""
            try {
                val result = withContext(Dispatchers.Default) {
                    PlaylistJsonCodec.parseImportDetailed(rawJson)
                }
                if (result.playlists.isEmpty()) {
                    jsonImportError = result.errorMessage.ifBlank {
                        "Could not import JSON. Make sure it is a valid Auralis playlist export."
                    }
                    showImportJsonDialog = true
                    return@launch
                }
                PlaylistStore.update(context) { current ->
                    PlaylistReducer.mergeImported(current, result.playlists)
                }
                showImportJsonDialog = false
                jsonImportError = ""
                localNotice = buildString {
                    append("Imported ${result.playlists.size} ${if (result.playlists.size == 1) "playlist" else "playlists"}.")
                    if (result.skippedTracks > 0 || result.skippedPlaylists > 0) {
                        append(" Skipped invalid entries (${result.skippedPlaylists} playlists, ${result.skippedTracks} tracks).")
                    }
                }
            } catch (_: OutOfMemoryError) {
                jsonImportError = "That JSON file is too large for this device's memory."
                showImportJsonDialog = true
            } catch (error: Exception) {
                jsonImportError = error.message?.take(180) ?: "Could not import JSON."
                showImportJsonDialog = true
            } finally {
                isImportingJson = false
            }
        }
    }

    fun runSpotifyImport(metadataProvider: suspend () -> SpotifyPlaylistMetadata) {
        spotifyImportJob?.cancel()
        spotifyError = ""
        spotifyProgressText = "Fetching Spotify playlist…"
        spotifyProgressFraction = 0f
        spotifyImportJob = scope.launch {
            try {
                val meta = metadataProvider()
                if (meta.tracks.isEmpty()) {
                    spotifyError = "No valid tracks were found in that playlist."
                    return@launch
                }
                spotifyProgressText = "Matching 0 / ${meta.tracks.size} tracks…"
                val result = SpotifyPlaylistImporter.resolveToPlaylist(meta) { done, total, currentTitle ->
                    val fraction = if (total > 0) done.toFloat() / total else 0f
                    scope.launch(Dispatchers.Main) {
                        spotifyProgressFraction = fraction
                        spotifyProgressText = "Matching $done / $total · $currentTitle"
                    }
                }
                if (result.matchedCount == 0) {
                    spotifyError = "No playable matches were found for tracks in \"${meta.name}\"."
                } else {
                    // Atomic merge avoids clobbering playlist edits made while matching ran.
                    PlaylistStore.update(context) { current ->
                        PlaylistReducer.mergeImported(current, listOf(result.playlist))
                    }
                    showImportSpotifyDialog = false
                    localNotice = buildString {
                        append("Imported \"${result.playlist.name}\" (${result.matchedCount}/${result.totalCount} matched).")
                        if (result.truncatedCount > 0) {
                            append(" ${result.truncatedCount} extra tracks skipped (500-track limit).")
                        }
                    }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                spotifyError = "Import cancelled."
            } catch (_: OutOfMemoryError) {
                spotifyError = "This playlist is too large to import on this device."
            } catch (error: Exception) {
                spotifyError = error.message?.take(200) ?: "Spotify import failed."
            } finally {
                spotifyImportJob = null
                spotifyProgressText = ""
                spotifyProgressFraction = 0f
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = pendingExportJson
        pendingExportJson = ""
        if (uri == null || json.isBlank()) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val stream = context.contentResolver.openOutputStream(uri) ?: return@runCatching false
                stream.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
                true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                localNotice = if (ok) "Playlist exported as JSON." else "Could not write JSON file. Check storage permissions and free space."
            }
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val readOutcome = runCatching {
                val size = queryOpenableSizeBytes(uri)
                if (size > ImportValidation.MAX_JSON_BYTES) {
                    throw IllegalArgumentException("JSON file is too large (max 5 MB).")
                }
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open the selected JSON file.")
                stream.use {
                    ImportValidation.readUtf8Bounded(it, ImportValidation.MAX_JSON_BYTES, "JSON")
                }
            }
            withContext(Dispatchers.Main) {
                readOutcome.onSuccess { raw ->
                    if (raw.isBlank()) {
                        jsonImportError = "Selected JSON file was empty."
                        showImportJsonDialog = true
                    } else {
                        importPlaylistsFromJson(raw)
                    }
                }.onFailure { err ->
                    jsonImportError = when (err) {
                        is OutOfMemoryError -> "Selected JSON file is too large for this device."
                        is SecurityException -> "Permission denied for the selected file."
                        else -> err.message?.take(180) ?: "Selected JSON file could not be read."
                    }
                    showImportJsonDialog = true
                }
            }
        }
    }

    val importCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val readOutcome = runCatching {
                val size = queryOpenableSizeBytes(uri)
                if (size > ImportValidation.MAX_CSV_BYTES) {
                    throw IllegalArgumentException("CSV file is too large (max 4 MB).")
                }
                val fileName = runCatching {
                    context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (col >= 0 && cursor.moveToFirst()) cursor.getString(col) else null
                    }
                }.getOrNull()
                val derivedName = ImportValidation.sanitizeFileDerivedName(fileName, "Spotify Import")
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open the selected CSV file.")
                val raw = stream.use {
                    ImportValidation.readUtf8Bounded(it, ImportValidation.MAX_CSV_BYTES, "CSV")
                }
                derivedName to raw
            }
            withContext(Dispatchers.Main) {
                readOutcome.onSuccess { (derivedName, raw) ->
                    if (raw.isBlank()) {
                        spotifyError = "Selected CSV file was empty."
                        showImportSpotifyDialog = true
                    } else {
                        showImportSpotifyDialog = true
                        runSpotifyImport {
                            SpotifyPlaylistImporter.parseCsv(raw, derivedName)
                                ?: throw IllegalArgumentException("Could not parse CSV. Make sure it has a 'Track Name' header column and at least one song.")
                        }
                    }
                }.onFailure { err ->
                    spotifyError = when (err) {
                        is OutOfMemoryError -> "Selected CSV file is too large for this device."
                        is SecurityException -> "Permission denied for the selected file."
                        else -> err.message?.take(180) ?: "Selected CSV file could not be read."
                    }
                    showImportSpotifyDialog = true
                }
            }
        }
    }

    fun exportPlaylistJson(playlist: UserPlaylist) {
        pendingExportJson = PlaylistJsonCodec.exportSingle(playlist)
        runCatching {
            exportJsonLauncher.launch(PlaylistJsonCodec.safeExportFileName(playlist.name))
        }.onFailure {
            pendingExportJson = ""
            localNotice = "No file picker app is available to save JSON files."
        }
    }

    fun exportAllPlaylistsJson() {
        if (playlists.isEmpty()) return
        pendingExportJson = PlaylistJsonCodec.exportMultiple(playlists)
        runCatching {
            exportJsonLauncher.launch("auralis_playlists_backup.json")
        }.onFailure {
            pendingExportJson = ""
            localNotice = "No file picker app is available to save JSON files."
        }
    }

    fun sharePlaylistJson(playlist: UserPlaylist) {
        val json = PlaylistJsonCodec.exportSingle(playlist)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_SUBJECT, "${playlist.name} (Auralis Playlist JSON)")
            putExtra(Intent.EXTRA_TEXT, json)
        }
        runCatching {
            context.startActivity(Intent.createChooser(send, "Share playlist JSON"))
        }.onFailure {
            localNotice = "No app available to share JSON."
        }
    }

    fun playPlaylistTracks(playlist: UserPlaylist, shuffled: Boolean) {
        if (playlist.tracks.isEmpty()) return
        val order = if (shuffled) playlist.tracks.shuffled() else playlist.tracks
        playCollection(order, 0)
    }

    fun addPlaylistToQueue(playlist: UserPlaylist) {
        if (playlist.tracks.isEmpty()) return
        playlist.tracks.forEach { QueueCoordinator.addUserTrack(it, playNext = false) }
        localNotice = "Added ${playlist.tracks.size} tracks from \"${playlist.name}\" to queue."
    }

    val openPlaylist = remember(playlists, openPlaylistId) {
        openPlaylistId?.let { id -> playlists.firstOrNull { it.id == id } }
    }

    MaterialTheme(colorScheme = colorScheme) {
        BackHandler(enabled = showEqualizerOverlay || showLyricsOverlay || showSettings || showAbout || showFullPlayer || openPlaylist != null) {
            when {
                showEqualizerOverlay -> showEqualizerOverlay = false
                showLyricsOverlay -> showLyricsOverlay = false
                showAbout -> { showAbout = false; showSettings = true }
                showFullPlayer -> showFullPlayer = false
                openPlaylist != null -> openPlaylistId = null
                settingsPage != "main" -> settingsPage = "main"
                else -> showSettings = false
            }
        }

        Scaffold(
            containerColor = AuralisBg,
            topBar = {
                if (!showFullPlayer && !showLyricsOverlay && !showEqualizerOverlay && openPlaylist == null) {
                    TopAppBar(
                        navigationIcon = {
                            if (showAbout || showSettings) {
                                IconButton(onClick = {
                                    if (showAbout) { showAbout = false; showSettings = true }
                                    else if (settingsPage != "main") settingsPage = "main"
                                    else showSettings = false
                                }) { Icon(Icons.Default.ArrowBack, "Back", tint = AuralisTextPrimary) }
                            }
                        },
                        title = {
                            when {
                                showAbout -> Text("About", color = AuralisTextPrimary, fontWeight = FontWeight.SemiBold)
                                showSettings -> Text(
                                    when (settingsPage) {
                                        "equalizer" -> "Equalizer"
                                        "display" -> "Display & playback"
                                        "offline" -> "Downloads"
                                        "lyrics" -> "Lyrics"
                                        else -> "Settings"
                                    },
                                    color = AuralisTextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                tab == 0 -> Text("Discover", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = AuralisTextPrimary)
                                tab == 1 -> Text("Search", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = AuralisTextPrimary)
                                else -> Text("Library", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = AuralisTextPrimary)
                            }
                        },
                        actions = {
                            if (!showAbout && !showSettings) {
                                if (tab == 0) {
                                    IconButton(onClick = { homeRefreshTrigger++ }) {
                                        Icon(Icons.Default.Refresh, "Refresh recommendations", tint = AuralisTextSecondary)
                                    }
                                }
                                if (tab != 1) {
                                    IconButton(onClick = { tab = 1; hasSubmittedSearch = false }) {
                                        Icon(Icons.Default.Search, "Search", tint = AuralisTextSecondary)
                                    }
                                }
                                IconButton(onClick = { showSettings = true; settingsPage = "main" }) {
                                    Icon(Icons.Default.Settings, "Settings", tint = AuralisTextSecondary)
                                }
                                IconButton(enabled = currentTrack != null, onClick = { showFullPlayer = true }) {
                                    Icon(Icons.Default.GraphicEq, "Open player", tint = if (currentTrack != null) ambientAccent else AuralisTextSecondary.copy(alpha = 0.4f))
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = AuralisBg)
                    )
                }
            },
            bottomBar = {
                if (!showFullPlayer && !showLyricsOverlay && !showEqualizerOverlay && !showAbout && !showSettings) {
                    Column(Modifier.background(AuralisBg)) {
                        currentTrack?.let { track ->
                            MiniPlayerBar(
                                track = track,
                                playing = isPlaying,
                                positionState = positionMsState,
                                durationState = durationMsState,
                                lowMemory = liteMode,
                                onOpen = { showFullPlayer = true },
                                onNext = { QueueCoordinator.skipNext() },
                                onPlayPause = { QueueCoordinator.togglePlayPause() },
                                onDismissAndClear = {
                                    showFullPlayer = false
                                    showLyricsOverlay = false
                                    showEqualizerOverlay = false
                                    QueueCoordinator.stopAndClearQueue()
                                }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        HorizontalDivider(color = AuralisHairline)
                        NavigationBar(containerColor = AuralisNavBg, tonalElevation = 0.dp) {
                            listOf("Home", "Search", "Library").forEachIndexed { index, label ->
                                val icon = listOf(Icons.Default.Home, Icons.Default.Search, Icons.Default.LibraryMusic)[index]
                                NavigationBarItem(
                                    selected = tab == index,
                                    onClick = { tab = index; if (index == 1) hasSubmittedSearch = false },
                                    icon = { Icon(icon, label) },
                                    label = { Text(label, fontWeight = if (tab == index) FontWeight.SemiBold else FontWeight.Normal) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color.White,
                                        selectedTextColor = Color.White,
                                        indicatorColor = Color.White.copy(alpha = 0.10f),
                                        unselectedIconColor = AuralisTextSecondary,
                                        unselectedTextColor = AuralisTextSecondary
                                    )
                                )
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when {
                    showEqualizerOverlay -> Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { showEqualizerOverlay = false }) {
                                Icon(Icons.Default.ArrowBack, "Back to player", tint = AuralisTextPrimary)
                            }
                            Text(
                                "Equalizer",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = AuralisTextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        EqualizerScreen(
                            eqState = eqState,
                            onToggleEnabled = { EqualizerEngine.setEnabled(it) },
                            onSelectPreset = { EqualizerEngine.applyPreset(it) },
                            onBandChange = { bandIdx, levelMb -> EqualizerEngine.setBandLevel(bandIdx, levelMb) },
                            onBassChange = { EqualizerEngine.setBassStrength(it) },
                            onVirtualizerChange = { EqualizerEngine.setVirtualizerStrength(it) },
                            onReset = { EqualizerEngine.reset() }
                        )
                    }

                    showLyricsOverlay -> LyricsScreen(
                        trackTitle = currentTrack?.title ?: "Lyrics",
                        trackArtist = currentTrack?.artist.orEmpty(),
                        artworkUrl = currentTrack?.thumbnailUrl.orEmpty(),
                        lowMemory = liteMode,
                        lyrics = lyrics,
                        timedLyrics = timedLyrics,
                        lyricsStatus = lyricsStatus,
                        positionState = positionMsState,
                        onBack = { showLyricsOverlay = false },
                        onSeekTo = { targetMs ->
                            controller?.seekTo(targetMs)
                            positionMsState.longValue = targetMs
                        },
                        onLyricsChange = {
                            val safe = it.replace("\u0000", "").take(ImportValidation.MAX_LYRICS_CHARS)
                            lyrics = safe
                            prefs(context).edit().putString("lyrics", safe).apply()
                        }
                    )

                    showAbout -> AboutScreen(
                        autoUpdate = autoUpdate,
                        updateStatus = updateStatus,
                        checking = isCheckingUpdate,
                        downloading = isDownloadingUpdate,
                        availableUpdate = availableUpdate,
                        onAutoUpdateChange = { enabled ->
                            autoUpdate = enabled
                            prefs(context).edit().putBoolean("auto_update", enabled).apply()
                        },
                        onCheckUpdates = {
                            scope.launch {
                                isCheckingUpdate = true
                                updateStatus = "Checking for updates…"
                                val release = runCatching { checkLatestAuralisRelease(context) }.getOrNull()
                                isCheckingUpdate = false
                                availableUpdate = release?.takeIf { it.isNewerThanInstalled }
                                updateStatus = when {
                                    release == null -> "Could not check for updates. Check your connection."
                                    release.isNewerThanInstalled -> "Auralis ${release.versionName} is available."
                                    else -> "You're using the latest version."
                                }
                            }
                        },
                        onInstallUpdate = {
                            availableUpdate?.let { release ->
                                scope.launch {
                                    isDownloadingUpdate = true
                                    updateStatus = "Downloading Auralis ${release.versionName}…"
                                    val result = runCatching { downloadAndInstallAuralisRelease(context, release) }
                                    isDownloadingUpdate = false
                                    updateStatus = result.fold(
                                        { "Download complete. Android installer opened." },
                                        { "Update failed: ${it.message ?: "unknown error"}" }
                                    )
                                }
                            }
                        }
                    )

                    showSettings -> when (settingsPage) {
                        "main" -> SettingsHub(
                            eqSummary = if (eqState.enabled && eqState.available) "${eqState.presetName} · Active" else "Presets, bands, bass boost & surround",
                            onEqualizer = { settingsPage = "equalizer" },
                            onDisplay = { settingsPage = "display" },
                            onDownloads = { settingsPage = "offline" },
                            onLyrics = { settingsPage = "lyrics" },
                            onAbout = { showSettings = false; showAbout = true }
                        )
                        "equalizer" -> EqualizerScreen(
                            eqState = eqState,
                            onToggleEnabled = { EqualizerEngine.setEnabled(it) },
                            onSelectPreset = { EqualizerEngine.applyPreset(it) },
                            onBandChange = { bandIdx, levelMb -> EqualizerEngine.setBandLevel(bandIdx, levelMb) },
                            onBassChange = { EqualizerEngine.setBassStrength(it) },
                            onVirtualizerChange = { EqualizerEngine.setVirtualizerStrength(it) },
                            onReset = { EqualizerEngine.reset() }
                        )
                        "display" -> DisplaySettingsScreen(
                            compactRows = compactRows,
                            showStats = showStats,
                            largeArtwork = useLargeArtwork,
                            liteMode = liteMode,
                            onLiteMode = { liteMode = it; prefs(context).edit().putBoolean("lite_mode", it).apply() },
                            onCompactRows = { compactRows = it; prefs(context).edit().putBoolean("compact", it).apply() },
                            onShowStats = { showStats = it; prefs(context).edit().putBoolean("stats", it).apply() },
                            onLargeArtwork = { useLargeArtwork = it; prefs(context).edit().putBoolean("artwork", it).apply() }
                        )
                        "offline" -> DownloadsScreen(
                            downloads = downloads,
                            onPlay = { item ->
                                val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                                val file = base?.let { File(it, item.fileName) }
                                if (file != null && file.exists()) {
                                    playCollection(
                                        listOf(
                                            AeriTrack(
                                                title = item.title,
                                                artist = item.artist,
                                                uri = Uri.fromFile(file).toString(),
                                                thumbnailUrl = item.thumbnailUrl,
                                                durationSeconds = item.durationSeconds,
                                                sourceLabel = "Downloaded · offline"
                                            )
                                        ),
                                        0
                                    )
                                } else {
                                    localNotice = "This download is not finished yet."
                                }
                            },
                            onDelete = { removeDownload(it) },
                            onRefresh = { refreshDownloads() }
                        )
                        else -> LyricsScreen(
                            trackTitle = currentTrack?.title ?: "Lyrics",
                            trackArtist = currentTrack?.artist.orEmpty(),
                            artworkUrl = currentTrack?.thumbnailUrl.orEmpty(),
                            lowMemory = liteMode,
                            lyrics = lyrics,
                            timedLyrics = timedLyrics,
                            lyricsStatus = lyricsStatus,
                            positionState = positionMsState,
                            onBack = null,
                            onSeekTo = { targetMs ->
                                controller?.seekTo(targetMs)
                                positionMsState.longValue = targetMs
                            },
                            onLyricsChange = {
                                val safe = it.replace("\u0000", "").take(ImportValidation.MAX_LYRICS_CHARS)
                                lyrics = safe
                                prefs(context).edit().putString("lyrics", safe).apply()
                            }
                        )
                    }

                    showFullPlayer && currentTrack != null -> FullPlayerScreen(
                        track = currentTrack,
                        playing = isPlaying,
                        loading = isResolving || isDownloadingTrack,
                        statusLine = statusMessage,
                        positionState = positionMsState,
                        durationState = durationMsState,
                        scrubbing = isScrubbing,
                        scrubPositionState = scrubPositionState,
                        shuffleEnabled = shuffleEnabled,
                        repeatMode = repeatMode,
                        playbackSpeed = playbackSpeed,
                        isFavorite = favoriteKeys.contains(canonicalTrackKey(currentTrack.uri)),
                        showStats = showStats,
                        largeArtwork = useLargeArtwork,
                        lowMemory = liteMode,
                        expandedDescription = showDescription,
                        videoMode = isVideoMode,
                        player = controller,
                        eqActive = eqState.enabled && eqState.available,
                        hasLyrics = timedLyrics.isNotEmpty() || lyrics.isNotBlank(),
                        deviceVolume = deviceVolume,
                        songVolume = songVolume,
                        onDeviceVolume = { value ->
                            deviceVolume = value.coerceIn(0f, 1f)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (deviceVolume * maxDeviceVolume).toInt(), 0)
                        },
                        onSongVolume = { value ->
                            songVolume = value.coerceIn(0f, 1f)
                            controller?.volume = songVolume
                        },
                        upcomingCount = queueState.upcomingCount,
                        onBack = { showFullPlayer = false },
                        onPlayPause = { QueueCoordinator.togglePlayPause() },
                        onNext = { QueueCoordinator.skipNext() },
                        onPrevious = { QueueCoordinator.skipPrevious() },
                        onSeekBack = { seekBy(-10_000L) },
                        onSeekForward = { seekBy(10_000L) },
                        onLyrics = { showLyricsOverlay = true },
                        onEqualizer = { showEqualizerOverlay = true },
                        onSeekStart = { isScrubbing = true },
                        onSeekChange = { scrubPositionState.floatValue = it },
                        onSeekFinish = { progress ->
                            val targetMs = (progress * durationMsState.longValue).toLong().coerceAtLeast(0L)
                            controller?.seekTo(targetMs)
                            positionMsState.longValue = targetMs
                            isScrubbing = false
                        },
                        onShuffle = {
                            val next = !shuffleEnabled
                            shuffleEnabled = next
                            controller?.shuffleModeEnabled = next
                        },
                        onRepeat = {
                            val next = (repeatMode + 1) % 3
                            repeatMode = next
                            controller?.repeatMode = when (next) {
                                1 -> Player.REPEAT_MODE_ALL
                                2 -> Player.REPEAT_MODE_ONE
                                else -> Player.REPEAT_MODE_OFF
                            }
                        },
                        onSpeed = { showSpeedDialog = true },
                        onFavorite = { toggleFavorite(currentTrack) },
                        onAddToPlaylist = { addToPlaylistTrack = currentTrack },
                        onDownload = { enqueueDownload(currentTrack) },
                        onQueue = { showQueue = true },
                        onVideo = { isVideoMode = QueueCoordinator.toggleVideoMode() },
                        onDescription = { showDescription = !showDescription },
                        onShare = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, onlineTrackReference(currentTrack.uri)?.second ?: currentTrack.uri)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(send, "Share track"))
                            }.onFailure {
                                localNotice = "No app available to share this track."
                            }
                        }
                    )

                    openPlaylist != null -> PlaylistDetailScreen(
                        playlist = openPlaylist,
                        lowMemory = liteMode,
                        onBack = { openPlaylistId = null },
                        onPlayAll = { shuffled -> playPlaylistTracks(openPlaylist, shuffled) },
                        onPlayFromIndex = { index -> playCollection(openPlaylist.tracks, index) },
                        onAddPlaylistToQueue = { addPlaylistToQueue(openPlaylist) },
                        onAddTrackNext = { QueueCoordinator.addUserTrack(it, playNext = true) },
                        onAddTrackQueue = { QueueCoordinator.addUserTrack(it, playNext = false) },
                        onRemoveTrack = { track ->
                            updatePlaylists { PlaylistReducer.removeTrack(it, openPlaylist.id, track.uri) }
                        },
                        onMoveTrack = { fromIdx, toIdx ->
                            updatePlaylists { PlaylistReducer.moveTrack(it, openPlaylist.id, fromIdx, toIdx) }
                        },
                        onSortTracks = { mode ->
                            updatePlaylists { PlaylistReducer.sortTracks(it, openPlaylist.id, mode) }
                        },
                        onExportJson = { exportPlaylistJson(openPlaylist) },
                        onShareJson = { sharePlaylistJson(openPlaylist) },
                        onEdit = { editingPlaylist = openPlaylist },
                        onDuplicate = {
                            updatePlaylists { PlaylistReducer.duplicate(it, openPlaylist.id) }
                            localNotice = "Duplicated \"${openPlaylist.name}\"."
                        },
                        onClearTracks = {
                            updatePlaylists { PlaylistReducer.clearTracks(it, openPlaylist.id) }
                        },
                        onDelete = { deletingPlaylist = openPlaylist }
                    )

                    tab == 0 -> HomeScreen(
                        sections = homeSections,
                        loading = !homeLoaded,
                        lowMemory = liteMode,
                        onSearch = { tab = 1 },
                        onPlayTrack = { track -> playSeedFromDiscovery(track) },
                        onPlayNext = { QueueCoordinator.addUserTrack(it, playNext = true) },
                        onAddQueue = { QueueCoordinator.addUserTrack(it, playNext = false) },
                        onAddToPlaylist = { addToPlaylistTrack = it }
                    )

                    tab == 1 -> DiscoverScreen(
                        query = query,
                        results = searchResults,
                        status = if (isResolving) statusMessage else searchStatus,
                        loading = isSearching || isResolving,
                        compactRows = compactRows,
                        showStats = showStats,
                        suggestions = suggestionTracks,
                        suggestionLoading = isSuggesting,
                        showSuggestions = !hasSubmittedSearch,
                        liteMode = liteMode,
                        onSearch = { submittedQuery ->
                            val normalized = submittedQuery.trim()
                            if (normalized.isNotBlank()) {
                                hasSubmittedSearch = true
                                searchResults = emptyList()
                                scope.launch {
                                    isSearching = true
                                    searchStatus = "Searching music…"
                                    try {
                                        searchResults = if (
                                            suggestionQuery.equals(normalized, ignoreCase = true) &&
                                            suggestionTracks.isNotEmpty()
                                        ) {
                                            suggestionTracks
                                        } else {
                                            MusicProviderManager.search(normalized).map(::toAeriTrack)
                                        }
                                        searchStatus = if (searchResults.isEmpty()) {
                                            "No music results found. Try another search."
                                        } else {
                                            "${searchResults.size} tracks found · tap one to listen"
                                        }
                                    } catch (error: Exception) {
                                        searchStatus = error.message?.take(150) ?: "Search failed. Check your connection."
                                    } finally {
                                        isSearching = false
                                    }
                                }
                            }
                        },
                        onSuggestionPlay = { track ->
                            hasSubmittedSearch = true
                            playSeedFromDiscovery(track)
                        },
                        onQueryChange = {
                            query = it
                            hasSubmittedSearch = false
                            searchResults = emptyList()
                        },
                        onPlayTrack = { track -> playSeedFromDiscovery(track) },
                        onDownload = { enqueueDownload(it) },
                        onFavorite = { toggleFavorite(it) },
                        onAddQueue = { QueueCoordinator.addUserTrack(it, playNext = false) },
                        onPlayNext = { QueueCoordinator.addUserTrack(it, playNext = true) },
                        onAddToPlaylist = { addToPlaylistTrack = it },
                        favoriteKeys = favoriteKeys
                    )

                    else -> LibraryScreen(
                        playlists = playlists,
                        localTracks = localTracks,
                        favoritesCount = favoriteKeys.size,
                        favoriteTracks = favoriteTracks,
                        filter = libraryFilter,
                        lowMemory = liteMode,
                        onFilterChange = { libraryFilter = it },
                        onImport = {
                            runCatching {
                                importPicker.launch(arrayOf("audio/*"))
                            }.onFailure {
                                localNotice = "No file picker app is available to import audio."
                            }
                        },
                        onPlayLocal = { index -> playCollection(localTracks, index) },
                        onPlayFavorite = { track ->
                            val idx = favoriteTracks.indexOfFirst { canonicalTrackKey(it.uri) == canonicalTrackKey(track.uri) }
                                .coerceAtLeast(0)
                            playCollection(favoriteTracks, idx)
                        },
                        onAddToPlaylist = { addToPlaylistTrack = it },
                        onRemoveLocal = { track ->
                            val updated = localTracks.filterNot { it.uri == track.uri }
                            localTracks = updated
                            scope.launch(Dispatchers.IO) { saveLocalTracks(context, updated) }
                        },
                        onCreatePlaylist = {
                            pendingTrackForNewPlaylist = null
                            showCreatePlaylistDialog = true
                        },
                        onImportJson = {
                            jsonImportError = ""
                            showImportJsonDialog = true
                        },
                        onImportSpotify = {
                            spotifyError = ""
                            showImportSpotifyDialog = true
                        },
                        onExportAllPlaylists = { exportAllPlaylistsJson() },
                        onOpenPlaylist = { openPlaylistId = it.id },
                        onPlayPlaylist = { pl, shuffled -> playPlaylistTracks(pl, shuffled) },
                        onAddPlaylistToQueue = { addPlaylistToQueue(it) },
                        onExportPlaylist = { exportPlaylistJson(it) },
                        onSharePlaylistJson = { sharePlaylistJson(it) },
                        onDuplicatePlaylist = { pl ->
                            updatePlaylists { PlaylistReducer.duplicate(it, pl.id) }
                            localNotice = "Duplicated \"${pl.name}\"."
                        },
                        onEditPlaylist = { editingPlaylist = it },
                        onDeletePlaylist = { deletingPlaylist = it }
                    )
                }
            }
        }

        if (showQueue) {
            QueueBottomSheet(
                queueState = queueState,
                lowMemory = liteMode,
                onDismiss = { showQueue = false },
                onPlayItem = { queueItemId ->
                    QueueCoordinator.playQueueItem(queueItemId)
                },
                onRemoveItem = { queueItemId ->
                    QueueCoordinator.removeQueueItem(queueItemId)
                },
                onMoveItem = { fromIndex, toIndex ->
                    QueueCoordinator.moveQueueItem(fromIndex, toIndex)
                },
                onClearUpcoming = { includeUserQueue ->
                    QueueCoordinator.clearUpcoming(includeUserQueue)
                }
            )
        }

        if (showSpeedDialog) {
            AlertDialog(
                onDismissRequest = { showSpeedDialog = false },
                title = { Text("Playback speed") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { speed ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    playbackSpeed = speed
                                    controller?.setPlaybackSpeed(speed)
                                    showSpeedDialog = false
                                }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${speed}×", modifier = Modifier.weight(1f))
                                if (playbackSpeed == speed) {
                                    Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSpeedDialog = false }) { Text("Close") }
                }
            )
        }

        val targetForPlaylist = addToPlaylistTrack
        if (targetForPlaylist != null) {
            AddToPlaylistSheet(
                track = targetForPlaylist,
                playlists = playlists,
                lowMemory = liteMode,
                onDismiss = { addToPlaylistTrack = null },
                onSelectPlaylist = { pl ->
                    val (updated, added) = PlaylistReducer.addTrack(playlists, pl.id, targetForPlaylist)
                    if (added) {
                        savePlaylists(updated)
                        localNotice = "Added to \"${pl.name}\"."
                    } else {
                        localNotice = "Already in \"${pl.name}\"."
                    }
                    addToPlaylistTrack = null
                },
                onCreatePlaylistWithTrack = {
                    pendingTrackForNewPlaylist = targetForPlaylist
                    addToPlaylistTrack = null
                    showCreatePlaylistDialog = true
                }
            )
        }

        if (showCreatePlaylistDialog) {
            CreateOrEditPlaylistDialog(
                title = "New playlist",
                confirmLabel = "Create",
                onDismiss = {
                    showCreatePlaylistDialog = false
                    pendingTrackForNewPlaylist = null
                },
                onConfirm = { name, desc ->
                    val initialTracks = listOfNotNull(pendingTrackForNewPlaylist)
                    val (updated, created) = PlaylistReducer.create(playlists, name, desc, initialTracks)
                    if (created != null) {
                        savePlaylists(updated)
                        localNotice = if (initialTracks.isNotEmpty()) {
                            "Created \"${created.name}\" and added track."
                        } else {
                            "Created \"${created.name}\"."
                        }
                    }
                    showCreatePlaylistDialog = false
                    pendingTrackForNewPlaylist = null
                }
            )
        }

        val editTarget = editingPlaylist
        if (editTarget != null) {
            CreateOrEditPlaylistDialog(
                initialName = editTarget.name,
                initialDescription = editTarget.description,
                title = "Edit playlist",
                confirmLabel = "Save",
                onDismiss = { editingPlaylist = null },
                onConfirm = { name, desc ->
                    updatePlaylists { PlaylistReducer.rename(it, editTarget.id, name, desc) }
                    editingPlaylist = null
                }
            )
        }

        val deleteTarget = deletingPlaylist
        if (deleteTarget != null) {
            AlertDialog(
                onDismissRequest = { deletingPlaylist = null },
                containerColor = AuralisSurfaceElevated,
                title = { Text("Delete playlist?", color = AuralisTextPrimary, fontWeight = FontWeight.Bold) },
                text = { Text("\"${deleteTarget.name}\" (${deleteTarget.trackCount} tracks) will be permanently deleted.", color = AuralisTextSecondary) },
                confirmButton = {
                    Button(
                        onClick = {
                            updatePlaylists { PlaylistReducer.delete(it, deleteTarget.id) }
                            if (openPlaylistId == deleteTarget.id) openPlaylistId = null
                            deletingPlaylist = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E), contentColor = Color.White)
                    ) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { deletingPlaylist = null }) { Text("Cancel") }
                }
            )
        }

        if (showImportJsonDialog) {
            ImportJsonPlaylistDialog(
                isImporting = isImportingJson,
                errorMessage = jsonImportError,
                onClearError = { jsonImportError = "" },
                onDismiss = {
                    if (!isImportingJson) {
                        jsonImportError = ""
                        showImportJsonDialog = false
                    }
                },
                onPickFile = {
                    jsonImportError = ""
                    runCatching {
                        importJsonLauncher.launch(arrayOf("application/json", "text/*"))
                    }.onFailure {
                        jsonImportError = "No file picker app is available."
                    }
                },
                onImportRawJson = { raw -> importPlaylistsFromJson(raw) }
            )
        }

        if (showImportSpotifyDialog) {
            ImportSpotifyPlaylistDialog(
                isImporting = spotifyImportJob != null,
                progressText = spotifyProgressText,
                progressFraction = spotifyProgressFraction,
                errorMessage = spotifyError,
                onClearError = { spotifyError = "" },
                onDismiss = {
                    spotifyError = ""
                    showImportSpotifyDialog = false
                },
                onCancelImport = { spotifyImportJob?.cancel() },
                onPickCsvFile = {
                    spotifyError = ""
                    runCatching {
                        importCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "application/csv", "text/*"))
                    }.onFailure {
                        spotifyError = "No file picker app is available."
                    }
                },
                onImportUrl = { url -> runSpotifyImport { SpotifyPlaylistImporter.fetchMetadata(url) } },
                onImportCsv = { name, csv ->
                    runSpotifyImport {
                        SpotifyPlaylistImporter.parseCsv(csv, name)
                            ?: throw IllegalArgumentException("Could not parse CSV. Include a 'Track Name' header column and at least one song.")
                    }
                }
            )
        }

        val activeNotice = localNotice.ifBlank { coordinatorNotice }
        if (activeNotice.isNotBlank()) {
            AlertDialog(
                onDismissRequest = {
                    localNotice = ""
                    QueueCoordinator.clearNotice()
                },
                title = { Text("Auralis") },
                text = { Text(activeNotice) },
                confirmButton = {
                    TextButton(onClick = {
                        localNotice = ""
                        QueueCoordinator.clearNotice()
                    }) { Text("Got it") }
                }
            )
        }
    }
}

@Composable
private fun ArtworkView(
    url: String,
    modifier: Modifier = Modifier,
    radius: Dp = 18.dp,
    lowMemory: Boolean = false
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(radius))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            val context = LocalContext.current
            val requestSize = if (lowMemory) 256 else 480
            val imageRequest = remember(url, lowMemory) {
                ImageRequest.Builder(context)
                    .data(url)
                    .size(requestSize, requestSize)
                    .crossfade(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .networkCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = "Track artwork",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

@Composable
private fun MiniPlayerBar(
    track: AeriTrack,
    playing: Boolean,
    positionState: LongState,
    durationState: LongState,
    lowMemory: Boolean = false,
    onOpen: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
    onDismissAndClear: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val dismissThresholdPx = with(density) { 46.dp.toPx() }
    val offsetY = remember { Animatable(0f) }
    val latestOnDismiss = rememberUpdatedState(onDismissAndClear)

    val progress by remember {
        derivedStateOf {
            val dur = durationState.longValue
            if (dur > 0L) (positionState.longValue.toFloat() / dur).coerceIn(0f, 1f) else 0f
        }
    }

    Surface(
        color = AuralisSurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .graphicsLayer {
                translationY = offsetY.value
                alpha = (1f - (offsetY.value / (dismissThresholdPx * 2.2f))).coerceIn(0.25f, 1f)
            }
            .clip(RoundedCornerShape(14.dp))
            .pointerInput(track.uri) {
                detectVerticalDragGestures(
                    onVerticalDrag = { change, dragAmount ->
                        val next = (offsetY.value + dragAmount).coerceAtLeast(0f)
                        if (next > 0f || offsetY.value > 0f) {
                            change.consume()
                            scope.launch { offsetY.snapTo(next) }
                        }
                    },
                    onDragEnd = {
                        if (offsetY.value >= dismissThresholdPx) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            scope.launch {
                                offsetY.animateTo(dismissThresholdPx * 2.6f, tween(if (lowMemory) 90 else 150))
                                latestOnDismiss.value()
                                offsetY.snapTo(0f)
                            }
                        } else {
                            scope.launch {
                                offsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            offsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                        }
                    }
                )
            }
            .clickable(onClick = onOpen)
    ) {
        Column {
            // Subtle swipe-down handle hint
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.22f))
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArtworkView(track.thumbnailUrl, Modifier.size(44.dp), 9.dp, lowMemory)
                Spacer(Modifier.width(11.dp))
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        track.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,
                        color = AuralisTextPrimary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        track.artist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = AuralisTextSecondary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                MiniPlayerAction(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    "Play or pause",
                    onPlayPause,
                    Color.White
                )
                MiniPlayerAction(Icons.Default.SkipNext, "Next track", onNext, AuralisTextPrimary)
            }
            // Minimal Spotify-style hairline linear progress bar scaled on GPU (zero layout re-measure)
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            scaleX = progress
                        }
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White)
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun DiscoverScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<AeriTrack>,
    status: String,
    loading: Boolean,
    compactRows: Boolean,
    showStats: Boolean,
    suggestions: List<AeriTrack>,
    suggestionLoading: Boolean,
    showSuggestions: Boolean,
    liteMode: Boolean,
    onSearch: (String) -> Unit,
    onSuggestionPlay: (AeriTrack) -> Unit,
    onPlayTrack: (AeriTrack) -> Unit,
    onDownload: (AeriTrack) -> Unit,
    onFavorite: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit,
    favoriteKeys: Set<String>
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    fun submitSearch() {
        val text = query.trim()
        if (text.isNotBlank() && !loading) {
            focusManager.clearFocus()
            keyboardController?.hide()
            onSearch(text)
        }
    }
    val showLiveSuggestions = showSuggestions && query.trim().length >= 2

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Surface(
            color = AuralisSurfaceElevated,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, AuralisHairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier.padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                TextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search songs, artists…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    )
                )
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search")
                    }
                }
                IconButton(onClick = { submitSearch() }, enabled = query.isNotBlank() && !loading) {
                    Icon(Icons.Default.Search, contentDescription = "Search")
                }
            }
        }
        AnimatedVisibility(
            visible = showLiveSuggestions && (suggestionLoading || suggestions.isNotEmpty()),
            enter = fadeIn(tween(if (liteMode) 90 else 170)) + expandVertically(tween(if (liteMode) 90 else 170)),
            exit = fadeOut(tween(100)) + shrinkVertically(tween(100))
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).animateContentSize(tween(if (liteMode) 90 else 170))
            ) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.ManageSearch, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            "QUICK SUGGESTIONS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(Modifier.weight(1f))
                        if (suggestionLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 1.8.dp)
                        }
                    }
                    suggestions.take(5).forEach { track ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    onSuggestionPlay(track)
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ArtworkView(track.thumbnailUrl, Modifier.size(40.dp), 10.dp, lowMemory = liteMode)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                            }
                            Icon(Icons.Default.PlayArrow, "Play suggestion", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (suggestions.isNotEmpty()) {
                        TextButton(onClick = { submitSearch() }, modifier = Modifier.align(Alignment.End)) {
                            Text("See all results")
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Default.ArrowForward, null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        if (!showLiveSuggestions) {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("DISCOVER", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.6.sp)
                    Text("Find your next repeat.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.MusicNote, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("MUSIC", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            if (loading) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (results.isEmpty() && !showLiveSuggestions) {
            Column(Modifier.fillMaxWidth().padding(top = 38.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
                Spacer(Modifier.height(12.dp))
                Text("Find your next favourite", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Search songs, artists, albums and mixes.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (results.isNotEmpty() && !showLiveSuggestions) {
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(if (compactRows) 7.dp else 10.dp)
            ) {
                items(results, key = { canonicalTrackKey(it.uri) }) { track ->
                    TrackCard(
                        track = track,
                        compact = compactRows,
                        showStats = showStats,
                        favorite = favoriteKeys.contains(canonicalTrackKey(track.uri)),
                        lowMemory = liteMode,
                        onClick = { onPlayTrack(track) },
                        onPlay = { onPlayTrack(track) },
                        onDownload = { onDownload(track) },
                        onFavorite = { onFavorite(track) },
                        onAddQueue = { onAddQueue(track) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    sections: List<Pair<String, List<AeriTrack>>>,
    loading: Boolean,
    lowMemory: Boolean,
    onSearch: () -> Unit,
    onPlayTrack: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("YOUR MUSIC, IN MOTION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.3.sp)
                Text("Made for you", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Search music") }
        }
        HomeDiscovery(sections, loading, lowMemory, onPlayTrack, onAddQueue, onPlayNext, onAddToPlaylist)
    }
}

@Composable
private fun SettingsHub(
    eqSummary: String,
    onEqualizer: () -> Unit,
    onDisplay: () -> Unit,
    onDownloads: () -> Unit,
    onLyrics: () -> Unit,
    onAbout: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
        Text("AUDIO & APP", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(2.dp))
        Text("Sound & preferences", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = AuralisTextPrimary)
        Text("Tune audio, offline storage, lyrics and layout.", color = AuralisTextSecondary)
        Spacer(Modifier.height(20.dp))
        SettingsEntry(Icons.Default.Equalizer, "Equalizer", eqSummary, onEqualizer)
        SettingsEntry(Icons.Default.Tune, "Display & playback", "Lite mode, compact rows, stats and artwork size", onDisplay)
        SettingsEntry(Icons.Default.Download, "Downloads", "Manage music saved for offline listening", onDownloads)
        SettingsEntry(Icons.Default.Lyrics, "Lyrics", "Synced lyrics, manual paste and LRC support", onLyrics)
        SettingsEntry(Icons.Default.Info, "About Auralis", "Version, updates and app information", onAbout)
    }
}

@Composable
private fun SettingsEntry(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 15.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(AuralisSurfaceElevated),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = AuralisTextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AuralisTextSecondary)
        }
        Icon(Icons.Default.ChevronRight, null, tint = AuralisTextSecondary)
    }
    HorizontalDivider(color = AuralisHairline)
}

@Composable
private fun HomeDiscovery(
    sections: List<Pair<String, List<AeriTrack>>>,
    loading: Boolean,
    lowMemory: Boolean,
    onPlayTrack: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit
) {
    if (loading) {
        Column(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text("Building your music catalogue…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    if (sections.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.Explore, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
            Spacer(Modifier.height(10.dp))
            Text("Your next favourite starts here", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Search for an artist or song to build your recommendations.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val catalogue = remember(sections) {
        sections.flatMap { it.second }.distinctBy { canonicalTrackKey(it.uri) }.take(6)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        if (catalogue.isNotEmpty()) {
            item(key = "catalogue_grid") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Quick picks", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AuralisTextPrimary)
                    catalogue.chunked(2).forEach { rowTracks ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rowTracks.forEach { track ->
                                Surface(
                                    color = AuralisSurfaceElevated,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, AuralisHairline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(62.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onPlayTrack(track) }
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        ArtworkView(track.thumbnailUrl, Modifier.size(62.dp), 0.dp, lowMemory)
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            track.title,
                                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                                            color = AuralisTextPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                            if (rowTracks.size < 2) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        items(sections, key = { it.first }) { (title, tracks) ->
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    items(tracks, key = { canonicalTrackKey(it.uri) }) { track ->
                        var menuExpanded by remember(track.uri) { mutableStateOf(false) }
                        Row(
                            Modifier.width(292.dp)
                                .clip(RoundedCornerShape(17.dp))
                                .clickable { onPlayTrack(track) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ArtworkView(track.thumbnailUrl, Modifier.size(68.dp), 13.dp, lowMemory)
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                Text(formatDuration(track.durationSeconds), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box {
                                IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.MoreVert, "More options") }
                                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Play next") },
                                        leadingIcon = { Icon(Icons.Default.SkipNext, null) },
                                        onClick = { menuExpanded = false; onPlayNext(track) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add to queue") },
                                        leadingIcon = { Icon(Icons.Default.PlaylistAdd, null) },
                                        onClick = { menuExpanded = false; onAddQueue(track) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add to playlist") },
                                        leadingIcon = { Icon(Icons.Default.PlaylistPlay, null) },
                                        onClick = { menuExpanded = false; onAddToPlaylist(track) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackCard(
    track: AeriTrack,
    compact: Boolean,
    showStats: Boolean,
    favorite: Boolean,
    lowMemory: Boolean = false,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onFavorite: () -> Unit,
    onAddQueue: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToPlaylist: () -> Unit
) {
    var menuExpanded by remember(track.uri) { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(if (compact) 16.dp else 22.dp),
        modifier = Modifier.fillMaxWidth()
            .animateContentSize(animationSpec = tween(if (lowMemory) 100 else 170))
            .clickable(onClick = onClick)
    ) {
        Row(
            Modifier.padding(if (compact) 9.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkView(track.thumbnailUrl, Modifier.size(if (compact) 56.dp else 70.dp), if (compact) 13.dp else 17.dp, lowMemory)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    if (track.uploaderVerified) {
                        Spacer(Modifier.width(3.dp))
                        Icon(Icons.Default.Verified, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
                    }
                }
                if (showStats) {
                    Text(
                        listOfNotNull(
                            if (track.viewCount >= 0L) formatCount(track.viewCount) + " views" else null,
                            track.uploadDate.takeIf { it.isNotBlank() },
                            formatDuration(track.durationSeconds).takeIf { it != "—" }
                        ).joinToString("  ·  "),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = onPlay) {
                    Icon(Icons.Default.PlayCircle, contentDescription = "Play", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(29.dp))
                }
                Row {
                    IconButton(onClick = onFavorite, modifier = Modifier.size(34.dp)) {
                        Icon(
                            if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favourite",
                            tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDownload, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Download, contentDescription = "Download", modifier = Modifier.size(18.dp))
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More track actions", modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Play next") },
                                leadingIcon = { Icon(Icons.Default.SkipNext, null) },
                                onClick = { menuExpanded = false; onPlayNext() }
                            )
                            DropdownMenuItem(
                                text = { Text("Add to queue") },
                                leadingIcon = { Icon(Icons.Default.PlaylistAdd, null) },
                                onClick = { menuExpanded = false; onAddQueue() }
                            )
                            DropdownMenuItem(
                                text = { Text("Add to playlist") },
                                leadingIcon = { Icon(Icons.Default.PlaylistPlay, null) },
                                onClick = { menuExpanded = false; onAddToPlaylist() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    playlists: List<UserPlaylist>,
    localTracks: List<AeriTrack>,
    favoritesCount: Int,
    favoriteTracks: List<AeriTrack>,
    filter: Int,
    lowMemory: Boolean,
    onFilterChange: (Int) -> Unit,
    onImport: () -> Unit,
    onPlayLocal: (Int) -> Unit,
    onPlayFavorite: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit,
    onRemoveLocal: (AeriTrack) -> Unit,
    onCreatePlaylist: () -> Unit,
    onImportJson: () -> Unit,
    onImportSpotify: () -> Unit,
    onExportAllPlaylists: () -> Unit,
    onOpenPlaylist: (UserPlaylist) -> Unit,
    onPlayPlaylist: (UserPlaylist, Boolean) -> Unit,
    onAddPlaylistToQueue: (UserPlaylist) -> Unit,
    onExportPlaylist: (UserPlaylist) -> Unit,
    onSharePlaylistJson: (UserPlaylist) -> Unit,
    onDuplicatePlaylist: (UserPlaylist) -> Unit,
    onEditPlaylist: (UserPlaylist) -> Unit,
    onDeletePlaylist: (UserPlaylist) -> Unit
) {
    val tracks = if (filter == 0) localTracks else favoriteTracks
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Text("YOUR COLLECTION", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.6.sp)
        Text("Your library", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = filter == 2,
                    onClick = { onFilterChange(2) },
                    label = { Text("Playlists (${playlists.size})") },
                    leadingIcon = { Icon(Icons.Default.PlaylistPlay, null) }
                )
            }
            item {
                FilterChip(
                    selected = filter == 1,
                    onClick = { onFilterChange(1) },
                    label = { Text("Favourites ($favoritesCount)") },
                    leadingIcon = { Icon(Icons.Default.Favorite, null) }
                )
            }
            item {
                FilterChip(
                    selected = filter == 0,
                    onClick = { onFilterChange(0) },
                    label = { Text("On device") },
                    leadingIcon = { Icon(Icons.Default.FolderOpen, null) }
                )
            }
        }
        if (filter == 2) {
            PlaylistsListSection(
                playlists = playlists,
                lowMemory = lowMemory,
                modifier = Modifier.weight(1f),
                onCreateNew = onCreatePlaylist,
                onImportJson = onImportJson,
                onImportSpotify = onImportSpotify,
                onExportAll = onExportAllPlaylists,
                onOpenPlaylist = onOpenPlaylist,
                onPlayPlaylist = onPlayPlaylist,
                onAddPlaylistToQueue = onAddPlaylistToQueue,
                onExportPlaylist = onExportPlaylist,
                onSharePlaylistJson = onSharePlaylistJson,
                onDuplicatePlaylist = onDuplicatePlaylist,
                onEditPlaylist = onEditPlaylist,
                onDeletePlaylist = onDeletePlaylist
            )
        } else {
            if (filter == 0) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = onImport, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(17.dp)) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Import audio from this device")
                }
            }
            if (tracks.isEmpty()) {
                Spacer(Modifier.height(18.dp))
                EmptyStateCard(
                    icon = if (filter == 0) Icons.Default.LibraryMusic else Icons.Default.FavoriteBorder,
                    title = if (filter == 0) "Your library is waiting" else "No favourites yet",
                    subtitle = if (filter == 0) "Import music files from your phone. They stay available in Auralis." else "Tap the heart on a track to keep it here."
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    itemsIndexed(tracks, key = { _, track -> canonicalTrackKey(track.uri) }) { index, track ->
                        Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                ArtworkView(track.thumbnailUrl, Modifier.size(58.dp), 14.dp, lowMemory)
                                Spacer(Modifier.width(11.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { onAddToPlaylist(track) }) {
                                    Icon(Icons.Default.PlaylistAdd, "Add to playlist", tint = AuralisTextSecondary)
                                }
                                IconButton(onClick = {
                                    if (filter == 0) onPlayLocal(index) else onPlayFavorite(track)
                                }) { Icon(Icons.Default.PlayArrow, "Play", tint = MaterialTheme.colorScheme.primary) }
                                if (filter == 0) {
                                    IconButton(onClick = { onRemoveLocal(track) }) {
                                        Icon(Icons.Default.Close, "Remove from library")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsScreen(
    downloads: List<DownloadRecord>,
    onPlay: (DownloadRecord) -> Unit,
    onDelete: (DownloadRecord) -> Unit,
    onRefresh: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("OFFLINE LISTENING", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
                Text("Your downloads", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Refresh downloads") }
        }
        Text("Saved in Auralis's app-specific Music folder.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        if (downloads.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Default.Download,
                title = "Take your music offline",
                subtitle = "Use the download icon on a search result or on the player. Downloads continue through Android's download service."
            )
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                items(downloads, key = { it.id }) { item ->
                    val success = item.status == DownloadManager.STATUS_SUCCESSFUL
                    val progress = if (item.totalBytes > 0L) {
                        (item.downloadedBytes.toFloat() / item.totalBytes).coerceIn(0f, 1f)
                    } else 0f
                    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
                        Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                            ArtworkView(item.thumbnailUrl, Modifier.size(58.dp), 14.dp)
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                Text(item.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(downloadStatusLabel(item.status), style = MaterialTheme.typography.labelSmall, color = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                if (item.status == DownloadManager.STATUS_RUNNING || item.status == DownloadManager.STATUS_PENDING) {
                                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            IconButton(onClick = { if (success) onPlay(item) }) {
                                Icon(
                                    if (success) Icons.Default.PlayArrow else Icons.Default.Downloading,
                                    contentDescription = "Play downloaded track",
                                    tint = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDelete(item) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete download")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplaySettingsScreen(
    compactRows: Boolean,
    showStats: Boolean,
    largeArtwork: Boolean,
    liteMode: Boolean,
    onLiteMode: (Boolean) -> Unit,
    onCompactRows: (Boolean) -> Unit,
    onShowStats: (Boolean) -> Unit,
    onLargeArtwork: (Boolean) -> Unit
) {
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("LAYOUT & PERFORMANCE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
        Text("Display & playback", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = AuralisTextPrimary)
        Text("Auralis uses a unified dark obsidian theme tuned for music playback.", color = AuralisTextSecondary, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(6.dp))
        Surface(
            color = AuralisSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PreferenceSwitch("Lite mode", "Lower image memory use, fewer background updates and gentler animations.", liteMode, onLiteMode)
                HorizontalDivider(color = AuralisHairline)
                PreferenceSwitch("Compact search rows", "Fit more tracks on screen.", compactRows, onCompactRows)
                HorizontalDivider(color = AuralisHairline)
                PreferenceSwitch("Show track statistics", "Views, upload date and duration.", showStats, onShowStats)
                HorizontalDivider(color = AuralisHairline)
                PreferenceSwitch("Large player artwork", "Use a full-size cover on the now-playing screen.", largeArtwork, onLargeArtwork)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PreferenceSwitch(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Medium, color = AuralisTextPrimary)
            Text(subtitle, color = AuralisTextSecondary, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = AuralisTextSecondary,
                uncheckedTrackColor = AuralisSurfaceElevated
            )
        )
    }
}

@Composable
private fun EmptyStateCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(25.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier.size(76.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun FullPlayerScreen(
    track: AeriTrack,
    playing: Boolean,
    loading: Boolean,
    statusLine: String,
    positionState: LongState,
    durationState: LongState,
    scrubbing: Boolean,
    scrubPositionState: FloatState,
    shuffleEnabled: Boolean,
    repeatMode: Int,
    playbackSpeed: Float,
    isFavorite: Boolean,
    showStats: Boolean,
    largeArtwork: Boolean,
    lowMemory: Boolean,
    expandedDescription: Boolean,
    videoMode: Boolean,
    player: Player?,
    eqActive: Boolean,
    hasLyrics: Boolean,
    deviceVolume: Float,
    songVolume: Float,
    onDeviceVolume: (Float) -> Unit,
    onSongVolume: (Float) -> Unit,
    upcomingCount: Int,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onLyrics: () -> Unit,
    onEqualizer: () -> Unit,
    onSeekStart: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: (Float) -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onSpeed: () -> Unit,
    onFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownload: () -> Unit,
    onQueue: () -> Unit,
    onVideo: () -> Unit,
    onDescription: () -> Unit,
    onShare: () -> Unit
) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().background(AuralisBg)) {
        // Heavily downsampled background artwork isolated in its own GPU layer so scrolling & ticks stay smooth on low-end phones.
        if (track.thumbnailUrl.isNotBlank() && !videoMode) {
            val bgRequest = remember(track.thumbnailUrl, lowMemory) {
                ImageRequest.Builder(context)
                    .data(track.thumbnailUrl)
                    .size(if (lowMemory) 96 else 144, if (lowMemory) 96 else 144)
                    .crossfade(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = bgRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (lowMemory) 0.24f else 0.30f }
                    .then(if (lowMemory) Modifier else Modifier.blur(22.dp))
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                        AuralisBg.copy(alpha = 0.88f),
                        AuralisBg
                    )
                )
            )
        )
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.KeyboardArrowDown, "Close player", tint = AuralisTextPrimary, modifier = Modifier.size(30.dp))
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("NOW PLAYING", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.6.sp, color = AuralisTextSecondary, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (loading) statusLine else track.sourceLabel.ifBlank { "Auralis" },
                        style = MaterialTheme.typography.labelMedium,
                        color = AuralisTextPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onShare) {
                    Icon(Icons.Default.Share, "Share track", tint = AuralisTextPrimary, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            if (videoMode && track.videoUrl.isNotBlank()) {
                AndroidView(
                    factory = { viewContext ->
                        PlayerView(viewContext).apply {
                            useController = false
                            this.player = player
                        }
                    },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp))
                )
            } else {
                ArtworkView(
                    track.thumbnailUrl,
                    Modifier.fillMaxWidth()
                        .then(if (largeArtwork) Modifier.aspectRatio(1f) else Modifier.height(220.dp)),
                    22.dp
                )
            }
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = AuralisTextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            track.artist,
                            style = MaterialTheme.typography.titleMedium,
                            color = AuralisTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (track.uploaderVerified) {
                            Spacer(Modifier.width(5.dp))
                            Icon(Icons.Default.Verified, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                IconButton(onClick = onFavorite) {
                    Icon(
                        if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Add to favourites",
                        tint = if (isFavorite) MaterialTheme.colorScheme.primary else AuralisTextSecondary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            // Simple Spotify-style linear progress bar (no waveform)
            PlayerTimeline(
                positionState = positionState,
                durationState = durationState,
                scrubbing = scrubbing,
                scrubPositionState = scrubPositionState,
                onSeekStart = onSeekStart,
                onSeekChange = onSeekChange,
                onSeekFinish = onSeekFinish
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onShuffle) {
                    Icon(
                        Icons.Default.Shuffle,
                        "Shuffle",
                        tint = if (shuffleEnabled) MaterialTheme.colorScheme.primary else AuralisTextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.SkipPrevious, "Previous", tint = AuralisTextPrimary, modifier = Modifier.size(36.dp))
                }
                FilledIconButton(
                    onClick = onPlayPause,
                    enabled = !loading,
                    modifier = Modifier.size(68.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color.White,
                        contentColor = AuralisBg,
                        disabledContainerColor = Color.White.copy(alpha = 0.6f),
                        disabledContentColor = AuralisBg
                    )
                ) {
                    if (loading) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp, color = AuralisBg)
                    } else {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", modifier = Modifier.size(36.dp))
                    }
                }
                IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.SkipNext, "Next", tint = AuralisTextPrimary, modifier = Modifier.size(36.dp))
                }
                IconButton(onClick = onRepeat) {
                    Icon(
                        if (repeatMode == 2) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        "Repeat",
                        tint = if (repeatMode > 0) MaterialTheme.colorScheme.primary else AuralisTextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onSeekBack) {
                    Icon(Icons.Default.Replay10, null, tint = AuralisTextSecondary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("10s", color = AuralisTextSecondary, style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.width(12.dp))
                TextButton(onClick = onSpeed) {
                    Icon(Icons.Default.Speed, null, tint = AuralisTextSecondary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${playbackSpeed}×", color = AuralisTextSecondary, style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.width(12.dp))
                TextButton(onClick = onSeekForward) {
                    Text("10s", color = AuralisTextSecondary, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.Forward10, null, tint = AuralisTextSecondary, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PlayerActionButton(Icons.Default.QueueMusic, "Queue", onQueue, Modifier.weight(1f), count = upcomingCount)
                PlayerActionButton(
                    Icons.Default.Equalizer,
                    "EQ",
                    onEqualizer,
                    Modifier.weight(1f),
                    highlighted = eqActive
                )
                PlayerActionButton(
                    Icons.Default.Lyrics,
                    "Lyrics",
                    onLyrics,
                    Modifier.weight(1f),
                    highlighted = hasLyrics
                )
                PlayerActionButton(Icons.Default.PlaylistAdd, "Playlist", onAddToPlaylist, Modifier.weight(1f))
                PlayerActionButton(Icons.Default.Download, "Save", onDownload, Modifier.weight(1f))
                if (track.videoUrl.isNotBlank()) {
                    PlayerActionButton(Icons.Default.OndemandVideo, if (videoMode) "Audio" else "Video", onVideo, Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(14.dp))
            Surface(color = AuralisSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.VolumeUp, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Device volume", modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium, color = AuralisTextPrimary, style = MaterialTheme.typography.bodySmall)
                        Text("${(deviceVolume * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = AuralisTextSecondary)
                    }
                    Slider(
                        value = deviceVolume,
                        onValueChange = onDeviceVolume,
                        modifier = Modifier.fillMaxWidth(),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                        )
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.GraphicEq, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Song volume", modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium, color = AuralisTextPrimary, style = MaterialTheme.typography.bodySmall)
                        Text("${(songVolume * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = AuralisTextSecondary)
                    }
                    Slider(
                        value = songVolume,
                        onValueChange = onSongVolume,
                        modifier = Modifier.fillMaxWidth(),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                        )
                    )
                }
            }
            if (showStats) {
                Spacer(Modifier.height(12.dp))
                Surface(color = AuralisSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("TRACK DETAILS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            DetailMetric("Views", formatCount(track.viewCount))
                            DetailMetric("Likes", formatCount(track.likeCount))
                            DetailMetric("Length", formatDuration(track.durationSeconds))
                        }
                        if (track.uploadDate.isNotBlank()) {
                            Text("Uploaded  " + track.uploadDate, color = AuralisTextSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (track.description.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Surface(color = AuralisSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth().clickable(onClick = onDescription), verticalAlignment = Alignment.CenterVertically) {
                            Text("About this track", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = AuralisTextPrimary)
                            Icon(if (expandedDescription) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = AuralisTextSecondary)
                        }
                        if (expandedDescription) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                Html.fromHtml(track.description, Html.FROM_HTML_MODE_COMPACT).toString().trim(),
                                color = AuralisTextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(26.dp))
        }
    }
}

@Composable
private fun PlayerActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    highlighted: Boolean = false
) {
    val tint = if (highlighted) MaterialTheme.colorScheme.primary else AuralisTextSecondary
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(21.dp))
        Text(
            if (count != null && count > 0) "$label ($count)" else label,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            color = tint,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

/**
 * Simple Spotify-style linear seek bar (thin rounded track, solid active fill, crisp minimal dot thumb).
 */
@Composable
private fun PlayerTimeline(
    positionState: LongState,
    durationState: LongState,
    scrubbing: Boolean,
    scrubPositionState: FloatState,
    onSeekStart: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: (Float) -> Unit
) {
    val positionMs = positionState.longValue
    val durationMs = durationState.longValue
    val scrubPosition = scrubPositionState.floatValue
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val displayProgress = if (scrubbing) scrubPosition.coerceIn(0f, 1f) else progress
    val latestOnSeekStart = rememberUpdatedState(onSeekStart)
    val latestOnSeekChange = rememberUpdatedState(onSeekChange)
    val latestOnSeekFinish = rememberUpdatedState(onSeekFinish)
    val latestDurationMs = rememberUpdatedState(durationMs)
    var barWidthPx by remember { mutableFloatStateOf(1f) }
    var dragProgress by remember { mutableFloatStateOf(progress) }

    LaunchedEffect(progress, scrubbing) {
        if (!scrubbing) dragProgress = progress
    }

    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .onSizeChanged { if (it.width > 0) barWidthPx = it.width.toFloat() }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (latestDurationMs.value <= 0L) return@detectTapGestures
                        val fraction = (offset.x / barWidthPx).coerceIn(0f, 1f)
                        dragProgress = fraction
                        latestOnSeekFinish.value(fraction)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (latestDurationMs.value > 0L) {
                                val fraction = (offset.x / barWidthPx).coerceIn(0f, 1f)
                                dragProgress = fraction
                                latestOnSeekStart.value()
                                latestOnSeekChange.value(fraction)
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            if (latestDurationMs.value > 0L) {
                                change.consume()
                                val fraction = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                                dragProgress = fraction
                                latestOnSeekChange.value(fraction)
                            }
                        },
                        onDragEnd = {
                            if (latestDurationMs.value > 0L) {
                                latestOnSeekFinish.value(dragProgress)
                            }
                        },
                        onDragCancel = {
                            if (latestDurationMs.value > 0L) {
                                latestOnSeekFinish.value(dragProgress)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.CenterStart
        ) {
            // Inactive linear track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.18f))
            )
            // Active fill updated strictly on the GPU via scaleX (zero layout re-measure jitter)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        scaleX = displayProgress
                    }
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (scrubbing) MaterialTheme.colorScheme.primary else Color.White)
            )
            // Minimal circular thumb positioned strictly via GPU translationX
            val density = LocalDensity.current
            val thumbSizeDp = if (scrubbing) 14.dp else 11.dp
            val thumbSizePx = with(density) { thumbSizeDp.toPx() }
            val thumbCenterPx = (barWidthPx * displayProgress)
                .coerceIn(thumbSizePx / 2f, (barWidthPx - thumbSizePx / 2f).coerceAtLeast(thumbSizePx / 2f))
            Box(
                modifier = Modifier
                    .graphicsLayer { translationX = thumbCenterPx - thumbSizePx / 2f }
                    .size(thumbSizeDp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                formatTime(if (scrubbing) (displayProgress * durationMs).toLong() else positionMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = AuralisTextSecondary
            )
            Text(
                formatTime(durationMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = AuralisTextSecondary
            )
        }
    }
}

@Composable
private fun DetailMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun LyricsScreen(
    trackTitle: String,
    trackArtist: String,
    artworkUrl: String,
    lowMemory: Boolean,
    lyrics: String,
    timedLyrics: List<TimedLyric>,
    lyricsStatus: String,
    positionState: LongState,
    onBack: (() -> Unit)?,
    onSeekTo: (Long) -> Unit,
    onLyricsChange: (String) -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var showEditor by remember { mutableStateOf(false) }
    val glowColor = MaterialTheme.colorScheme.primary

    val parsedFallback = remember(lyrics) {
        if (timedLyrics.isEmpty() && lyrics.contains('[')) LyricParser.parseSyncedLyrics(lyrics) else emptyList()
    }
    val displayTimed = if (timedLyrics.isNotEmpty()) timedLyrics else parsedFallback
    val activeIndex by remember(displayTimed) {
        derivedStateOf {
            LyricParser.activeIndex(displayTimed, positionState.longValue).coerceAtLeast(0)
        }
    }

    // Center the active line smoothly inside the viewport as lyrics progress.
    LaunchedEffect(activeIndex, displayTimed.size) {
        if (displayTimed.isNotEmpty()) {
            val target = activeIndex.coerceIn(0, displayTimed.lastIndex)
            val viewportHeight = listState.layoutInfo.viewportSize.height
            val centerOffset = if (viewportHeight > 0) -(viewportHeight / 3) else 0
            listState.animateScrollToItem(index = target, scrollOffset = centerOffset)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(AuralisBg)) {
        // Full-bleed blurred album artwork background (downsampled for silky low-end smoothness)
        if (artworkUrl.isNotBlank()) {
            val bgRequest = remember(artworkUrl, lowMemory) {
                ImageRequest.Builder(context)
                    .data(artworkUrl)
                    .size(if (lowMemory) 110 else 180, if (lowMemory) 110 else 180)
                    .crossfade(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = bgRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.12f
                        scaleY = 1.12f
                        alpha = if (lowMemory) 0.42f else 0.56f
                    }
                    .then(if (lowMemory) Modifier else Modifier.blur(28.dp))
            )
        }

        // Subtle dark atmospheric gradient scrim so glowing white text is always effortless to read
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xB8090A0F),
                        Color(0x88090A0F),
                        Color(0xCC090A0F),
                        Color(0xF0090A0F)
                    )
                )
            )
        )

        Column(modifier = Modifier.fillMaxSize()) {
            // Minimal header floating over blurred album art
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Close lyrics", tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                } else {
                    Spacer(Modifier.width(10.dp))
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = if (onBack != null) Alignment.CenterHorizontally else Alignment.Start) {
                    Text(
                        text = trackTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOfNotNull(trackArtist.takeIf { it.isNotBlank() }, lyricsStatus).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { showEditor = !showEditor }) {
                    Icon(
                        if (showEditor) Icons.Default.Check else Icons.Default.EditNote,
                        contentDescription = if (showEditor) "Done editing" else "Paste or edit lyrics",
                        tint = Color.White
                    )
                }
            }

            if (displayTimed.isNotEmpty()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                    contentPadding = PaddingValues(top = 120.dp, bottom = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    itemsIndexed(displayTimed, key = { index, line -> "${line.timeMs}_$index" }) { index, line ->
                        val isActive = index == activeIndex
                        val distance = kotlin.math.abs(index - activeIndex)
                        val targetScale = if (isActive) 1.05f else if (distance == 1) 0.96f else 0.92f
                        val targetAlpha = when {
                            isActive -> 1f
                            distance == 1 -> 0.56f
                            distance == 2 -> 0.36f
                            else -> 0.22f
                        }
                        val animDuration = if (lowMemory) 140 else 280
                        val scale by animateFloatAsState(
                            targetValue = targetScale,
                            animationSpec = tween(durationMillis = animDuration),
                            label = "lyricScale"
                        )
                        val alpha by animateFloatAsState(
                            targetValue = targetAlpha,
                            animationSpec = tween(durationMillis = animDuration),
                            label = "lyricAlpha"
                        )
                        val textColor by animateColorAsState(
                            targetValue = if (isActive) Color.White else Color.White.copy(alpha = 0.92f),
                            animationSpec = tween(durationMillis = animDuration),
                            label = "lyricColor"
                        )

                        Text(
                            text = line.text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    this.alpha = alpha
                                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                                }
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSeekTo(line.timeMs) }
                                .padding(vertical = 4.dp, horizontal = 8.dp),
                            textAlign = TextAlign.Center,
                            style = (if (isActive) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge).copy(
                                shadow = if (isActive) Shadow(
                                    color = glowColor.copy(alpha = 0.9f),
                                    offset = Offset.Zero,
                                    blurRadius = if (lowMemory) 12f else 28f
                                ) else null
                            ),
                            fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = textColor,
                            lineHeight = if (isActive) 32.sp else 28.sp
                        )
                    }
                }
            } else if (lyrics.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 26.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = lyrics,
                        style = MaterialTheme.typography.titleLarge.copy(
                            shadow = Shadow(
                                color = glowColor.copy(alpha = 0.45f),
                                offset = Offset.Zero,
                                blurRadius = if (lowMemory) 8f else 18f
                            )
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.94f),
                        textAlign = TextAlign.Center,
                        lineHeight = 32.sp
                    )
                }
            } else {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.Lyrics,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = lyricsStatus,
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        TextButton(onClick = { showEditor = true }) {
                            Text("Paste lyrics or LRC", color = glowColor, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showEditor,
                enter = fadeIn(tween(150)) + expandVertically(tween(180)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(150))
            ) {
                OutlinedTextField(
                    value = lyrics,
                    onValueChange = onLyricsChange,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    minLines = 3,
                    maxLines = 5,
                    placeholder = { Text("Paste plain lyrics or [mm:ss.xx] LRC timestamps…", color = Color.White.copy(alpha = 0.55f)) },
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedContainerColor = Color(0xBB101218),
                        unfocusedContainerColor = Color(0x99101218),
                        focusedBorderColor = glowColor,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f)
                    )
                )
            }
        }
    }
}
