package com.aeri.android

import io.github.shalva97.initNewPipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URI
import java.util.Locale

data class SearchChannelItem(
    val name: String,
    val url: String,
    val thumbnailUrl: String = "",
    val subscriberText: String = "",
    val verified: Boolean = false
)

data class CategorizedSearchSuggestions(
    val queries: List<String> = emptyList(),
    val songs: List<OnlineTrack> = emptyList(),
    val channels: List<SearchChannelItem> = emptyList(),
    val topics: List<MochyMoodCategory> = emptyList()
)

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

    private val querySuggestionCache = LruTtlCache<String, List<String>>(
        maxEntries = 80,
        ttlMs = 15 * 60 * 1000L
    )

    private val categorizedCache = LruTtlCache<String, CategorizedSearchSuggestions>(
        maxEntries = 50,
        ttlMs = 10 * 60 * 1000L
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

    private fun formatSubscribers(count: Long): String = when {
        count >= 1_000_000L -> String.format(Locale.ROOT, "%.1fM subscribers", count / 1_000_000.0)
        count >= 1_000L -> String.format(Locale.ROOT, "%.1fK subscribers", count / 1_000.0)
        count > 0L -> "$count subscribers"
        else -> "Channel"
    }

    suspend fun getQuerySuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext emptyList()
        val key = clean.lowercase(Locale.ROOT)
        querySuggestionCache.get(key)?.let { return@withContext it }
        ensureInitialized()
        val list = runCatching {
            val extractor = ServiceList.YouTube.suggestionExtractor
            extractor.suggestionList(clean)
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.equals(clean, ignoreCase = true) }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .take(6)
        }.getOrDefault(emptyList())
        if (list.isNotEmpty()) querySuggestionCache.put(key, list)
        list
    }

    suspend fun searchCategorized(query: String): CategorizedSearchSuggestions =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.length < 2) return@withContext CategorizedSearchSuggestions()
            val key = clean.lowercase(Locale.ROOT)
            categorizedCache.get(key)?.let { return@withContext it }
            ensureInitialized()

            val matchingTopics = defaultMochyMoods.filter { mood ->
                mood.title.contains(key, ignoreCase = true) ||
                    mood.query.contains(key, ignoreCase = true)
            }.take(3)

            val queryCompletions = runCatching {
                ServiceList.YouTube.suggestionExtractor.suggestionList(clean)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinctBy { it.lowercase(Locale.ROOT) }
                    .take(5)
            }.getOrDefault(emptyList())

            val rawItems = runCatching {
                val extractor = ServiceList.YouTube.getSearchExtractor(clean)
                extractor.fetchPage()
                extractor.initialPage.items
            }.getOrDefault(emptyList())

            val channels = rawItems
                .filterIsInstance<ChannelInfoItem>()
                .map { ch ->
                    SearchChannelItem(
                        name = ch.name,
                        url = ch.url,
                        thumbnailUrl = bestThumbnail(ch.thumbnails),
                        subscriberText = formatSubscribers(ch.subscriberCount),
                        verified = ch.isVerified
                    )
                }
                .distinctBy { it.name.lowercase(Locale.ROOT) }
                .take(4)

            val rawTracks = rawItems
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

            val songs = MusicOnlyFilter.filterTracks(rawTracks, strict = false).take(8)
            val result = CategorizedSearchSuggestions(
                queries = queryCompletions,
                songs = songs,
                channels = channels,
                topics = matchingTopics
            )
            if (result.queries.isNotEmpty() || result.songs.isNotEmpty() || result.channels.isNotEmpty()) {
                categorizedCache.put(key, result)
            }
            result
        }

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
            // while excluding Shorts, podcasts, reactions, and non-music clutter.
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

    suspend fun resolveVideoOnlyUrl(pageUrl: String): String = withContext(Dispatchers.IO) {
        ensureInitialized()
        val extractor = ServiceList.YouTube.getStreamExtractor(pageUrl)
        extractor.fetchPage()
        val info = StreamInfo.getInfo(extractor)
        NetworkVideoPolicy.selectNewPipeVideo(info.videoStreams)?.content.orEmpty()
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
            val video = NetworkVideoPolicy.selectNewPipeVideo(info.videoStreams)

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
