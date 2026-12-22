package com.aeri.android

import io.github.shalva97.initNewPipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.AudioTrackType
import java.util.concurrent.ConcurrentHashMap

internal fun isMusicTrackResult(title: String, durationSeconds: Long): Boolean {
    if (durationSeconds <= 0L) return false
    val nonMusicContent = Regex(
        "(?i)\\b(full movie|movie trailer|official trailer|teaser|episode \\d+|web series|shorts?|gameplay|podcast|interview|news report|reaction video|tutorial|review)\\b"
    )
    return !nonMusicContent.containsMatchIn(title)
}

data class OnlineTrack(
    val title: String,
    val artist: String,
    val pageUrl: String,
    val thumbnailUrl: String = "",
    val durationSeconds: Long = 0L,
    val viewCount: Long = -1L,
    val uploadDate: String = "",
    val shortDescription: String = "",
    val uploaderUrl: String = "",
    val uploaderVerified: Boolean = false,
    val serviceId: Int = 0,
    val sourceLabel: String = "YouTube"
)

data class ResolvedAudio(
    val audioUrl: String,
    val videoUrl: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val viewCount: Long,
    val likeCount: Long,
    val uploadDate: String,
    val description: String,
    val uploaderUrl: String,
    val uploaderVerified: Boolean,
    val providerName: String = "NewPipe",
    val requestHeaders: Map<String, String> = emptyMap(),
    val audioMimeType: String = ""
)

internal object PlaybackRequestHeaders {
    private val headersByStreamUrl = ConcurrentHashMap<String, Map<String, String>>()
    private val headersByHost = ConcurrentHashMap<String, Map<String, String>>()

    fun store(streamUrl: String, headers: Map<String, String>) {
        if (streamUrl.isBlank()) return
        if (headers.isEmpty()) {
            headersByStreamUrl.remove(streamUrl)
            runCatching { java.net.URI(streamUrl).host }.getOrNull()?.let(headersByHost::remove)
            return
        }
        if (headersByStreamUrl.size >= 32) headersByStreamUrl.clear()
        val safeHeaders = headers.toMap()
        headersByStreamUrl[streamUrl] = safeHeaders
        runCatching { java.net.URI(streamUrl).host }.getOrNull()?.let { host ->
            headersByHost[host] = safeHeaders
        }
    }

    fun forStream(streamUrl: String): Map<String, String> {
        headersByStreamUrl[streamUrl]?.let { return it }
        val host = runCatching { java.net.URI(streamUrl).host }.getOrNull()
        return headersByHost[host].orEmpty()
    }
}

object NewPipeSource {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; rv:78.0) Gecko/20100101 Firefox/78.0"

    @Volatile
    private var initialized = false
    private val searchCache = ConcurrentHashMap<String, List<OnlineTrack>>()

    @Synchronized
    internal fun ensureInitialized() {
        if (!initialized) {
            initNewPipe()
            initialized = true
        }
    }

    internal fun bestThumbnail(images: List<org.schabi.newpipe.extractor.Image>): String =
        images.maxByOrNull { image ->
            image.width.toLong().coerceAtLeast(0L) * image.height.toLong().coerceAtLeast(0L)
        }?.url.orEmpty()

    suspend fun searchYouTubeMusic(query: String): List<OnlineTrack> =
        withContext(Dispatchers.IO) {
            val key = query.trim().lowercase()
            searchCache[key]?.let { return@withContext it }
            ensureInitialized()
            val extractor = ServiceList.YouTube.getSearchExtractor(query)
            extractor.fetchPage()
            val tracks = extractor.initialPage.items
                .filterIsInstance<StreamInfoItem>()
                // Auralis is an audio player: skip live streams without a track length,
                // shorts, trailers, episodes and other non-song video results.
                .filter { item -> isMusicTrackResult(item.name, item.duration) }
                .map { item ->
                    OnlineTrack(
                        title = item.name,
                        artist = item.uploaderName,
                        pageUrl = item.url,
                        thumbnailUrl = bestThumbnail(item.thumbnails),
                        durationSeconds = item.duration,
                        viewCount = item.viewCount,
                        uploadDate = item.textualUploadDate.orEmpty(),
                        shortDescription = item.shortDescription.orEmpty(),
                        uploaderUrl = item.uploaderUrl,
                        uploaderVerified = item.isUploaderVerified
                    )
                }
                .distinctBy { it.pageUrl }
                .take(30)
            if (searchCache.size > 80) searchCache.clear()
            searchCache[key] = tracks
            tracks
        }

    /**
     * Fetch YouTube's own related-stream shelf for a seed video. These are
     * server-ranked recommendations, not title-search guesses.
     */
    suspend fun relatedYouTubeTracks(pageUrl: String, limit: Int = 18): List<OnlineTrack> =
        withContext(Dispatchers.IO) {
            ensureInitialized()
            val extractor = ServiceList.YouTube.getStreamExtractor(pageUrl)
            extractor.fetchPage()
            val info = StreamInfo.getInfo(extractor)
            info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .asSequence()
                .filter { isMusicTrackResult(it.name, it.duration) && it.url.startsWith("http") }
                .map { item ->
                    OnlineTrack(
                        title = item.name,
                        artist = item.uploaderName,
                        pageUrl = item.url,
                        thumbnailUrl = bestThumbnail(item.thumbnails),
                        durationSeconds = item.duration,
                        viewCount = item.viewCount,
                        uploadDate = item.textualUploadDate.orEmpty(),
                        uploaderUrl = item.uploaderUrl,
                        uploaderVerified = item.isUploaderVerified,
                        serviceId = 0,
                        sourceLabel = "YouTube"
                    )
                }
                .distinctBy { it.pageUrl }
                .take(limit)
                .toList()
        }

    suspend fun resolveTrack(pageUrl: String): ResolvedAudio =
        withContext(Dispatchers.IO) {
            ensureInitialized()
            val extractor = ServiceList.YouTube.getStreamExtractor(pageUrl)
            extractor.fetchPage()

            val info = StreamInfo.getInfo(extractor)
            val availableAudio = extractor.audioStreams
                .filter { it.content.startsWith("https://") || it.content.startsWith("http://") }

            // Never let a higher-bitrate auto-dub replace the creator's original audio.
            // Older/single-track extractor responses may not expose track metadata, so
            // an unlabelled stream is accepted only when no explicit track metadata exists.
            val originalAudio = availableAudio
                .filter { it.audioTrackType == AudioTrackType.ORIGINAL }
            val audio = originalAudio.maxByOrNull { it.averageBitrate }
                ?: if (availableAudio.none { it.audioTrackType != null }) {
                    availableAudio.maxByOrNull { it.averageBitrate }
                } else {
                    availableAudio
                        .filter { it.audioTrackType == null }
                        .maxByOrNull { it.averageBitrate }
                }
                ?: throw IllegalStateException(
                    "The original audio track is unavailable for this video."
                )
            val video = info.videoStreams
                .filter { it.content.startsWith("https://") || it.content.startsWith("http://") }
                .maxByOrNull { it.resolution.filter(Char::isDigit).toIntOrNull() ?: 0 }

            ResolvedAudio(
                audioUrl = audio.content,
                videoUrl = video?.content.orEmpty(),
                title = info.name,
                artist = info.uploaderName,
                thumbnailUrl = bestThumbnail(info.thumbnails),
                durationSeconds = info.duration,
                viewCount = info.viewCount,
                likeCount = info.likeCount,
                uploadDate = info.textualUploadDate.orEmpty(),
                description = info.description.content,
                uploaderUrl = info.uploaderUrl,
                uploaderVerified = info.isUploaderVerified
            )
        }
}
