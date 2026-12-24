package com.aeri.android

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * Persisted user preferences for video quality, low-data optimization, and Data Saver mode.
 * Exposed as Compose state so Settings and the video engine react instantaneously.
 */
@Stable
object VideoSettings {
    private const val PREFS_NAME = "aeri_player"
    private const val KEY_DATA_SAVER = "video_data_saver"
    private const val KEY_CELLULAR_MAX = "video_cellular_max_height"
    private const val KEY_WIFI_MAX = "video_wifi_max_height"
    private const val KEY_PREFER_LOW_DATA_CODEC = "video_prefer_low_data_codec"
    private const val KEY_AUTO_LOWER = "video_auto_lower_slow_net"
    private const val KEY_LOW_DATA_BUFFER = "video_low_data_buffer"
    private const val KEY_PAUSE_OFFSCREEN = "video_pause_offscreen"

    @Volatile
    private var loaded = false

    var dataSaverMode by mutableStateOf(false)
        private set

    var cellularMaxHeight by mutableIntStateOf(480)
        private set

    var wifiMaxHeight by mutableIntStateOf(720)
        private set

    var preferLowDataCodec by mutableStateOf(false)
        private set

    var autoLowerOnSlowNetwork by mutableStateOf(true)
        private set

    var lowDataBufferMode by mutableStateOf(false)
        private set

    var pauseOffscreenVideo by mutableStateOf(true)
        private set

    val effectiveLowDataCodec: Boolean
        get() = dataSaverMode || preferLowDataCodec

    val effectiveLowDataBuffer: Boolean
        get() = dataSaverMode || lowDataBufferMode

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            dataSaverMode = p.getBoolean(KEY_DATA_SAVER, false)
            cellularMaxHeight = p.getInt(KEY_CELLULAR_MAX, 480).coerceIn(144, 1080)
            wifiMaxHeight = p.getInt(KEY_WIFI_MAX, 720).coerceIn(240, 1080)
            preferLowDataCodec = p.getBoolean(KEY_PREFER_LOW_DATA_CODEC, false)
            autoLowerOnSlowNetwork = p.getBoolean(KEY_AUTO_LOWER, true)
            lowDataBufferMode = p.getBoolean(KEY_LOW_DATA_BUFFER, false)
            pauseOffscreenVideo = p.getBoolean(KEY_PAUSE_OFFSCREEN, true)
            loaded = true
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun setDataSaver(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        dataSaverMode = enabled
        prefs(context).edit().putBoolean(KEY_DATA_SAVER, enabled).apply()
    }

    fun setCellularCap(context: Context, height: Int) {
        ensureLoaded(context)
        val clamped = height.coerceIn(144, 1080)
        cellularMaxHeight = clamped
        prefs(context).edit().putInt(KEY_CELLULAR_MAX, clamped).apply()
    }

    fun setWifiCap(context: Context, height: Int) {
        ensureLoaded(context)
        val clamped = height.coerceIn(240, 1080)
        wifiMaxHeight = clamped
        prefs(context).edit().putInt(KEY_WIFI_MAX, clamped).apply()
    }

    fun setPreferLowDataCodecMode(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        preferLowDataCodec = enabled
        prefs(context).edit().putBoolean(KEY_PREFER_LOW_DATA_CODEC, enabled).apply()
    }

    fun setAutoLowerSlowNetwork(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        autoLowerOnSlowNetwork = enabled
        prefs(context).edit().putBoolean(KEY_AUTO_LOWER, enabled).apply()
    }

    fun setLowDataBuffer(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        lowDataBufferMode = enabled
        prefs(context).edit().putBoolean(KEY_LOW_DATA_BUFFER, enabled).apply()
    }

    fun setPauseOffscreen(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        pauseOffscreenVideo = enabled
        prefs(context).edit().putBoolean(KEY_PAUSE_OFFSCREEN, enabled).apply()
    }

    fun summary(defaultMode: VideoQualityMode): String = when {
        dataSaverMode -> "Data Saver · Low data video"
        defaultMode != VideoQualityMode.AUTO -> "Default ${defaultMode.label} · Mobile max ${cellularMaxHeight}p"
        else -> "Auto · Mobile ${cellularMaxHeight}p · Wi-Fi ${wifiMaxHeight}p"
    }
}

