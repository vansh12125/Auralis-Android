package com.aeri.android

import android.app.ActivityManager
import android.graphics.BitmapFactory
import android.app.DownloadManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.text.Html
import android.app.PendingIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.palette.graphics.Palette
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLConnection
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.random.Random

private const val PREFS_NAME = "aeri_player"
private const val KEY_LOCAL_TRACKS = "local_tracks"
private const val KEY_DOWNLOADS = "downloads"
private const val KEY_FAVORITES = "favorites"

private data class TimedLyric(val timeMs: Long, val text: String)

private fun lyricText(json: JSONObject, key: String): String? =
    json.optString(key).takeIf { it.isNotBlank() && it != "null" && it != "undefined" }

private fun parseSyncedLyrics(raw: String): List<TimedLyric> {
    val timestamp = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")
    return raw.lineSequence().flatMap { line ->
        val matches = timestamp.findAll(line).toList()
        if (matches.isEmpty()) return@flatMap emptySequence()
        val text = line.substring(matches.last().range.last + 1).trim()
        if (text.isBlank()) return@flatMap emptySequence()
        matches.asSequence().map { match ->
            val mins = match.groupValues[1].toLongOrNull() ?: 0L
            val secs = match.groupValues[2].toLongOrNull() ?: 0L
            val fraction = match.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            TimedLyric((mins * 60L + secs) * 1000L + fraction, text)
        }
    }.sortedBy { it.timeMs }.toList()
}

