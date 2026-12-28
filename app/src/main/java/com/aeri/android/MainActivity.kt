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
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.Html
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn as AndroidxOptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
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
import androidx.compose.ui.text.TextLayoutResult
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

// Unified pure AMOLED Mochy Music visual palette.
private val AuralisBg = Color(0xFF000000)
private val AuralisNavBg = Color(0xEB0E0E10)
private val AuralisSurface = Color(0xFF141416)
private val AuralisSurfaceElevated = Color(0xFF1C1C20)
private val AuralisTextPrimary = Color(0xFFFFFFFF)
private val AuralisTextSecondary = Color(0xFFA0A0A8)
private val AuralisDefaultAccent = Color(0xFFFFFFFF)
private val AuralisHairline = Color(0x14FFFFFF)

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
        // True edge-to-edge with pure AMOLED black bars and crisp light icons across Android versions.
        runCatching {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = 0x00000000
            window.navigationBarColor = 0x00000000
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.isAppearanceLightStatusBars = false
            insetsController.isAppearanceLightNavigationBars = false
        }
        NetworkVideoPolicy.refresh(this)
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
    var categorizedSuggestions by remember { mutableStateOf(CategorizedSearchSuggestions()) }
    var suggestionQuery by remember { mutableStateOf("") }
    var isSuggesting by remember { mutableStateOf(false) }
    var hasSubmittedSearch by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var isDownloadingTrack by remember { mutableStateOf(false) }
    var searchStatus by remember { mutableStateOf("Search songs, artists, albums and mixes.") }
    var isPlaying by remember { mutableStateOf(false) }
    val isVideoMode = DecoupledVideoSession.enabled
    val isLoadingVideo = DecoupledVideoSession.loading
    var showFullscreenVideo by remember { mutableStateOf(false) }
    var selectedMood by remember { mutableStateOf<MochyMoodCategory?>(null) }
    var selectedChannel by remember { mutableStateOf<SearchChannelItem?>(null) }
    var searchChannels by remember { mutableStateOf(emptyList<SearchChannelItem>()) }

    // Clean, unambiguous 4-tab Mochy navigation state
    var tab by remember { mutableIntStateOf(0) } // 0 Home, 1 Search, 2 Library, 3 Settings
    var showAbout by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf("main") } // main, equalizer, display, offline
    var showFullPlayer by remember { mutableStateOf(false) }
    var showLyricsOverlay by remember { mutableStateOf(false) }
    var showEqualizerOverlay by remember { mutableStateOf(false) }
    var showSongRecognition by remember { mutableStateOf(false) }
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
    var lyricsSourceLabel by remember { mutableStateOf("") }
    var lyricsOffsetMs by remember { mutableLongStateOf(0L) }
    var lyricsRetryTick by remember { mutableIntStateOf(0) }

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

    LaunchedEffect(context) {
        DecoupledVideoSession.initQuality(context)
    }

    // Keep decoupled muted video synced with the authoritative audio player (audio never stops).
    LaunchedEffect(DecoupledVideoSession.enabled, currentTrack?.uri) {
        val active = currentTrack
        if (active == null) {
            showFullscreenVideo = false
            if (DecoupledVideoSession.enabled) DecoupledVideoSession.disable()
            return@LaunchedEffect
        }
        if (DecoupledVideoSession.enabled && DecoupledVideoSession.activeTrackUri != active.uri) {
            val isYouTube = active.uri.startsWith("youtube:") || active.uri.startsWith("online:0:")
            if (isYouTube) {
                DecoupledVideoSession.enable(context, active, controller?.currentPosition ?: 0L, liteMode)
            } else {
                showFullscreenVideo = false
                DecoupledVideoSession.disable()
            }
        }
    }

    LaunchedEffect(DecoupledVideoSession.enabled, showFullPlayer, showFullscreenVideo, playbackSpeed) {
        if (!DecoupledVideoSession.enabled) return@LaunchedEffect
        while (DecoupledVideoSession.enabled) {
            val p = controller
            val activeVisible = showFullPlayer || showFullscreenVideo
            val playingNow = if (VideoSettings.pauseOffscreenVideo) {
                activeVisible && (p?.isPlaying == true)
            } else {
                p?.isPlaying == true
            }
            val posNow = p?.currentPosition ?: positionMsState.longValue
            DecoupledVideoSession.sync(posNow, playbackSpeed, playingNow)
            delay(250L)
        }
    }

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

    val colorScheme = remember {
        darkColorScheme(
            primary = Color.White,
            secondary = MochyColors.TextSecondary,
            background = MochyColors.Bg,
            surface = MochyColors.Card,
            surfaceVariant = MochyColors.CardElevated,
            onPrimary = Color(0xFF0E0E10),
            onSecondary = Color.White,
            onBackground = MochyColors.TextPrimary,
            onSurface = MochyColors.TextPrimary,
            onSurfaceVariant = MochyColors.TextSecondary,
            outlineVariant = MochyColors.Hairline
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

    // Fetch synced lyrics via LyricsEngine (disk+LRU cache, LRCLIB duration scoring, YouTube captions, lyrics.ovh).
    val activeTrackUri = currentTrack?.uri
    val activeTrackTitle = currentTrack?.title.orEmpty()
    val activeTrackArtist = currentTrack?.artist.orEmpty()
    val activeTrackDuration = currentTrack?.durationSeconds ?: 0L
    LaunchedEffect(activeTrackUri, lyricsRetryTick) {
        if (activeTrackUri.isNullOrBlank()) {
            timedLyrics = emptyList()
            lyrics = ""
            lyricsSourceLabel = ""
            lyricsOffsetMs = 0L
            lyricsStatus = "Lyrics will appear here when available."
            return@LaunchedEffect
        }
        lyricsOffsetMs = LyricsEngine.getSavedOffsetMs(context, activeTrackUri)
        timedLyrics = emptyList()
        lyrics = ""
        lyricsSourceLabel = ""
        lyricsStatus = "Finding lyrics…"
        val fetched = runCatching {
            LyricsEngine.fetch(
                context = context,
                title = activeTrackTitle,
                artist = activeTrackArtist,
                durationSeconds = activeTrackDuration,
                trackUri = activeTrackUri,
                forceRefresh = lyricsRetryTick > 0
            )
        }.getOrDefault(LyricsResult.Empty)

        if (QueueCoordinator.queueState.value.currentTrack?.uri == activeTrackUri) {
            timedLyrics = fetched.timedLines
            lyrics = fetched.plainText
            lyricsSourceLabel = fetched.sourceLabel
            lyricsStatus = fetched.statusMessage
        }
    }

    LaunchedEffect(liteMode) {
        NetworkVideoPolicy.refresh(context, liteModeOverride = liteMode)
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

    // Debounced categorized search suggestions (queries, songs, channels/artists, matching mood topics).
    LaunchedEffect(query, tab, showFullPlayer, hasSubmittedSearch, selectedMood, liteMode) {
        val normalized = query.trim()
        if (tab != 1 || showFullPlayer || hasSubmittedSearch || selectedMood != null || normalized.length < 2) {
            isSuggesting = false
            if (normalized.length < 2) {
                categorizedSuggestions = CategorizedSearchSuggestions()
                suggestionTracks = emptyList()
            }
            return@LaunchedEffect
        }
        delay(if (liteMode) 480L else 320L)
        isSuggesting = true
        try {
            val cat = NewPipeSource.searchCategorized(normalized)
            if (query.trim().equals(normalized, ignoreCase = true)) {
                categorizedSuggestions = cat
                suggestionTracks = cat.songs.map(::toAeriTrack)
                suggestionQuery = normalized
            }
        } catch (_: Exception) {
            categorizedSuggestions = CategorizedSearchSuggestions()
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

    val inSettingsView = showSettings || tab == 3
    val showDockChrome = !showFullPlayer && !showFullscreenVideo && !showLyricsOverlay && !showEqualizerOverlay &&
        !showSongRecognition && !showAbout && openPlaylist == null && !(inSettingsView && settingsPage != "main")
    val bottomClearance = if (showDockChrome) {
        if (currentTrack != null) 168.dp else 98.dp
    } else 24.dp

    MaterialTheme(colorScheme = colorScheme) {
        BackHandler(enabled = showFullscreenVideo || showSongRecognition || showEqualizerOverlay || showLyricsOverlay || showSettings || showAbout || showFullPlayer || openPlaylist != null || selectedChannel != null || selectedMood != null || (tab == 3 && settingsPage != "main")) {
            when {
                showFullscreenVideo -> showFullscreenVideo = false
                showSongRecognition -> showSongRecognition = false
                showEqualizerOverlay -> showEqualizerOverlay = false
                showLyricsOverlay -> showLyricsOverlay = false
                showAbout -> { showAbout = false; tab = 3; showSettings = false; settingsPage = "main" }
                showFullPlayer -> showFullPlayer = false
                openPlaylist != null -> openPlaylistId = null
                selectedChannel != null -> selectedChannel = null
                selectedMood != null -> selectedMood = null
                settingsPage != "main" -> settingsPage = "main"
                showSettings -> showSettings = false
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MochyColors.Bg)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!showFullPlayer && !showLyricsOverlay && !showEqualizerOverlay && !showSongRecognition && selectedChannel == null && tab != 0) Modifier.statusBarsPadding()
                        else Modifier
                    )
            ) {
                if (!showFullPlayer && !showLyricsOverlay && !showEqualizerOverlay && !showSongRecognition && openPlaylist == null &&
                    (showAbout || (inSettingsView && settingsPage != "main"))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MochyCircleIconButton(
                            icon = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            onClick = {
                                if (showAbout) {
                                    showAbout = false
                                    tab = 3
                                    showSettings = false
                                    settingsPage = "main"
                                } else {
                                    settingsPage = "main"
                                }
                            },
                            containerColor = MochyColors.CardElevated
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = when {
                                showAbout -> "About"
                                settingsPage == "equalizer" -> "Equalizer"
                                settingsPage == "video" -> "Video & data"
                                settingsPage == "display" -> "Display"
                                settingsPage == "offline" -> "Downloads"
                                else -> "Settings"
                            },
                            color = MochyColors.TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                    showSongRecognition -> SongRecognitionScreen(
                        liteMode = liteMode,
                        isHostAudioPlaying = isPlaying,
                        favoriteKeys = favoriteKeys,
                        onPauseHostAudio = {
                            if (controller?.isPlaying == true) controller?.pause()
                        },
                        onResumeHostAudio = {
                            if (controller?.isPlaying == false && currentTrack != null) controller?.play()
                        },
                        onSearchMatches = { q ->
                            MusicProviderManager.search(q).map(::toAeriTrack)
                        },
                        onExtractAccent = { url -> extractArtworkAccent(url) },
                        onPlayTrack = { track -> playSeedFromDiscovery(track) },
                        onPlayNext = { QueueCoordinator.addUserTrack(it, playNext = true) },
                        onAddQueue = { QueueCoordinator.addUserTrack(it, playNext = false) },
                        onFavorite = { toggleFavorite(it) },
                        onAddToPlaylist = { addToPlaylistTrack = it },
                        onDownload = { enqueueDownload(it) },
                        onOpenLyricsForTrack = { track ->
                            showSongRecognition = false
                            playSeedFromDiscovery(track)
                            showLyricsOverlay = true
                        },
                        onOpenInSearch = { q ->
                            val normalized = q.trim()
                            showSongRecognition = false
                            tab = 1
                            selectedMood = null
                            selectedChannel = null
                            if (normalized.isNotBlank()) {
                                query = normalized
                                hasSubmittedSearch = true
                                searchResults = emptyList()
                                searchChannels = emptyList()
                                scope.launch {
                                    isSearching = true
                                    searchStatus = "Searching music…"
                                    try {
                                        val tracks = MusicProviderManager.search(normalized).map(::toAeriTrack)
                                        searchResults = tracks.distinctBy { it.uri }
                                        searchStatus = if (searchResults.isEmpty()) {
                                            "No music results found. Try another search."
                                        } else {
                                            "${searchResults.size} tracks found · tap one to listen"
                                        }
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (error: Exception) {
                                        searchStatus = error.message?.take(150) ?: "Search failed. Check your connection."
                                    } finally {
                                        isSearching = false
                                    }
                                }
                            }
                        },
                        onClose = { showSongRecognition = false }
                    )

                    showEqualizerOverlay -> Column(Modifier.fillMaxSize().background(MochyColors.Bg).statusBarsPadding()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MochyCircleIconButton(
                                icon = Icons.Default.ArrowBack,
                                contentDescription = "Back to player",
                                onClick = { showEqualizerOverlay = false },
                                containerColor = MochyColors.CardElevated
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "Equalizer",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = MochyColors.TextPrimary,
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
                        accentColor = ambientAccent,
                        playing = isPlaying,
                        isFavorite = currentTrack?.let { favoriteKeys.contains(canonicalTrackKey(it.uri)) } == true,
                        lowMemory = liteMode,
                        lyrics = lyrics,
                        timedLyrics = timedLyrics,
                        lyricsStatus = lyricsStatus,
                        sourceLabel = lyricsSourceLabel,
                        offsetMs = lyricsOffsetMs,
                        positionState = positionMsState,
                        durationState = durationMsState,
                        nextTrack = queueState.userQueuedItems.firstOrNull()?.track
                            ?: queueState.recommendationItems.firstOrNull()?.track,
                        onBack = { showLyricsOverlay = false },
                        onPlayPause = { QueueCoordinator.togglePlayPause() },
                        onPrevious = { QueueCoordinator.skipPrevious() },
                        onNext = { QueueCoordinator.skipNext() },
                        onFavorite = { currentTrack?.let { toggleFavorite(it) } },
                        onOpenQueue = {
                            showLyricsOverlay = false
                            showQueue = true
                        },
                        onSeekTo = { targetMs ->
                            controller?.seekTo(targetMs)
                            positionMsState.longValue = targetMs
                        },
                        onAdjustOffset = { nextOffset ->
                            val clamped = nextOffset.coerceIn(-15_000L, 15_000L)
                            lyricsOffsetMs = clamped
                            currentTrack?.uri?.let { LyricsEngine.saveOffsetMs(context, it, clamped) }
                        },
                        onRetry = {
                            currentTrack?.let { t ->
                                LyricsEngine.invalidate(t.uri, t.title, t.artist)
                                lyricsRetryTick++
                            }
                        },
                        onLyricsChange = { rawText ->
                            val t = currentTrack
                            if (t != null) {
                                val saved = LyricsEngine.saveManualLyrics(context, t.uri, t.title, t.artist, rawText)
                                timedLyrics = saved.timedLines
                                lyrics = saved.plainText.ifBlank { rawText.take(ImportValidation.MAX_LYRICS_CHARS) }
                                lyricsSourceLabel = saved.sourceLabel
                                lyricsStatus = saved.statusMessage
                            } else {
                                val safe = rawText.replace("\u0000", "").take(ImportValidation.MAX_LYRICS_CHARS)
                                lyrics = safe
                                prefs(context).edit().putString("lyrics", safe).apply()
                            }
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

                    inSettingsView -> when (settingsPage) {
                        "main" -> SettingsHub(
                            eqSummary = if (eqState.enabled && eqState.available) "${eqState.presetName} · Active" else "EQ, bass boost & presets",
                            videoSummary = VideoSettings.summary(DecoupledVideoSession.qualityMode),
                            bottomPadding = bottomClearance,
                            onEqualizer = { settingsPage = "equalizer" },
                            onVideo = { settingsPage = "video" },
                            onDisplay = { settingsPage = "display" },
                            onDownloads = { settingsPage = "offline" },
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
                        "video" -> VideoSettingsScreen(
                            context = context,
                            liteMode = liteMode,
                            onApplySettings = {
                                DecoupledVideoSession.applySettings(
                                    context,
                                    controller?.currentPosition ?: 0L,
                                    liteMode
                                )
                            },
                            onSelectQuality = { mode ->
                                DecoupledVideoSession.setQuality(
                                    context,
                                    mode,
                                    controller?.currentPosition ?: 0L,
                                    liteMode
                                )
                            },
                            onClearCache = {
                                VideoCatalogResolver.clearCache()
                                localNotice = "Video stream cache cleared."
                            }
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
                        else -> SettingsHub(
                            eqSummary = if (eqState.enabled && eqState.available) "${eqState.presetName} · Active" else "EQ, bass boost & presets",
                            videoSummary = VideoSettings.summary(DecoupledVideoSession.qualityMode),
                            bottomPadding = bottomClearance,
                            onEqualizer = { settingsPage = "equalizer" },
                            onVideo = { settingsPage = "video" },
                            onDisplay = { settingsPage = "display" },
                            onDownloads = { settingsPage = "offline" },
                            onAbout = { showSettings = false; showAbout = true }
                        )
                    }

                    showFullscreenVideo && currentTrack != null && isVideoMode -> FullscreenVideoPlayer(
                        track = currentTrack,
                        playing = isPlaying,
                        isFavorite = favoriteKeys.contains(canonicalTrackKey(currentTrack.uri)),
                        positionState = positionMsState,
                        durationState = durationMsState,
                        scrubbing = isScrubbing,
                        scrubPositionState = scrubPositionState,
                        deviceVolume = deviceVolume,
                        onDeviceVolume = { value ->
                            deviceVolume = value.coerceIn(0f, 1f)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (deviceVolume * maxDeviceVolume).toInt(), 0)
                        },
                        onPlayPause = { QueueCoordinator.togglePlayPause() },
                        onPrevious = { QueueCoordinator.skipPrevious() },
                        onNext = { QueueCoordinator.skipNext() },
                        onSeekBack = { seekBy(-10_000L) },
                        onSeekForward = { seekBy(10_000L) },
                        onSeekStart = { isScrubbing = true },
                        onSeekChange = { scrubPositionState.floatValue = it },
                        onSeekFinish = { progress ->
                            val targetMs = (progress * durationMsState.longValue).toLong().coerceAtLeast(0L)
                            controller?.seekTo(targetMs)
                            positionMsState.longValue = targetMs
                            isScrubbing = false
                            DecoupledVideoSession.sync(targetMs, playbackSpeed, isPlaying)
                        },
                        onFavorite = { toggleFavorite(currentTrack) },
                        onAddToPlaylist = { addToPlaylistTrack = currentTrack },
                        onSelectQuality = { mode ->
                            DecoupledVideoSession.setQuality(
                                context,
                                mode,
                                controller?.currentPosition ?: positionMsState.longValue,
                                liteMode
                            )
                        },
                        onExitFullscreen = { showFullscreenVideo = false },
                        onExitVideoMode = {
                            showFullscreenVideo = false
                            DecoupledVideoSession.disable()
                        }
                    )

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
                        loadingVideo = isLoadingVideo,
                        player = controller,
                        eqActive = eqState.enabled && eqState.available,
                        hasLyrics = timedLyrics.isNotEmpty() || lyrics.isNotBlank(),
                        accentColor = ambientAccent,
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
                            if (DecoupledVideoSession.enabled) {
                                DecoupledVideoSession.sync(targetMs, playbackSpeed, isPlaying)
                            }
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
                        onVideo = {
                            if (DecoupledVideoSession.enabled) {
                                showFullscreenVideo = false
                                DecoupledVideoSession.disable()
                            } else {
                                DecoupledVideoSession.enable(
                                    context,
                                    currentTrack,
                                    controller?.currentPosition ?: positionMsState.longValue,
                                    liteMode
                                )
                            }
                        },
                        onOpenFullscreenVideo = { showFullscreenVideo = true },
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
                        },
                        onOpenChannel = { channel ->
                            showFullscreenVideo = false
                            showFullPlayer = false
                            showLyricsOverlay = false
                            showEqualizerOverlay = false
                            selectedChannel = channel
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

                    else -> AnimatedContent(
                        targetState = Pair(Triple(tab, selectedMood, hasSubmittedSearch), selectedChannel),
                        transitionSpec = {
                            val dur = if (liteMode) 90 else 155
                            val outDur = if (liteMode) 70 else 120
                            val tabChanged = targetState.first.first != initialState.first.first &&
                                targetState.second == null && initialState.second == null
                            if (tabChanged && !liteMode) {
                                val dir = if (targetState.first.first > initialState.first.first) 1 else -1
                                (fadeIn(tween(dur, easing = FastOutSlowInEasing)) +
                                    slideInHorizontally(tween(dur, easing = FastOutSlowInEasing)) { it / 24 * dir })
                                    .togetherWith(
                                        fadeOut(tween(outDur, easing = FastOutSlowInEasing)) +
                                            slideOutHorizontally(tween(outDur, easing = FastOutSlowInEasing)) { -it / 28 * dir }
                                    )
                            } else {
                                fadeIn(tween(dur, easing = FastOutSlowInEasing))
                                    .togetherWith(fadeOut(tween(outDur, easing = FastOutSlowInEasing)))
                            }
                        },
                        label = "MainTabTransition"
                    ) { (navState, activeChannel) ->
                        val (activeTab, activeMood, _) = navState
                        when {
                            activeChannel != null -> ChannelScreen(
                                channel = activeChannel,
                                lowMemory = liteMode,
                                bottomPadding = bottomClearance,
                                favoriteKeys = favoriteKeys,
                                onBack = { selectedChannel = null },
                                onOpenSettings = {
                                    selectedChannel = null
                                    tab = 3
                                    showSettings = false
                                    settingsPage = "main"
                                    selectedMood = null
                                },
                                onPlayTrack = { track -> playSeedFromDiscovery(track) },
                                onPlayCollection = { tracks, idx -> playCollection(tracks, idx) },
                                onPlayNext = { QueueCoordinator.addUserTrack(it, playNext = true) },
                                onAddQueue = { QueueCoordinator.addUserTrack(it, playNext = false) },
                                onAddToPlaylist = { addToPlaylistTrack = it },
                                onFavorite = { toggleFavorite(it) },
                                onDownload = { enqueueDownload(it) },
                                onShareChannel = { name, url ->
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, url.ifBlank { name })
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(send, "Share $name"))
                                    }.onFailure {
                                        localNotice = "No app available to share this channel."
                                    }
                                }
                            )

                            activeTab == 0 -> HomeScreen(
                                sections = homeSections,
                                loading = !homeLoaded,
                                lowMemory = liteMode,
                                bottomPadding = bottomClearance,
                                onRefresh = { homeRefreshTrigger++ },
                                onOpenSettings = { selectedChannel = null; tab = 3; showSettings = false; settingsPage = "main"; selectedMood = null },
                                onPlayTrack = { track -> playSeedFromDiscovery(track) },
                                onPlayNext = { QueueCoordinator.addUserTrack(it, playNext = true) },
                                onAddQueue = { QueueCoordinator.addUserTrack(it, playNext = false) },
                                onAddToPlaylist = { addToPlaylistTrack = it }
                            )

                            activeTab == 1 && activeMood != null -> MoodBrowseScreen(
                                mood = activeMood,
                                lowMemory = liteMode,
                                bottomPadding = bottomClearance,
                                onBack = { selectedMood = null },
                                onPlayTrack = { track -> playSeedFromDiscovery(track) },
                                onPlayCollection = { tracks, idx -> playCollection(tracks, idx) }
                            )

                            activeTab == 1 -> DiscoverScreen(
                                query = query,
                                results = searchResults,
                                searchChannels = searchChannels,
                                status = if (isResolving) statusMessage else searchStatus,
                                loading = isSearching || isResolving,
                                compactRows = compactRows,
                                showStats = showStats,
                                suggestions = suggestionTracks,
                                categorizedSuggestions = categorizedSuggestions,
                                suggestionLoading = isSuggesting,
                                showSuggestions = !hasSubmittedSearch,
                                liteMode = liteMode,
                                bottomPadding = bottomClearance,
                                onOpenSettings = { selectedChannel = null; tab = 3; showSettings = false; settingsPage = "main"; selectedMood = null },
                                onOpenRecognize = { showSongRecognition = true },
                                onOpenMood = { mood -> selectedMood = mood },
                                onOpenChannel = { channel -> selectedChannel = channel },
                                onSearch = { submittedQuery ->
                                    val normalized = submittedQuery.trim()
                                    if (normalized.isNotBlank()) {
                                        query = normalized
                                        hasSubmittedSearch = true
                                        selectedMood = null
                                        searchResults = emptyList()
                                        searchChannels = if (suggestionQuery.equals(normalized, ignoreCase = true)) {
                                            categorizedSuggestions.channels
                                        } else {
                                            emptyList()
                                        }
                                        scope.launch {
                                            isSearching = true
                                            searchStatus = "Searching music…"
                                            try {
                                                val cachedSuggestionMatch = suggestionQuery.equals(normalized, ignoreCase = true) &&
                                                    suggestionTracks.isNotEmpty()
                                                if (cachedSuggestionMatch) {
                                                    searchResults = suggestionTracks
                                                    searchChannels = categorizedSuggestions.channels
                                                } else {
                                                    coroutineScope {
                                                        val tracksDef = async {
                                                            runCatching { MusicProviderManager.search(normalized).map(::toAeriTrack) }
                                                                .getOrDefault(emptyList())
                                                        }
                                                        val catDef = async {
                                                            runCatching { NewPipeSource.searchCategorized(normalized) }
                                                                .getOrNull()
                                                        }
                                                        val fetchedTracks = tracksDef.await()
                                                        val fetchedCat = catDef.await()
                                                        searchResults = fetchedTracks.ifEmpty {
                                                            fetchedCat?.songs?.map(::toAeriTrack).orEmpty()
                                                        }
                                                        searchChannels = fetchedCat?.channels.orEmpty()
                                                    }
                                                }
                                                searchStatus = if (searchResults.isEmpty() && searchChannels.isEmpty()) {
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
                                    searchChannels = emptyList()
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
                                bottomPadding = bottomClearance,
                                onOpenSettings = { tab = 3; showSettings = false; settingsPage = "main"; selectedMood = null },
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
            }
            }

            if (showDockChrome) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xCC000000), Color(0xF5000000))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(top = 18.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
                                showFullscreenVideo = false
                                DecoupledVideoSession.disable()
                                showFullPlayer = false
                                showLyricsOverlay = false
                                showEqualizerOverlay = false
                                QueueCoordinator.stopAndClearQueue()
                            }
                        )
                    }
                    MochyBottomNavBar(
                        selectedIndex = if (showSettings) 3 else tab,
                        onSelect = { nextIndex ->
                            showSettings = false
                            showAbout = false
                            selectedChannel = null
                            if (nextIndex != 1) selectedMood = null
                            if (nextIndex == 3) settingsPage = "main"
                            if (nextIndex == 1 && tab != 1) hasSubmittedSearch = false
                            tab = nextIndex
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
                containerColor = MochyColors.CardElevated,
                title = { Text("Playback speed", color = MochyColors.TextPrimary, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { speed ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                    playbackSpeed = speed
                                    controller?.setPlaybackSpeed(speed)
                                    showSpeedDialog = false
                                }.padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${speed}×", color = Color.White, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                if (playbackSpeed == speed) {
                                    Icon(Icons.Default.Check, null, tint = Color.White)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSpeedDialog = false }) { Text("Close", color = Color.White) }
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
                containerColor = MochyColors.CardElevated,
                title = { Text("Auralis", color = MochyColors.TextPrimary, fontWeight = FontWeight.Bold) },
                text = { Text(activeNotice, color = MochyColors.TextSecondary) },
                confirmButton = {
                    TextButton(onClick = {
                        localNotice = ""
                        QueueCoordinator.clearNotice()
                    }) { Text("Got it", color = Color.White, fontWeight = FontWeight.SemiBold) }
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
        color = Color(0xEB141416),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, MochyColors.Hairline),
        shadowElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .graphicsLayer {
                translationY = offsetY.value
                alpha = (1f - (offsetY.value / (dismissThresholdPx * 2.2f))).coerceIn(0.25f, 1f)
            }
            .clip(RoundedCornerShape(22.dp))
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
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArtworkView(track.thumbnailUrl, Modifier.width(64.dp).height(42.dp), 10.dp, lowMemory)
                Spacer(Modifier.width(12.dp))
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        track.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold,
                        color = MochyColors.TextPrimary,
                        fontSize = 14.sp
                    )
                    Text(
                        track.artist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MochyColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                MiniPlayerAction(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    "Play or pause",
                    onPlayPause,
                    Color.White
                )
                MiniPlayerAction(Icons.Default.SkipNext, "Next track", onNext, Color.White.copy(alpha = 0.9f))
            }
            // Subtle bottom GPU-scaled playback progress line
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.12f))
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
    tint: Color = Color.White
) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(23.dp))
    }
}

@Composable
private fun DiscoverScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<AeriTrack>,
    searchChannels: List<SearchChannelItem>,
    status: String,
    loading: Boolean,
    compactRows: Boolean,
    showStats: Boolean,
    suggestions: List<AeriTrack>,
    categorizedSuggestions: CategorizedSearchSuggestions,
    suggestionLoading: Boolean,
    showSuggestions: Boolean,
    liteMode: Boolean,
    bottomPadding: Dp,
    onOpenSettings: () -> Unit,
    onOpenRecognize: () -> Unit,
    onOpenMood: (MochyMoodCategory) -> Unit,
    onOpenChannel: (SearchChannelItem) -> Unit,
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
    fun submitSearch(overrideQuery: String = query) {
        val text = overrideQuery.trim()
        if (text.isNotBlank() && !loading) {
            focusManager.clearFocus()
            keyboardController?.hide()
            onSearch(text)
        }
    }
    val showLiveSuggestions = showSuggestions && query.trim().length >= 2
    val hasAnySuggestion = categorizedSuggestions.queries.isNotEmpty() ||
        categorizedSuggestions.channels.isNotEmpty() ||
        categorizedSuggestions.topics.isNotEmpty() ||
        suggestions.isNotEmpty()
    var searchFilter by remember { mutableStateOf(0) } // 0 All, 1 Songs, 2 Videos, 3 Channels
    val isMusicTrack: (AeriTrack) -> Boolean = remember {
        { t: AeriTrack ->
            val serviceId = when {
                t.uri.startsWith("online:1:") -> 1
                t.uri.startsWith("online:2:") -> 2
                else -> 0
            }
            MusicOnlyFilter.musicScore(
                title = t.title,
                artist = t.artist,
                pageUrl = t.uri,
                durationSeconds = t.durationSeconds,
                uploaderVerified = t.uploaderVerified,
                serviceId = serviceId
            ) >= 12
        }
    }
    val prioritizedMusic = remember(results) { results.filter(isMusicTrack) }
    val otherResults = remember(results) { results.filterNot(isMusicTrack) }
    LaunchedEffect(query) {
        if (query.isBlank()) searchFilter = 0
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "search_header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Search",
                    color = MochyColors.TextPrimary,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.5).sp,
                    modifier = Modifier.weight(1f)
                )
                MochyCircleIconButton(
                    icon = Icons.Default.GraphicEq,
                    contentDescription = "Recognize music",
                    onClick = onOpenRecognize,
                    containerColor = MochyColors.CardElevated
                )
                Spacer(Modifier.width(8.dp))
                MochyCircleIconButton(
                    icon = Icons.Default.Person,
                    contentDescription = "Settings",
                    onClick = onOpenSettings
                )
            }
        }

        item(key = "search_bar") {
            MochyPillSearchField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = "Search songs, artists, moods…",
                onSubmit = { submitSearch() },
                trailing = {
                    if (query.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MochyColors.CardElevated)
                                .clickable(onClick = onOpenRecognize),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = "Recognize playing song",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            )
        }

        if (showLiveSuggestions && (suggestionLoading || hasAnySuggestion)) {
            item(key = "live_suggestions") {
                Surface(
                    color = MochyColors.Card,
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, MochyColors.Hairline),
                    modifier = Modifier.fillMaxWidth().animateContentSize(tween(if (liteMode) 90 else 170))
                ) {
                    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (suggestionLoading) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Searching suggestions…",
                                    fontSize = 12.sp,
                                    color = MochyColors.TextSecondary,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 1.8.dp,
                                    color = Color.White
                                )
                            }
                        }

                        // 1) Matching Moods / Topics
                        if (categorizedSuggestions.topics.isNotEmpty()) {
                            Text(
                                "Topics & moods",
                                fontSize = 12.sp,
                                color = MochyColors.TextMuted,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(categorizedSuggestions.topics, key = { it.title }) { topic ->
                                    Surface(
                                        color = topic.startColor.copy(alpha = 0.85f),
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                            onOpenMood(topic)
                                        }
                                    ) {
                                        Text(
                                            text = topic.title,
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                        }

                        // 2) Query completions (like Mochy/YouTube Music)
                        if (categorizedSuggestions.queries.isNotEmpty()) {
                            categorizedSuggestions.queries.take(4).forEach { qText ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable { submitSearch(qText) }
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Search, null, tint = MochyColors.TextSecondary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = qText,
                                        color = MochyColors.TextPrimary,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onQueryChange(qText) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.NorthWest, "Fill search", tint = MochyColors.TextMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }

                        // 3) Artists / Channels
                        if (categorizedSuggestions.channels.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Artists & channels",
                                fontSize = 12.sp,
                                color = MochyColors.TextMuted,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                            categorizedSuggestions.channels.take(3).forEach { channel ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                            onOpenChannel(channel)
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ArtworkView(channel.thumbnailUrl, Modifier.size(40.dp), 20.dp, lowMemory = liteMode)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = MochyColors.TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false))
                                            if (channel.verified) {
                                                Spacer(Modifier.width(4.dp))
                                                Icon(Icons.Default.Verified, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(13.dp))
                                            }
                                        }
                                        Text(channel.subscriberText, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MochyColors.TextSecondary, fontSize = 11.sp)
                                    }
                                    Icon(Icons.Default.ChevronRight, null, tint = MochyColors.TextMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        // 4) Songs
                        if (suggestions.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Songs",
                                fontSize = 12.sp,
                                color = MochyColors.TextMuted,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                            suggestions.take(5).forEach { track ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                            onSuggestionPlay(track)
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ArtworkView(track.thumbnailUrl, Modifier.size(44.dp), 10.dp, lowMemory = liteMode)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = MochyColors.TextPrimary, fontSize = 14.sp)
                                        Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MochyColors.TextSecondary, fontSize = 12.sp)
                                    }
                                    Icon(Icons.Default.PlayArrow, "Play suggestion", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                                }
                            }
                            TextButton(
                                onClick = { submitSearch() },
                                modifier = Modifier.align(Alignment.End).padding(end = 6.dp)
                            ) {
                                Text("See all results", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Default.ArrowForward, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        if (loading && !showLiveSuggestions) {
            item(key = "search_loading") {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    color = Color.White,
                    trackColor = MochyColors.CardElevated
                )
            }
        }

        if (results.isEmpty() && !showLiveSuggestions) {
            item(key = "moods_heading") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Moods & moments",
                        color = MochyColors.TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                    HorizontalDivider(color = MochyColors.Hairline)
                }
            }
            items(defaultMochyMoods.chunked(2), key = { it.first().title }) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { mood ->
                        MochyMoodCard(
                            mood = mood,
                            onClick = { onOpenMood(mood) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (status.isNotBlank() && query.isNotBlank() && !loading) {
                item(key = "search_status") {
                    Text(status, color = MochyColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
        } else if ((results.isNotEmpty() || searchChannels.isNotEmpty()) && !showLiveSuggestions) {
            // Mochy-style search filter chips: All (music prioritized + rest below), Songs, Videos, Channels
            item(key = "search_filter_chips") {
                val filterLabels = listOf("All", "Songs", "Videos", "Channels")
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    itemsIndexed(filterLabels) { idx, label ->
                        val active = searchFilter == idx
                        Surface(
                            color = if (active) Color.White else MochyColors.CardElevated,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                1.dp,
                                if (active) Color.White else MochyColors.Hairline
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { searchFilter = idx }
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color(0xFF0E0E10) else MochyColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 15.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            if (searchChannels.isNotEmpty() && (searchFilter == 0 || searchFilter == 3)) {
                item(key = "results_channels_heading") {
                    Text(
                        text = "Artists & channels",
                        color = MochyColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (searchFilter == 3) {
                    items(searchChannels, key = { ch -> "full_${ch.url.ifBlank { ch.name }}" }) { channel ->
                        Surface(
                            color = MochyColors.Card,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, MochyColors.Hairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .clickable {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    onOpenChannel(channel)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ArtworkView(channel.thumbnailUrl, Modifier.size(48.dp), 24.dp, lowMemory = liteMode)
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = channel.name,
                                            color = MochyColors.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (channel.verified) {
                                            Spacer(Modifier.width(4.dp))
                                            Icon(Icons.Default.Verified, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(13.dp))
                                        }
                                    }
                                    Text(
                                        text = channel.subscriberText.ifBlank { "Channel" },
                                        color = MochyColors.TextSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(Icons.Default.ChevronRight, null, tint = MochyColors.TextMuted, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                } else {
                    item(key = "results_channels_shelf") {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(searchChannels, key = { ch -> ch.url.ifBlank { ch.name } }) { channel ->
                                Surface(
                                    color = MochyColors.Card,
                                    shape = RoundedCornerShape(18.dp),
                                    border = BorderStroke(1.dp, MochyColors.Hairline),
                                    modifier = Modifier
                                        .width(196.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable {
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                            onOpenChannel(channel)
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        ArtworkView(channel.thumbnailUrl, Modifier.size(44.dp), 22.dp, lowMemory = liteMode)
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = channel.name,
                                                    color = MochyColors.TextPrimary,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (channel.verified) {
                                                    Spacer(Modifier.width(3.dp))
                                                    Icon(Icons.Default.Verified, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(12.dp))
                                                }
                                            }
                                            Text(
                                                text = channel.subscriberText.ifBlank { "Channel" },
                                                color = MochyColors.TextSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (searchFilter == 3) {
                item(key = "no_channels") {
                    Text(
                        "No matching channels found.",
                        color = MochyColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }

            if (results.isNotEmpty() && searchFilter != 3) {
                val primaryList = when (searchFilter) {
                    1 -> prioritizedMusic.ifEmpty { results }
                    2 -> results
                    else -> prioritizedMusic
                }
                val secondaryList: List<AeriTrack> = if (searchFilter == 0) otherResults else emptyList()

                if (searchFilter == 0 && primaryList.isNotEmpty()) {
                    item(key = "results_music_heading") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Songs & music",
                                color = MochyColors.TextPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${primaryList.size}",
                                color = MochyColors.TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    item(key = "results_count") {
                        val label = when (searchFilter) {
                            1 -> "${primaryList.size} songs"
                            2 -> "${primaryList.size} videos & tracks"
                            else -> status
                        }
                        Text(label, color = MochyColors.TextSecondary, fontSize = 13.sp)
                    }
                }

                items(primaryList, key = { "pri_${canonicalTrackKey(it.uri)}" }) { track ->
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

                if (secondaryList.isNotEmpty()) {
                    item(key = "results_more_heading") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "More results",
                                color = MochyColors.TextSecondary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            HorizontalDivider(color = MochyColors.Hairline)
                        }
                    }
                    items(secondaryList, key = { "sec_${canonicalTrackKey(it.uri)}" }) { track ->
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
}

@Composable
private fun HomeScreen(
    sections: List<Pair<String, List<AeriTrack>>>,
    loading: Boolean,
    lowMemory: Boolean,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onPlayTrack: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit
) {
    HomeDiscovery(
        sections = sections,
        loading = loading,
        lowMemory = lowMemory,
        bottomPadding = bottomPadding,
        onRefresh = onRefresh,
        onOpenSettings = onOpenSettings,
        onPlayTrack = onPlayTrack,
        onAddQueue = onAddQueue,
        onPlayNext = onPlayNext,
        onAddToPlaylist = onAddToPlaylist
    )
}

private data class SettingsRowModel(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val title: String,
    val subtitle: String,
    val keywords: String,
    val onClick: () -> Unit
)

@Composable
private fun SettingsHub(
    eqSummary: String,
    videoSummary: String,
    bottomPadding: Dp,
    onEqualizer: () -> Unit,
    onVideo: () -> Unit,
    onDisplay: () -> Unit,
    onDownloads: () -> Unit,
    onAbout: () -> Unit
) {
    var searchText by remember { mutableStateOf("") }
    val rows = remember(eqSummary, videoSummary, onEqualizer, onVideo, onDisplay, onDownloads, onAbout) {
        listOf(
            SettingsRowModel(
                icon = Icons.Default.Equalizer,
                title = "Equalizer",
                subtitle = eqSummary,
                keywords = "equalizer eq bass virtualizer sound audio",
                onClick = onEqualizer
            ),
            SettingsRowModel(
                icon = Icons.Default.OndemandVideo,
                title = "Video & data",
                subtitle = videoSummary,
                keywords = "video data saver quality resolution cellular wifi buffer codec 144p 240p 360p 480p 720p 1080p",
                onClick = onVideo
            ),
            SettingsRowModel(
                icon = Icons.Default.Download,
                title = "Downloads",
                subtitle = "Offline tracks & saved music",
                keywords = "downloads offline storage files music",
                onClick = onDownloads
            ),
            SettingsRowModel(
                icon = Icons.Default.Palette,
                title = "Display",
                subtitle = "Lite mode, layout & artwork",
                keywords = "display layout lite mode compact artwork stats theme",
                onClick = onDisplay
            ),
            SettingsRowModel(
                icon = Icons.Default.Info,
                title = "About",
                subtitle = "Version, updates & links",
                keywords = "about version update github release",
                onClick = onAbout
            )
        )
    }
    val filtered = remember(searchText, rows) {
        val q = searchText.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) rows else rows.filter {
            it.title.lowercase(Locale.ROOT).contains(q) ||
                it.subtitle.lowercase(Locale.ROOT).contains(q) ||
                it.keywords.contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        // Pinned Settings header prevents title clipping under status bar or cutout while scrolling.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MochyBrandMark(size = 28.dp)
                Text(
                    text = "Settings",
                    color = MochyColors.TextPrimary,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.5).sp
                )
            }
            MochyCircleIconButton(
                icon = Icons.Default.Info,
                contentDescription = "About",
                onClick = onAbout
            )
        }

        MochyPillSearchField(
            value = searchText,
            onValueChange = { searchText = it },
            placeholder = "Search settings"
        )

        Spacer(Modifier.height(14.dp))

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(filtered, key = { it.title }) { row ->
                MochySettingsCardRow(
                    icon = row.icon,
                    title = row.title,
                    subtitle = row.subtitle,
                    onClick = row.onClick
                )
            }
        }
    }
}

@Composable
private fun HomeDiscovery(
    sections: List<Pair<String, List<AeriTrack>>>,
    loading: Boolean,
    lowMemory: Boolean,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onPlayTrack: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit
) {
    val heroTrack = remember(sections) { sections.firstOrNull()?.second?.firstOrNull() }
    val heroSubtitle = remember(heroTrack) { heroTrack?.artist?.takeIf { it.isNotBlank() } ?: "your mixes" }
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MochyColors.Bg),
        contentPadding = PaddingValues(bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        item(key = "mochy_hero") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(388.dp)
                    .background(MochyColors.Bg)
            ) {
                if (heroTrack != null && heroTrack.thumbnailUrl.isNotBlank()) {
                    val heroReq = remember(heroTrack.thumbnailUrl, lowMemory) {
                        ImageRequest.Builder(context)
                            .data(heroTrack.thumbnailUrl)
                            .size(if (lowMemory) 420 else 720, if (lowMemory) 420 else 720)
                            .crossfade(false)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .build()
                    }
                    AsyncImage(
                        model = heroReq,
                        contentDescription = heroTrack.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF232530), Color(0xFF0E0E12), Color(0xFF000000))
                                )
                            )
                    )
                }
                // Top readability scrim + bottom smooth AMOLED fade
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color(0x66000000),
                                    0.28f to Color.Transparent,
                                    0.58f to Color(0x44000000),
                                    0.85f to Color(0xCC000000),
                                    1.0f to Color(0xFF000000)
                                )
                            )
                        )
                )
                // Overlaid floating header chrome
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MochyBrandMark(size = 28.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MochyCircleIconButton(
                            icon = Icons.Default.Refresh,
                            contentDescription = "Refresh home",
                            onClick = onRefresh
                        )
                        MochyCircleIconButton(
                            icon = Icons.Default.Person,
                            contentDescription = "Settings",
                            onClick = onOpenSettings
                        )
                    }
                }
                // Hero editorial copy + light pill CTA button
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (heroTrack != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Because you listen to ",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 13.sp
                            )
                            Text(
                                text = heroSubtitle,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = heroTrack.title,
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.4).sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 30.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Surface(
                            color = MochyColors.LightPillBg,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { onPlayTrack(heroTrack) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "View",
                                    color = MochyColors.LightPillText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Icon(
                                    imageVector = Icons.Default.ArrowForward,
                                    contentDescription = null,
                                    tint = MochyColors.LightPillText,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    } else if (loading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                            Text("Curating your home feed…", color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    } else {
                        Text(
                            text = "Discover your sound",
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Search for an artist or song to personalise your home feed.",
                            color = MochyColors.TextSecondary,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }

        if (!loading && sections.isEmpty()) {
            item(key = "home_empty") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    EmptyStateCard(
                        icon = Icons.Default.Explore,
                        title = "Your next favourite starts here",
                        subtitle = "Search for an artist or song to build your recommendations."
                    )
                }
            }
        }

        items(sections, key = { it.first }) { (title, tracks) ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        color = MochyColors.TextPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MochyColors.TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(tracks, key = { canonicalTrackKey(it.uri) }) { track ->
                        var menuExpanded by remember(track.uri) { mutableStateOf(false) }
                        Column(
                            modifier = Modifier
                                .width(148.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { onPlayTrack(track) }
                        ) {
                            Box(modifier = Modifier.size(148.dp)) {
                                ArtworkView(
                                    url = track.thumbnailUrl,
                                    modifier = Modifier.fillMaxSize(),
                                    radius = 18.dp,
                                    lowMemory = lowMemory
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(Color(0x99000000))
                                            .clickable { menuExpanded = true },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MoreVert,
                                            contentDescription = "Track options",
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false },
                                        containerColor = MochyColors.CardElevated
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Play next", color = Color.White) },
                                            leadingIcon = { Icon(Icons.Default.SkipNext, null, tint = Color.White) },
                                            onClick = { menuExpanded = false; onPlayNext(track) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Add to queue", color = Color.White) },
                                            leadingIcon = { Icon(Icons.Default.PlaylistAdd, null, tint = Color.White) },
                                            onClick = { menuExpanded = false; onAddQueue(track) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Add to playlist", color = Color.White) },
                                            leadingIcon = { Icon(Icons.Default.PlaylistPlay, null, tint = Color.White) },
                                            onClick = { menuExpanded = false; onAddToPlaylist(track) }
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = track.title,
                                color = MochyColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = track.artist,
                                color = MochyColors.TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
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
        color = MochyColors.Card,
        shape = RoundedCornerShape(if (compact) 16.dp else 20.dp),
        border = BorderStroke(1.dp, Color(0x0AFFFFFF)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (compact) 16.dp else 20.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            Modifier.padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 8.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkView(
                track.thumbnailUrl,
                Modifier.size(if (compact) 48.dp else 56.dp),
                12.dp,
                lowMemory
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                    color = MochyColors.TextPrimary,
                    fontSize = 15.sp
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        track.artist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MochyColors.TextSecondary,
                        fontSize = 12.sp
                    )
                    if (track.uploaderVerified) {
                        Spacer(Modifier.width(3.dp))
                        Icon(Icons.Default.Verified, null, tint = Color.White, modifier = Modifier.size(13.dp))
                    }
                }
                if (showStats && !compact) {
                    Text(
                        listOfNotNull(
                            if (track.viewCount >= 0L) formatCount(track.viewCount) + " views" else null,
                            track.uploadDate.takeIf { it.isNotBlank() },
                            formatDuration(track.durationSeconds).takeIf { it != "—" }
                        ).joinToString(" · "),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MochyColors.TextMuted,
                        fontSize = 11.sp
                    )
                }
            }
            IconButton(onClick = onFavorite, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Favourite",
                    tint = if (favorite) Color.White else MochyColors.TextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(onClick = onPlay, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "Play",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "More track actions",
                        tint = MochyColors.TextSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = MochyColors.CardElevated
                ) {
                    DropdownMenuItem(
                        text = { Text("Play next", color = Color.White) },
                        leadingIcon = { Icon(Icons.Default.SkipNext, null, tint = Color.White) },
                        onClick = { menuExpanded = false; onPlayNext() }
                    )
                    DropdownMenuItem(
                        text = { Text("Add to queue", color = Color.White) },
                        leadingIcon = { Icon(Icons.Default.PlaylistAdd, null, tint = Color.White) },
                        onClick = { menuExpanded = false; onAddQueue() }
                    )
                    DropdownMenuItem(
                        text = { Text("Add to playlist", color = Color.White) },
                        leadingIcon = { Icon(Icons.Default.PlaylistPlay, null, tint = Color.White) },
                        onClick = { menuExpanded = false; onAddToPlaylist() }
                    )
                    DropdownMenuItem(
                        text = { Text("Download", color = Color.White) },
                        leadingIcon = { Icon(Icons.Default.Download, null, tint = Color.White) },
                        onClick = { menuExpanded = false; onDownload() }
                    )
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
    bottomPadding: Dp,
    onOpenSettings: () -> Unit,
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
    var libraryQuery by remember { mutableStateOf("") }
    val q = libraryQuery.trim().lowercase(Locale.ROOT)
    val filteredPlaylists = remember(playlists, q) {
        if (q.isBlank()) playlists else playlists.filter {
            it.name.lowercase(Locale.ROOT).contains(q) || it.description.lowercase(Locale.ROOT).contains(q)
        }
    }
    val baseTracks = if (filter == 0) localTracks else favoriteTracks
    val filteredTracks = remember(baseTracks, q) {
        if (q.isBlank()) baseTracks else baseTracks.filter {
            it.title.lowercase(Locale.ROOT).contains(q) || it.artist.lowercase(Locale.ROOT).contains(q)
        }
    }
    // Map existing libraryFilter ints (2=Playlists, 1=Favourites, 0=Local) to Mochy pill order
    val selectedSegment = when (filter) {
        2 -> 0
        1 -> 1
        else -> 2
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Library",
                color = MochyColors.TextPrimary,
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp,
                modifier = Modifier.weight(1f)
            )
            MochyCircleIconButton(
                icon = Icons.Default.Person,
                contentDescription = "Settings",
                onClick = onOpenSettings
            )
        }
        Spacer(Modifier.height(12.dp))
        MochyPillSearchField(
            value = libraryQuery,
            onValueChange = { libraryQuery = it },
            placeholder = "Search your library"
        )
        Spacer(Modifier.height(12.dp))
        MochySegmentedPillTabs(
            labels = listOf("Playlists (${playlists.size})", "Favourites ($favoritesCount)", "Local"),
            selectedIndex = selectedSegment,
            onSelect = { seg ->
                onFilterChange(
                    when (seg) {
                        0 -> 2
                        1 -> 1
                        else -> 0
                    }
                )
            }
        )
        Spacer(Modifier.height(14.dp))

        // Mochy-style colorful "Import your music here!" showcase card
        if (q.isBlank()) {
            Surface(
                color = MochyColors.Card,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, MochyColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LibraryImportTile(
                            color = Color(0xFF1DB954),
                            icon = Icons.Default.MusicNote,
                            label = "Spotify",
                            onClick = onImportSpotify,
                            modifier = Modifier.weight(1f)
                        )
                        LibraryImportTile(
                            color = Color(0xFF3B82F6),
                            icon = Icons.Default.FileDownload,
                            label = "JSON",
                            onClick = onImportJson,
                            modifier = Modifier.weight(1f)
                        )
                        LibraryImportTile(
                            color = Color(0xFFFA2D48),
                            icon = Icons.Default.FolderOpen,
                            label = "Audio",
                            onClick = onImport,
                            modifier = Modifier.weight(1f)
                        )
                        LibraryImportTile(
                            color = MochyColors.PillActive,
                            icon = Icons.Default.Add,
                            label = "New",
                            onClick = onCreatePlaylist,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = "Import your music here!",
                        color = MochyColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        if (filter == 2) {
            PlaylistsListSection(
                playlists = filteredPlaylists,
                lowMemory = lowMemory,
                bottomPadding = bottomPadding,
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
            if (filteredTracks.isEmpty()) {
                EmptyStateCard(
                    icon = if (filter == 0) Icons.Default.LibraryMusic else Icons.Default.FavoriteBorder,
                    title = if (filter == 0) "Your library is waiting" else "No favourites yet",
                    subtitle = if (filter == 0) "Tap Audio above to import music files from your phone." else "Tap the heart on a track to keep it here."
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    itemsIndexed(filteredTracks, key = { _, track -> canonicalTrackKey(track.uri) }) { _, track ->
                        val originalIndex = baseTracks.indexOfFirst { canonicalTrackKey(it.uri) == canonicalTrackKey(track.uri) }
                            .coerceAtLeast(0)
                        Surface(
                            color = MochyColors.Card,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color(0x0AFFFFFF))
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArtworkView(track.thumbnailUrl, Modifier.size(52.dp), 12.dp, lowMemory)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(track.title, fontWeight = FontWeight.SemiBold, color = MochyColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.artist, color = MochyColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { onAddToPlaylist(track) }) {
                                    Icon(Icons.Default.PlaylistAdd, "Add to playlist", tint = MochyColors.TextSecondary)
                                }
                                IconButton(onClick = {
                                    if (filter == 0) onPlayLocal(originalIndex) else onPlayFavorite(track)
                                }) {
                                    Icon(Icons.Default.PlayArrow, "Play", tint = Color.White)
                                }
                                if (filter == 0) {
                                    IconButton(onClick = { onRemoveLocal(track) }) {
                                        Icon(Icons.Default.Close, "Remove from library", tint = MochyColors.TextSecondary)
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
private fun LibraryImportTile(
    color: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(color),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(26.dp)
            )
        }
        Text(
            text = label,
            color = MochyColors.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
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
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Your downloads", color = MochyColors.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("Saved in Auralis's offline Music folder.", color = MochyColors.TextSecondary, fontSize = 13.sp)
            }
            MochyCircleIconButton(
                icon = Icons.Default.Refresh,
                contentDescription = "Refresh downloads",
                onClick = onRefresh,
                containerColor = MochyColors.CardElevated
            )
        }
        Spacer(Modifier.height(14.dp))
        if (downloads.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Default.Download,
                title = "Take your music offline",
                subtitle = "Use the download option on a track or inside the player to save it for offline listening."
            )
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(downloads, key = { it.id }) { item ->
                    val success = item.status == DownloadManager.STATUS_SUCCESSFUL
                    val progress = if (item.totalBytes > 0L) {
                        (item.downloadedBytes.toFloat() / item.totalBytes).coerceIn(0f, 1f)
                    } else 0f
                    Surface(
                        color = MochyColors.Card,
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.dp, MochyColors.Hairline)
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            ArtworkView(item.thumbnailUrl, Modifier.size(54.dp), 12.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = MochyColors.TextPrimary)
                                Text(item.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MochyColors.TextSecondary)
                                Text(downloadStatusLabel(item.status), fontSize = 11.sp, color = if (success) Color.White else MochyColors.TextMuted)
                                if (item.status == DownloadManager.STATUS_RUNNING || item.status == DownloadManager.STATUS_PENDING) {
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                        color = Color.White,
                                        trackColor = MochyColors.CardElevated
                                    )
                                }
                            }
                            IconButton(onClick = { if (success) onPlay(item) }) {
                                Icon(
                                    if (success) Icons.Default.PlayArrow else Icons.Default.Downloading,
                                    contentDescription = "Play downloaded track",
                                    tint = if (success) Color.White else MochyColors.TextMuted
                                )
                            }
                            IconButton(onClick = { onDelete(item) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete download", tint = MochyColors.TextSecondary)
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
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Pure AMOLED black theme tuned for crisp legibility and smooth playback.", color = MochyColors.TextSecondary, fontSize = 13.sp)
        Surface(
            color = MochyColors.Card,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MochyColors.Hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PreferenceSwitch("Lite mode", "Lower image memory use, fewer background updates and gentler animations.", liteMode, onLiteMode)
                HorizontalDivider(color = MochyColors.Hairline)
                PreferenceSwitch("Compact search rows", "Fit more tracks on screen.", compactRows, onCompactRows)
                HorizontalDivider(color = MochyColors.Hairline)
                PreferenceSwitch("Show track statistics", "Views, upload date and duration.", showStats, onShowStats)
                HorizontalDivider(color = MochyColors.Hairline)
                PreferenceSwitch("Large player artwork", "Use edge-to-edge cover art on the now-playing screen.", largeArtwork, onLargeArtwork)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun VideoSettingsScreen(
    context: Context,
    liteMode: Boolean,
    onApplySettings: () -> Unit,
    onSelectQuality: (VideoQualityMode) -> Unit,
    onClearCache: () -> Unit
) {
    var statusRefreshTick by remember { mutableIntStateOf(0) }
    val dataSaver = VideoSettings.dataSaverMode
    val cellularCap = VideoSettings.cellularMaxHeight
    val wifiCap = VideoSettings.wifiMaxHeight
    val lowDataCodec = VideoSettings.preferLowDataCodec
    val lowDataBuffer = VideoSettings.lowDataBufferMode
    val autoLower = VideoSettings.autoLowerOnSlowNetwork
    val pauseOffscreen = VideoSettings.pauseOffscreenVideo
    val selectedQuality = DecoupledVideoSession.qualityMode

    LaunchedEffect(statusRefreshTick, liteMode, dataSaver, cellularCap, wifiCap) {
        VideoSettings.ensureLoaded(context)
        NetworkVideoPolicy.refresh(context, liteModeOverride = liteMode)
    }

    val connectionText = remember(statusRefreshTick, dataSaver, cellularCap, wifiCap, liteMode) {
        NetworkVideoPolicy.connectionSummary
    }
    val autoCapHeight = remember(statusRefreshTick, dataSaver, cellularCap, wifiCap, liteMode) {
        NetworkVideoPolicy.maxHeightPx
    }
    val speedLabel = remember(statusRefreshTick, dataSaver, cellularCap, wifiCap, liteMode) {
        val kbps = NetworkVideoPolicy.estimatedDownKbps
        when {
            kbps <= 0 -> null
            kbps >= 1_000 -> String.format(Locale.US, "%.1f Mbps", kbps / 1000f)
            else -> "$kbps Kbps"
        }
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Tune video quality, buffering, and Data Saver limits. Audio stays continuous even when video adapts or pauses.",
            color = MochyColors.TextSecondary,
            fontSize = 13.sp
        )

        // Live network summary card
        Surface(
            color = MochyColors.Card,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MochyColors.Hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(MochyColors.CardElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (NetworkVideoPolicy.isDataSaverActive) Icons.Default.DataSaverOn else Icons.Default.NetworkCheck,
                        contentDescription = null,
                        tint = if (NetworkVideoPolicy.isDataSaverActive) Color(0xFF4ADE80) else MochyColors.TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = connectionText,
                        color = MochyColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append("Auto cap: ${autoCapHeight}p")
                            if (speedLabel != null) append(" · Est. $speedLabel")
                        },
                        color = MochyColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = { statusRefreshTick++ }) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh network status",
                        tint = MochyColors.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Data Saver & optimization card
        Surface(
            color = MochyColors.Card,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MochyColors.Hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PreferenceSwitch(
                    title = "Data Saver mode",
                    subtitle = "Caps mobile video to 240p and Wi-Fi to 360p, cuts buffer-ahead, and prefers compact streams.",
                    checked = dataSaver,
                    onCheckedChange = { enabled ->
                        VideoSettings.setDataSaver(context, enabled)
                        NetworkVideoPolicy.refresh(context, liteModeOverride = liteMode)
                        statusRefreshTick++
                        onApplySettings()
                    }
                )
                HorizontalDivider(color = MochyColors.Hairline)
                PreferenceSwitch(
                    title = "Low-data codec priority",
                    subtitle = if (dataSaver) {
                        "Active automatically while Data Saver mode is on."
                    } else {
                        "Prefer compact WebM/VP9/AV1 and lower-bitrate streams."
                    },
                    checked = dataSaver || lowDataCodec,
                    onCheckedChange = { enabled ->
                        if (!dataSaver) {
                            VideoSettings.setPreferLowDataCodecMode(context, enabled)
                            statusRefreshTick++
                            onApplySettings()
                        }
                    }
                )
                HorizontalDivider(color = MochyColors.Hairline)
                PreferenceSwitch(
                    title = "Compact buffering",
                    subtitle = if (dataSaver) {
                        "Active automatically while Data Saver mode is on."
                    } else {
                        "Starts faster and buffers less ahead to save data when skipping."
                    },
                    checked = dataSaver || lowDataBuffer,
                    onCheckedChange = { enabled ->
                        if (!dataSaver) {
                            VideoSettings.setLowDataBuffer(context, enabled)
                            statusRefreshTick++
                            onApplySettings()
                        }
                    }
                )
            }
        }

        // Quality & caps card
        Surface(
            color = MochyColors.Card,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MochyColors.Hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                VideoQualityChipGroup(
                    title = "Default video quality",
                    subtitle = "Auto adapts to network speed, Data Saver, and your resolution caps.",
                    options = VideoQualityMode.entries.map { it.label },
                    selectedIndex = VideoQualityMode.entries.indexOf(selectedQuality).coerceAtLeast(0),
                    onSelect = { idx ->
                        val mode = VideoQualityMode.entries.getOrNull(idx) ?: return@VideoQualityChipGroup
                        onSelectQuality(mode)
                        statusRefreshTick++
                    }
                )
                HorizontalDivider(color = MochyColors.Hairline)
                val mobileCaps = listOf(144, 240, 360, 480, 720, 1080)
                VideoQualityChipGroup(
                    title = "Mobile data max quality",
                    subtitle = if (dataSaver) {
                        "Limited to 240p max while Data Saver is enabled."
                    } else {
                        "Upper limit for Auto quality on cellular or metered networks."
                    },
                    options = mobileCaps.map { "${it}p" },
                    selectedIndex = mobileCaps.indexOf(cellularCap).coerceAtLeast(0),
                    onSelect = { idx ->
                        val height = mobileCaps.getOrNull(idx) ?: return@VideoQualityChipGroup
                        VideoSettings.setCellularCap(context, height)
                        NetworkVideoPolicy.refresh(context, liteModeOverride = liteMode)
                        statusRefreshTick++
                        onApplySettings()
                    }
                )
                HorizontalDivider(color = MochyColors.Hairline)
                val wifiCaps = listOf(360, 480, 720, 1080)
                VideoQualityChipGroup(
                    title = "Wi-Fi max quality",
                    subtitle = if (dataSaver) {
                        "Limited to 360p max while Data Saver is enabled."
                    } else {
                        "Upper limit for Auto quality on Wi-Fi and unmetered networks."
                    },
                    options = wifiCaps.map { "${it}p" },
                    selectedIndex = wifiCaps.indexOf(wifiCap).coerceAtLeast(0),
                    onSelect = { idx ->
                        val height = wifiCaps.getOrNull(idx) ?: return@VideoQualityChipGroup
                        VideoSettings.setWifiCap(context, height)
                        NetworkVideoPolicy.refresh(context, liteModeOverride = liteMode)
                        statusRefreshTick++
                        onApplySettings()
                    }
                )
            }
        }

        // Playback & cache card
        Surface(
            color = MochyColors.Card,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MochyColors.Hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PreferenceSwitch(
                    title = "Auto-lower on slow speed",
                    subtitle = "Steps down toward 144p when playback stalls so video catches up smoothly.",
                    checked = autoLower,
                    onCheckedChange = { enabled ->
                        VideoSettings.setAutoLowerSlowNetwork(context, enabled)
                        statusRefreshTick++
                    }
                )
                HorizontalDivider(color = MochyColors.Hairline)
                PreferenceSwitch(
                    title = "Pause video off-screen",
                    subtitle = "Stops video bandwidth when the player is minimized while audio keeps playing.",
                    checked = pauseOffscreen,
                    onCheckedChange = { enabled ->
                        VideoSettings.setPauseOffscreen(context, enabled)
                        statusRefreshTick++
                    }
                )
                HorizontalDivider(color = MochyColors.Hairline)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { onClearCache() }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "Clear video stream cache",
                            fontWeight = FontWeight.SemiBold,
                            color = MochyColors.TextPrimary,
                            fontSize = 15.sp
                        )
                        Text(
                            "Removes cached stream URLs so the next play resolves fresh qualities.",
                            color = MochyColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Clear video stream cache",
                        tint = MochyColors.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun VideoQualityChipGroup(
    title: String,
    subtitle: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = MochyColors.TextPrimary, fontSize = 15.sp)
            Text(subtitle, color = MochyColors.TextSecondary, fontSize = 12.sp)
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp)
        ) {
            itemsIndexed(options) { index, label ->
                val selected = index == selectedIndex
                Surface(
                    color = if (selected) MochyColors.TextPrimary else MochyColors.CardElevated,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        1.dp,
                        if (selected) MochyColors.TextPrimary else MochyColors.Hairline
                    ),
                    modifier = Modifier.clickable { onSelect(index) }
                ) {
                    Text(
                        text = label,
                        color = if (selected) MochyColors.LightPillText else MochyColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PreferenceSwitch(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = MochyColors.TextPrimary, fontSize = 15.sp)
            Text(subtitle, color = MochyColors.TextSecondary, fontSize = 12.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0E0E10),
                checkedTrackColor = Color.White,
                uncheckedThumbColor = MochyColors.TextSecondary,
                uncheckedTrackColor = MochyColors.PillActive,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
private fun EmptyStateCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    Surface(
        color = MochyColors.Card,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MochyColors.Hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(MochyColors.IconBadge),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Text(title, color = MochyColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = MochyColors.TextSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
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
    loadingVideo: Boolean,
    player: Player?,
    eqActive: Boolean,
    hasLyrics: Boolean,
    accentColor: Color,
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
    onOpenFullscreenVideo: () -> Unit,
    onDescription: () -> Unit,
    onShare: () -> Unit,
    onOpenChannel: (SearchChannelItem) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dragDismissOffset = remember { Animatable(0f) }

    // Rich, warm luminous tint derived from album art (matches Mochy atmospheric glow, no dead-black void).
    val atmosphericTint = remember(accentColor) {
        if (accentColor == Color.White) {
            Color(0xFF282630)
        } else {
            Color(
                red = (accentColor.red * 0.46f + 0.06f).coerceIn(0f, 1f),
                green = (accentColor.green * 0.44f + 0.05f).coerceIn(0f, 1f),
                blue = (accentColor.blue * 0.44f + 0.06f).coerceIn(0f, 1f),
                alpha = 1f
            )
        }
    }
    val bottomTint = remember(atmosphericTint) {
        Color(
            red = (atmosphericTint.red * 0.52f).coerceIn(0f, 1f),
            green = (atmosphericTint.green * 0.50f).coerceIn(0f, 1f),
            blue = (atmosphericTint.blue * 0.52f).coerceIn(0f, 1f),
            alpha = 1f
        )
    }

    val badgeText = remember(track.sourceLabel, track.uri, videoMode, DecoupledVideoSession.playingHeight, DecoupledVideoSession.qualityMode) {
        when {
            videoMode -> "VIDEO · ${DecoupledVideoSession.qualitySummary().uppercase(Locale.ROOT)}"
            track.sourceLabel.contains("download", ignoreCase = true) -> "OFFLINE"
            track.sourceLabel.contains("local", ignoreCase = true) || track.uri.startsWith("content://") || track.uri.startsWith("file://") -> "LOCAL"
            track.sourceLabel.contains("opus", ignoreCase = true) -> "OPUS"
            track.sourceLabel.contains("flac", ignoreCase = true) -> "FLAC"
            else -> "STREAM"
        }
    }

    val canShowVideoToggle = remember(track.uri, track.videoUrl) {
        track.videoUrl.isNotBlank() ||
            track.uri.startsWith("youtube:") ||
            track.uri.startsWith("online:0:")
    }

    val artScale by animateFloatAsState(
        targetValue = if (playing) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 220f),
        label = "PlayerArtScale"
    )
    val scrollState = rememberScrollState()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { translationY = dragDismissOffset.value.coerceAtLeast(0f) }
            .background(bottomTint)
    ) {
        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val dockReserve = 78.dp
        val firstPageMinHeight = (maxHeight - dockReserve - navBarBottom).coerceAtLeast(520.dp)
        val contentAnchorTop = (maxHeight * 0.44f).coerceIn(300.dp, 460.dp)
        val scrollDim = (scrollState.value / 700f).coerceIn(0f, 0.34f)
        val vStalled = videoMode && (DecoupledVideoSession.loading || (DecoupledVideoSession.isStalled && playing))
        val vError = if (videoMode) DecoupledVideoSession.errorMessage else ""
        val vAspect = if (videoMode) DecoupledVideoSession.aspectRatio.coerceIn(0.45f, 2.4f) else 16f / 9f

        // Layer 1: TRUE full-screen 9:16 edge-to-edge background (top to bottom) for BOTH Video & Audio!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .background(atmosphericTint)
        ) {
            if (videoMode) {
                // Pure dark canvas behind the live 9:16 video — NO album cover bleed!
                Box(modifier = Modifier.fillMaxSize().background(Color(0xFF070709)))

                DecoupledVideoSurface(
                    modifier = Modifier.fillMaxSize(),
                    videoAspect = vAspect,
                    cropToFill = true
                )
            } else {
                if (track.thumbnailUrl.isNotBlank()) {
                    val heroReq = remember(track.thumbnailUrl, lowMemory, largeArtwork) {
                        val dim = if (lowMemory) 560 else if (largeArtwork) 1080 else 900
                        ImageRequest.Builder(context)
                            .data(track.thumbnailUrl)
                            .size(dim, dim)
                            .crossfade(false)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .build()
                    }
                    // Sharp full-screen 9:16 album artwork
                    AsyncImage(
                        model = heroReq,
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = artScale
                                scaleY = artScale
                            }
                    )

                    // Real GPU-blurred lower album layer (API 31+) or smooth downsampled fallback
                    val blurReq = remember(track.thumbnailUrl, lowMemory) {
                        val useRealBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !lowMemory
                        val dim = if (useRealBlur) 480 else 48
                        ImageRequest.Builder(context)
                            .data(track.thumbnailUrl)
                            .size(dim, dim)
                            .crossfade(false)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .build()
                    }
                    val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !lowMemory) {
                        Modifier.blur(40.dp)
                    } else {
                        Modifier
                    }
                    AsyncImage(
                        model = blurReq,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(blurModifier)
                            .graphicsLayer {
                                compositingStrategy = CompositingStrategy.Offscreen
                                scaleX = artScale
                                scaleY = artScale
                            }
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0.0f to Color.Transparent,
                                            0.40f to Color.Transparent,
                                            0.68f to Color.Black,
                                            1.0f to Color.Black
                                        )
                                    ),
                                    blendMode = BlendMode.DstIn
                                )
                            }
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.MusicNote,
                            null,
                            tint = Color.White.copy(alpha = 0.36f),
                            modifier = Modifier.size(88.dp)
                        )
                    }
                }
            }

            // Layer 1b: Silky frosted atmospheric scrim — clear top 9:16 subject, lush translucent lower controls zone
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.36f),
                                0.15f to Color.Transparent,
                                0.42f to Color.Transparent,
                                0.58f to atmosphericTint.copy(alpha = (0.34f + scrollDim).coerceAtMost(0.92f)),
                                0.74f to atmosphericTint.copy(alpha = (0.62f + scrollDim * 0.6f).coerceAtMost(0.94f)),
                                0.88f to bottomTint.copy(alpha = (0.78f + scrollDim * 0.4f).coerceAtMost(0.95f)),
                                1.0f to bottomTint.copy(alpha = (0.86f + scrollDim * 0.2f).coerceAtMost(0.96f))
                            )
                        )
                    )
            )
        }

        // Layer 2: Seamless scrollable player body + floating glass bottom dock
        val formattedUploadDate = remember(track.uploadDate) {
            NewPipeSource.formatUploadDate(track.uploadDate)
        }
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // First viewport framed cleanly like Mochy — zero clipped cards behind bottom dock!
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = firstPageMinHeight),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // Top block: Clear 9:16 subject window + Metadata + Seekbar over frosted blur zone
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(contentAnchorTop))

                        // Metadata row (Title + Format badge + Heart + Share)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = track.title,
                                        fontSize = 23.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.44f)), RoundedCornerShape(5.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = badgeText,
                                            color = Color.White.copy(alpha = 0.92f),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            letterSpacing = 0.5.sp
                                        )
                                    }
                                }
                                val canOpenArtistChannel = remember(track.artist, track.uploaderUrl, loading) {
                                    !loading &&
                                        track.artist.isNotBlank() &&
                                        !track.artist.equals("On this device", ignoreCase = true) &&
                                        !track.artist.equals("Unknown artist", ignoreCase = true)
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = canOpenArtistChannel) {
                                            onOpenChannel(
                                                SearchChannelItem(
                                                    name = track.artist,
                                                    url = track.uploaderUrl,
                                                    thumbnailUrl = track.thumbnailUrl,
                                                    verified = track.uploaderVerified
                                                )
                                            )
                                        }
                                        .padding(vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (loading && statusLine.isNotBlank()) statusLine else track.artist,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White.copy(alpha = 0.80f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (track.uploaderVerified && !loading) {
                                        Spacer(Modifier.width(5.dp))
                                        Icon(Icons.Default.Verified, null, tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(15.dp))
                                    }
                                    if (canOpenArtistChannel) {
                                        Icon(Icons.Default.ChevronRight, "Open channel", tint = Color.White.copy(alpha = 0.56f), modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            MochyCircleIconButton(
                                icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Favourite",
                                onClick = onFavorite,
                                size = 40.dp,
                                containerColor = Color.White.copy(alpha = 0.14f),
                                iconTint = if (isFavorite) Color(0xFFFF6B81) else Color.White
                            )
                            Spacer(Modifier.width(8.dp))
                            MochyCircleIconButton(
                                icon = Icons.Default.Share,
                                contentDescription = "Share track",
                                onClick = onShare,
                                size = 40.dp,
                                containerColor = Color.White.copy(alpha = 0.14f),
                                iconTint = Color.White
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        // Slim white timeline
                        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                            PlayerTimeline(
                                positionState = positionState,
                                durationState = durationState,
                                scrubbing = scrubbing,
                                scrubPositionState = scrubPositionState,
                                onSeekStart = onSeekStart,
                                onSeekChange = onSeekChange,
                                onSeekFinish = onSeekFinish
                            )
                        }
                    }

                    // Middle block: Giant airy pure-white Mochy transport controls (no heavy white circle!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onShuffle, modifier = Modifier.size(42.dp)) {
                            Icon(
                                Icons.Default.Shuffle,
                                contentDescription = "Shuffle",
                                tint = if (shuffleEnabled) Color.White else Color.White.copy(alpha = 0.42f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(onClick = onPrevious, modifier = Modifier.size(62.dp)) {
                            Icon(
                                Icons.Default.FastRewind,
                                contentDescription = "Previous",
                                tint = Color.White,
                                modifier = Modifier.size(48.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !loading, onClick = onPlayPause),
                            contentAlignment = Alignment.Center
                        ) {
                            if (loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(34.dp),
                                    strokeWidth = 3.dp,
                                    color = Color.White
                                )
                            } else {
                                Icon(
                                    imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "Play or pause",
                                    tint = Color.White,
                                    modifier = Modifier.size(64.dp)
                                )
                            }
                        }
                        IconButton(onClick = onNext, modifier = Modifier.size(62.dp)) {
                            Icon(
                                Icons.Default.FastForward,
                                contentDescription = "Next",
                                tint = Color.White,
                                modifier = Modifier.size(48.dp)
                            )
                        }
                        IconButton(onClick = onRepeat, modifier = Modifier.size(42.dp)) {
                            Icon(
                                if (repeatMode == 2) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                contentDescription = "Repeat",
                                tint = if (repeatMode > 0) Color.White else Color.White.copy(alpha = 0.42f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    // Bottom strip of resting viewport: sleek borderless quick actions (always visible, zero heavy card!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(top = 4.dp, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PlayerActionButton(Icons.Default.Replay10, "-10s", onSeekBack, Modifier.weight(1f))
                        PlayerActionButton(Icons.Default.Speed, "${playbackSpeed}×", onSpeed, Modifier.weight(1f))
                        PlayerActionButton(Icons.Default.Forward10, "+10s", onSeekForward, Modifier.weight(1f))
                        PlayerActionButton(Icons.Default.PlaylistAdd, "Playlist", onAddToPlaylist, Modifier.weight(1f))
                        PlayerActionButton(Icons.Default.Download, "Save", onDownload, Modifier.weight(1f))
                    }
                }

                // Below-the-fold cards (scroll down smoothly — zero clipping behind floating dock on resting screen!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 24.dp, bottom = dockReserve + navBarBottom + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {

                        Surface(
                            color = Color.White.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.VolumeUp, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Device volume",
                                        modifier = Modifier.weight(1f),
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        "${(deviceVolume * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Slider(
                                    value = deviceVolume,
                                    onValueChange = onDeviceVolume,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color.White,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                                    )
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.GraphicEq, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Song volume",
                                        modifier = Modifier.weight(1f),
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        "${(songVolume * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Slider(
                                    value = songVolume,
                                    onValueChange = onSongVolume,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color.White,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                                    )
                                )
                            }
                        }

                        if (showStats) {
                            Surface(
                                color = Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(22.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        "Track details",
                                        fontSize = 13.sp,
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.2.sp
                                    )
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        DetailMetric("Views", formatCount(track.viewCount))
                                        DetailMetric("Likes", formatCount(track.likeCount))
                                        DetailMetric("Length", formatDuration(track.durationSeconds))
                                    }
                                    if (formattedUploadDate.isNotBlank()) {
                                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                        Text(
                                            "Uploaded $formattedUploadDate",
                                            color = Color.White.copy(alpha = 0.70f),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }

                        if (track.description.isNotBlank()) {
                            Surface(
                                color = Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(22.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(16.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth().clickable(onClick = onDescription),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "About this track",
                                            modifier = Modifier.weight(1f),
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                            fontSize = 14.sp
                                        )
                                        Icon(
                                            if (expandedDescription) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            null,
                                            tint = Color.White.copy(alpha = 0.72f)
                                        )
                                    }
                                    if (expandedDescription) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            Html.fromHtml(track.description, Html.FROM_HTML_MODE_COMPACT).toString().trim(),
                                            color = Color.White.copy(alpha = 0.72f),
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp
                                        )
                                    }
                                }
                            }
                        }
                }
            }

            // Sleek floating glass bottom dock (Lyrics / Queue / EQ) matching Mochy bottom sheet aesthetic
            Surface(
                color = bottomTint.copy(alpha = 0.82f),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlayerActionButton(
                        Icons.Default.Lyrics,
                        "Lyrics",
                        onLyrics,
                        Modifier.weight(1f),
                        highlighted = hasLyrics
                    )
                    PlayerActionButton(
                        Icons.Default.QueueMusic,
                        "Queue",
                        onQueue,
                        Modifier.weight(1f),
                        count = upcomingCount
                    )
                    PlayerActionButton(
                        Icons.Default.Equalizer,
                        "EQ",
                        onEqualizer,
                        Modifier.weight(1f),
                        highlighted = eqActive
                    )
                }
            }
        }

        // Layer 3: Floating top bar directly over the full-bleed hero
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val next = (dragDismissOffset.value + dragAmount).coerceAtLeast(0f)
                            scope.launch { dragDismissOffset.snapTo(next) }
                        },
                        onDragEnd = {
                            if (dragDismissOffset.value > 140f) {
                                onBack()
                            } else {
                                scope.launch {
                                    dragDismissOffset.animateTo(
                                        0f,
                                        spring(dampingRatio = 0.82f, stiffness = 420f)
                                    )
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                dragDismissOffset.animateTo(
                                    0f,
                                    spring(dampingRatio = 0.82f, stiffness = 420f)
                                )
                            }
                        }
                    )
                }
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MochyCircleIconButton(
                icon = Icons.Default.KeyboardArrowDown,
                contentDescription = "Close player",
                onClick = onBack,
                size = 38.dp,
                containerColor = Color(0x66000000),
                iconTint = Color.White
            )

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.52f))
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (videoMode) {
                    MochyCircleIconButton(
                        icon = Icons.Default.Fullscreen,
                        contentDescription = "Fullscreen video",
                        onClick = onOpenFullscreenVideo,
                        size = 36.dp,
                        containerColor = Color(0x66000000),
                        iconTint = Color.White
                    )
                }

                if (canShowVideoToggle) {
                    Surface(
                        color = if (videoMode) Color.White else Color(0x66000000),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = if (videoMode) 0.0f else 0.24f)),
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(enabled = !loadingVideo, onClick = onVideo)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (loadingVideo) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = if (videoMode) Color.Black else Color.White
                                )
                            } else {
                                Icon(
                                    imageVector = if (videoMode) Icons.Default.MusicNote else Icons.Default.OndemandVideo,
                                    contentDescription = if (videoMode) "Switch to audio" else "Play video",
                                    tint = if (videoMode) Color(0xFF0E0E10) else Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = when {
                                    loadingVideo -> "Loading"
                                    videoMode -> "Audio"
                                    else -> "Video"
                                },
                                color = if (videoMode) Color(0xFF0E0E10) else Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                } else if (!videoMode) {
                    Spacer(Modifier.size(38.dp))
                }
            }
        }

        // Layer 4: Subtle video buffering / error indicator floating right below top bar
        if (videoMode && (vStalled || vError.isNotBlank())) {
            Surface(
                color = Color(0xA6000000),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 58.dp)
            ) {
                if (vStalled) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Text(
                            text = "Buffering video · audio playing",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                } else {
                    Text(
                        text = vError,
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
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
    val tint = if (highlighted) Color.White else Color.White.copy(alpha = 0.72f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (highlighted) Color.White.copy(alpha = 0.14f) else Color.Transparent)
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
            fontSize = 11.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium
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
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = value,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
        )
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.65f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

private val LyricsBlurCache: Array<androidx.compose.ui.graphics.RenderEffect?> = arrayOfNulls(36)

private fun cachedLyricsBlurEffect(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || radiusPx <= 0.4f) return null
    val bucket = (radiusPx * 2f).toInt().coerceIn(1, LyricsBlurCache.lastIndex)
    LyricsBlurCache[bucket]?.let { return it }
    val actual = bucket / 2f
    return android.graphics.RenderEffect
        .createBlurEffect(actual, actual, android.graphics.Shader.TileMode.DECAL)
        .asComposeRenderEffect()
        .also { LyricsBlurCache[bucket] = it }
}

private fun lyricSweepFraction(
    line: TimedLyric,
    nextLineTimeMs: Long,
    positionMs: Long
): Float {
    val startMs = line.timeMs
    if (positionMs <= startMs) return 0f
    if (line.words.isNotEmpty() && line.text.isNotEmpty()) {
        val lastWordEnd = maxOf(line.words.last().endMs, line.endTimeMs, startMs + 400L)
        if (positionMs >= lastWordEnd) return 1f
        var charCursor = 0
        for (i in line.words.indices) {
            val w = line.words[i]
            val foundIdx = line.text.indexOf(w.text.trim(), startIndex = charCursor, ignoreCase = true)
            val wStartChar = if (foundIdx >= 0) foundIdx else charCursor
            val wLen = w.text.trim().length.coerceAtLeast(1)
            val wEndChar = (wStartChar + wLen).coerceAtMost(line.text.length)
            val wStart = w.startMs
            val wEnd = maxOf(w.endMs, line.words.getOrNull(i + 1)?.startMs ?: lastWordEnd, wStart + 60L)
            if (positionMs < wStart) {
                return (wStartChar.toFloat() / line.text.length.toFloat()).coerceIn(0f, 1f)
            }
            if (positionMs <= wEnd) {
                val within = ((positionMs - wStart).toFloat() / (wEnd - wStart).toFloat()).coerceIn(0f, 1f)
                val chars = wStartChar + within * (wEndChar - wStartChar)
                return (chars / line.text.length.toFloat()).coerceIn(0f, 1f)
            }
            charCursor = wEndChar
        }
        return 1f
    }
    val rawEnd = when {
        line.endTimeMs > startMs + 250L -> line.endTimeMs
        nextLineTimeMs > startMs + 350L -> minOf(nextLineTimeMs - 140L, startMs + 6_500L)
        else -> startMs + 3_600L
    }
    val span = (rawEnd - startMs).coerceAtLeast(450L)
    return ((positionMs - startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
}

@Composable
private fun MochyKaraokeLyricLine(
    text: String,
    isActive: Boolean,
    isPast: Boolean,
    distance: Int,
    sweepFraction: Float,
    lowMemory: Boolean,
    onClick: () -> Unit
) {
    var textLayout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val targetAlpha = when {
        isActive -> 1f
        isPast && distance == 1 -> 0.28f
        isPast -> 0.19f
        distance == 1 -> 0.42f
        distance == 2 -> 0.26f
        else -> 0.17f
    }
    val targetScale = when {
        isActive -> 1.04f
        distance == 1 -> 0.97f
        else -> 0.94f
    }
    val targetBlurPx = when {
        lowMemory || isActive -> 0f
        distance == 1 -> 6f
        distance == 2 -> 10.5f
        else -> 14f
    }
    val targetDropPx = when {
        isActive -> 0f
        isPast -> -6f
        else -> 6f
    }

    val animMs = if (lowMemory) 150 else 280
    val lineAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "mLyricAlpha"
    )
    val lineScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 280f),
        label = "mLyricScale"
    )
    val lineBlur by animateFloatAsState(
        targetValue = targetBlurPx,
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "mLyricBlur"
    )
    val lineShiftY by animateFloatAsState(
        targetValue = targetDropPx,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 260f),
        label = "mLyricShift"
    )

    val blurEffect = if (!lowMemory && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        cachedLyricsBlurEffect(lineBlur)
    } else null

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = if (isActive) 1f else lineAlpha
                transformOrigin = TransformOrigin(0f, 0.5f)
                scaleX = lineScale
                scaleY = lineScale
                translationY = lineShiftY
                renderEffect = blurEffect
            }
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 3.dp)
    ) {
        if (isActive && !lowMemory) {
            // Smooth multi-line character-accurate progressive left-to-right sweep matching video!
            Text(
                text = text,
                onTextLayout = { textLayout = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val layout = textLayout
                        if (layout != null && text.isNotEmpty() && size.width > 0f) {
                            val clamped = sweepFraction.coerceIn(0f, 1f)
                            val targetCharFloat = clamped * text.length
                            val bright = Color.White
                            val dim = Color.White.copy(alpha = 0.34f)
                            val featherPx = (size.width * 0.14f).coerceIn(28f, 96f)
                            for (lineIdx in 0 until layout.lineCount) {
                                val top = layout.getLineTop(lineIdx)
                                val bottom = layout.getLineBottom(lineIdx)
                                val lStart = layout.getLineStart(lineIdx)
                                val lEnd = layout.getLineEnd(lineIdx, visibleEnd = true).coerceAtLeast(lStart)
                                val lineLeft = layout.getLineLeft(lineIdx)
                                val lineRight = layout.getLineRight(lineIdx).coerceAtLeast(lineLeft + 1f)
                                val rectTop = top
                                val rectHeight = (bottom - top).coerceAtLeast(1f)
                                when {
                                    targetCharFloat >= lEnd -> {
                                        drawRect(
                                            color = bright,
                                            topLeft = Offset(0f, rectTop),
                                            size = androidx.compose.ui.geometry.Size(size.width, rectHeight),
                                            blendMode = BlendMode.SrcIn
                                        )
                                    }
                                    targetCharFloat <= lStart -> {
                                        drawRect(
                                            color = dim,
                                            topLeft = Offset(0f, rectTop),
                                            size = androidx.compose.ui.geometry.Size(size.width, rectHeight),
                                            blendMode = BlendMode.SrcIn
                                        )
                                    }
                                    else -> {
                                        val lineFrac = ((targetCharFloat - lStart) / (lEnd - lStart).coerceAtLeast(1)).coerceIn(0f, 1f)
                                        val edgeX = lineLeft + lineFrac * (lineRight - lineLeft)
                                        val s0 = ((edgeX - featherPx * 0.45f) / size.width).coerceIn(0f, 0.99f)
                                        val s1 = ((edgeX + featherPx * 0.55f) / size.width).coerceIn(s0 + 0.005f, 1f)
                                        drawRect(
                                            brush = Brush.horizontalGradient(
                                                colorStops = arrayOf(
                                                    0f to bright,
                                                    s0 to bright,
                                                    s1 to dim,
                                                    1f to dim
                                                ),
                                                startX = 0f,
                                                endX = size.width
                                            ),
                                            topLeft = Offset(0f, rectTop),
                                            size = androidx.compose.ui.geometry.Size(size.width, rectHeight),
                                            blendMode = BlendMode.SrcIn
                                        )
                                    }
                                }
                            }
                        }
                    },
                textAlign = TextAlign.Start,
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.3).sp,
                color = Color.White,
                lineHeight = 37.sp,
                style = androidx.compose.ui.text.TextStyle(
                    shadow = Shadow(
                        color = Color.White.copy(alpha = 0.28f * sweepFraction.coerceIn(0.25f, 1f)),
                        offset = Offset.Zero,
                        blurRadius = 14f
                    )
                )
            )
        } else {
            Text(
                text = text,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Start,
                fontSize = 30.sp,
                fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                color = Color.White,
                lineHeight = 37.sp
            )
        }
    }
}

@Composable
private fun LyricsScreen(
    trackTitle: String,
    trackArtist: String,
    artworkUrl: String,
    accentColor: Color,
    playing: Boolean,
    isFavorite: Boolean,
    lowMemory: Boolean,
    lyrics: String,
    timedLyrics: List<TimedLyric>,
    lyricsStatus: String,
    sourceLabel: String,
    offsetMs: Long,
    positionState: LongState,
    durationState: LongState,
    nextTrack: AeriTrack?,
    onBack: (() -> Unit)?,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onFavorite: () -> Unit,
    onOpenQueue: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onRetry: () -> Unit,
    onLyricsChange: (String) -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var showEditor by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var showTools by remember { mutableStateOf(false) }
    var isLocalScrub by remember { mutableStateOf(false) }
    var scrubFrac by remember { mutableFloatStateOf(0f) }

    val parsedFallback: List<TimedLyric> = remember(lyrics) {
        if (timedLyrics.isEmpty() && lyrics.contains('[')) LyricParser.parseSyncedLyrics(lyrics) else emptyList()
    }
    val displayTimed = if (timedLyrics.isNotEmpty()) timedLyrics else parsedFallback

    // 60fps interpolated clock anchored to authoritative Media3 position for silky karaoke sweep
    var anchorPosMs by remember { mutableLongStateOf(positionState.longValue) }
    var anchorWallMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var framePosMs by remember { mutableLongStateOf(positionState.longValue) }

    val rawPosSnapshot = positionState.longValue
    LaunchedEffect(rawPosSnapshot, playing) {
        anchorPosMs = rawPosSnapshot
        anchorWallMs = SystemClock.elapsedRealtime()
        framePosMs = rawPosSnapshot
    }
    LaunchedEffect(playing, displayTimed.isNotEmpty(), lowMemory) {
        if (!playing || displayTimed.isEmpty() || lowMemory) return@LaunchedEffect
        while (true) {
            withFrameNanos {
                val elapsed = (SystemClock.elapsedRealtime() - anchorWallMs).coerceIn(0L, 1_500L)
                framePosMs = anchorPosMs + elapsed
            }
        }
    }

    val effectivePositionMs = ((if (lowMemory) rawPosSnapshot else framePosMs) + offsetMs).coerceAtLeast(0L)
    val activeIndex = if (displayTimed.isNotEmpty()) {
        LyricParser.activeIndex(displayTimed, effectivePositionMs).coerceAtLeast(0)
    } else 0
    val inIntroGap = displayTimed.isNotEmpty() && displayTimed.first().timeMs - effectivePositionMs > 2_500L

    // Smooth upper-third auto-scroll matching the recording
    LaunchedEffect(activeIndex, displayTimed.size) {
        if (displayTimed.isNotEmpty()) {
            val target = activeIndex.coerceIn(0, displayTimed.lastIndex)
            val viewportHeight = listState.layoutInfo.viewportSize.height
            val anchorOffset = if (viewportHeight > 0) -(viewportHeight * 0.24f).toInt() else 0
            listState.animateScrollToItem(index = target, scrollOffset = anchorOffset)
        }
    }

    // Rich dynamic album-color ambient backdrop matching the screen recording
    val richTop = remember(accentColor) {
        Color(
            red = (accentColor.red * 0.72f + 0.08f).coerceIn(0.06f, 0.78f),
            green = (accentColor.green * 0.68f + 0.06f).coerceIn(0.05f, 0.68f),
            blue = (accentColor.blue * 0.85f + 0.10f).coerceIn(0.10f, 0.88f),
            alpha = 1f
        )
    }
    val richBottom = remember(accentColor) {
        Color(
            red = (accentColor.red * 0.36f + 0.04f).coerceIn(0.03f, 0.38f),
            green = (accentColor.green * 0.30f + 0.03f).coerceIn(0.02f, 0.32f),
            blue = (accentColor.blue * 0.56f + 0.10f).coerceIn(0.08f, 0.60f),
            alpha = 1f
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to richTop,
                        0.45f to Color(
                            red = richTop.red * 0.62f,
                            green = richTop.green * 0.58f,
                            blue = richBottom.blue * 0.85f,
                            alpha = 1f
                        ),
                        1.0f to richBottom
                    )
                )
            )
    ) {
        // Subtle blurred artwork texture under the rich color wash
        if (artworkUrl.isNotBlank()) {
            val bgRequest = remember(artworkUrl, lowMemory) {
                ImageRequest.Builder(context)
                    .data(artworkUrl)
                    .size(if (lowMemory) 48 else 240, if (lowMemory) 48 else 240)
                    .crossfade(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            val bgBlur = if (!lowMemory && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.blur(56.dp)
            } else Modifier
            AsyncImage(
                model = bgRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(bgBlur)
                    .graphicsLayer {
                        scaleX = 1.3f
                        scaleY = 1.3f
                        alpha = if (lowMemory) 0.20f else 0.36f
                    }
            )
        }

        // Gentle atmospheric depth scrim for crystal-clear white lyrics legibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black.copy(alpha = 0.22f),
                            0.35f to Color.Black.copy(alpha = 0.14f),
                            0.72f to Color.Black.copy(alpha = 0.28f),
                            1.0f to Color.Black.copy(alpha = 0.52f)
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onBack)
                        .padding(top = 8.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.38f))
                    )
                }
            }

            // Compact Mochy header matching the recording (artwork + title + artist + subtle tools toggle)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArtworkView(
                    url = artworkUrl,
                    modifier = Modifier.size(48.dp),
                    radius = 12.dp,
                    lowMemory = lowMemory
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = trackTitle,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = trackArtist.ifBlank { lyricsStatus },
                        fontSize = 13.sp,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { showTools = !showTools },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (showTools) Icons.Default.Close else Icons.Default.Tune,
                        contentDescription = "Lyrics options",
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Collapsible tools strip (source pill, sync offset, retry, edit) keeps main screen ultra-clean!
            AnimatedVisibility(
                visible = showTools || showEditor,
                enter = fadeIn(tween(150)) + expandVertically(tween(180)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(150))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (sourceLabel.isNotBlank()) {
                        Surface(
                            color = Color.White.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = sourceLabel,
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    } else Spacer(Modifier.width(4.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (displayTimed.isNotEmpty()) {
                            Surface(
                                color = Color.White.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onAdjustOffset(offsetMs - 500L) }
                            ) {
                                Text("-0.5s", color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                            if (offsetMs != 0L) {
                                Surface(
                                    color = Color.White.copy(alpha = 0.24f),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onAdjustOffset(0L) }
                                ) {
                                    Text("${if (offsetMs > 0) "+" else ""}${offsetMs / 1000.0}s", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                            }
                            Surface(
                                color = Color.White.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onAdjustOffset(offsetMs + 500L) }
                            ) {
                                Text("+0.5s", color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                        MochyCircleIconButton(
                            icon = Icons.Default.Refresh,
                            contentDescription = "Refresh lyrics",
                            onClick = onRetry,
                            size = 30.dp,
                            containerColor = Color.White.copy(alpha = 0.14f),
                            iconTint = Color.White
                        )
                        MochyCircleIconButton(
                            icon = if (showEditor) Icons.Default.Check else Icons.Default.EditNote,
                            contentDescription = if (showEditor) "Done editing" else "Edit lyrics",
                            onClick = { showEditor = !showEditor },
                            size = 30.dp,
                            containerColor = Color.White.copy(alpha = 0.14f),
                            iconTint = Color.White
                        )
                    }
                }
            }

            if (inIntroGap && displayTimed.isNotEmpty()) {
                val pulse = rememberInfiniteTransition(label = "InterludePulse")
                val dotAlpha by pulse.animateFloat(
                    initialValue = 0.28f,
                    targetValue = 0.95f,
                    animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "InterludeDot"
                )
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(3) { idx ->
                        Box(
                            Modifier
                                .size(9.dp)
                                .graphicsLayer { alpha = (dotAlpha - idx * 0.14f).coerceIn(0.25f, 1f) }
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                    }
                }
            }

            // Main lyrics canvas (tap empty space to show/hide player controls just like the recording!)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { showControls = !showControls })
                    }
            ) {
                if (displayTimed.isNotEmpty()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp),
                        contentPadding = PaddingValues(
                            top = 34.dp,
                            bottom = if (showControls) 230.dp else 120.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(22.dp)
                    ) {
                        itemsIndexed(displayTimed, key = { index, line -> "${line.timeMs}_$index" }) { index, line ->
                            val isActive = index == activeIndex && !inIntroGap
                            val isPast = index < activeIndex && !inIntroGap
                            val distance = kotlin.math.abs(index - activeIndex)
                            val nextStartMs = displayTimed.getOrNull(index + 1)?.timeMs ?: 0L
                            val sweep = if (isActive) {
                                lyricSweepFraction(line, nextStartMs, effectivePositionMs)
                            } else 0f

                            MochyKaraokeLyricLine(
                                text = line.text,
                                isActive = isActive,
                                isPast = isPast,
                                distance = distance,
                                sweepFraction = sweep,
                                lowMemory = lowMemory,
                                onClick = { onSeekTo((line.timeMs - offsetMs).coerceAtLeast(0L)) }
                            )
                        }
                    }
                } else if (lyrics.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 20.dp)
                    ) {
                        Text(
                            text = lyrics,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White.copy(alpha = 0.94f),
                            textAlign = TextAlign.Start,
                            lineHeight = 33.sp
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(
                                Icons.Default.Lyrics,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.6f),
                                modifier = Modifier.size(38.dp)
                            )
                            Text(
                                text = lyricsStatus,
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(
                                    color = Color.White.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onRetry() }
                                ) {
                                    Text(
                                        text = "Retry",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                                    )
                                }
                                Surface(
                                    color = Color.White.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { showEditor = true }
                                ) {
                                    Text(
                                        text = "Paste lyrics or LRC",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom fade & toggleable player controls overlay matching 0:00–0:03 of the recording!
                androidx.compose.animation.AnimatedVisibility(
                    visible = showControls && !showEditor,
                    enter = fadeIn(tween(200)) + expandVertically(tween(220), expandFrom = Alignment.Bottom),
                    exit = fadeOut(tween(180)) + shrinkVertically(tween(200), shrinkTowards = Alignment.Bottom),
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Transparent,
                                        0.28f to richBottom.copy(alpha = 0.80f),
                                        1.0f to Color(0xD80A0912)
                                    )
                                )
                            )
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Right-aligned chevron collapse + heart buttons matching video
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = Color.White.copy(alpha = 0.14f),
                                    shape = CircleShape,
                                    modifier = Modifier.size(34.dp).clip(CircleShape).clickable {
                                        showControls = false
                                    }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.KeyboardArrowUp,
                                            contentDescription = "Hide controls",
                                            tint = Color.White,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                Surface(
                                    color = Color.White.copy(alpha = if (isFavorite) 0.24f else 0.14f),
                                    shape = CircleShape,
                                    modifier = Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onFavorite)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                            contentDescription = "Favourite",
                                            tint = if (isFavorite) Color(0xFFFF6B81) else Color.White,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Thin white seekbar + tabular clock labels
                        val durMs = durationState.longValue.coerceAtLeast(1L)
                        val posMs = positionState.longValue.coerceIn(0L, durMs)
                        val shownFrac = if (isLocalScrub) scrubFrac else (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Slider(
                                value = shownFrac,
                                onValueChange = { f ->
                                    isLocalScrub = true
                                    scrubFrac = f
                                },
                                onValueChangeFinished = {
                                    val targetMs = (scrubFrac * durMs).toLong().coerceAtLeast(0L)
                                    isLocalScrub = false
                                    onSeekTo(targetMs)
                                },
                                modifier = Modifier.fillMaxWidth().height(20.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = Color.White,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                                )
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = formatTime((shownFrac * durMs).toLong()),
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                                )
                                Text(
                                    text = formatTime(durMs),
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                                )
                            }
                        }

                        // Airy pure-white transport trio (matching the recording!)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.FastRewind, "Previous", tint = Color.White, modifier = Modifier.size(34.dp))
                            }
                            IconButton(onClick = onPlayPause, modifier = Modifier.size(60.dp)) {
                                Icon(
                                    imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playing) "Pause" else "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(46.dp)
                                )
                            }
                            IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.FastForward, "Next", tint = Color.White, modifier = Modifier.size(34.dp))
                            }
                        }

                        // Compact Next Song pill matching the bottom of the recording
                        if (nextTrack != null) {
                            Surface(
                                color = Color.White.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable(onClick = onOpenQueue)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    ArtworkView(nextTrack.thumbnailUrl, Modifier.size(32.dp), 8.dp, lowMemory = lowMemory)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Next Song", color = Color.White.copy(alpha = 0.62f), fontSize = 10.sp)
                                        Text(
                                            text = "${nextTrack.title}${if (nextTrack.artist.isNotBlank()) " - ${nextTrack.artist}" else ""}",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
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
                    placeholder = { Text("Paste plain lyrics or [mm:ss.xx] LRC timestamps…", color = Color.White.copy(alpha = 0.52f)) },
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedContainerColor = Color(0xCC141416),
                        unfocusedContainerColor = Color(0xAA141416),
                        focusedBorderColor = Color.White.copy(alpha = 0.55f),
                        unfocusedBorderColor = Color.White.copy(alpha = 0.2f)
                    )
                )
            }
        }
    }
}