/**
 * Chooses an optimal video resolution & bitrate cap based on the user's
 * current network condition (Wi-Fi vs cellular/metered vs link bandwidth vs Data Saver),
 * user video preferences, and device memory class.
 */
object NetworkVideoPolicy {
    @Volatile
    var maxHeightPx: Int = 480
        private set

    @Volatile
    var qualityLabel: String = "480p"
        private set

    @Volatile
    var isLowRamOrLite: Boolean = false
        private set

    @Volatile
    var isMeteredNetwork: Boolean = false
        private set

    @Volatile
    var isDataSaverActive: Boolean = false
        private set

    @Volatile
    var estimatedDownKbps: Int = 0
        private set

    @Volatile
    var connectionSummary: String = "Standard"
        private set

    fun refresh(context: Context, liteModeOverride: Boolean = false): Int {
        val appContext = context.applicationContext
        VideoSettings.ensureLoaded(appContext)

        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val heapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        val lowRam = am?.isLowRamDevice == true || heapMb <= 192L || liteModeOverride
        isLowRamOrLite = lowRam

        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val osDataSaver = runCatching {
            cm?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }.getOrDefault(false)
        val saver = osDataSaver || VideoSettings.dataSaverMode
        isDataSaverActive = saver

        val caps = runCatching {
            cm?.let { manager -> manager.activeNetwork?.let(manager::getNetworkCapabilities) }
        }.getOrNull()
        val isWifiOrUnmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true ||
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        val metered = runCatching { cm?.isActiveNetworkMetered == true }.getOrDefault(false) ||
            (!isWifiOrUnmetered && caps != null)
        isMeteredNetwork = metered

        val downKbps = runCatching { caps?.linkDownstreamBandwidthKbps ?: 0 }.getOrDefault(0)
        estimatedDownKbps = downKbps

        // Bandwidth-based cap so slow 2G/3G/congested connections drop down proactively.
        val bandwidthCap = when {
            downKbps <= 0 -> 1080
            downKbps < 700 -> 144
            downKbps < 1_500 -> 240
            downKbps < 3_000 -> 360
            downKbps < 6_000 -> 480
            downKbps < 12_000 -> 720
            else -> 1080
        }

        val networkUserCap = if (metered) VideoSettings.cellularMaxHeight else VideoSettings.wifiMaxHeight
        val baseCap = when {
            saver && metered -> minOf(240, networkUserCap)
            saver -> minOf(360, networkUserCap)
            lowRam -> minOf(360, networkUserCap)
            else -> networkUserCap
        }
        val target = minOf(baseCap, bandwidthCap).coerceIn(144, 1080)

        connectionSummary = when {
            VideoSettings.dataSaverMode && metered -> "Mobile · Data Saver"
            VideoSettings.dataSaverMode -> "Wi-Fi · Data Saver"
            osDataSaver -> "OS Data Saver"
            caps == null -> "Offline"
            downKbps in 1..1_499 -> if (metered) "Mobile · Slow data" else "Wi-Fi · Slow speed"
            metered -> "Mobile data"
            else -> "Wi-Fi / Unmetered"
        }

        maxHeightPx = target
        qualityLabel = "${target}p"
        return target
    }

