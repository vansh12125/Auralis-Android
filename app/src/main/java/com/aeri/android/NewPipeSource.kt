package com.aeri.android

import io.github.shalva97.initNewPipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URI
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SearchChannelItem(
    val name: String,
    val url: String,
    val thumbnailUrl: String = "",
    val subscriberText: String = "",
    val verified: Boolean = false
)

data class ChannelReleaseItem(
    val title: String,
    val subtitle: String,
    val dateText: String,
    val thumbnailUrl: String,
    val track: OnlineTrack
)

data class ChannelPageData(
    val name: String,
    val url: String,
    val avatarUrl: String,
    val bannerUrl: String,
    val subscriberText: String,
    val verified: Boolean,
    val description: String,
    val latestRelease: ChannelReleaseItem?,
    val topSongs: List<OnlineTrack>,
    val videos: List<OnlineTrack>
)

data class ResolvedVideo(
    val url: String,
    val isVideoOnly: Boolean = false,
    val mimeType: String = "",
    val audioFallbackUrl: String = ""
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
    val audioMimeType: String = "",
    val videoIsOnly: Boolean = false,
    val videoMimeType: String = ""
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

    private val channelCache = LruTtlCache<String, ChannelPageData>(
        maxEntries = 16,
        ttlMs = 15 * 60 * 1000L
    )

    private val humanDateFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun formatUploadDate(raw: String): String {
        val clean = raw.trim()
        if (clean.isBlank() || clean.equals("null", ignoreCase = true) || clean.equals("undefined", ignoreCase = true)) {
            return ""
        }
        runCatching {
            if (clean.contains('T')) {
                return OffsetDateTime.parse(clean).toLocalDate().format(humanDateFormatter)
            }
        }
        runCatching {
            if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(clean)) {
                return LocalDate.parse(clean).format(humanDateFormatter)
            }
        }
        return clean
    }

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

            val songs = MusicOnlyFilter.prioritizeMusic(rawTracks, strictOrder = false).take(12)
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
            // Prioritize songs, official audio, and music videos at the top
            // while keeping remaining non-music results available further down.
            val tracks = MusicOnlyFilter.prioritizeMusic(rawTracks, strictOrder = false).take(36)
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
            val filtered = MusicOnlyFilter.prioritizeMusic(rawRelated, strictOrder = true)
            if (filtered.isNotEmpty()) {
                relatedCache.put(normalizedUrl, filtered)
            }
            filtered.take(limit)
        }

    suspend fun fetchChannelPage(
        channelUrl: String,
        fallbackName: String,
        fallbackAvatar: String = "",
        fallbackVerified: Boolean = false
    ): ChannelPageData = withContext(Dispatchers.IO) {
        val cacheKey = channelUrl.trim().ifBlank { "name:${fallbackName.trim().lowercase(Locale.ROOT)}" }
        channelCache.get(cacheKey)?.let { return@withContext it }
        ensureInitialized()

        var resolvedUrl = channelUrl.trim()
        var resolvedAvatar = fallbackAvatar
        var resolvedName = fallbackName.trim().ifBlank { "Channel" }
        var resolvedVerified = fallbackVerified
        var resolvedSubs = ""

        // If player/search lacked a direct channel URL, locate the best matching YouTube channel.
        if (!resolvedUrl.startsWith("http")) {
            val searchItems = runCatching {
                val extractor = ServiceList.YouTube.getSearchExtractor(resolvedName)
                extractor.fetchPage()
                extractor.initialPage.items
            }.getOrDefault(emptyList())
            val found = searchItems.filterIsInstance<ChannelInfoItem>().let { list ->
                list.firstOrNull { it.name.equals(resolvedName, ignoreCase = true) }
                    ?: list.firstOrNull { it.name.contains(resolvedName, ignoreCase = true) || resolvedName.contains(it.name, ignoreCase = true) }
                    ?: list.firstOrNull()
            }
            if (found != null) {
                resolvedUrl = found.url
                if (resolvedAvatar.isBlank()) resolvedAvatar = bestThumbnail(found.thumbnails)
                if (found.name.isNotBlank()) resolvedName = found.name
                resolvedVerified = resolvedVerified || found.isVerified
                resolvedSubs = formatSubscribers(found.subscriberCount)
            }
        }

        val info = if (resolvedUrl.startsWith("http")) {
            runCatching { ChannelInfo.getInfo(ServiceList.YouTube, resolvedUrl) }.getOrNull()
        } else null

        if (info != null) {
            resolvedName = info.name.ifBlank { resolvedName }
            resolvedUrl = info.url.ifBlank { resolvedUrl }
            val infoAvatar = bestThumbnail(info.avatars)
            if (infoAvatar.isNotBlank()) resolvedAvatar = infoAvatar
            resolvedVerified = info.isVerified || resolvedVerified
            if (info.subscriberCount > 0L) {
                resolvedSubs = formatSubscribers(info.subscriberCount)
            }
        }

        val bannerUrl = info?.let { bestThumbnail(it.banners) }.orEmpty()
        val description = info?.description?.trim().orEmpty()

        val collectedTracks = mutableListOf<OnlineTrack>()
        if (info != null) {
            val preferredTabs = info.tabs.filter { handler ->
                handler.contentFilters.any { filter ->
                    filter.equals(ChannelTabs.VIDEOS, ignoreCase = true) ||
                        filter.equals(ChannelTabs.TRACKS, ignoreCase = true)
                }
            }.ifEmpty { info.tabs.take(1) }

            for (tab in preferredTabs.take(2)) {
                val items = runCatching {
                    ChannelTabInfo.getInfo(ServiceList.YouTube, tab).relatedItems
                }.getOrDefault(emptyList())
                items.filterIsInstance<StreamInfoItem>().forEach { item ->
                    if (!item.url.contains("/shorts/") && (item.duration <= 0L || item.duration >= 45L)) {
                        collectedTracks += OnlineTrack(
                            title = item.name,
                            artist = item.uploaderName.orEmpty().ifBlank { resolvedName },
                            pageUrl = item.url,
                            thumbnailUrl = bestThumbnail(item.thumbnails),
                            durationSeconds = item.duration,
                            viewCount = item.viewCount,
                            uploadDate = formatUploadDate(item.textualUploadDate.orEmpty()),
                            shortDescription = item.shortDescription.orEmpty(),
                            uploaderUrl = item.uploaderUrl.orEmpty().ifBlank { resolvedUrl },
                            uploaderVerified = item.isUploaderVerified || resolvedVerified,
                            serviceId = 0,
                            sourceLabel = "YouTube"
                        )
                    }
                }
            }
        }

        // Supplement with channel-targeted search when tabs return empty (e.g. Topic/Artist channels).
        val deduped = collectedTracks.distinctBy { it.pageUrl }.toMutableList()
        if (deduped.size < 4) {
            val searchFallback = runCatching {
                searchYouTubeMusic("$resolvedName songs")
            }.getOrDefault(emptyList())
            val matching = searchFallback.filter {
                it.artist.contains(resolvedName, ignoreCase = true) ||
                    resolvedName.contains(it.artist, ignoreCase = true)
            }
            (matching.ifEmpty { searchFallback }).forEach { track ->
                if (deduped.none { it.pageUrl == track.pageUrl }) {
                    deduped += track
                }
            }
        }

        val latestTrack = deduped.firstOrNull()
        val latestRelease = latestTrack?.let { first ->
            ChannelReleaseItem(
                title = first.title,
                subtitle = if (first.durationSeconds > 0L) {
                    val m = first.durationSeconds / 60
                    val s = first.durationSeconds % 60
                    "${if (first.viewCount >= 0L) "Release" else "Latest"} · ${m}:${s.toString().padStart(2, '0')}"
                } else {
                    "Latest release"
                },
                dateText = formatUploadDate(first.uploadDate),
                thumbnailUrl = first.thumbnailUrl,
                track = first
            )
        }

        val topSongs = deduped.sortedByDescending { it.viewCount.coerceAtLeast(0L) }.take(10)
        val videos = deduped.take(20)

        val page = ChannelPageData(
            name = resolvedName,
            url = resolvedUrl,
            avatarUrl = resolvedAvatar,
            bannerUrl = bannerUrl.ifBlank { resolvedAvatar },
            subscriberText = resolvedSubs.ifBlank { if (resolvedVerified) "Verified artist" else "Channel" },
            verified = resolvedVerified,
            description = description,
            latestRelease = latestRelease,
            topSongs = topSongs,
            videos = videos
        )
        if (page.topSongs.isNotEmpty() || page.description.isNotBlank() || page.url.isNotBlank()) {
            channelCache.put(cacheKey, page)
        }
        page
    }

    suspend fun resolveVideoStream(pageUrl: String): ResolvedVideo? = withContext(Dispatchers.IO) {
        ensureInitialized()
        val extractor = ServiceList.YouTube.getStreamExtractor(pageUrl)
        extractor.fetchPage()
        val info = StreamInfo.getInfo(extractor)

        val bestAudio = info.audioStreams
            .filter { it.content.startsWith("https://") || it.content.startsWith("http://") }
            .maxByOrNull { it.averageBitrate }
            ?.content
            .orEmpty()

        // 1) Prefer muxed MP4/H.264 stream within current network/device height cap.
        val muxed = NetworkVideoPolicy.selectNewPipeVideo(info.videoStreams)
        if (muxed != null) {
            return@withContext ResolvedVideo(
                url = muxed.content,
                isVideoOnly = false,
                mimeType = muxed.format?.mimeType.orEmpty(),
                audioFallbackUrl = bestAudio
            )
        }

        // 2) Adaptive muxed HLS playlist (smooth adaptive bitrate across networks).
        val hls = info.hlsUrl.orEmpty().trim()
        if (hls.startsWith("https://") || hls.startsWith("http://")) {
            return@withContext ResolvedVideo(
                url = hls,
                isVideoOnly = false,
                mimeType = "application/x-mpegURL",
                audioFallbackUrl = bestAudio
            )
        }

        // 3) Video-only adaptive MP4/WebM stream merged with high-bitrate audio in ExoPlayer.
        val videoOnly = NetworkVideoPolicy.selectVideoOnlyStream(info.videoOnlyStreams)
        if (videoOnly != null) {
            return@withContext ResolvedVideo(
                url = videoOnly.content,
                isVideoOnly = true,
                mimeType = videoOnly.format?.mimeType.orEmpty(),
                audioFallbackUrl = bestAudio
            )
        }
        null
    }

    suspend fun resolveVideoOnlyUrl(pageUrl: String): String =
        resolveVideoStream(pageUrl)?.url.orEmpty()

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
            val muxedVideo = NetworkVideoPolicy.selectNewPipeVideo(info.videoStreams)
            val hlsUrl = info.hlsUrl.orEmpty().takeIf { it.startsWith("http") }.orEmpty()
            val videoOnly = if (muxedVideo == null && hlsUrl.isBlank()) {
                NetworkVideoPolicy.selectVideoOnlyStream(info.videoOnlyStreams)
            } else null
            val chosenVideoUrl = muxedVideo?.content ?: hlsUrl.ifBlank { videoOnly?.content.orEmpty() }
            val chosenVideoIsOnly = muxedVideo == null && hlsUrl.isBlank() && videoOnly != null
            val chosenVideoMime = when {
                muxedVideo != null -> muxedVideo.format?.mimeType.orEmpty()
                hlsUrl.isNotBlank() -> "application/x-mpegURL"
                videoOnly != null -> videoOnly.format?.mimeType.orEmpty()
                else -> ""
            }
            val rawDate = info.textualUploadDate?.takeIf { it.isNotBlank() }
                ?: runCatching { info.uploadDate?.offsetDateTime()?.toLocalDate()?.toString() }.getOrNull().orEmpty()

            ResolvedAudio(
                audioUrl = audio.content,
                videoUrl = chosenVideoUrl,
                title = info.name,
                artist = info.uploaderName,
                thumbnailUrl = bestThumbnail(info.thumbnails),
                durationSeconds = info.duration,
                viewCount = info.viewCount,
                likeCount = info.likeCount,
                uploadDate = formatUploadDate(rawDate),
                description = info.description.content,
                uploaderUrl = info.uploaderUrl,
                uploaderVerified = info.isUploaderVerified,
                providerName = "NewPipe",
                videoIsOnly = chosenVideoIsOnly,
                videoMimeType = chosenVideoMime
            )
        }
}
