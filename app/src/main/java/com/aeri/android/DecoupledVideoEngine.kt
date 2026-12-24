package com.aeri.android

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.annotation.OptIn as AndroidxOptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import kotlin.math.abs

enum class VideoQualityMode(val label: String, val maxHeight: Int) {
    AUTO("Auto", Int.MAX_VALUE),
    Q1080("1080p", 1080),
    Q720("720p", 720),
    Q480("480p", 480),
    Q360("360p", 360),
    Q240("240p", 240),
    Q144("144p", 144);

    companion object {
        private const val PREF_KEY = "video_quality_mode"

        fun load(context: Context): VideoQualityMode {
            val saved = context.getSharedPreferences("aeri_player", Context.MODE_PRIVATE)
                .getString(PREF_KEY, AUTO.name)
            return entries.firstOrNull { it.name == saved } ?: AUTO
        }

        fun save(context: Context, mode: VideoQualityMode) {
            context.getSharedPreferences("aeri_player", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_KEY, mode.name)
                .apply()
        }
    }
}

private val STANDARD_VIDEO_HEIGHTS = intArrayOf(144, 240, 360, 480, 720, 1080, 1440, 2160)

internal fun snapVideoHeight(width: Int, height: Int, fallbackResolution: String = ""): Int {
    val parsedFromLabel = fallbackResolution.filter(Char::isDigit).toIntOrNull() ?: 0
    if (parsedFromLabel in 100..4320) {
        return STANDARD_VIDEO_HEIGHTS.minBy { abs(it - parsedFromLabel) }
    }
    val shortSide = minOf(width, height)
    if (shortSide <= 0) return 0
    val fromLongSide = maxOf(width, height) * 9 / 16
    val raw = maxOf(shortSide, fromLongSide)
    return STANDARD_VIDEO_HEIGHTS.minBy { abs(it - raw) }
}

data class VideoStreamVariant(
    val url: String,
    val height: Int,
    val width: Int = 0,
    val fps: Int = 30,
    val mimeType: String = "",
    val isHls: Boolean = false,
    val isVideoOnly: Boolean = false,
    val bitrateKbps: Int = 0
)