private fun lyricsFromRecord(json: JSONObject): Pair<List<TimedLyric>, String>? {
    val synced = lyricText(json, "syncedLyrics")
    if (synced != null) {
        val parsed = parseSyncedLyrics(synced)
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
    val clientAgent = "Auralis/0.3.1 (https://github.com/vansh12125/Auralis-Android)"
    
    suspend fun requestJson(url: String): String? = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 10000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", clientAgent)
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }

    fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
    val titleCandidates = linkedSetOf(cleanTitle, title.trim()).filter { it.isNotBlank() }
    val artistCandidates = linkedSetOf(cleanArtist, artist.trim()).filter { it.isNotBlank() }

    // Exact lookup with duration can fail when YouTube reports a different cut/intro length.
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

    // Search is deliberately used as a fallback: YouTube titles often contain film names,
    // "From ..." suffixes, or uploader metadata that do not match lyric database signatures.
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
    runCatching {
        val connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 9000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Auralis/0.3.1")
        }
        try {
            val options = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bitmap = connection.inputStream.use { BitmapFactory.decodeStream(it, null, options) }
                ?: return@withContext null
            try {
                val palette = Palette.from(bitmap).clearFilters().generate()
                val rgb = palette.vibrantSwatch?.rgb
                    ?: palette.mutedSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                rgb?.let { Color(it) }
            } finally {
                bitmap.recycle()
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}

private data class AeriTrack(
    val title: String,
    val artist: String,
    val uri: String,
    val thumbnailUrl: String = "",
    val durationSeconds: Long = 0L,
    val viewCount: Long = -1L,
    val likeCount: Long = -1L,
    val uploadDate: String = "",
    val description: String = "",
    val uploaderUrl: String = "",
    val uploaderVerified: Boolean = false,
    val sourceLabel: String = "YouTube",
    val streamUrl: String = "",
    val videoUrl: String = "",
    val streamProvider: String = "",
    val audioMimeType: String = ""
)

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
}

private fun queryDownload(context: Context, id: Long): Triple<Int, Long, Long> {
    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    val cursor = manager.query(DownloadManager.Query().setFilterById(id)) ?: return Triple(-1, 0L, -1L)
    cursor.use {
        if (!it.moveToFirst()) return Triple(-1, 0L, -1L)
        val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        val downloaded = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
        val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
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

private fun mergeResolved(track: AeriTrack, resolved: ResolvedAudio): AeriTrack = track.copy(
    title = resolved.title.ifBlank { track.title },
    artist = resolved.artist.ifBlank { track.artist },
    thumbnailUrl = resolved.thumbnailUrl.ifBlank { track.thumbnailUrl },
    durationSeconds = resolved.durationSeconds.takeIf { it > 0L } ?: track.durationSeconds,
    viewCount = resolved.viewCount,
    likeCount = resolved.likeCount,
    uploadDate = resolved.uploadDate,
    description = resolved.description,
    uploaderUrl = resolved.uploaderUrl,
    uploaderVerified = resolved.uploaderVerified,
    streamUrl = resolved.audioUrl,
    videoUrl = resolved.videoUrl,
    sourceLabel = when (resolved.providerName) {
        "NewPipe" -> track.sourceLabel
        "Piped" -> "YouTube · Piped"
        else -> resolved.providerName
    },
    streamProvider = resolved.providerName,
    audioMimeType = resolved.audioMimeType
)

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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AeriApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val openPlayerRequest by MainActivity.openPlayerRequests.collectAsState()
    val activityManager = remember(context) {
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    }
    var liteMode by remember {
        mutableStateOf(
            prefs(context).getBoolean("lite_mode", activityManager.isLowRamDevice)
        )
    }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var fallbackInProgress by remember { mutableStateOf(false) }
    val failedProvidersByTrack = remember { mutableStateMapOf<String, Set<String>>() }
    var currentTrack by remember { mutableStateOf<AeriTrack?>(null) }
    var searchResults by remember { mutableStateOf(emptyList<AeriTrack>()) }
    var homeSections by remember { mutableStateOf(emptyList<Pair<String, List<AeriTrack>>>()) }
    var homeLoaded by remember { mutableStateOf(false) }
    var localTracks by remember { mutableStateOf(readLocalTracks(context)) }
    var downloads by remember { mutableStateOf(emptyList<DownloadRecord>()) }
    var favoriteTracks by remember { mutableStateOf(readFavoriteTracks(context)) }
    val favorites = remember(favoriteTracks) { favoriteTracks.map { it.uri }.toSet() }

    var query by remember { mutableStateOf("") }
    var suggestionTracks by remember { mutableStateOf(emptyList<AeriTrack>()) }
    var suggestionQuery by remember { mutableStateOf("") }
    var isSuggesting by remember { mutableStateOf(false) }
    var hasSubmittedSearch by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("Discover something worth replaying.") }
    var isLoading by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isVideoMode by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var showAbout by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf("main") }
    var autoUpdate by remember { mutableStateOf(prefs(context).getBoolean("auto_update", true)) }
    var updateStatus by remember { mutableStateOf("Updates are checked using GitHub Releases.") }
    var availableUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var showFullPlayer by remember { mutableStateOf(false) }
    var showDescription by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(prefs(context).getBoolean("stats", true)) }
    var compactRows by remember { mutableStateOf(prefs(context).getBoolean("compact", false)) }
    var useLargeArtwork by remember { mutableStateOf(prefs(context).getBoolean("artwork", true)) }
    var lyrics by remember { mutableStateOf(prefs(context).getString("lyrics", "") ?: "") }
    var timedLyrics by remember { mutableStateOf(emptyList<TimedLyric>()) }
    var lyricsStatus by remember { mutableStateOf("Lyrics will appear here when available.") }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxDeviceVolume = remember(audioManager) { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var deviceVolume by remember(audioManager) { mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxDeviceVolume) }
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
    var queue by remember { mutableStateOf(emptyList<AeriTrack>()) }
    var queueIndex by remember { mutableIntStateOf(-1) }
    var similarSeedUri by remember { mutableStateOf("") }
    var similarTracks by remember { mutableStateOf(emptyList<AeriTrack>()) }
    var loadingSimilar by remember { mutableStateOf(false) }
    val positionMsState = remember { mutableLongStateOf(0L) }
    val durationMsState = remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    val scrubPositionState = remember { mutableFloatStateOf(0f) }
    var notice by remember { mutableStateOf("") }

    val selectedTheme = aeriThemes[themeIndex]
    val accent = Color(accentPalette[accentIndex])
    var artworkAccent by remember { mutableStateOf(accent) }
    val ambientAccent by animateColorAsState(
        targetValue = artworkAccent,
        animationSpec = tween(durationMillis = if (liteMode) 250 else 850),
        label = "Auralis ambient accent"
    )
    LaunchedEffect(currentTrack?.thumbnailUrl, themeIndex, accentIndex) {
        val fallback = accent
        artworkAccent = fallback
        val url = currentTrack?.thumbnailUrl.orEmpty()
        if (url.isNotBlank()) {
            val extracted = extractArtworkAccent(url)
            if (currentTrack?.thumbnailUrl == url && extracted != null) {
                artworkAccent = extracted
            }
        }
    }
    val themedBackground = androidx.compose.ui.graphics.lerp(
        Color(selectedTheme.background), ambientAccent, if (currentTrack == null) 0f else 0.055f
    )
    val themedSurface = androidx.compose.ui.graphics.lerp(
        Color(selectedTheme.surface), ambientAccent, if (currentTrack == null) 0f else 0.075f
    )
    val colorScheme = if (selectedTheme.light) {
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
                    if (mediaController.mediaItemCount > 0) {
                        queue = (0 until mediaController.mediaItemCount).map { index ->
                            val queuedItem = mediaController.getMediaItemAt(index)
                            val metadata = queuedItem.mediaMetadata
                            AeriTrack(
                                title = metadata.title?.toString().orEmpty().ifBlank { "Now playing" },
                                artist = metadata.artist?.toString().orEmpty(),
                                uri = queuedItem.mediaId,
                                thumbnailUrl = metadata.artworkUri?.toString().orEmpty(),
                                streamUrl = queuedItem.localConfiguration?.uri?.toString().orEmpty(),
                                sourceLabel = metadata.albumTitle?.toString().orEmpty().ifBlank { "YouTube" }
                            )
                        }
                        queueIndex = mediaController.currentMediaItemIndex
                    }
                    val item = mediaController.currentMediaItem
                    if (item != null && currentTrack == null) {
                        val metadata = item.mediaMetadata
                        currentTrack = AeriTrack(
                            title = metadata.title?.toString().orEmpty().ifBlank { "Now playing" },
                            artist = metadata.artist?.toString().orEmpty(),
                            uri = item.mediaId,
                            thumbnailUrl = metadata.artworkUri?.toString().orEmpty(),
                            streamUrl = item.localConfiguration?.uri?.toString().orEmpty(),
                            sourceLabel = metadata.albumTitle?.toString().orEmpty().ifBlank { "YouTube" }
                        )
                        isPlaying = mediaController.isPlaying
                        positionMsState.longValue = mediaController.currentPosition.coerceAtLeast(0L)
                        durationMsState.longValue = mediaController.duration.coerceAtLeast(0L)
                    }
                }
            },
            MoreExecutors.directExecutor()
        )
        onDispose { MediaController.releaseFuture(future) }
    }

    LaunchedEffect(openPlayerRequest, controller) {
        if (openPlayerRequest > 0) {
            val item = controller?.currentMediaItem
            if (item != null) {
                val metadata = item.mediaMetadata
                currentTrack = AeriTrack(
                    title = metadata.title?.toString().orEmpty().ifBlank { "Now playing" },
                    artist = metadata.artist?.toString().orEmpty(),
                    uri = item.mediaId,
                    thumbnailUrl = metadata.artworkUri?.toString().orEmpty(),
                    streamUrl = item.localConfiguration?.uri?.toString().orEmpty(),
                    sourceLabel = metadata.albumTitle?.toString().orEmpty().ifBlank { "YouTube" }
                )
                showFullPlayer = true
            }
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

    fun playableDownloads(): List<AeriTrack> = downloads.mapNotNull { item ->
        if (item.status != DownloadManager.STATUS_SUCCESSFUL) return@mapNotNull null
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: return@mapNotNull null
        val file = File(base, item.fileName)
        if (!file.exists()) return@mapNotNull null
        AeriTrack(
            title = item.title,
            artist = item.artist,
            uri = Uri.fromFile(file).toString(),
            thumbnailUrl = item.thumbnailUrl,
            durationSeconds = item.durationSeconds,
            sourceLabel = "Downloaded · offline"
        )
    }

    suspend fun resolveForPlayback(track: AeriTrack): AeriTrack {
        val onlineReference = onlineTrackReference(track.uri)
        if (onlineReference != null) {
            val resolved = if (onlineReference.first == 1) {
                runCatching {
                    MusicProviderManager.resolve(onlineReference.second, onlineReference.first)
                }.getOrElse { soundCloudError ->
                    runCatching {
                        MusicProviderManager.resolveYouTubeAlternative(track.title, track.artist)
                    }.getOrElse {
                        throw IllegalStateException(
                            "This SoundCloud track is restricted or has no playable stream, and no YouTube alternative was found.",
                            soundCloudError
                        )
                    }
                }
            } else {
                MusicProviderManager.resolve(onlineReference.second, onlineReference.first)
            }
            return mergeResolved(track, resolved)
        }
        return track.copy(streamUrl = track.streamUrl.ifBlank { track.uri })
    }

    fun mediaItem(track: AeriTrack, useVideo: Boolean = false): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setDisplayTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.sourceLabel)
            .setSubtitle(track.artist)
            .apply {
                if (track.thumbnailUrl.isNotBlank()) setArtworkUri(Uri.parse(track.thumbnailUrl))
            }
            .build()
        return MediaItem.Builder()
            .setMediaId(track.uri)
            .setUri(Uri.parse(if (useVideo && track.videoUrl.isNotBlank()) track.videoUrl else track.streamUrl))
            .setMimeType(
                track.audioMimeType.takeIf { it.isNotBlank() }
                    ?: if (track.streamUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)) {
                        androidx.media3.common.MimeTypes.APPLICATION_M3U8
                    } else null
            )
            .setMediaMetadata(metadata)
            .build()
    }

    fun loadSimilarTracks(seed: AeriTrack) {
        // Recommendations are suggestions only. They never mutate the playback
        // queue unless the listener explicitly taps Add or Play next.
        if (similarSeedUri == seed.uri && (loadingSimilar || similarTracks.isNotEmpty())) return
        similarSeedUri = seed.uri
        similarTracks = emptyList()
        loadingSimilar = true
        scope.launch {
            val found = runCatching {
                val reference = onlineTrackReference(seed.uri)
                val related = if (reference?.first == 0) {
                    MusicProviderManager.relatedYouTubeTracks(reference.second, 18).map(::toAeriTrack)
                } else emptyList()
                val candidates = if (related.isNotEmpty()) related else {
                    MusicProviderManager.search(
                        listOf(seed.title, seed.artist, "similar songs").filter { it.isNotBlank() }.joinToString(" ")
                    ).map(::toAeriTrack)
                }
                candidates.distinctBy { it.uri }
                    .filter { it.uri != seed.uri && queue.none { queued -> queued.uri == it.uri } }
                    .take(8)
            }.getOrDefault(emptyList())
            if (similarSeedUri == seed.uri) {
                similarTracks = found
                loadingSimilar = false
            }
        }
    }

    fun playCurrentQueueItem() {
        val selected = queue.getOrNull(queueIndex) ?: return
        val selectedQueueIndex = queueIndex
        val queueSnapshot = queue.toList()
        scope.launch {
            isLoading = true
            statusMessage = "Preparing " + selected.title
            try {
                val mediaController = controller
                if (mediaController == null) {
                    statusMessage = "The player is still connecting. Tap play again."
                    return@launch
                }

                val playlistAlreadyLoaded = mediaController.mediaItemCount == queueSnapshot.size &&
                    queueSnapshot.indices.all { index ->
                        mediaController.getMediaItemAt(index).mediaId == queueSnapshot[index].uri
                    }

                if (playlistAlreadyLoaded) {
                    mediaController.seekTo(selectedQueueIndex, 0L)
                    mediaController.prepare()
                    mediaController.play()
                    val activeTrack = queueSnapshot[selectedQueueIndex]
                    currentTrack = activeTrack
                    failedProvidersByTrack.remove(activeTrack.uri)
                    isVideoMode = false
                    positionMsState.longValue = 0L
                    durationMsState.longValue = activeTrack.durationSeconds * 1000L
                    statusMessage = "Playing from " + activeTrack.sourceLabel
                    showFullPlayer = true
                    return@launch
                }

                // Resolve the complete user queue before starting playback. The player
                // receives one stable playlist instead of a stream of later additions.
                val resolvedQueue = queueSnapshot.map { resolveForPlayback(it) }
                if (controller !== mediaController) return@launch
                val items = resolvedQueue.map(::mediaItem)
                mediaController.setMediaItems(items, selectedQueueIndex, 0L)
                mediaController.prepare()
                mediaController.play()

                queue = resolvedQueue
                val activeTrack = resolvedQueue[selectedQueueIndex]
                currentTrack = activeTrack
                failedProvidersByTrack.remove(activeTrack.uri)
                isVideoMode = false
                isPlaying = true
                positionMsState.longValue = 0L
                durationMsState.longValue = activeTrack.durationSeconds * 1000L
                statusMessage = "Playing from " + activeTrack.sourceLabel
                showFullPlayer = true
                loadSimilarTracks(activeTrack)
            } catch (error: Exception) {
                statusMessage = error.message?.take(140) ?: "Could not load this track. Try again."
                notice = statusMessage
            } finally {
                isLoading = false
            }
        }
    }

    fun playFromList(tracks: List<AeriTrack>, index: Int) {
        if (tracks.isEmpty() || index !in tracks.indices) return
        val selectedTrack = tracks[index].copy(streamUrl = "")
        val activeController = controller
        val hasActiveQueue = currentTrack != null && activeController != null &&
            activeController.mediaItemCount > 0 && queue.isNotEmpty()

        if (!hasActiveQueue) {
            queue = tracks.map { it.copy(streamUrl = "") }
            queueIndex = index
        } else {
            val existingIndex = queue.indexOfFirst { it.uri == selectedTrack.uri }
            if (existingIndex >= 0) {
                queueIndex = existingIndex
            } else {
                val insertAt = (queueIndex + 1).coerceIn(0, queue.size)
                queue = queue.toMutableList().apply { add(insertAt, selectedTrack) }
                queueIndex = insertAt
            }
        }
        similarSeedUri = ""
        playCurrentQueueItem()
    }

    fun addToQueue(track: AeriTrack, playNext: Boolean = false) {
        val safeTrack = track.copy(streamUrl = "")
        val activeQueue = queue.toMutableList()
        if (activeQueue.isEmpty() || queueIndex !in activeQueue.indices) {
            activeQueue.clear()
            currentTrack?.let { activeQueue.add(it.copy(streamUrl = "")) }
            activeQueue.add(safeTrack)
        } else {
            val insertAt = if (playNext) queueIndex + 1 else activeQueue.size
            activeQueue.add(insertAt.coerceIn(0, activeQueue.size), safeTrack)
        }
        queue = activeQueue
        notice = if (playNext) "Added to play next" else "Added to queue"
        val activeController = controller
        val expectedCurrentId = currentTrack?.uri
        if (activeController != null && expectedCurrentId != null && activeController.currentMediaItem != null) {
            scope.launch {
                val resolved = runCatching { resolveForPlayback(safeTrack) }.getOrNull() ?: return@launch
                if (resolved.streamUrl.isBlank() ||
                    controller !== activeController ||
                    activeController.currentMediaItem?.mediaId != expectedCurrentId
                ) return@launch
                val insertAt = if (playNext) {
                    (activeController.currentMediaItemIndex + 1).coerceAtLeast(0)
                } else {
                    activeController.mediaItemCount
                }
                activeController.addMediaItem(insertAt.coerceAtMost(activeController.mediaItemCount), mediaItem(resolved))
                queue = queue.map { if (it.uri == safeTrack.uri) resolved else it }
            }
        }
    }

    fun toggleVideoPlayback() {
        val track = currentTrack ?: return
        val mediaController = controller ?: return
        if (track.videoUrl.isBlank()) {
            notice = "A video stream is not available for this track."
            return
        }
        val resumeAt = mediaController.currentPosition.coerceAtLeast(0L)
        val wasPlaying = mediaController.isPlaying
        isVideoMode = !isVideoMode
        mediaController.setMediaItem(mediaItem(track, isVideoMode), resumeAt)
        mediaController.prepare()
        if (wasPlaying) mediaController.play()
    }

    fun skipNext() {
        val activeController = controller
        if (activeController != null && activeController.hasNextMediaItem()) {
            activeController.seekToNextMediaItem()
            return
        }
        if (queue.isEmpty()) return
        val nextIndex = when {
            shuffleEnabled && queue.size > 1 -> {
                var candidate = queueIndex
                while (candidate == queueIndex) candidate = Random.nextInt(queue.size)
                candidate
            }
            queueIndex < queue.lastIndex -> queueIndex + 1
            repeatMode == 1 -> 0
            else -> -1
        }
        if (nextIndex >= 0) {
            queueIndex = nextIndex
            playCurrentQueueItem()
        } else {
            isPlaying = false
        }
    }

    fun skipPrevious() {
        val mediaController = controller ?: return
        if (mediaController.currentPosition > 5000L) {
            mediaController.seekTo(0L)
            return
        }
        if (mediaController.hasPreviousMediaItem()) {
            mediaController.seekToPreviousMediaItem()
        } else if (queueIndex > 0) {
            queueIndex -= 1
            playCurrentQueueItem()
        } else {
            mediaController.seekTo(0L)
        }
    }

    fun toggleFavorite(track: AeriTrack) {
        favoriteTracks = if (favorites.contains(track.uri)) {
            favoriteTracks.filterNot { it.uri == track.uri }
        } else {
            favoriteTracks + track.copy(streamUrl = "")
        }
        saveFavoriteTracks(context, favoriteTracks)
    }

    fun seekBy(deltaMs: Long) {
        val mediaController = controller ?: return
        val upperBound = durationMsState.longValue.takeIf { it > 0L } ?: Long.MAX_VALUE
        mediaController.seekTo((mediaController.currentPosition + deltaMs).coerceIn(0L, upperBound))
    }

    fun enqueueDownload(track: AeriTrack) {
        if (track.sourceLabel.startsWith("Downloaded")) {
            notice = "This track is already saved offline."
            return
        }
        scope.launch {
            isLoading = true
            try {
                val resolved = resolveForPlayback(track)
                val record = enqueueAudioDownload(context, resolved)
                downloads = downloads + record
                saveDownloadRecords(context, downloads)
                notice = "Download added to the queue. Android will show its progress."
            } catch (error: Exception) {
                notice = error.message?.take(140) ?: "Could not start the download."
            } finally {
                isLoading = false
            }
        }
    }

    fun removeDownload(item: DownloadRecord) {
        runCatching {
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.remove(item.id)
            val folder = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            if (folder != null) File(folder, item.fileName).delete()
        }
        downloads = downloads.filterNot { it.id == item.id }
        saveDownloadRecords(context, downloads)
    }

    val handleEnded = rememberUpdatedState(newValue = {
        when {
            repeatMode == 2 -> {
                controller?.seekTo(0L)
                controller?.play()
            }
            else -> skipNext()
        }
    })

    DisposableEffect(controller, currentTrack?.uri, currentTrack?.streamProvider, fallbackInProgress) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlayingNow: Boolean) {
                isPlaying = isPlayingNow
                if (isPlayingNow) statusMessage = "Playing"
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
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                val active = controller ?: return
                if (active.mediaItemCount == 0) {
                    queue = emptyList()
                    queueIndex = -1
                    return
                }
                queue = (0 until active.mediaItemCount).map { itemIndex ->
                    val queuedItem = active.getMediaItemAt(itemIndex)
                    val metadata = queuedItem.mediaMetadata
                    AeriTrack(
                        title = metadata.title?.toString().orEmpty().ifBlank { "Unknown track" },
                        artist = metadata.artist?.toString().orEmpty(),
                        uri = queuedItem.mediaId,
                        thumbnailUrl = metadata.artworkUri?.toString().orEmpty(),
                        streamUrl = queuedItem.localConfiguration?.uri?.toString().orEmpty(),
                        sourceLabel = metadata.albumTitle?.toString().orEmpty().ifBlank { "YouTube" }
                    )
                }
                queueIndex = active.currentMediaItemIndex
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem ?: return
                val index = queue.indexOfFirst { it.uri == mediaItem.mediaId }
                val metadata = mediaItem.mediaMetadata
                val transitionedTrack = queue.getOrNull(index) ?: AeriTrack(
                    title = metadata.title?.toString().orEmpty().ifBlank { "Now playing" },
                    artist = metadata.artist?.toString().orEmpty(),
                    uri = mediaItem.mediaId,
                    thumbnailUrl = metadata.artworkUri?.toString().orEmpty(),
                    streamUrl = mediaItem.localConfiguration?.uri?.toString().orEmpty(),
                    sourceLabel = metadata.albumTitle?.toString().orEmpty().ifBlank { "YouTube" }
                )
                if (index >= 0) queueIndex = index
                currentTrack = transitionedTrack
                isVideoMode = false
                loadSimilarTracks(transitionedTrack)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && (controller?.mediaItemCount ?: 0) <= 1) handleEnded.value()
                if (playbackState == Player.STATE_BUFFERING && !fallbackInProgress) statusMessage = "Buffering audio…"
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                isPlaying = false
                val failedTrack = currentTrack ?: run {
                    statusMessage = "Playback failed (" + error.errorCodeName + ")."
                    notice = statusMessage
                    return
                }
                val onlineReference = onlineTrackReference(failedTrack.uri)
                if (onlineReference == null || fallbackInProgress) {
                    statusMessage = "Playback failed (" + error.errorCodeName + "). Try another track or network."
                    notice = statusMessage
                    return
                }
                if (onlineReference.first == 1 && failedTrack.streamProvider != "YouTube alternative") {
                    fallbackInProgress = true
                    statusMessage = "SoundCloud stream failed; finding a playable YouTube version…"
                    scope.launch {
                        try {
                            val alternative = MusicProviderManager.resolveYouTubeAlternative(
                                failedTrack.title,
                                failedTrack.artist
                            )
                            val replacement = mergeResolved(failedTrack, alternative)
                            currentTrack = replacement
                            if (queueIndex in queue.indices) {
                                queue = queue.toMutableList().apply { this[queueIndex] = replacement }
                            }
                            val activeController = controller ?: throw IllegalStateException("The media player disconnected.")
                            activeController.replaceMediaItem(activeController.currentMediaItemIndex, mediaItem(replacement))
                            activeController.prepare()
                            activeController.play()
                            statusMessage = "Playing YouTube alternative"
                        } catch (fallbackError: Exception) {
                            statusMessage = "SoundCloud playback failed: " +
                                (fallbackError.message?.take(100) ?: error.errorCodeName)
                            notice = statusMessage
                        } finally {
                            fallbackInProgress = false
                        }
                    }
                    return
                }
                if (onlineReference.first != 0) {
                    statusMessage = "Playback failed (" + error.errorCodeName + "). Try another track or network."
                    notice = statusMessage
                    return
                }
                val failedProvider = when (failedTrack.streamProvider) {
                    "NewPipe" -> "newpipe-youtube"
                    "YouTube · InnerTubeX" -> "innertubex"
                    "Piped" -> "piped"
                    else -> "unknown"
                }
                val excluded = failedProvidersByTrack[failedTrack.uri].orEmpty() + failedProvider
                if (excluded.size >= 3) {
                    statusMessage = "All YouTube playback sources failed (" + error.errorCodeName + ")."
                    notice = statusMessage
                    return
                }
                failedProvidersByTrack[failedTrack.uri] = excluded
                fallbackInProgress = true
                statusMessage = "Stream failed; trying another YouTube source…"
                scope.launch {
                    try {
                        val next = MusicProviderManager.resolveFallback(onlineReference.second, excluded)
                        val replacement = mergeResolved(failedTrack, next)
                        currentTrack = replacement
                        if (queueIndex in queue.indices) queue = queue.toMutableList().apply { this[queueIndex] = replacement }
                        val activeController = controller ?: throw IllegalStateException("The media player disconnected.")
                        activeController.setMediaItem(mediaItem(replacement))
                        activeController.prepare()
                        activeController.play()
                        statusMessage = "Retrying with " + next.providerName
                    } catch (fallbackError: Exception) {
                        statusMessage = "Playback failed: " + (fallbackError.message?.take(110) ?: error.errorCodeName)
                        notice = statusMessage
                    } finally {
                        fallbackInProgress = false
                    }
                }
            }
        }
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }

    LaunchedEffect(currentTrack?.uri, currentTrack?.title, currentTrack?.artist, currentTrack?.durationSeconds) {
        val track = currentTrack ?: run {
            timedLyrics = emptyList()
            lyrics = ""
            lyricsStatus = "Lyrics will appear here when available."
            return@LaunchedEffect
        }
        timedLyrics = emptyList()
        lyrics = ""
        lyricsStatus = "Finding lyrics…"
        val result = runCatching { fetchTrackLyrics(track.title, track.artist, track.durationSeconds) }
        if (currentTrack?.uri == track.uri) {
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

    LaunchedEffect(controller, liteMode) {
        while (true) {
            val mediaController = controller
            if (mediaController != null) {
                val actualDeviceVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxDeviceVolume
                if (kotlin.math.abs(actualDeviceVolume - deviceVolume) > 0.01f) deviceVolume = actualDeviceVolume
                if (!isScrubbing) {
                    val nextPosition = mediaController.currentPosition.coerceAtLeast(0L)
                    if (nextPosition != positionMsState.longValue) positionMsState.longValue = nextPosition
                }
                val realDuration = mediaController.duration
                val nextDuration = if (realDuration > 0L) realDuration
                else (currentTrack?.durationSeconds ?: 0L) * 1000L
                if (nextDuration != durationMsState.longValue) durationMsState.longValue = nextDuration
                val nextPlaying = mediaController.isPlaying
                if (nextPlaying != isPlaying) isPlaying = nextPlaying
            }
            delay(
                when {
                    mediaController?.isPlaying == true && liteMode -> 250L
                    mediaController?.isPlaying == true -> 100L
                    liteMode -> 1800L
                    else -> 1300L
                }
            )
        }
    }

    LaunchedEffect(tab, liteMode) {
        while (true) {
            refreshDownloads()
            delay(
                when {
                    tab == 2 && liteMode -> 4200L
                    tab == 2 -> 2200L
                    liteMode -> 12000L
                    else -> 8000L
                }
            )
        }
    }

    LaunchedEffect(currentTrack?.uri, favoriteTracks.map { it.uri }) {
        homeLoaded = false
        val seeds = (listOfNotNull(currentTrack) + favoriteTracks.asReversed()).distinctBy { it.uri }.take(4)
        val loaded = mutableListOf<Pair<String, List<AeriTrack>>>()
        try {
            if (seeds.isNotEmpty()) {
                val lead = seeds.first()
                val related = onlineTrackReference(lead.uri)?.let { ref ->
                    if (ref.first == 0) MusicProviderManager.relatedYouTubeTracks(ref.second, 24).map(::toAeriTrack) else emptyList()
                }.orEmpty()
                if (related.isNotEmpty()) loaded += ("Inspired by ${lead.title}" to related.distinctBy { it.uri }.take(18))
                val artists = seeds.map { it.artist.trim() }.filter { it.isNotBlank() }.distinct().take(3)
                loaded += coroutineScope {
                    artists.map { artist -> async { "More from $artist" to MusicProviderManager.search("$artist songs").map(::toAeriTrack).take(12) } }.awaitAll()
                }
                if (related.isEmpty() && loaded.isEmpty()) loaded += ("Picked for your next listen" to MusicProviderManager.search("${lead.title} similar songs").map(::toAeriTrack).take(18))
            } else {
                loaded += ("Start with something popular" to MusicProviderManager.search("popular Hindi songs").map(::toAeriTrack).take(18))
                loaded += ("Fresh music to explore" to MusicProviderManager.search("latest Hindi music").map(::toAeriTrack).take(18))
            }
        } catch (_: Exception) { }
        homeSections = loaded.filter { it.second.isNotEmpty() }.distinctBy { it.first }
        homeLoaded = true
    }

    LaunchedEffect(query, tab, showFullPlayer, hasSubmittedSearch, liteMode) {
        val normalized = query.trim()
        if (tab != 1 || showFullPlayer || hasSubmittedSearch || normalized.length < 2) {
            isSuggesting = false
            return@LaunchedEffect
        }
        suggestionTracks = emptyList()
        suggestionQuery = ""
        delay(if (liteMode) 480L else 340L)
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

    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val displayName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameColumn >= 0) cursor.getString(nameColumn) else "Audio"
            } ?: "Audio"
            if (localTracks.none { it.uri == uri.toString() }) {
                localTracks = localTracks + AeriTrack(
                    title = displayName,
                    artist = "On this device",
                    uri = uri.toString(),
                    sourceLabel = "On this device"
                )
            }
        }
        saveLocalTracks(context, localTracks)
    }

    MaterialTheme(colorScheme = colorScheme) {
        BackHandler(enabled = showSettings || showAbout || showFullPlayer) {
            when {
                showAbout -> { showAbout = false; showSettings = true }
                showFullPlayer -> showFullPlayer = false
                settingsPage != "main" -> settingsPage = "main"
                else -> showSettings = false
            }
        }
        LaunchedEffect(autoUpdate) {
            if (autoUpdate) {
                isCheckingUpdate = true
                updateStatus = "Checking for updates..."
                val release = runCatching { checkLatestAuralisRelease(context) }.getOrNull()
                isCheckingUpdate = false
                availableUpdate = release?.takeIf { it.isNewerThanInstalled }
                updateStatus = when {
                    release == null -> "Could not check for updates. Try again later."
                    release.isNewerThanInstalled -> "Auralis ${release.versionName} is available."
                    else -> "You're using the latest version."
                }
                if (release != null && release.isNewerThanInstalled &&
                    prefs(context).getString("auto_update_attempted_tag", "") != release.tagName
                ) {
                    prefs(context).edit().putString("auto_update_attempted_tag", release.tagName).apply()
                    isDownloadingUpdate = true
                    val result = runCatching { downloadAndInstallAuralisRelease(context, release) }
                    isDownloadingUpdate = false
                    updateStatus = result.fold(
                        { "Downloaded Auralis ${release.versionName}. Android installer opened." },
                        { "Update ready: ${it.message ?: "open About to retry"}" }
                    )
                }
            }
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                if (!showFullPlayer) TopAppBar(
                    navigationIcon = {
                        if (showAbout || showSettings) IconButton(onClick = {
                            if (showAbout) { showAbout = false; showSettings = true }
                            else if (settingsPage != "main") settingsPage = "main" else showSettings = false
                        }) { Icon(Icons.Default.ArrowBack, "Back") }
                    },
                    title = {
                        when {
                            showAbout -> Text("About")
                            showSettings -> Text(when (settingsPage) { "themes" -> "Appearance"; "offline" -> "Downloads"; "lyrics" -> "Lyrics"; else -> "Settings" })
                            tab == 0 -> Text("Home", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            tab == 1 -> Text("Search", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            else -> Text("Library", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        }
                    },
                    actions = {
                        if (!showAbout && !showSettings) {
                            if (tab != 1) IconButton(onClick = { tab = 1; hasSubmittedSearch = false }) { Icon(Icons.Default.Search, "Search") }
                            IconButton(onClick = { showSettings = true; settingsPage = "main" }) { Icon(Icons.Default.Settings, "Settings") }
                            IconButton(enabled = currentTrack != null, onClick = { showFullPlayer = true }) { Icon(Icons.Default.GraphicEq, "Open player") }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                )
            },
            bottomBar = {
                if (!showFullPlayer && !showAbout && !showSettings) {
                    Column {
                        currentTrack?.let { track ->
                            MiniPlayerBar(
                                track = track,
                                playing = isPlaying,
                                isFavorite = favorites.contains(track.uri),
                                repeatMode = repeatMode,
                                positionState = positionMsState,
                                durationState = durationMsState,
                                lowMemory = liteMode,
                                onOpen = { showFullPlayer = true },
                                onFavorite = { toggleFavorite(track) },
                                onReplay = { seekBy(-10_000L) },
                                onNext = { skipNext() },
                                onRepeat = {
                                    val next = (repeatMode + 1) % 3
                                    repeatMode = next
                                    controller?.repeatMode = when (next) {
                                        1 -> Player.REPEAT_MODE_ALL
                                        2 -> Player.REPEAT_MODE_ONE
                                        else -> Player.REPEAT_MODE_OFF
                                    }
                                },
                                onPlayPause = {
                                    controller?.let {
                                        if (it.isPlaying) it.pause() else it.play()
                                    }
                                }
                            )
                        }
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                            listOf("Home", "Search", "Library").forEachIndexed { index, label ->
                                val icon = listOf(Icons.Default.Home, Icons.Default.Search, Icons.Default.LibraryMusic)[index]
                                NavigationBarItem(
                                    selected = tab == index,
                                    onClick = { tab = index; if (index == 1) hasSubmittedSearch = false },
                                    icon = { Icon(icon, label) }, label = { Text(label) },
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
                if (showAbout) {
                    AboutScreen(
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
                                updateStatus = "Checking for updates..."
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
                                    updateStatus = "Downloading Auralis ${release.versionName}..."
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
                } else if (showSettings) {
                    when (settingsPage) {
                        "main" -> SettingsHub(
                            onAppearance = { settingsPage = "themes" }, onDownloads = { settingsPage = "offline" },
                            onLyrics = { settingsPage = "lyrics" }, onAbout = { showSettings = false; showAbout = true }
                        )
                        "themes" -> ThemesScreen(
                            themeIndex, accentIndex, aeriThemes, accentPalette, compactRows, showStats, useLargeArtwork, liteMode,
                            onLiteMode = { liteMode = it; prefs(context).edit().putBoolean("lite_mode", it).apply() },
                            onTheme = { themeIndex = it; persistTheme() }, onAccent = { accentIndex = it; persistTheme() },
                            onCompactRows = { compactRows = it; prefs(context).edit().putBoolean("compact", it).apply() },
                            onShowStats = { showStats = it; prefs(context).edit().putBoolean("stats", it).apply() },
                            onLargeArtwork = { useLargeArtwork = it; prefs(context).edit().putBoolean("artwork", it).apply() }
                        )
                        "offline" -> DownloadsScreen(downloads, onPlay = { item ->
                            val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                            val file = base?.let { File(it, item.fileName) }
                            if (file != null && file.exists()) playFromList(listOf(AeriTrack(
                                title = item.title, artist = item.artist, uri = Uri.fromFile(file).toString(),
                                thumbnailUrl = item.thumbnailUrl, durationSeconds = item.durationSeconds, sourceLabel = "Downloaded · offline"
                            )), 0) else notice = "This download is not finished yet."
                        }, onDelete = { removeDownload(it) }, onRefresh = { refreshDownloads() })
                        "lyrics" -> LyricsScreen(lyrics, timedLyrics, lyricsStatus, positionMsState.longValue,
                            onLyricsChange = { lyrics = it; prefs(context).edit().putString("lyrics", it).apply() })
                    }
                } else if (showFullPlayer && currentTrack != null) {
                    val track = currentTrack!!
                    FullPlayerScreen(
                        track = track,
                        playing = isPlaying,
                        loading = isLoading,
                        positionState = positionMsState,
                        durationState = durationMsState,
                        scrubbing = isScrubbing,
                        scrubPositionState = scrubPositionState,
                        shuffleEnabled = shuffleEnabled,
                        repeatMode = repeatMode,
                        playbackSpeed = playbackSpeed,
                        isFavorite = favorites.contains(track.uri),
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
                        queue = queue,
                        queueIndex = queueIndex,
                        onBack = { showFullPlayer = false },
                        onPlayPause = {
                            controller?.let { if (it.isPlaying) it.pause() else it.play() }
                        },
                        onNext = { skipNext() },
                        onPrevious = { skipPrevious() },
                        onSeekBack = { seekBy(-10_000L) },
                        onSeekForward = { seekBy(10_000L) },
                        onLyrics = { showFullPlayer = false; tab = 3 },
                        onSeekStart = { isScrubbing = true },
                        onSeekChange = { scrubPositionState.floatValue = it },
                        onSeekFinish = {
                            controller?.seekTo((it * durationMsState.longValue).toLong())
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
                        onFavorite = { toggleFavorite(track) },
                        onDownload = { enqueueDownload(track) },
                        onQueue = { showQueue = true },
                        onVideo = { toggleVideoPlayback() },
                        onDescription = { showDescription = !showDescription },
                        onPlayQueueItem = { index -> queueIndex = index; playCurrentQueueItem() },
                        onShare = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, onlineTrackReference(track.uri)?.second ?: track.uri)
                            }
                            context.startActivity(Intent.createChooser(send, "Share track"))
                        }
                    )
                } else {
                    when (tab) {
                        0 -> HomeScreen(
                            sections = homeSections, loading = !homeLoaded, lowMemory = liteMode,
                            onSearch = { tab = 1 },
                            onPlay = { tracks, index -> playFromList(tracks, index) },
                            onPlayNext = { addToQueue(it, playNext = true) }, onAddQueue = { addToQueue(it) }
                        )
                        1 -> DiscoverScreen(
                            query = query,
                            results = searchResults,
                            status = statusMessage,
                            loading = isSearching || isLoading,
                            compactRows = compactRows,
                            showStats = showStats,
                            suggestions = suggestionTracks,
                            homeSections = homeSections,
                            homeLoading = !homeLoaded,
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
                                        statusMessage = "Searching songs…"
                                        try {
                                            searchResults = if (
                                                suggestionQuery.equals(normalized, ignoreCase = true) &&
                                                suggestionTracks.isNotEmpty()
                                            ) {
                                                suggestionTracks
                                            } else {
                                                MusicProviderManager.search(normalized).map(::toAeriTrack)
                                            }
                                            statusMessage = if (searchResults.isEmpty()) {
                                                "No results found. Try another search."
                                            } else {
                                                searchResults.size.toString() + " tracks found · tap one to listen"
                                            }
                                        } catch (error: Exception) {
                                            statusMessage = error.message?.take(150) ?: "Search failed. Check your connection."
                                        } finally {
                                            isSearching = false
                                        }
                                    }
                                }
                            },
                            onSuggestionPlay = { index ->
                                hasSubmittedSearch = true
                                playFromList(suggestionTracks, index)
                            },
                            onQueryChange = {
                                query = it
                                hasSubmittedSearch = false
                                searchResults = emptyList()
                            },
                            onPlay = { index -> playFromList(searchResults, index) },
                            onDownload = { enqueueDownload(it) },
                            onFavorite = { toggleFavorite(it) },
                            onAddQueue = { addToQueue(it) },
                            onPlayNext = { addToQueue(it, playNext = true) },
                            onPlayHome = { tracks, index -> playFromList(tracks, index) },
                            favorites = favorites
                        )
                        2 -> LibraryScreen(
                            localTracks = localTracks,
                            favorites = favorites,
                            favoriteTracks = favoriteTracks,
                            filter = libraryFilter,
                            onFilterChange = { libraryFilter = it },
                            onImport = { importPicker.launch(arrayOf("audio/*")) },
                            onPlayLocal = { index -> playFromList(localTracks, index) },
                            onPlayFavorite = { track ->
                                playFromList(favoriteTracks, favoriteTracks.indexOf(track).coerceAtLeast(0))
                            },
                            onRemoveLocal = { track ->
                                localTracks = localTracks.filterNot { it.uri == track.uri }
                                saveLocalTracks(context, localTracks)
                            }
                        )
                        2 -> DownloadsScreen(
                            downloads = downloads,
                            onPlay = { item ->
                                val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                                val file = base?.let { File(it, item.fileName) }
                                if (file != null && file.exists()) {
                                    val track = AeriTrack(
                                        title = item.title,
                                        artist = item.artist,
                                        uri = Uri.fromFile(file).toString(),
                                        thumbnailUrl = item.thumbnailUrl,
                                        durationSeconds = item.durationSeconds,
                                        sourceLabel = "Downloaded · offline"
                                    )
                                    playFromList(listOf(track), 0)
                                } else {
                                    notice = "This download is not finished yet."
                                }
                            },
                            onDelete = { removeDownload(it) },
                            onRefresh = { refreshDownloads() }
                        )
                        3 -> LyricsScreen(
                            lyrics = lyrics,
                            timedLyrics = timedLyrics,
                            lyricsStatus = lyricsStatus,
                            positionMs = positionMsState.longValue,
                            onLyricsChange = {
                                lyrics = it
                                prefs(context).edit().putString("lyrics", it).apply()
                            }
                        )
                        else -> ThemesScreen(
                            themeIndex = themeIndex,
                            accentIndex = accentIndex,
                            themes = aeriThemes,
                            accents = accentPalette,
                            compactRows = compactRows,
                            showStats = showStats,
                            largeArtwork = useLargeArtwork,
                            liteMode = liteMode,
                            onLiteMode = {
                                liteMode = it
                                prefs(context).edit().putBoolean("lite_mode", it).apply()
                            },
                            onTheme = {
                                themeIndex = it
                                persistTheme()
                            },
                            onAccent = {
                                accentIndex = it
                                persistTheme()
                            },
                            onCompactRows = { compactRows = it; prefs(context).edit().putBoolean("compact", it).apply() },
                            onShowStats = { showStats = it; prefs(context).edit().putBoolean("stats", it).apply() },
                            onLargeArtwork = { useLargeArtwork = it; prefs(context).edit().putBoolean("artwork", it).apply() }
                        )
                    }
                }
            }
        }

        if (showQueue) {
            val rowHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) { 76.dp.toPx() }
            Dialog(
                onDismissRequest = { showQueue = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(0.94f).widthIn(max = 520.dp).heightIn(max = 720.dp),
                    shape = RoundedCornerShape(30.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 8.dp
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("Your queue", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    "${queue.size} songs in queue · ${(queue.size - queueIndex - 1).coerceAtLeast(0)} up next",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { showQueue = false }) {
                                Icon(Icons.Default.Close, contentDescription = "Close queue")
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        val nowPlaying = queue.getOrNull(queueIndex) ?: currentTrack
                        if (nowPlaying != null) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArtworkView(nowPlaying.thumbnailUrl, Modifier.size(54.dp), 14.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("NOW PLAYING", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                    Text(nowPlaying.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        fontWeight = FontWeight.SemiBold)
                                    Text(nowPlaying.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.Default.Equalizer, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("UP NEXT", style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.weight(1f))
                            if (loadingSimilar) {
                                CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val upcoming = queue.drop((queueIndex + 1).coerceIn(0, queue.size))
                        if (upcoming.isEmpty()) {
                            Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 150.dp),
                                contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Default.QueueMusic, null, modifier = Modifier.size(34.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Nothing queued yet", fontWeight = FontWeight.SemiBold)
                                    Text("Add songs from your library or recommendations.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 470.dp),
                                contentPadding = PaddingValues(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                itemsIndexed(upcoming, key = { _, item -> item.uri }) { _, item ->
                                    var swipeOffsetX by remember(item.uri) { mutableFloatStateOf(0f) }
                                    var dragOffsetY by remember(item.uri) { mutableFloatStateOf(0f) }
                                    var isDragging by remember(item.uri) { mutableStateOf(false) }
                                    Box(Modifier.fillMaxWidth()) {
                                        if (swipeOffsetX < -18f) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Remove from queue",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 18.dp)
                                            )
                                        }
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .animateItem()
                                                .zIndex(if (isDragging) 1f else 0f)
                                                .graphicsLayer {
                                                    translationX = swipeOffsetX
                                                    translationY = dragOffsetY
                                                    val scale = if (isDragging) 1.025f else 1f
                                                    scaleX = scale
                                                    scaleY = scale
                                                }
                                                .pointerInput(item.uri) {
                                                    detectHorizontalDragGestures(
                                                        onHorizontalDrag = { change, amount ->
                                                            change.consume()
                                                            swipeOffsetX = (swipeOffsetX + amount).coerceIn(-190f, 0f)
                                                        },
                                                        onDragEnd = {
                                                            val from = queue.indexOfFirst { it.uri == item.uri }
                                                            if (swipeOffsetX < -105f && from > queueIndex) {
                                                                controller?.removeMediaItem(from)
                                                                queue = queue.filterIndexed { i, _ -> i != from }
                                                                notice = "Removed from queue"
                                                            }
                                                            swipeOffsetX = 0f
                                                        },
                                                        onDragCancel = { swipeOffsetX = 0f }
                                                    )
                                                }
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(
                                                    if (isDragging) MaterialTheme.colorScheme.secondaryContainer
                                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                                                )
                                                .clickable {
                                                    val selectedIndex = queue.indexOfFirst { it.uri == item.uri }
                                                    if (selectedIndex >= 0) {
                                                        queueIndex = selectedIndex
                                                        playCurrentQueueItem()
                                                        showQueue = false
                                                    }
                                                }
                                                .padding(start = 10.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            ArtworkView(item.thumbnailUrl, Modifier.size(48.dp), 13.dp)
                                            Spacer(Modifier.width(11.dp))
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                    fontWeight = FontWeight.SemiBold)
                                                Text(item.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                Text(formatDuration(item.durationSeconds),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .padding(start = 4.dp)
                                                    .size(width = 40.dp, height = 48.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))
                                                    .pointerInput(item.uri) {
                                                        detectDragGesturesAfterLongPress(
                                                            onDragStart = { isDragging = true },
                                                            onDrag = { change, amount ->
                                                                change.consume()
                                                                dragOffsetY += amount.y
                                                                var from = queue.indexOfFirst { it.uri == item.uri }
                                                                while (from > queueIndex + 1 && dragOffsetY < -rowHeightPx * 0.52f) {
                                                                    val to = from - 1
                                                                    controller?.moveMediaItem(from, to)
                                                                    queue = queue.toMutableList().apply {
                                                                        val moved = removeAt(from)
                                                                        add(to, moved)
                                                                    }
                                                                    dragOffsetY += rowHeightPx
                                                                    from = to
                                                                }
                                                                while (from >= queueIndex + 1 && from < queue.lastIndex &&
                                                                    dragOffsetY > rowHeightPx * 0.52f
                                                                ) {
                                                                    val to = from + 1
                                                                    controller?.moveMediaItem(from, to)
                                                                    queue = queue.toMutableList().apply {
                                                                        val moved = removeAt(from)
                                                                        add(to, moved)
                                                                    }
                                                                    dragOffsetY -= rowHeightPx
                                                                    from = to
                                                                }
                                                            },
                                                            onDragEnd = {
                                                                isDragging = false
                                                                dragOffsetY = 0f
                                                            },
                                                            onDragCancel = {
                                                                isDragging = false
                                                                dragOffsetY = 0f
                                                            }
                                                        )
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Default.DragHandle,
                                                    contentDescription = "Hold and drag to reorder",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(23.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Text("Hold the handle to reorder · Swipe left to remove",
                                Modifier.fillMaxWidth().padding(top = 8.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (similarTracks.isNotEmpty() || loadingSimilar) {
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("RECOMMENDED SONGS", style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.weight(1f))
                                if (loadingSimilar) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                            }
                            similarTracks.forEach { recommendation ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                        .padding(start = 9.dp, end = 5.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ArtworkView(recommendation.thumbnailUrl, Modifier.size(42.dp), 10.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(recommendation.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            fontWeight = FontWeight.SemiBold)
                                        Text(recommendation.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { addToQueue(recommendation) }) {
                                        Icon(Icons.Default.PlaylistAdd, contentDescription = "Add recommendation to queue")
                                    }
                                    IconButton(onClick = { addToQueue(recommendation, playNext = true) }) {
                                        Icon(Icons.Default.SkipNext, contentDescription = "Play recommendation next")
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { showQueue = false }) { Text("Done") }
                        }
                    }
                }
            }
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
                                Text(speed.toString() + "×", modifier = Modifier.weight(1f))
                                if (playbackSpeed == speed) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSpeedDialog = false }) { Text("Close") }
                }
            )
        }

        if (notice.isNotBlank()) {
            AlertDialog(
                onDismissRequest = { notice = "" },
                title = { Text("Auralis") },
                text = { Text(notice) },
                confirmButton = { TextButton(onClick = { notice = "" }) { Text("Got it") } }
            )
        }
    }
}

@Composable
private fun ArtworkView(
    url: String,
    modifier: Modifier = Modifier,
    radius: androidx.compose.ui.unit.Dp = 18.dp,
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
    isFavorite: Boolean,
    repeatMode: Int,
    positionState: androidx.compose.runtime.LongState,
    durationState: androidx.compose.runtime.LongState,
    lowMemory: Boolean = false,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    onReplay: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onPlayPause: () -> Unit
 ) {
    val progress = if (durationState.longValue > 0L) {
        (positionState.longValue.toFloat() / durationState.longValue).coerceIn(0f, 1f)
    } else 0f
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
            .animateContentSize(animationSpec = tween(if (lowMemory) 100 else 180))
    ) {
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
                "Play or pause", onPlayPause, MaterialTheme.colorScheme.onSurface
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
        Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(20.dp))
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
    homeSections: List<Pair<String, List<AeriTrack>>>,
    homeLoading: Boolean,
    suggestionLoading: Boolean,
    showSuggestions: Boolean,
    liteMode: Boolean,
    onSearch: (String) -> Unit,
    onSuggestionPlay: (Int) -> Unit,
    onPlay: (Int) -> Unit,
    onDownload: (AeriTrack) -> Unit,
    onFavorite: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onPlayHome: (List<AeriTrack>, Int) -> Unit,
    favorites: Set<String>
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
                androidx.compose.material3.TextField(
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
                IconButton(onClick = { submitSearch() }, enabled = query.isNotBlank() && !loading) {
                    Icon(Icons.Default.Search, contentDescription = "Search")
                }
            }
        }
        AnimatedVisibility(
            visible = showLiveSuggestions &&
                (suggestionLoading || suggestions.isNotEmpty()),
            enter = fadeIn(tween(if (liteMode) 90 else 170)) +
                expandVertically(animationSpec = tween(if (liteMode) 90 else 170)),
            exit = fadeOut(tween(100)) + shrinkVertically(animationSpec = tween(100))
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().animateContentSize(
                    animationSpec = tween(if (liteMode) 90 else 170)
                )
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
                    suggestions.take(5).forEachIndexed { index, track ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    onSuggestionPlay(index)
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
                        Icon(Icons.Default.Public, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("NEWPIPE", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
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
                itemsIndexed(results, key = { _, track -> track.uri }) { index, track ->
                    TrackCard(
                        track = track,
                        compact = compactRows,
                        showStats = showStats,
                        favorite = favorites.contains(track.uri),
                        lowMemory = liteMode,
                        onClick = { onPlay(index) },
                        onPlay = { onPlay(index) },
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
    sections: List<Pair<String, List<AeriTrack>>>, loading: Boolean, lowMemory: Boolean,
    onSearch: () -> Unit, onPlay: (List<AeriTrack>, Int) -> Unit,
    onPlayNext: (AeriTrack) -> Unit, onAddQueue: (AeriTrack) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("YOUR MUSIC, IN MOTION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.3.sp)
                Text("Made for you", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Search music") }
        }
        HomeDiscovery(sections, loading, lowMemory, onPlay, onAddQueue, onPlayNext)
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
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(vertical = 15.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) }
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
    sections: List<Pair<String, List<AeriTrack>>>, loading: Boolean, lowMemory: Boolean,
    onPlay: (List<AeriTrack>, Int) -> Unit, onAddQueue: (AeriTrack) -> Unit, onPlayNext: (AeriTrack) -> Unit
) {
    if (loading) {
        Column(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(); Spacer(Modifier.height(12.dp))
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
    val catalogue = sections.flatMap { it.second }.distinctBy { it.uri }.take(9)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (catalogue.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Your catalogue", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                catalogue.chunked(3).forEach { rowTracks ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowTracks.forEach { track ->
                            val idx = catalogue.indexOfFirst { it.uri == track.uri }
                            Box(Modifier.weight(1f).aspectRatio(0.92f).clip(RoundedCornerShape(18.dp)).clickable { onPlay(catalogue, idx) }) {
                                ArtworkView(track.thumbnailUrl, Modifier.fillMaxSize(), 18.dp, lowMemory)
                                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(54.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)))))
                                Text(track.title, Modifier.align(Alignment.BottomStart).padding(9.dp), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        repeat(3 - rowTracks.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        items(sections, key = { it.first }) { (title, tracks) ->
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    itemsIndexed(tracks, key = { _, track -> track.uri }) { index, track ->
                        var menuExpanded by remember(track.uri) { mutableStateOf(false) }
                        Row(Modifier.width(292.dp).clip(RoundedCornerShape(17.dp)).clickable { onPlay(tracks, index) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            ArtworkView(track.thumbnailUrl, Modifier.size(68.dp), 13.dp, lowMemory); Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                Text(formatDuration(track.durationSeconds), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box {
                                IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.MoreVert, "More options") }
                                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                    DropdownMenuItem(text = { Text("Play next") }, leadingIcon = { Icon(Icons.Default.SkipNext, null) }, onClick = { menuExpanded = false; onPlayNext(track) })
                                    DropdownMenuItem(text = { Text("Add to queue") }, leadingIcon = { Icon(Icons.Default.PlaylistAdd, null) }, onClick = { menuExpanded = false; onAddQueue(track) })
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
    favorites: Set<String>,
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
            FilterChip(selected = filter == 0, onClick = { onFilterChange(0) }, label = { Text("On device") }, leadingIcon = { Icon(Icons.Default.FolderOpen, null) })
            FilterChip(selected = filter == 1, onClick = { onFilterChange(1) }, label = { Text("Favourites (" + favorites.size + ")") }, leadingIcon = { Icon(Icons.Default.Favorite, null) })
        }
        if (filter == 0) {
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
                items(tracks, key = { it.uri }) { track ->
                    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            ArtworkView(track.thumbnailUrl, Modifier.size(58.dp), 14.dp)
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(track.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(onClick = {
                                if (filter == 0) onPlayLocal(localTracks.indexOf(track)) else onPlayFavorite(track)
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
                subtitle = "Use the download icon on a YouTube search result or on the player. Downloads continue through Android's download service."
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
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
    ) {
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
private fun PreferenceSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun EmptyStateCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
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
    positionState: androidx.compose.runtime.LongState,
    durationState: androidx.compose.runtime.LongState,
    scrubbing: Boolean,
    scrubPositionState: androidx.compose.runtime.FloatState,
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
    queue: List<AeriTrack>,
    queueIndex: Int,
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
    onPlayQueueItem: (Int) -> Unit,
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
                Text(track.sourceLabel.uppercase(Locale.ROOT), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            PlayerActionButton(Icons.Default.QueueMusic, "Queue", onQueue, Modifier.weight(1f), (queue.size - queueIndex - 1).coerceAtLeast(0))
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
                    Text("Device volume", modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    Text("${(deviceVolume * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Slider(value = deviceVolume, onValueChange = onDeviceVolume, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.GraphicEq, null, tint = MaterialTheme.colorScheme.primary)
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
                Text(playbackSpeed.toString() + "× speed")
            }
        }
        if (showStats) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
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
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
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
    positionState: androidx.compose.runtime.LongState,
    durationState: androidx.compose.runtime.LongState,
    scrubbing: Boolean,
    scrubPositionState: androidx.compose.runtime.FloatState,
    onSeekStart: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: (Float) -> Unit
) {
    val positionMs = positionState.longValue
    val durationMs = durationState.longValue
    val scrubPosition = scrubPositionState.floatValue
    val progress = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else 0f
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
    positionMs: Long,
    onLyricsChange: (String) -> Unit
) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val activeIndex = timedLyrics.indexOfLast { it.timeMs <= positionMs }.coerceAtLeast(0)
    LaunchedEffect(activeIndex, timedLyrics.size) {
        if (timedLyrics.isNotEmpty()) listState.animateScrollToItem(activeIndex.coerceAtMost(timedLyrics.lastIndex))
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Text("SING ALONG", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
        Text("Live lyrics", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(lyricsStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        if (timedLyrics.isNotEmpty()) {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 32.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                itemsIndexed(timedLyrics) { index, line ->
                    Text(line.text, modifier = Modifier.fillMaxWidth().clickable { }.padding(vertical = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = if (index == activeIndex) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                        fontWeight = if (index == activeIndex) FontWeight.Bold else FontWeight.Medium,
                        color = if (index == activeIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f))
                }
            }
        } else if (lyrics.isNotBlank()) {
            Text(lyrics, modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp), style = MaterialTheme.typography.bodyLarge)
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Lyrics aren't available for this track yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedTextField(value = lyrics, onValueChange = onLyricsChange, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
            placeholder = { Text("Paste lyrics or LRC timestamps as a fallback…") }, shape = RoundedCornerShape(18.dp))
        Spacer(Modifier.height(10.dp))
    }
}