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
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private suspend fun fetchTrackLyrics(title: String, artist: String, durationSeconds: Long): Pair<List<TimedLyric>, String> = withContext(Dispatchers.IO) {
    val cleanTitle = title
        .replace(Regex("(?i)\\s*\\((?:from|official|lyrics?|audio|video|visualizer)[^)]*\\)"), "")
        .replace(Regex("(?i)\\s*\\[(?:official|lyrics?|audio|video|visualizer)[^]]*]"), "")
        .replace(Regex("(?i)\\s*[-|]\\s*(?:official\\s+)?(?:music\\s+)?(?:video|lyrics?|audio)$"), "")
        .trim()
    val cleanArtist = artist.substringBefore(" • ").substringBefore(" | ").trim()
    val base = "https://lrclib.net/api"
    val clientAgent = "Auralis/0.3.3 (https://github.com/vansh12125/Auralis-Android)"

    suspend fun requestJson(url: String): String? = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", clientAgent)
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
    val titleCandidates = linkedSetOf(cleanTitle, title.trim()).filter { it.isNotBlank() }
    val artistCandidates = linkedSetOf(cleanArtist, artist.trim()).filter { it.isNotBlank() }

    for (candidateTitle in titleCandidates) {
        for (candidateArtist in artistCandidates) {
            if (durationSeconds > 0L) {
                val exact = requestJson("$base/get?track_name=${enc(candidateTitle)}&artist_name=${enc(candidateArtist)}&duration=$durationSeconds")
                if (exact != null) runCatching { lyricsFromRecord(JSONObject(exact)) }.getOrNull()?.let { return@withContext it }
            }
            val withoutDuration = requestJson("$base/get?track_name=${enc(candidateTitle)}&artist_name=${enc(candidateArtist)}")
            if (withoutDuration != null) runCatching { lyricsFromRecord(JSONObject(withoutDuration)) }.getOrNull()?.let { return@withContext it }
        }
    }

    val queries = linkedSetOf(
        listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" "),
        cleanTitle,
        title.trim()
    ).filter { it.isNotBlank() }

    fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    val wantedTitle = normalize(cleanTitle)
    val wantedArtist = normalize(cleanArtist)
    for (query in queries) {
        val body = requestJson("$base/search?q=${enc(query)}") ?: continue
        val records = runCatching { JSONArray(body) }.getOrNull() ?: continue
        val candidates = (0 until records.length()).mapNotNull { records.optJSONObject(it) }
            .mapNotNull { record ->
                val recordTitle = normalize(record.optString("trackName", record.optString("name")))
                val recordArtist = normalize(record.optString("artistName"))
                val titleMatch = recordTitle == wantedTitle ||
                    (wantedTitle.isNotBlank() && (recordTitle.contains(wantedTitle) || wantedTitle.contains(recordTitle)))
                val titleTokens = wantedTitle.split(" ").filter { it.length > 1 }.toSet()
                val recordTokens = recordTitle.split(" ").toSet()
                val overlap = if (titleTokens.isEmpty()) 0.0 else titleTokens.intersect(recordTokens).size.toDouble() / titleTokens.size
                val artistMatch = wantedArtist.isBlank() || recordArtist.contains(wantedArtist) ||
                    wantedArtist.contains(recordArtist) || wantedArtist.split(" ").any { it.length > 2 && it in recordArtist }
                val duration = record.optDouble("duration", -1.0)
                val durationPenalty = if (durationSeconds > 0L && duration > 0) kotlin.math.abs(duration - durationSeconds) / 120.0 else 0.0
                val score = (if (titleMatch) 3.0 else overlap * 2.0) + (if (artistMatch) 1.5 else 0.0) - durationPenalty
                if (overlap >= 0.5 || titleMatch) record to score else null
            }.sortedByDescending { it.second }
        val best = candidates.firstOrNull()
        if (best != null) {
            val result = lyricsFromRecord(best.first)
            if (result != null) return@withContext result
        }
    }
    emptyList<TimedLyric>() to "No lyrics found in LRCLIB. Try searching lyrics manually."
}