data class VideoCatalog(
    val pageUrl: String,
    val variants: List<VideoStreamVariant>,
    val hlsVariant: VideoStreamVariant? = null,
    val expiresAtMs: Long = System.currentTimeMillis() + 25 * 60 * 1000L,
    val headers: Map<String, String> = emptyMap()
) {
    // Expire 60s early so playback doesn't start on a dying signed URL.
    val isExpired: Boolean get() = System.currentTimeMillis() > expiresAtMs - 60_000L

    val sizes: List<Int>
        get() = variants.map { it.height }.filter { it > 0 }.distinct().sortedDescending()

    fun isMp4(v: VideoStreamVariant): Boolean =
        v.mimeType.contains("mp4", ignoreCase = true) ||
            v.url.substringBefore('?').endsWith(".mp4", ignoreCase = true)

    fun isCompactCodec(v: VideoStreamVariant): Boolean =
        v.mimeType.contains("webm", ignoreCase = true) ||
            v.mimeType.contains("vp9", ignoreCase = true) ||
            v.mimeType.contains("av01", ignoreCase = true) ||
            v.url.substringBefore('?').endsWith(".webm", ignoreCase = true)

    /**
     * Selects the best video stream for the requested [mode], [capHeight], and [preferLowData].
     * - When [preferLowData] is true (Data Saver / compact codecs), favors VP9/AV1/WebM or lowest
     *   bitrate and standard <=30fps streams to minimize mobile data usage and buffering.
     * - Otherwise favors MP4/H.264 for universal hardware decoding and smooth playback.
     */
    fun pickVariant(
        mode: VideoQualityMode,
        capHeight: Int,
        preferLowData: Boolean = false
    ): VideoStreamVariant? {
        val effectiveCap = minOf(mode.maxHeight, capHeight).coerceAtLeast(144)
        if (mode == VideoQualityMode.AUTO && hlsVariant != null && variants.isEmpty()) {
            return hlsVariant
        }
        val pool = if (preferLowData) {
            variants
        } else {
            variants.filter { isMp4(it) }.ifEmpty { variants }
        }
        if (mode == VideoQualityMode.AUTO) {
            val fitting = pool.filter { it.height in 1..effectiveCap }
            if (fitting.isNotEmpty()) {
                return if (preferLowData) {
                    fitting.sortedWith(
                        compareByDescending<VideoStreamVariant> { it.height }
                            .thenByDescending { isCompactCodec(it) }
                            .thenBy { it.bitrateKbps.takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
                            .thenByDescending { it.fps <= 30 }
                    ).firstOrNull()
                } else {
                    fitting.sortedWith(
                        compareByDescending<VideoStreamVariant> { it.isVideoOnly }
                            .thenByDescending { it.height }
                            .thenByDescending { it.fps <= 30 }
                            .thenByDescending { it.fps }
                    ).firstOrNull()
                }
            }
            return hlsVariant ?: pool.minByOrNull { it.height.takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
        }
        val fitting = pool.filter { it.height in 1..effectiveCap }
        if (fitting.isNotEmpty()) {
            return if (preferLowData) {
                fitting.sortedWith(
                    compareByDescending<VideoStreamVariant> { it.height }
                        .thenByDescending { isCompactCodec(it) }
                        .thenBy { it.bitrateKbps.takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
                ).firstOrNull()
            } else {
                fitting.sortedWith(
                    compareByDescending<VideoStreamVariant> { it.height }
                        .thenByDescending { it.isVideoOnly }
                        .thenByDescending { it.fps <= 30 }
                        .thenByDescending { it.fps }
                ).firstOrNull()
            }
        }
        return pool.minByOrNull { abs(it.height - effectiveCap) } ?: hlsVariant
    }
}

object VideoCatalogResolver {
    private val cache = LruTtlCache<String, VideoCatalog>(maxEntries = 16, ttlMs = 20 * 60 * 1000L)

    fun invalidate(pageUrl: String) {
        cache.remove(pageUrl.trim())
    }

    fun clearCache() {
        cache.clear()
    }

    suspend fun resolve(pageUrl: String, forceRefresh: Boolean = false): VideoCatalog? {
        val clean = pageUrl.trim()
        if (clean.isBlank()) return null
        if (!forceRefresh) {
            cache.get(clean)?.takeUnless { it.isExpired }?.let { return it }
        }

        // 1) NewPipe full stream catalog (videoOnly + muxed + HLS)
        val fromNewPipe = runCatching { resolveViaNewPipe(clean) }.getOrNull()
        if (fromNewPipe != null && (fromNewPipe.variants.isNotEmpty() || fromNewPipe.hlsVariant != null)) {
            cache.put(clean, fromNewPipe)
            return fromNewPipe
        }

        // 2) Piped full video catalog fallback
        val fromPiped = runCatching { PipedMusicProvider.resolveVideoCatalog(clean) }.getOrNull()
        if (fromPiped != null && (fromPiped.variants.isNotEmpty() || fromPiped.hlsVariant != null)) {
            cache.put(clean, fromPiped)
            return fromPiped
        }

        // 3) InnerTubeX single-stream fallback
        val innerUrl = runCatching { InnerTubePlaybackSource.resolveVideoUrl(clean) }.getOrNull().orEmpty()
        if (innerUrl.startsWith("http")) {
            val isHls = innerUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            val fallbackVariant = VideoStreamVariant(
                url = innerUrl,
                height = if (isHls) 720 else 480,
                mimeType = if (isHls) MimeTypes.APPLICATION_M3U8 else "",
                isHls = isHls,
                isVideoOnly = false
            )
            val catalog = VideoCatalog(
                pageUrl = clean,
                variants = if (isHls) emptyList() else listOf(fallbackVariant),
                hlsVariant = if (isHls) fallbackVariant else null
            )
            cache.put(clean, catalog)
            return catalog
        }
        return null
    }

    private fun resolveViaNewPipe(pageUrl: String): VideoCatalog? {
        NewPipeSource.ensureInitialized()
        val extractor = ServiceList.YouTube.getStreamExtractor(pageUrl)
        extractor.fetchPage()
        val info = StreamInfo.getInfo(extractor)

        fun mapStream(s: VideoStream, videoOnly: Boolean): VideoStreamVariant? {
            val url = s.content.orEmpty()
            if (!url.startsWith("http")) return null
            val h = snapVideoHeight(s.width, s.height, s.resolution.orEmpty())
            val mime = s.format?.mimeType.orEmpty()
            return VideoStreamVariant(
                url = url,
                height = h,
                width = s.width,
                fps = s.fps.takeIf { it > 0 } ?: 30,
                mimeType = mime,
                isHls = false,
                isVideoOnly = videoOnly,
                bitrateKbps = (s.bitrate / 1000).coerceAtLeast(0)
            )
        }

        val videoOnly = info.videoOnlyStreams.mapNotNull { mapStream(it, videoOnly = true) }
        val muxed = info.videoStreams.mapNotNull { mapStream(it, videoOnly = false) }
        val combined = (videoOnly + muxed)
            .filter { it.url.startsWith("http") && it.height > 0 }
            // Keep BOTH best MP4 and best compact WebM/VP9/AV1 candidate per height so Data Saver can pick smaller streams!
            .groupBy { v ->
                val isMp4 = v.mimeType.contains("mp4", ignoreCase = true) ||
                    v.url.substringBefore('?').endsWith(".mp4", ignoreCase = true)
                v.height to isMp4
            }
            .values
            .map { group ->
                val isMp4Bucket = group.first().mimeType.contains("mp4", ignoreCase = true)
                group.sortedWith(
                    if (isMp4Bucket) {
                        compareByDescending<VideoStreamVariant> { it.isVideoOnly }
                            .thenByDescending { it.fps <= 30 }
                            .thenBy { it.bitrateKbps.takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
                    } else {
                        compareByDescending<VideoStreamVariant> { it.isVideoOnly }
                            .thenBy { it.bitrateKbps.takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
                            .thenByDescending { it.fps <= 30 }
                    }
                ).first()
            }
            .sortedWith(compareByDescending<VideoStreamVariant> { it.height }.thenBy { it.bitrateKbps.takeIf { b -> b > 0 } ?: Int.MAX_VALUE })

        val hls = info.hlsUrl.orEmpty().trim().takeIf { it.startsWith("http") }?.let { url ->
            VideoStreamVariant(
                url = url,
                height = 720,
                mimeType = MimeTypes.APPLICATION_M3U8,
                isHls = true,
                isVideoOnly = false
            )
        }

        if (combined.isEmpty() && hls == null) return null
        return VideoCatalog(
            pageUrl = pageUrl,
            variants = combined,
            hlsVariant = hls,
            headers = mapOf("User-Agent" to NewPipeSource.USER_AGENT)
        )
    }
}

private object DecoupledVideoThread {
    val handler: Handler by lazy {
        Handler(HandlerThread("AuralisVideo").apply { start() }.looper)
    }
}

/**
 * Mochy-style audio-master decoupled video player:
 * - Runs on its own muted ExoPlayer (`volume = 0f`, audio track disabled) on a dedicated HandlerThread.
 * - Audio playback in MusicService is NEVER stopped, reloaded, or interrupted when video buffers,
 *   stalls, switches quality, or moves between 9:16 portrait and fullscreen landscape!
 * - Uses smooth speed nudging (±12%) for minor drift and latency-compensated seeking for large drift.
 * - Automatically steps down resolution in AUTO mode if the hardware decoder fails or drops frames.
 */
@AndroidxOptIn(UnstableApi::class)
@Stable
object DecoupledVideoSession {
    private const val HARD_SYNC_MS = 1_200L
    private const val SETTLED_MS = 40L
    private const val CATCH_UP_MS = 2_500f
    private const val MAX_NUDGE = 0.12f
    private const val SEEK_GIVE_UP_MS = 4_000L
    private const val MAX_LEAD_MS = 1_200L
    private const val DROPPED_FRAMES_TO_STEP_DOWN = 18
    private const val DROPPED_WINDOW_MS = 8_000L
    private const val STALL_STEP_DOWN_MS = 4_200L
    private const val STALL_COOLDOWN_MS = 6_000L
    private const val SMALLEST_STEP_DOWN = 144

    var enabled by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var hasFrame by mutableStateOf(false)
        private set
    var isStalled by mutableStateOf(false)
        private set
    var playingHeight by mutableIntStateOf(0)
        private set
    var availableSizes by mutableStateOf<List<Int>>(emptyList())
        private set
    var qualityMode by mutableStateOf(VideoQualityMode.AUTO)
        private set
    var aspectRatio by mutableFloatStateOf(16f / 9f)
        private set
    var activeTrackUri by mutableStateOf("")
        private set
    var errorMessage by mutableStateOf("")
        private set

    private val main = Handler(Looper.getMainLooper())
    private val videoHandler = DecoupledVideoThread.handler
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var resolveJob: Job? = null

    // Touched strictly on videoHandler thread
    private var player: ExoPlayer? = null
    private var appContextRef: Context? = null
    private val textures = ArrayList<SurfaceTexture>()
    private val surfaces = HashMap<SurfaceTexture, Surface>()
    private var ownerTexture: SurfaceTexture? = null

    private var catalog: VideoCatalog? = null
    private var loadedVariant: VideoStreamVariant? = null
    private var autoCapHeight: Int = 1080
    private var decoderCapHeight: Int = Int.MAX_VALUE
    private var speed: Float = 1f
    private var seekStartedAt: Long = 0L
    private var seekLatencyMs: Double = 600.0
    private var bufferStartedAt: Long = 0L
    private var lastStallStepAt: Long = 0L
    private var playerUsesLowDataBuffer: Boolean = false
    private var retryCount: Int = 0
    private var currentPageUrl: String = ""

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val now = SystemClock.elapsedRealtime()
            if (playbackState == Player.STATE_READY) {
                bufferStartedAt = 0L
                if (seekStartedAt != 0L) {
                    val took = now - seekStartedAt
                    seekLatencyMs = seekLatencyMs * 0.6 + took * 0.4
                    seekStartedAt = 0L
                }
            } else if (playbackState == Player.STATE_BUFFERING && bufferStartedAt == 0L) {
                bufferStartedAt = now
            }
            publishStall()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            publishStall()
        }

        override fun onRenderedFirstFrame() {
            main.post {
                hasFrame = true
                errorMessage = ""
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width <= 0 || videoSize.height <= 0) return
            val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
            val snapped = snapVideoHeight(videoSize.width, videoSize.height)
            main.post {
                if (ratio > 0.2f && ratio < 4f) aspectRatio = ratio
                if (snapped > 0) playingHeight = snapped
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (isDecoderError(error) && stepDown()) return
            // Retry once with fresh URLs without touching audio playback!
            if (retryCount < 2 && currentPageUrl.isNotBlank()) {
                retryCount += 1
                val url = currentPageUrl
                val uri = activeTrackUri
                val pos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
                ioScope.launch {
                    VideoCatalogResolver.invalidate(url)
                    val refreshed = VideoCatalogResolver.resolve(url, forceRefresh = true)
                    if (enabled && activeTrackUri == uri && refreshed != null) {
                        videoHandler.post {
                            if (!enabled || activeTrackUri != uri) return@post
                            catalog = refreshed
                            main.post { availableSizes = refreshed.sizes }
                            loadSelectedVariant(pos)
                        }
                    } else if (enabled && activeTrackUri == uri) {
                        main.post {
                            isStalled = false
                            errorMessage = "Video paused — audio continues."
                        }
                    }
                }
            } else {
                main.post {
                    isStalled = false
                    errorMessage = "Video unavailable — audio continues."
                }
            }
        }
    }

    private val frameWatch = object : AnalyticsListener {
        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            if (droppedFrames >= DROPPED_FRAMES_TO_STEP_DOWN && elapsedMs in 1..DROPPED_WINDOW_MS) {
                stepDown()
            }
        }
    }

    fun qualitySummary(): String {
        val saverSuffix = if (VideoSettings.dataSaverMode) " · Saver" else ""
        return when {
            qualityMode == VideoQualityMode.AUTO && playingHeight > 0 -> "Auto · ${playingHeight}p$saverSuffix"
            qualityMode == VideoQualityMode.AUTO -> "Auto$saverSuffix"
            else -> "${qualityMode.label}$saverSuffix"
        }
    }

    fun initQuality(context: Context) {
        VideoSettings.ensureLoaded(context)
        qualityMode = VideoQualityMode.load(context)
        autoCapHeight = computeAutoCap(context, liteMode = false)
    }

    private fun computeAutoCap(context: Context, liteMode: Boolean): Int {
        return NetworkVideoPolicy.refresh(context, liteModeOverride = liteMode)
    }

    /** Applies updated Data Saver / resolution cap / codec / buffer settings immediately without touching audio. */
    fun applySettings(context: Context, currentAudioPosMs: Long, liteMode: Boolean) {
        val appContext = context.applicationContext
        VideoSettings.ensureLoaded(appContext)
        qualityMode = VideoQualityMode.load(appContext)
        autoCapHeight = computeAutoCap(appContext, liteMode)
        decoderCapHeight = Int.MAX_VALUE
        if (!enabled) return
        videoHandler.post {
            if (!enabled) return@post
            val wantLowBuf = VideoSettings.effectiveLowDataBuffer
            if (player != null && playerUsesLowDataBuffer != wantLowBuf) {
                rebuildPlayerLocked()
            }
            loadedVariant = null
            loadSelectedVariant(currentAudioPosMs.coerceAtLeast(0L))
        }
    }

    fun toggle(context: Context, track: AeriTrack, startPositionMs: Long, liteMode: Boolean) {
        if (enabled && activeTrackUri == track.uri) {
            disable()
        } else {
            enable(context, track, startPositionMs, liteMode)
        }
    }

    fun enable(context: Context, track: AeriTrack, startPositionMs: Long, liteMode: Boolean) {
        val pageUrl = when {
            track.uri.startsWith("youtube:") -> track.uri.removePrefix("youtube:")
            track.uri.startsWith("online:0:") -> track.uri.removePrefix("online:0:")
            else -> ""
        }
        if (pageUrl.isBlank()) {
            errorMessage = "Video is not available for this track."
            return
        }

        val appContext = context.applicationContext
        appContextRef = appContext
        qualityMode = VideoQualityMode.load(appContext)
        val cap = computeAutoCap(appContext, liteMode)
        autoCapHeight = cap
        currentPageUrl = pageUrl
        activeTrackUri = track.uri
        enabled = true
        loading = true
        hasFrame = false
        isStalled = false
        errorMessage = ""
        playingHeight = 0
        availableSizes = emptyList()
        retryCount = 0

        resolveJob?.cancel()
        resolveJob = ioScope.launch {
            val resolvedCatalog = VideoCatalogResolver.resolve(pageUrl)
            if (!enabled || activeTrackUri != track.uri) return@launch
            if (resolvedCatalog == null || (resolvedCatalog.variants.isEmpty() && resolvedCatalog.hlsVariant == null)) {
                main.post {
                    loading = false
                    isStalled = false
                    errorMessage = "No video stream found — audio keeps playing."
                }
                return@launch
            }
            main.post {
                availableSizes = resolvedCatalog.sizes
                loading = false
            }
            videoHandler.post {
                if (!enabled || activeTrackUri != track.uri) return@post
                catalog = resolvedCatalog
                loadSelectedVariant(startPositionMs.coerceAtLeast(0L))
            }
        }
    }

    fun disable() {
        resolveJob?.cancel()
        enabled = false
        loading = false
        hasFrame = false
        isStalled = false
        errorMessage = ""
        playingHeight = 0
        activeTrackUri = ""
        currentPageUrl = ""
        videoHandler.post {
            catalog = null
            loadedVariant = null
            seekStartedAt = 0L
            player?.stop()
            player?.clearMediaItems()
        }
    }

    fun setQuality(context: Context, mode: VideoQualityMode, currentAudioPosMs: Long, liteMode: Boolean) {
        val appContext = context.applicationContext
        VideoQualityMode.save(appContext, mode)
        qualityMode = mode
        autoCapHeight = computeAutoCap(appContext, liteMode)
        decoderCapHeight = Int.MAX_VALUE
        if (!enabled) return
        videoHandler.post {
            if (!enabled) return@post
            loadSelectedVariant(currentAudioPosMs.coerceAtLeast(0L))
        }
    }

    fun sync(audioPositionMs: Long, audioSpeed: Float, audioPlaying: Boolean) {
        if (!enabled) return
        val sampledAt = SystemClock.elapsedRealtime()
        videoHandler.post {
            if (!enabled) return@post
            syncNow(audioPositionMs, audioSpeed, audioPlaying, sampledAt)
        }
    }

    fun attach(texture: SurfaceTexture) {
        videoHandler.post {
            if (texture in textures) return@post
            textures.add(texture)
            val surface = Surface(texture)
            surfaces[texture] = surface
            showOn(texture)
        }
    }

    fun detach(texture: SurfaceTexture, onFreed: () -> Unit = {}) {
        videoHandler.post {
            textures.remove(texture)
            val surface = surfaces.remove(texture)
            if (ownerTexture === texture) {
                val prev = textures.lastOrNull()
                if (prev != null) {
                    showOn(prev)
                } else {
                    surface?.let { player?.clearVideoSurface(it) }
                    ownerTexture = null
                }
            }
            surface?.release()
            main.post { onFreed() }
        }
    }

    fun release() {
        resolveJob?.cancel()
        enabled = false
        loading = false
        hasFrame = false
        isStalled = false
        videoHandler.post {
            player?.removeListener(listener)
            player?.removeAnalyticsListener(frameWatch)
            player?.release()
            player = null
            surfaces.values.forEach { it.release() }
            surfaces.clear()
            textures.clear()
            ownerTexture = null
            catalog = null
            loadedVariant = null
        }
    }

    private fun showOn(texture: SurfaceTexture) {
        ownerTexture = texture
        surfaces[texture]?.let { player?.setVideoSurface(it) }
    }

    private fun rebuildPlayerLocked() {
        player?.removeListener(listener)
        player?.removeAnalyticsListener(frameWatch)
        player?.release()
        player = null
        ensurePlayer()
    }

    private fun ensurePlayer(): ExoPlayer {
        val wantLowBuf = VideoSettings.effectiveLowDataBuffer
        player?.let { existing ->
            if (playerUsesLowDataBuffer == wantLowBuf) return existing
            existing.removeListener(listener)
            existing.removeAnalyticsListener(frameWatch)
            existing.release()
            player = null
        }
        val ctx = appContextRef ?: throw IllegalStateException("Video session missing context")
        playerUsesLowDataBuffer = wantLowBuf
        // Tight fast-start buffer in Data Saver / low-data mode saves ~60% data on skips!
        val loadControl = if (wantLowBuf) {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(2_500, 7_500, 900, 1_800)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        } else {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(3_500, 16_000, 1_100, 2_200)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        }
        val renderers = DefaultRenderersFactory(ctx)
            .setEnableDecoderFallback(true)
        return ExoPlayer.Builder(ctx, renderers)
            .setLoadControl(loadControl)
            .setLooper(videoHandler.looper)
            .build()
            .apply {
                volume = 0f
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .clearViewportSizeConstraints()
                    .build()
                ownerTexture?.let { surfaces[it] }?.let { setVideoSurface(it) }
                addListener(listener)
                addAnalyticsListener(frameWatch)
                player = this
            }
    }

    private fun loadSelectedVariant(startMs: Long) {
        val cat = catalog ?: return
        val lowData = VideoSettings.effectiveLowDataCodec
        val capFromSettings = if (qualityMode == VideoQualityMode.AUTO) autoCapHeight else qualityMode.maxHeight
        val effectiveCap = minOf(decoderCapHeight, capFromSettings).coerceAtLeast(144)
        val chosen = cat.pickVariant(qualityMode, effectiveCap, preferLowData = lowData) ?: return
        if (loadedVariant?.url == chosen.url && player?.playerError == null) {
            return
        }
        loadedVariant = chosen
        val p = ensurePlayer()
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(NewPipeSource.USER_AGENT)
            .setConnectTimeoutMs(if (lowData) 10_000 else 8_000)
            .setReadTimeoutMs(if (lowData) 14_000 else 12_000)
            .setAllowCrossProtocolRedirects(true)
            .apply {
                if (cat.headers.isNotEmpty()) setDefaultRequestProperties(cat.headers)
            }
        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)
        val cleanUri = chosen.url.substringBefore('?')
        val mime = when {
            chosen.isHls || chosen.mimeType.contains("mpegURL", ignoreCase = true) ||
                cleanUri.endsWith(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
            chosen.mimeType.contains("mp4", ignoreCase = true) ||
                cleanUri.endsWith(".mp4", ignoreCase = true) -> MimeTypes.VIDEO_MP4
            chosen.mimeType.contains("webm", ignoreCase = true) ||
                cleanUri.endsWith(".webm", ignoreCase = true) -> MimeTypes.VIDEO_WEBM
            else -> null
        }
        val item = MediaItem.Builder()
            .setUri(Uri.parse(chosen.url))
            .setMimeType(mime)
            .build()
        val source = mediaSourceFactory.createMediaSource(item)
        seekStartedAt = SystemClock.elapsedRealtime()
        bufferStartedAt = seekStartedAt
        if (chosen.height > 0) {
            main.post { playingHeight = chosen.height }
        }
        main.post { hasFrame = false }
        val maxBitrateBps = when {
            VideoSettings.dataSaverMode && NetworkVideoPolicy.isMeteredNetwork -> 450_000
            VideoSettings.dataSaverMode -> 750_000
            else -> Int.MAX_VALUE
        }
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .clearViewportSizeConstraints()
            .setMaxVideoBitrate(maxBitrateBps)
            .setForceHighestSupportedBitrate(qualityMode != VideoQualityMode.AUTO && !VideoSettings.dataSaverMode)
            .build()
        p.setMediaSource(source, startMs.coerceAtLeast(0L))
        p.prepare()
    }

    private fun isDecoderError(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED

    private fun stepDown(): Boolean {
        val cat = catalog ?: return false
        val current = loadedVariant?.height ?: return false
        val smaller = cat.sizes.filter { it in SMALLEST_STEP_DOWN until current }.maxOrNull() ?: return false
        if (qualityMode != VideoQualityMode.AUTO && player?.playerError == null) return false
        decoderCapHeight = smaller
        val pos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        loadedVariant = null
        loadSelectedVariant(pos)
        return true
    }

    private fun syncNow(targetMs: Long, songSpeed: Float, playing: Boolean, sampledAt: Long) {
        val p = player ?: return
        if (p.playWhenReady != playing) p.playWhenReady = playing
        val duration = p.duration
        if (duration <= 0L) {
            setSpeed(p, songSpeed)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val expected = targetMs + if (playing) ((now - sampledAt) * songSpeed).toLong() else 0L
        if (expected !in 0..duration) {
            setSpeed(p, songSpeed)
            return
        }
        // Avoid cancelling an active seek/buffer burst — and proactively step down if slow data keeps stalling!
        if (p.playbackState == Player.STATE_BUFFERING) {
            if (seekStartedAt != 0L && now - seekStartedAt > SEEK_GIVE_UP_MS) {
                seekStartedAt = 0L
            }
            if (playing && VideoSettings.autoLowerOnSlowNetwork && qualityMode == VideoQualityMode.AUTO &&
                bufferStartedAt != 0L && now - bufferStartedAt > STALL_STEP_DOWN_MS &&
                now - lastStallStepAt > STALL_COOLDOWN_MS
            ) {
                lastStallStepAt = now
                bufferStartedAt = now
                stepDown()
            }
            return
        }
        val drift = p.currentPosition - expected
        if (abs(drift) > HARD_SYNC_MS) {
            val lead = if (playing) (seekLatencyMs * songSpeed).toLong().coerceIn(0L, MAX_LEAD_MS) else 0L
            seekStartedAt = now
            p.seekTo((expected + lead).coerceAtMost(duration - 1L))
            setSpeed(p, songSpeed)
            return
        }
        val nudge = if (!playing || abs(drift) < SETTLED_MS) 0f else (-drift / CATCH_UP_MS).coerceIn(-MAX_NUDGE, MAX_NUDGE)
        setSpeed(p, songSpeed * (1f + nudge))
    }

    private fun setSpeed(p: ExoPlayer, value: Float) {
        if (abs(value - speed) < 0.004f) return
        speed = value
        p.setPlaybackSpeed(value)
    }

    private fun publishStall() {
        val p = player ?: return
        val stalled = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING
        main.post { isStalled = stalled }
    }
}

private fun applyTextureCrop(view: TextureView, videoAspect: Float, cropToFill: Boolean) {
    val vw = view.width.toFloat()
    val vh = view.height.toFloat()
    if (vw <= 1f || vh <= 1f || videoAspect <= 0.1f) {
        view.setTransform(null)
        return
    }
    val viewAspect = vw / vh
    val scaleX: Float
    val scaleY: Float
    if (cropToFill) {
        if (videoAspect > viewAspect) {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        }
    } else {
        if (videoAspect > viewAspect) {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        } else {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        }
    }
    val matrix = Matrix()
    matrix.setScale(scaleX, scaleY, vw / 2f, vh / 2f)
    view.setTransform(matrix)
}

/**
 * Lightweight TextureView surface bound to [DecoupledVideoSession].
 * Moving between full-bleed portrait hero and landscape fullscreen pushes/pops the TextureView
 * on the session stack with zero video reload or audio interruption.
 * Uses a GPU Matrix transform so [cropToFill] fills edge-to-edge with zero black bars.
 */
@Composable
fun DecoupledVideoSurface(
    modifier: Modifier = Modifier,
    videoAspect: Float = 16f / 9f,
    cropToFill: Boolean = false
) {
    val textureHolder = androidx.compose.runtime.remember { arrayOfNulls<SurfaceTexture>(1) }
    val latestAspect = androidx.compose.runtime.rememberUpdatedState(videoAspect)
    val latestCrop = androidx.compose.runtime.rememberUpdatedState(cropToFill)
    DisposableEffect(Unit) {
        onDispose {
            textureHolder[0]?.let { tex -> DecoupledVideoSession.detach(tex) }
            textureHolder[0] = null
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        textureHolder[0] = surface
                        applyTextureCrop(this@apply, latestAspect.value, latestCrop.value)
                        DecoupledVideoSession.attach(surface)
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                        applyTextureCrop(this@apply, latestAspect.value, latestCrop.value)
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        if (textureHolder[0] === surface) textureHolder[0] = null
                        DecoupledVideoSession.detach(surface) {
                            runCatching { surface.release() }
                        }
                        return false // video thread owns final release after decoder detaches
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        },
        update = { view ->
            applyTextureCrop(view, videoAspect, cropToFill)
        }
    )
}
