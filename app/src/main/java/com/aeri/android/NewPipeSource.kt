package com.aeri.android

import io.github.shalva97.initNewPipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URI
import java.util.Locale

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

/**
 * Thread-safe bounded LRU header store so active streams never lose their signed
 * HTTP headers mid-playback when more than 32 URLs have been resolved.
 */
internal object PlaybackRequestHeaders {
    private const val HEADER_TTL_MS = 2 * 60 * 60 * 1000L // 2 hours
    private val headersByStreamUrl = LruTtlCache<String, Map<String, String>>(64, HEADER_TTL_MS)
    private val headersByHost = LruTtlCache<String, Map<String, String>>(16, HEADER_TTL_MS)

    fun store(streamUrl: String, headers: Map<String, String>) {
        if (streamUrl.isBlank()) return
        val host = runCatching { URI(streamUrl).host }.getOrNull()
        if (headers.isEmpty()) {
            headersByStreamUrl.remove(streamUrl)
            return
        }
        val safeHeaders = headers.toMap()
        headersByStreamUrl.put(streamUrl, safeHeaders)
        if (!host.isNullOrBlank()) {
            headersByHost.put(host, safeHeaders)
        }
    }

    fun forStream(streamUrl: String): Map<String, String> {
        headersByStreamUrl.get(streamUrl)?.let { return it }
        val host = runCatching { URI(streamUrl).host }.getOrNull()
        if (host.isNullOrBlank()) return emptyMap()
        return headersByHost.get(host).orEmpty()
    }
}

object NewPipeSource {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; rv:78.0) Gecko/20100101 Firefox/78.0"

    @Volatile
    private var initialized = false

    private val searchCache = LruTtlCache<String, List<OnlineTrack>>(
        maxEntries = 60,
        ttlMs = 10 * 60 * 1000L // 10 minutes
    )

    private val relatedCache = LruTtlCache<String, List<OnlineTrack>>(
        maxEntries = 30,
        ttlMs = 15 * 60 * 1000L // 15 minutes
    )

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
            val key = query.trim().lowercase(Locale.ROOT)
            if (key.isBlank()) return@withContext emptyList()
            searchCache.get(key)?.let { return@withContext it }
            ensureInitialized()
            val extractor = ServiceList.YouTube.getSearchExtractor(query.trim())
            extractor.fetchPage()
            val rawTracks = extractor.initialPage.items
                .filterIsInstance<StreamInfoItem>()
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
            // Balanced music-only filtering keeps genuine songs/official audio/music videos
            // while excluding Shorts, podcasts, livestreams, and overly long mixes.
            val tracks = MusicOnlyFilter.filterTracks(rawTracks, strict = false).take(30)
            if (tracks.isNotEmpty()) {
                searchCache.put(key, tracks)
            }
            tracks
        }

    /**
     * Fetch YouTube's related-stream shelf for a seed video and apply balanced
     * music-only filtering (strict mode trims podcasts, clips, shorts, and long mixes).
     * Never resolves playable stream URLs here — playback resolves lazily.
     */
    suspend fun relatedYouTubeTracks(pageUrl: String, limit: Int = QueueReducer.MAX_RECOMMENDATIONS): List<OnlineTrack> =
        withContext(Dispatchers.IO) {
            val normalizedUrl = pageUrl.trim()
            if (normalizedUrl.isBlank()) return@withContext emptyList()
            relatedCache.get(normalizedUrl)?.let { return@withContext it.take(limit) }
            ensureInitialized()
            val extractor = ServiceList.YouTube.getStreamExtractor(normalizedUrl)
            extractor.fetchPage()
            val info = StreamInfo.getInfo(extractor)
            val rawRelated = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .asSequence()
                .filter { it.url.startsWith("http") && it.url != normalizedUrl }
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
                .toList()
            val filtered = MusicOnlyFilter.filterTracks(rawRelated, strict = true)
            if (filtered.isNotEmpty()) {
                relatedCache.put(normalizedUrl, filtered)
            }
            filtered.take(limit)
        }

    suspend fun resolveTrack(pageUrl: String): ResolvedAudio =
        withContext(Dispatchers.IO) {
            ensureInitialized()
            val extractor = ServiceList.YouTube.getStreamExtractor(pageUrl)
            extractor.fetchPage()

            val info = StreamInfo.getInfo(extractor)
            val availableAudio = extractor.audioStreams
                .filter { it.content.startsWith("https://") || it.content.startsWith("http://") }

            // Prefer the creator's original audio track; accept unlabelled streams
            // only when no explicit track metadata is present.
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
                uploaderVerified = info.isUploaderVerified,
                providerName = "NewPipe"
            )
        }
}