private suspend fun extractArtworkAccent(imageUrl: String): Color? = withContext(Dispatchers.IO) {
    if (imageUrl.isBlank()) return@withContext null
    artworkAccentCache.get(imageUrl)?.let { return@withContext it }
    runCatching {
        val connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 7_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Auralis/0.3.3")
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

private data class AeriTheme(
    val name: String,
    val background: Long,
    val surface: Long,
    val accent: Long,
    val secondary: Long,
    val light: Boolean = false
)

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

private val aeriThemes = listOf(
    AeriTheme("Carbon", 0xFF101116, 0xFF1C1E27, 0xFFB8A5FF, 0xFF6E69A8),
    AeriTheme("AMOLED", 0xFF000000, 0xFF111111, 0xFF72E6C2, 0xFF397D6D),
    AeriTheme("Ocean", 0xFF081522, 0xFF12283A, 0xFF7DCBFF, 0xFF397DAA),
    AeriTheme("Forest", 0xFF0D1914, 0xFF192A22, 0xFF9BDFAC, 0xFF477D58),
    AeriTheme("Rose", 0xFF1B1018, 0xFF2B1B27, 0xFFFFA6C2, 0xFF9D5276),
    AeriTheme("Sunset", 0xFF20130F, 0xFF33221B, 0xFFFFB36B, 0xFFA65C39),
    AeriTheme("Light", 0xFFF6F4FA, 0xFFFFFFFF, 0xFF6750A4, 0xFFB8A6DB, true)
)

private val accentPalette = listOf(
    0xFFB8A5FF, 0xFF72E6C2, 0xFF7DCBFF, 0xFFFFA6C2, 0xFFFFB36B,
    0xFF9BDFAC, 0xFFFFD166, 0xFFFF8F80, 0xFFB4C7FF, 0xFFE3A6FF
)

class MainActivity : ComponentActivity() {
    companion object {
        val openPlayerRequests = MutableStateFlow(0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    // Single authoritative queue & playback metadata state from MusicService
    val queueState by QueueCoordinator.queueState.collectAsState()
    val statusMessage by QueueCoordinator.statusMessage.collectAsState()
    val isResolving by QueueCoordinator.isResolving.collectAsState()
    val coordinatorNotice by QueueCoordinator.notice.collectAsState()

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

    // Clean, unambiguous navigation state (no unreachable tab branches)
    var tab by remember { mutableIntStateOf(0) } // 0 Home, 1 Search, 2 Library
    var showAbout by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf("main") } // main, themes, offline, lyrics
    var showFullPlayer by remember { mutableStateOf(false) }
    var showLyricsOverlay by remember { mutableStateOf(false) }
    var showDescription by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }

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
    var libraryFilter by remember { mutableIntStateOf(0) }
    var themeIndex by remember {
        mutableIntStateOf(prefs(context).getInt("theme", 0).coerceIn(0, aeriThemes.lastIndex))
    }
    var accentIndex by remember {
        mutableIntStateOf(prefs(context).getInt("accent", 0).coerceIn(0, accentPalette.lastIndex))
    }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) } // 0 off, 1 all, 2 one
    var playbackSpeed by remember { mutableFloatStateOf(1f) }

    // Leaf-scoped progress state — never read directly inside AeriApp's body!
    val positionMsState = remember { mutableLongStateOf(0L) }
    val durationMsState = remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    val scrubPositionState = remember { mutableFloatStateOf(0f) }
    var localNotice by remember { mutableStateOf("") }

    // Load persisted local tracks and favourites off the main thread on startup.
    LaunchedEffect(context) {
        val loadedLocal = withContext(Dispatchers.IO) { readLocalTracks(context) }
        val loadedFavorites = withContext(Dispatchers.IO) { readFavoriteTracks(context) }
        val loadedDownloads = withContext(Dispatchers.IO) { loadDownloadRecords(context) }
        localTracks = loadedLocal
        favoriteTracks = loadedFavorites
        FavoritesCache.update(loadedFavorites.map { it.uri })
        downloads = loadedDownloads
    }

    val selectedTheme = aeriThemes[themeIndex]
    val accent = Color(accentPalette[accentIndex])
    var artworkAccent by remember(accentIndex) { mutableStateOf(accent) }
    val ambientAccent by animateColorAsState(
        targetValue = artworkAccent,
        animationSpec = tween(durationMillis = if (liteMode) 220 else 750),
        label = "Auralis ambient accent"
    )

    val currentThumbUrl = currentTrack?.thumbnailUrl.orEmpty()
    LaunchedEffect(currentThumbUrl, accentIndex) {
        artworkAccent = accent
        if (currentThumbUrl.isNotBlank()) {
            val extracted = extractArtworkAccent(currentThumbUrl)
            if (currentTrack?.thumbnailUrl == currentThumbUrl && extracted != null) {
                artworkAccent = extracted
            }
        }
    }

    val themedBackground = lerp(
        Color(selectedTheme.background), ambientAccent, if (currentTrack == null) 0f else 0.055f
    )
    val themedSurface = lerp(
        Color(selectedTheme.surface), ambientAccent, if (currentTrack == null) 0f else 0.075f
    )
    val colorScheme = remember(selectedTheme, ambientAccent, themedBackground, themedSurface) {
        if (selectedTheme.light) {
            lightColorScheme(
                primary = ambientAccent,
                secondary = Color(selectedTheme.secondary),
                background = themedBackground,
                surface = themedSurface,
                surfaceVariant = Color(0xFFECE8F4),
                onPrimary = Color(0xFF171320),
                onBackground = Color(0xFF211D29),
                onSurface = Color(0xFF211D29),
                onSurfaceVariant = Color(0xFF625B6C)
            )
        } else {
            darkColorScheme(
                primary = ambientAccent,
                secondary = Color(selectedTheme.secondary),
                background = themedBackground,
                surface = themedSurface,
                surfaceVariant = themedSurface.copy(alpha = 0.82f),
                onPrimary = Color(0xFF14121A),
                onBackground = Color(0xFFF2EFF8),
                onSurface = Color(0xFFF2EFF8),
                onSurfaceVariant = Color(0xFFB3AFBD)
            )
        }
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

    fun persistTheme() {
        prefs(context).edit().putInt("theme", themeIndex).putInt("accent", accentIndex).apply()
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
        val result = runCatching { fetchTrackLyrics(activeTrackTitle, activeTrackArtist, activeTrackDuration) }
        if (QueueCoordinator.queueState.value.currentTrack?.uri == activeTrackUri) {
            timedLyrics = result.getOrNull()?.first.orEmpty()
            val fetchedStatus = result.getOrNull()?.second ?: "Lyrics could not be loaded. Check your connection."
            if (fetchedStatus.startsWith("PLAIN:")) {
                lyrics = fetchedStatus.removePrefix("PLAIN:")
                lyricsStatus = "Lyrics available · not time-synced"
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

    // Off-main-thread metadata query for imported device audio files (prevents ANR).
    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val existingUris = localTracks.map { it.uri }.toMutableSet()
            val added = mutableListOf<AeriTrack>()
            for (uri in uris) {
                val uriStr = uri.toString()
                if (!existingUris.add(uriStr)) continue
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                val displayName = context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameCol >= 0 && cursor.moveToFirst()) cursor.getString(nameCol) else "Audio"
                } ?: "Audio"
                added += AeriTrack(
                    title = displayName,
                    artist = "On this device",
                    uri = uriStr,
                    sourceLabel = "On this device"
                )
            }
            if (added.isNotEmpty()) {
                val merged = localTracks + added
                saveLocalTracks(context, merged)
                withContext(Dispatchers.Main) { localTracks = merged }
            }
        }
    }

    MaterialTheme(colorScheme = colorScheme) {
        BackHandler(enabled = showLyricsOverlay || showSettings || showAbout || showFullPlayer) {
            when {
                showLyricsOverlay -> showLyricsOverlay = false
                showAbout -> { showAbout = false; showSettings = true }
                showFullPlayer -> showFullPlayer = false
                settingsPage != "main" -> settingsPage = "main"
                else -> showSettings = false
            }
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                if (!showFullPlayer && !showLyricsOverlay) {
                    TopAppBar(
                        navigationIcon = {
                            if (showAbout || showSettings) {
                                IconButton(onClick = {
                                    if (showAbout) { showAbout = false; showSettings = true }
                                    else if (settingsPage != "main") settingsPage = "main"
                                    else showSettings = false
                                }) { Icon(Icons.Default.ArrowBack, "Back") }
                            }
                        },
                        title = {
                            when {
                                showAbout -> Text("About")
                                showSettings -> Text(
                                    when (settingsPage) {
                                        "themes" -> "Appearance"
                                        "offline" -> "Downloads"
                                        "lyrics" -> "Lyrics"
                                        else -> "Settings"
                                    }
                                )
                                tab == 0 -> Text("Home", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                tab == 1 -> Text("Search", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                else -> Text("Library", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            }
                        },
                        actions = {
                            if (!showAbout && !showSettings) {
                                if (tab == 0) {
                                    IconButton(onClick = { homeRefreshTrigger++ }) {
                                        Icon(Icons.Default.Refresh, "Refresh recommendations")
                                    }
                                }
                                if (tab != 1) {
                                    IconButton(onClick = { tab = 1; hasSubmittedSearch = false }) {
                                        Icon(Icons.Default.Search, "Search")
                                    }
                                }
                                IconButton(onClick = { showSettings = true; settingsPage = "main" }) {
                                    Icon(Icons.Default.Settings, "Settings")
                                }
                                IconButton(enabled = currentTrack != null, onClick = { showFullPlayer = true }) {
                                    Icon(Icons.Default.GraphicEq, "Open player")
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                    )
                }
            },
            bottomBar = {
                if (!showFullPlayer && !showLyricsOverlay && !showAbout && !showSettings) {
                    Column {
                        currentTrack?.let { track ->
                            MiniPlayerBar(
                                track = track,
                                playing = isPlaying,
                                positionState = positionMsState,
                                durationState = durationMsState,
                                lowMemory = liteMode,
                                onOpen = { showFullPlayer = true },
                                onNext = { QueueCoordinator.skipNext() },
                                onPlayPause = { QueueCoordinator.togglePlayPause() }
                            )
                        }
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                            listOf("Home", "Search", "Library").forEachIndexed { index, label ->
                                val icon = listOf(Icons.Default.Home, Icons.Default.Search, Icons.Default.LibraryMusic)[index]
                                NavigationBarItem(
                                    selected = tab == index,
                                    onClick = { tab = index; if (index == 1) hasSubmittedSearch = false },
                                    icon = { Icon(icon, label) },
                                    label = { Text(label) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant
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
                    showLyricsOverlay -> Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { showLyricsOverlay = false }) {
                                Icon(Icons.Default.ArrowBack, "Back to player")
                            }
                            Text(
                                currentTrack?.title ?: "Lyrics",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        LyricsScreen(
                            lyrics = lyrics,
                            timedLyrics = timedLyrics,
                            lyricsStatus = lyricsStatus,
                            positionState = positionMsState,
                            onSeekTo = { targetMs ->
                                controller?.seekTo(targetMs)
                                positionMsState.longValue = targetMs
                            },
                            onLyricsChange = {
                                lyrics = it
                                prefs(context).edit().putString("lyrics", it).apply()
                            }
                        )
                    }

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
                            onAppearance = { settingsPage = "themes" },
                            onDownloads = { settingsPage = "offline" },
                            onLyrics = { settingsPage = "lyrics" },
                            onAbout = { showSettings = false; showAbout = true }
                        )
                        "themes" -> ThemesScreen(
                            themeIndex = themeIndex,
                            accentIndex = accentIndex,
                            themes = aeriThemes,
                            accents = accentPalette,
                            compactRows = compactRows,
                            showStats = showStats,
                            largeArtwork = useLargeArtwork,
                            liteMode = liteMode,
                            onLiteMode = { liteMode = it; prefs(context).edit().putBoolean("lite_mode", it).apply() },
                            onTheme = { themeIndex = it; persistTheme() },
                            onAccent = { accentIndex = it; persistTheme() },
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
                            lyrics = lyrics,
                            timedLyrics = timedLyrics,
                            lyricsStatus = lyricsStatus,
                            positionState = positionMsState,
                            onSeekTo = { targetMs ->
                                controller?.seekTo(targetMs)
                                positionMsState.longValue = targetMs
                            },
                            onLyricsChange = {
                                lyrics = it
                                prefs(context).edit().putString("lyrics", it).apply()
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
                        expandedDescription = showDescription,
                        videoMode = isVideoMode,
                        player = controller,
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
                        onDownload = { enqueueDownload(currentTrack) },
                        onQueue = { showQueue = true },
                        onVideo = { isVideoMode = QueueCoordinator.toggleVideoMode() },
                        onDescription = { showDescription = !showDescription },
                        onShare = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, onlineTrackReference(currentTrack.uri)?.second ?: currentTrack.uri)
                            }
                            context.startActivity(Intent.createChooser(send, "Share track"))
                        }
                    )

                    tab == 0 -> HomeScreen(
                        sections = homeSections,
                        loading = !homeLoaded,
                        lowMemory = liteMode,
                        onSearch = { tab = 1 },
                        onPlayTrack = { track -> playSeedFromDiscovery(track) },
                        onPlayNext = { QueueCoordinator.addUserTrack(it, playNext = true) },
                        onAddQueue = { QueueCoordinator.addUserTrack(it, playNext = false) }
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
                        favoriteKeys = favoriteKeys
                    )

                    else -> LibraryScreen(
                        localTracks = localTracks,
                        favoritesCount = favoriteKeys.size,
                        favoriteTracks = favoriteTracks,
                        filter = libraryFilter,
                        onFilterChange = { libraryFilter = it },
                        onImport = { importPicker.launch(arrayOf("audio/*")) },
                        onPlayLocal = { index -> playCollection(localTracks, index) },
                        onPlayFavorite = { track ->
                            val idx = favoriteTracks.indexOfFirst { canonicalTrackKey(it.uri) == canonicalTrackKey(track.uri) }
                                .coerceAtLeast(0)
                            playCollection(favoriteTracks, idx)
                        },
                        onRemoveLocal = { track ->
                            val updated = localTracks.filterNot { it.uri == track.uri }
                            localTracks = updated
                            scope.launch(Dispatchers.IO) { saveLocalTracks(context, updated) }
                        }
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
    onPlayPause: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
            .animateContentSize(animationSpec = tween(if (lowMemory) 100 else 180))
    ) {
        val progress by remember {
            derivedStateOf {
                val dur = durationState.longValue
                if (dur > 0L) (positionState.longValue.toFloat() / dur).coerceIn(0f, 1f) else 0f
            }
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkView(track.thumbnailUrl, Modifier.size(42.dp).clickable(onClick = onOpen), 11.dp, lowMemory)
            Spacer(Modifier.width(8.dp))
            Column(
                Modifier.weight(1f).clickable(onClick = onOpen),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
            MiniPlayerAction(
                if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                "Play or pause",
                onPlayPause,
                MaterialTheme.colorScheme.onSurface
            )
            MiniPlayerAction(Icons.Default.SkipNext, "Next track", onNext)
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
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(22.dp),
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
                        onPlayNext = { onPlayNext(track) }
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
    onAddQueue: (AeriTrack) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("YOUR MUSIC, IN MOTION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.3.sp)
                Text("Made for you", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Search music") }
        }
        HomeDiscovery(sections, loading, lowMemory, onPlayTrack, onAddQueue, onPlayNext)
    }
}

@Composable
private fun SettingsHub(onAppearance: () -> Unit, onDownloads: () -> Unit, onLyrics: () -> Unit, onAbout: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
        Text("PERSONALISE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.4.sp)
        Text("Make Auralis yours", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Your listening experience, your way.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        SettingsEntry(Icons.Default.Palette, "Appearance", "Themes, accent colours and player layout", onAppearance)
        SettingsEntry(Icons.Default.Download, "Downloads", "Manage music saved for offline listening", onDownloads)
        SettingsEntry(Icons.Default.MusicNote, "Lyrics", "Lyrics display and synced lyrics", onLyrics)
        SettingsEntry(Icons.Default.Info, "About Auralis", "Version, updates and app information", onAbout)
    }
}

@Composable
private fun SettingsEntry(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 15.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
}

@Composable
private fun HomeDiscovery(
    sections: List<Pair<String, List<AeriTrack>>>,
    loading: Boolean,
    lowMemory: Boolean,
    onPlayTrack: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit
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
        sections.flatMap { it.second }.distinctBy { canonicalTrackKey(it.uri) }.take(9)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        if (catalogue.isNotEmpty()) {
            item(key = "catalogue_grid") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Your catalogue", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    catalogue.chunked(3).forEach { rowTracks ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rowTracks.forEach { track ->
                                Box(
                                    Modifier.weight(1f)
                                        .aspectRatio(0.92f)
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable { onPlayTrack(track) }
                                ) {
                                    ArtworkView(track.thumbnailUrl, Modifier.fillMaxSize(), 18.dp, lowMemory)
                                    Box(
                                        Modifier.align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .height(54.dp)
                                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))))
                                    )
                                    Text(
                                        track.title,
                                        Modifier.align(Alignment.BottomStart).padding(9.dp),
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            repeat(3 - rowTracks.size) { Spacer(Modifier.weight(1f)) }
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
    onPlayNext: () -> Unit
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
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    localTracks: List<AeriTrack>,
    favoritesCount: Int,
    favoriteTracks: List<AeriTrack>,
    filter: Int,
    onFilterChange: (Int) -> Unit,
    onImport: () -> Unit,
    onPlayLocal: (Int) -> Unit,
    onPlayFavorite: (AeriTrack) -> Unit,
    onRemoveLocal: (AeriTrack) -> Unit
) {
    val tracks = if (filter == 0) localTracks else favoriteTracks
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Text("YOUR COLLECTION", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.6.sp)
        Text("Your library", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = filter == 0,
                onClick = { onFilterChange(0) },
                label = { Text("On device") },
                leadingIcon = { Icon(Icons.Default.FolderOpen, null) }
            )
            FilterChip(
                selected = filter == 1,
                onClick = { onFilterChange(1) },
                label = { Text("Favourites ($favoritesCount)") },
                leadingIcon = { Icon(Icons.Default.Favorite, null) }
            )
        }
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
                            ArtworkView(track.thumbnailUrl, Modifier.size(58.dp), 14.dp)
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(track.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun ThemesScreen(
    themeIndex: Int,
    accentIndex: Int,
    themes: List<AeriTheme>,
    accents: List<Long>,
    compactRows: Boolean,
    showStats: Boolean,
    largeArtwork: Boolean,
    liteMode: Boolean,
    onLiteMode: (Boolean) -> Unit,
    onTheme: (Int) -> Unit,
    onAccent: (Int) -> Unit,
    onCompactRows: (Boolean) -> Unit,
    onShowStats: (Boolean) -> Unit,
    onLargeArtwork: (Boolean) -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Text("MAKE IT YOURS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
        Text("Tune your Auralis", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Pick a canvas, choose an accent and set up your listening layout.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(18.dp))
        Text("COLOR THEMES", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(9.dp))
        themes.forEachIndexed { index, theme ->
            Row(
                Modifier.fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(theme.background))
                    .clickable { onTheme(index) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(theme.accent)))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(theme.name, color = if (theme.light) Color(0xFF211D29) else Color.White, fontWeight = FontWeight.SemiBold)
                    Text(if (theme.light) "Bright and clean" else "Deep and immersive", color = if (theme.light) Color(0xFF625B6C) else Color(0xFFB8B3C2), style = MaterialTheme.typography.labelSmall)
                }
                if (themeIndex == index) Icon(Icons.Default.CheckCircle, null, tint = Color(theme.accent))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("ACCENT COLOR", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("Controls buttons, highlights and progress.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            accents.forEachIndexed { index, color ->
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(Color(color))
                        .clickable { onAccent(index) },
                    contentAlignment = Alignment.Center
                ) {
                    if (accentIndex == index) Icon(Icons.Default.Check, null, tint = Color(0xFF17151C))
                }
            }
        }
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        PreferenceSwitch("Lite mode", "Lower image memory use, fewer background updates and gentler animations.", liteMode, onLiteMode)
        PreferenceSwitch("Compact search rows", "Fit more tracks on screen.", compactRows, onCompactRows)
        PreferenceSwitch("Show track statistics", "Views, upload date and duration.", showStats, onShowStats)
        PreferenceSwitch("Large player artwork", "Use a full-size cover on the now-playing screen.", largeArtwork, onLargeArtwork)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PreferenceSwitch(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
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
    expandedDescription: Boolean,
    videoMode: Boolean,
    player: Player?,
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
    onSeekStart: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: (Float) -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onSpeed: () -> Unit,
    onFavorite: () -> Unit,
    onDownload: () -> Unit,
    onQueue: () -> Unit,
    onVideo: () -> Unit,
    onDescription: () -> Unit,
    onShare: () -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        if (track.thumbnailUrl.isNotBlank() && !videoMode) {
            AsyncImage(
                model = track.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(54.dp).alpha(0.24f)
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                        MaterialTheme.colorScheme.background.copy(alpha = 0.94f),
                        MaterialTheme.colorScheme.background
                    )
                )
            )
        )
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Default.KeyboardArrowDown, "Close player") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("NOW PLAYING", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.7.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Text(
                        if (loading) statusLine else track.sourceLabel.uppercase(Locale.ROOT),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onShare) { Icon(Icons.Default.Share, "Share track") }
            }
            Spacer(Modifier.height(14.dp))
            if (videoMode && track.videoUrl.isNotBlank()) {
                AndroidView(
                    factory = { viewContext ->
                        PlayerView(viewContext).apply {
                            useController = false
                            this.player = player
                        }
                    },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(22.dp))
                )
            } else {
                ArtworkView(
                    track.thumbnailUrl,
                    Modifier.fillMaxWidth()
                        .then(if (largeArtwork) Modifier.aspectRatio(1f) else Modifier.height(210.dp)),
                    28.dp
                )
            }
            Spacer(Modifier.height(22.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(track.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(track.artist, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                        tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(27.dp)
                    )
                }
            }
            Spacer(Modifier.height(15.dp))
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = onSeekBack) {
                    Icon(Icons.Default.Replay10, null)
                    Spacer(Modifier.width(4.dp))
                    Text("10s")
                }
                Spacer(Modifier.width(30.dp))
                TextButton(onClick = onSeekForward) {
                    Text("10s")
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.Forward10, null)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onShuffle) {
                    Icon(Icons.Default.Shuffle, "Shuffle", tint = if (shuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onPrevious) { Icon(Icons.Default.SkipPrevious, "Previous", modifier = Modifier.size(34.dp)) }
                FilledIconButton(
                    onClick = onPlayPause,
                    enabled = !loading,
                    modifier = Modifier.size(72.dp),
                    shape = CircleShape
                ) {
                    if (loading) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", modifier = Modifier.size(38.dp))
                    }
                }
                IconButton(onClick = onNext) { Icon(Icons.Default.SkipNext, "Next", modifier = Modifier.size(34.dp)) }
                IconButton(onClick = onRepeat) {
                    Icon(
                        if (repeatMode == 2) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        "Repeat",
                        tint = if (repeatMode > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlayerActionButton(Icons.Default.QueueMusic, "Queue", onQueue, Modifier.weight(1f), upcomingCount)
                PlayerActionButton(Icons.Default.Download, "Download", onDownload, Modifier.weight(1f))
                PlayerActionButton(Icons.Default.MusicNote, "Lyrics", onLyrics, Modifier.weight(1f))
                if (track.videoUrl.isNotBlank()) {
                    PlayerActionButton(Icons.Default.OndemandVideo, if (videoMode) "Audio" else "Video", onVideo, Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(12.dp))
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.VolumeUp, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Device volume", modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Text("${(deviceVolume * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Slider(value = deviceVolume, onValueChange = onDeviceVolume, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.GraphicEq, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Song volume", modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Text("${(songVolume * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Slider(value = songVolume, onValueChange = onSongVolume, modifier = Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = onSpeed) {
                    Icon(Icons.Default.Speed, null)
                    Spacer(Modifier.width(5.dp))
                    Text("${playbackSpeed}× speed")
                }
            }
            if (showStats) {
                Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("TRACK DETAILS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            DetailMetric("Views", formatCount(track.viewCount))
                            DetailMetric("Likes", formatCount(track.likeCount))
                            DetailMetric("Length", formatDuration(track.durationSeconds))
                        }
                        if (track.uploadDate.isNotBlank()) {
                            Text("Uploaded  " + track.uploadDate, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (track.description.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth().clickable(onClick = onDescription), verticalAlignment = Alignment.CenterVertically) {
                            Text("About this track", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Icon(if (expandedDescription) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                        }
                        if (expandedDescription) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                Html.fromHtml(track.description, Html.FROM_HTML_MODE_COMPACT).toString().trim(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PlayerActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Text(
            if (count != null && count > 0) "$label ($count)" else label,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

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
    var latestSeekProgress by remember { mutableFloatStateOf(progress) }
    LaunchedEffect(progress, scrubbing) {
        if (!scrubbing) latestSeekProgress = progress
    }

    Column {
        Slider(
            value = if (scrubbing) scrubPosition else progress,
            onValueChange = {
                latestSeekProgress = it
                if (!scrubbing) onSeekStart()
                onSeekChange(it)
            },
            onValueChangeFinished = { onSeekFinish(latestSeekProgress) },
            enabled = durationMs > 0L,
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                formatTime(if (scrubbing) (scrubPosition * durationMs).toLong() else positionMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                formatTime(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
    lyrics: String,
    timedLyrics: List<TimedLyric>,
    lyricsStatus: String,
    positionState: LongState,
    onSeekTo: (Long) -> Unit,
    onLyricsChange: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val parsedFallback = remember(lyrics) {
        if (timedLyrics.isEmpty() && lyrics.contains('[')) LyricParser.parseSyncedLyrics(lyrics) else emptyList()
    }
    val displayTimed = if (timedLyrics.isNotEmpty()) timedLyrics else parsedFallback
    val activeIndex by remember(displayTimed) {
        derivedStateOf {
            LyricParser.activeIndex(displayTimed, positionState.longValue).coerceAtLeast(0)
        }
    }
    LaunchedEffect(activeIndex, displayTimed.size) {
        if (displayTimed.isNotEmpty()) {
            listState.animateScrollToItem(activeIndex.coerceAtMost(displayTimed.lastIndex))
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Text("SING ALONG", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
        Text("Live lyrics", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(lyricsStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        if (displayTimed.isNotEmpty()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 32.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                itemsIndexed(displayTimed, key = { index, line -> "${line.timeMs}_$index" }) { index, line ->
                    Text(
                        line.text,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSeekTo(line.timeMs) }
                            .padding(vertical = 4.dp, horizontal = 6.dp),
                        textAlign = TextAlign.Center,
                        style = if (index == activeIndex) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                        fontWeight = if (index == activeIndex) FontWeight.Bold else FontWeight.Medium,
                        color = if (index == activeIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
            }
        } else if (lyrics.isNotBlank()) {
            Text(
                lyrics,
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                style = MaterialTheme.typography.bodyLarge
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Lyrics aren't available for this track yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedTextField(
            value = lyrics,
            onValueChange = onLyricsChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            placeholder = { Text("Paste lyrics or LRC timestamps as a fallback…") },
            shape = RoundedCornerShape(18.dp)
        )
        Spacer(Modifier.height(10.dp))
    }
}
