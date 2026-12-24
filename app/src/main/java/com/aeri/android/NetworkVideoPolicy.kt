package com.aeri.android

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * Chooses an optimal muxed (audio+video) stream resolution based on the user's
 * current network condition (Wi-Fi vs cellular/metered vs Data Saver) and device
 * memory class, keeping video playback smooth and low-latency everywhere.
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

    fun refresh(context: Context, liteModeOverride: Boolean = false): Int {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val heapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        val lowRam = am?.isLowRamDevice == true || heapMb <= 192L || liteModeOverride
        isLowRamOrLite = lowRam

        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val dataSaver = runCatching {
            cm?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }.getOrDefault(false)

        val caps = runCatching {
            cm?.let { manager -> manager.activeNetwork?.let(manager::getNetworkCapabilities) }
        }.getOrNull()
        val isWifiOrUnmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true ||
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        val metered = runCatching { cm?.isActiveNetworkMetered == true }.getOrDefault(false) ||
            (!isWifiOrUnmetered && caps != null)
        isMeteredNetwork = metered

        val target = when {
            lowRam || dataSaver -> 360
            metered -> 480
            else -> 720
        }
        maxHeightPx = target
        qualityLabel = "${target}p"
        return target
    }

    /**
     * Picks the best muxed NewPipe [VideoStream] within [maxHeight] while strongly
     * preferring MP4/H.264 for universal hardware-accelerated decoding.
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

        fun heightOf(stream: VideoStream): Int =
            stream.resolution.filter(Char::isDigit).toIntOrNull() ?: 0

        fun isMp4(stream: VideoStream): Boolean {
            val fmt = stream.format?.suffix.orEmpty()
            val mime = stream.format?.mimeType.orEmpty()
            return fmt.equals("mp4", ignoreCase = true) || mime.contains("mp4", ignoreCase = true)
        }

        // Prefer muxed streams <= target height; if none exist, pick the lowest available.
        val fitting = playable.filter { heightOf(it) in 1..maxHeight }
        val pool = if (fitting.isNotEmpty()) fitting else playable

        return if (fitting.isNotEmpty()) {
            pool.sortedWith(
                compareByDescending<VideoStream> { isMp4(it) }
                    .thenByDescending { heightOf(it) }
                    .thenByDescending { it.fps }
            ).firstOrNull()
        } else {
            pool.sortedWith(
                compareBy<VideoStream> { heightOf(it).takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
                    .thenByDescending { isMp4(it) }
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

        fun isMp4(obj: org.json.JSONObject): Boolean {
            val mime = obj.optString("mimeType")
            val format = obj.optString("format")
            return mime.contains("mp4", ignoreCase = true) || format.equals("MPEG_4", ignoreCase = true)
        }

        val fitting = playable.filter { it.optInt("height", 0) in 1..maxHeight }
        val best = if (fitting.isNotEmpty()) {
            fitting.sortedWith(
                compareByDescending<org.json.JSONObject> { isMp4(it) }
                    .thenByDescending { it.optInt("height", 0) }
            ).firstOrNull()
        } else {
            playable.sortedWith(
                compareBy<org.json.JSONObject> { it.optInt("height", 0).takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
                    .thenByDescending { isMp4(it) }
            ).firstOrNull()
        }
        return best?.optString("url").orEmpty()
    }

    /**
     * Picks the best video-only NewPipe [VideoStream] within [maxHeight] so MusicService
     * can merge it seamlessly with the track's high-bitrate audio via MergingMediaSource.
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

        fun heightOf(stream: VideoStream): Int =
            stream.resolution.filter(Char::isDigit).toIntOrNull() ?: 0

        fun isMp4(stream: VideoStream): Boolean {
            val fmt = stream.format?.suffix.orEmpty()
            val mime = stream.format?.mimeType.orEmpty()
            return fmt.equals("mp4", ignoreCase = true) || mime.contains("mp4", ignoreCase = true)
        }

        val fitting = playable.filter { heightOf(it) in 1..maxHeight }
        return if (fitting.isNotEmpty()) {
            fitting.sortedWith(
                compareByDescending<VideoStream> { isMp4(it) }
                    .thenByDescending { heightOf(it) }
                    .thenByDescending { it.fps }
            ).firstOrNull()
        } else {
            playable.sortedWith(
                compareBy<VideoStream> { heightOf(it).takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
                    .thenByDescending { isMp4(it) }
            ).firstOrNull()
        }
    }

    /**
     * Picks the best Piped JSON video stream (muxed preferred, videoOnly fallback) within [maxHeight].
     * Returns (url, isVideoOnly, mimeType) or null if none are playable.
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

        fun isMp4(obj: org.json.JSONObject): Boolean {
            val mime = obj.optString("mimeType")
            val format = obj.optString("format")
            return mime.contains("mp4", ignoreCase = true) || format.equals("MPEG_4", ignoreCase = true)
        }

        fun pickFrom(pool: List<org.json.JSONObject>): org.json.JSONObject? {
            if (pool.isEmpty()) return null
            val fitting = pool.filter { it.optInt("height", 0) in 1..maxHeight }
            return if (fitting.isNotEmpty()) {
                fitting.sortedWith(
                    compareByDescending<org.json.JSONObject> { isMp4(it) }
                        .thenByDescending { it.optInt("height", 0) }
                ).firstOrNull()
            } else {
                pool.sortedWith(
                    compareBy<org.json.JSONObject> { it.optInt("height", 0).takeIf { h -> h > 0 } ?: Int.MAX_VALUE }
                        .thenByDescending { isMp4(it) }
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