    /**
     * Picks the best muxed NewPipe [VideoStream] within [maxHeight].
     * Prefers compact/lower-bitrate streams when Data Saver is active.
     */
    fun selectNewPipeVideo(
        streams: List<VideoStream>,
        maxHeight: Int = maxHeightPx
    ): VideoStream? {
        val playable = streams.filter { stream ->
            val url = stream.content
            !stream.isVideoOnly && (url.startsWith("https://") || url.startsWith("http://"))
        }
        if (playable.isEmpty()) return null

        val lowData = VideoSettings.effectiveLowDataCodec
        fun heightOf(stream: VideoStream): Int =
            stream.resolution.filter(Char::isDigit).toIntOrNull() ?: 0

        fun isMp4(stream: VideoStream): Boolean {
            val fmt = stream.format?.suffix.orEmpty()
            val mime = stream.format?.mimeType.orEmpty()
            return fmt.equals("mp4", ignoreCase = true) || mime.contains("mp4", ignoreCase = true)
        }

        fun isCompact(stream: VideoStream): Boolean {
            val fmt = stream.format?.suffix.orEmpty()
            val mime = stream.format?.mimeType.orEmpty()
            return fmt.equals("webm", ignoreCase = true) ||
                mime.contains("webm", ignoreCase = true) ||
                mime.contains("vp9", ignoreCase = true) ||
                mime.contains("av01", ignoreCase = true)
        }

        val fitting = playable.filter { heightOf(it) in 1..maxHeight }
        val pool = if (fitting.isNotEmpty()) fitting else playable

        return if (fitting.isNotEmpty()) {
            if (lowData) {
                pool.sortedWith(
                    compareByDescending<VideoStream> { heightOf(it) }
                        .thenByDescending { isCompact(it) }
                        .thenBy { it.bitrate.takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
                        .thenByDescending { it.fps <= 30 }
                ).firstOrNull()
            } else {
                pool.sortedWith(
                    compareByDescending<VideoStream> { isMp4(it) }
                        .thenByDescending { heightOf(it) }
                        .thenByDescending { it.fps <= 30 }
                        .thenByDescending { it.fps }
                ).firstOrNull()
            }
        } else {
            pool.sortedWith(
                compareBy<VideoStream> { heightOf(it).takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
                    .thenByDescending { if (lowData) isCompact(it) else isMp4(it) }
            ).firstOrNull()
        }
    }

    /**
     * Picks the best muxed Piped JSON video stream within [maxHeight].
     */
    fun selectPipedVideoUrl(
        candidates: List<org.json.JSONObject>,
        maxHeight: Int = maxHeightPx
    ): String {
        val playable = candidates.filter { obj ->
            val url = obj.optString("url")
            val videoOnly = obj.optBoolean("videoOnly", false)
            !videoOnly && (url.startsWith("https://") || url.startsWith("http://"))
        }
        if (playable.isEmpty()) return ""

        val lowData = VideoSettings.effectiveLowDataCodec
        fun isMp4(obj: org.json.JSONObject): Boolean {
            val mime = obj.optString("mimeType")
            val format = obj.optString("format")
            return mime.contains("mp4", ignoreCase = true) || format.equals("MPEG_4", ignoreCase = true)
        }

        fun isCompact(obj: org.json.JSONObject): Boolean {
            val mime = obj.optString("mimeType")
            val format = obj.optString("format")
            return mime.contains("webm", ignoreCase = true) ||
                mime.contains("vp9", ignoreCase = true) ||
                mime.contains("av01", ignoreCase = true) ||
                format.equals("WEBM", ignoreCase = true)
        }

        val fitting = playable.filter { it.optInt("height", 0) in 1..maxHeight }
        val best = if (fitting.isNotEmpty()) {
            fitting.sortedWith(
                if (lowData) {
                    compareByDescending<org.json.JSONObject> { it.optInt("height", 0) }
                        .thenByDescending { isCompact(it) }
                        .thenBy { it.optInt("bitrate", 0).takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
                } else {
                    compareByDescending<org.json.JSONObject> { isMp4(it) }
                        .thenByDescending { it.optInt("height", 0) }
                }
            ).firstOrNull()
        } else {
            playable.sortedWith(
                compareBy<org.json.JSONObject> { it.optInt("height", 0).takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
                    .thenByDescending { if (lowData) isCompact(it) else isMp4(it) }
            ).firstOrNull()
        }
        return best?.optString("url").orEmpty()
    }

    /**
     * Picks the best video-only NewPipe [VideoStream] within [maxHeight].
     */
    fun selectVideoOnlyStream(
        streams: List<VideoStream>,
        maxHeight: Int = maxHeightPx
    ): VideoStream? {
        val playable = streams.filter { stream ->
            val url = stream.content
            url.startsWith("https://") || url.startsWith("http://")
        }
        if (playable.isEmpty()) return null

        val lowData = VideoSettings.effectiveLowDataCodec
        fun heightOf(stream: VideoStream): Int =
            stream.resolution.filter(Char::isDigit).toIntOrNull() ?: 0

        fun isMp4(stream: VideoStream): Boolean {
            val fmt = stream.format?.suffix.orEmpty()
            val mime = stream.format?.mimeType.orEmpty()
            return fmt.equals("mp4", ignoreCase = true) || mime.contains("mp4", ignoreCase = true)
        }

        fun isCompact(stream: VideoStream): Boolean {
            val fmt = stream.format?.suffix.orEmpty()
            val mime = stream.format?.mimeType.orEmpty()
            return fmt.equals("webm", ignoreCase = true) ||
                mime.contains("webm", ignoreCase = true) ||
                mime.contains("vp9", ignoreCase = true) ||
                mime.contains("av01", ignoreCase = true)
        }

        val fitting = playable.filter { heightOf(it) in 1..maxHeight }
        return if (fitting.isNotEmpty()) {
            fitting.sortedWith(
                if (lowData) {
                    compareByDescending<VideoStream> { heightOf(it) }
                        .thenByDescending { isCompact(it) }
                        .thenBy { it.bitrate.takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
                        .thenByDescending { it.fps <= 30 }
                } else {
                    compareByDescending<VideoStream> { isMp4(it) }
                        .thenByDescending { heightOf(it) }
                        .thenByDescending { it.fps <= 30 }
                        .thenByDescending { it.fps }
                }
            ).firstOrNull()
        } else {
            playable.sortedWith(
                compareBy<VideoStream> { heightOf(it).takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
                    .thenByDescending { if (lowData) isCompact(it) else isMp4(it) }
            ).firstOrNull()
        }
    }

    /**
     * Picks the best Piped JSON video stream (muxed preferred, videoOnly fallback) within [maxHeight].
     */
    fun selectPipedVideoCandidate(
        candidates: List<org.json.JSONObject>,
        maxHeight: Int = maxHeightPx
    ): Triple<String, Boolean, String>? {
        val playable = candidates.filter { obj ->
            val url = obj.optString("url")
            url.startsWith("https://") || url.startsWith("http://")
        }
        if (playable.isEmpty()) return null

        val lowData = VideoSettings.effectiveLowDataCodec
        fun isMp4(obj: org.json.JSONObject): Boolean {
            val mime = obj.optString("mimeType")
            val format = obj.optString("format")
            return mime.contains("mp4", ignoreCase = true) || format.equals("MPEG_4", ignoreCase = true)
        }

        fun isCompact(obj: org.json.JSONObject): Boolean {
            val mime = obj.optString("mimeType")
            val format = obj.optString("format")
            return mime.contains("webm", ignoreCase = true) ||
                mime.contains("vp9", ignoreCase = true) ||
                mime.contains("av01", ignoreCase = true) ||
                format.equals("WEBM", ignoreCase = true)
        }

        fun pickFrom(pool: List<org.json.JSONObject>): org.json.JSONObject? {
            if (pool.isEmpty()) return null
            val fitting = pool.filter { it.optInt("height", 0) in 1..maxHeight }
            return if (fitting.isNotEmpty()) {
                fitting.sortedWith(
                    if (lowData) {
                        compareByDescending<org.json.JSONObject> { it.optInt("height", 0) }
                            .thenByDescending { isCompact(it) }
                            .thenBy { it.optInt("bitrate", 0).takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
                    } else {
                        compareByDescending<org.json.JSONObject> { isMp4(it) }
                            .thenByDescending { it.optInt("height", 0) }
                    }
                ).firstOrNull()
            } else {
                pool.sortedWith(
                    compareBy<org.json.JSONObject> { it.optInt("height", 0).takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
                        .thenByDescending { if (lowData) isCompact(it) else isMp4(it) }
                ).firstOrNull()
            }
        }

        val muxed = playable.filter { !it.optBoolean("videoOnly", false) }
        val videoOnly = playable.filter { it.optBoolean("videoOnly", false) }
        val best = pickFrom(muxed) ?: pickFrom(videoOnly) ?: return null
        return Triple(
            best.optString("url"),
            best.optBoolean("videoOnly", false),
            best.optString("mimeType")
        )
    }
}
