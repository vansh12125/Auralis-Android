package com.aeri.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Common contract for every online source. The UI and Media3 player do not know
 * which service or extractor produced a result.
 */
interface MusicProvider {
    val id: String
    val serviceId: Int
    suspend fun search(query: String): List<OnlineTrack>
    suspend fun resolve(pageUrl: String): ResolvedAudio
}

private object NewPipeYouTubeProvider : MusicProvider {
    override val id = "newpipe-youtube"
    override val serviceId = 0

    override suspend fun search(query: String) = NewPipeSource.searchYouTubeMusic(query)

    override suspend fun resolve(pageUrl: String) = NewPipeSource.resolveTrack(pageUrl)
}

/**
 * Reuses NewPipe's generic service API for catalogues which are not YouTube.
 * SoundCloud and Bandcamp therefore get their own service IDs and stream URLs,
 * while sharing the same normalized track/player model.
 */
private class NewPipeCatalogProvider(
    override val id: String,
    override val serviceId: Int,
    private val displayName: String,
    private val service: StreamingService
) : MusicProvider {
    override suspend fun search(query: String): List<OnlineTrack> = withContext(Dispatchers.IO) {
        NewPipeSource.ensureInitialized()
        val extractor = service.getSearchExtractor(query)
        extractor.fetchPage()
        val tracks = extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .map { item ->
                OnlineTrack(
                    title = item.name,
                    artist = item.uploaderName,
                    pageUrl = item.url,
                    thumbnailUrl = NewPipeSource.bestThumbnail(item.thumbnails),
                    durationSeconds = item.duration,
                    viewCount = item.viewCount,
                    uploadDate = item.textualUploadDate.orEmpty(),
                    shortDescription = item.shortDescription.orEmpty(),
                    uploaderUrl = item.uploaderUrl,
                    uploaderVerified = item.isUploaderVerified,
                    serviceId = serviceId,
                    sourceLabel = displayName
                )
            }
            .distinctBy { it.pageUrl }
        MusicOnlyFilter.prioritizeMusic(tracks, strictOrder = false).take(24)
    }

    override suspend fun resolve(pageUrl: String): ResolvedAudio = withContext(Dispatchers.IO) {
        NewPipeSource.ensureInitialized()
        val extractor = service.getStreamExtractor(pageUrl)
        extractor.fetchPage()
        val info = StreamInfo.getInfo(extractor)
        val audio = info.audioStreams
            .filter { it.content.startsWith("https://") || it.content.startsWith("http://") }
            .maxByOrNull { it.averageBitrate }
            ?: throw IllegalStateException("$displayName does not provide a playable audio stream.")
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
        val formattedDate = info.textualUploadDate?.takeIf { it.isNotBlank() }
            ?: runCatching { info.uploadDate?.offsetDateTime()?.toLocalDate()?.toString() }.getOrNull().orEmpty()

        ResolvedAudio(
            audioUrl = audio.content,
            videoUrl = chosenVideoUrl,
            title = info.name,
            artist = info.uploaderName,
            thumbnailUrl = NewPipeSource.bestThumbnail(info.thumbnails),
            durationSeconds = info.duration,
            viewCount = info.viewCount,
            likeCount = info.likeCount,
            uploadDate = NewPipeSource.formatUploadDate(formattedDate),
            description = info.description.content,
            uploaderUrl = info.uploaderUrl,
            uploaderVerified = info.isUploaderVerified,
            providerName = displayName,
            videoIsOnly = chosenVideoIsOnly,
            videoMimeType = chosenVideoMime
        )
    }
}

/**
 * Piped is a remote YouTube extraction backend. A small set of public instances
 * is tried with tight timeouts, per-instance failure cooldowns, and a strict
 * max-attempt budget so slow networks never stall waiting on dead instances.
 */
internal object PipedMusicProvider : MusicProvider {
    override val id = "piped"
    override val serviceId = 0

    private val fallbackInstances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi.nosebs.ru",
        "https://pipedapi-libre.kavin.rocks",
        "https://piped-api.privacy.com.de",
        "https://pipedapi.adminforge.de",
        "https://api.piped.yt",
        "https://pipedapi.drgns.space",
        "https://pipedapi.owo.si",
        "https://pipedapi.ducks.party",
        "https://piped-api.codespace.cz",
        "https://pipedapi.reallyaweso.me",
        "https://api.piped.private.coffee",
        "https://pipedapi.darkness.services",
        "https://pipedapi.orangenet.cc"
    )

    private const val INSTANCE_DIRECTORY = "https://piped-instances.kavin.rocks/"
    private const val INSTANCE_CACHE_MS = 30 * 60 * 1000L
    private const val INSTANCE_COOLDOWN_MS = 3 * 60 * 1000L
    private const val MAX_INSTANCES_PER_CALL = 5
    private const val CONNECT_TIMEOUT_MS = 3_000
    private const val READ_TIMEOUT_MS = 5_000

    @Volatile
    private var preferredInstance: String? = null
    @Volatile
    private var cachedInstances: List<String> = emptyList()
    @Volatile
    private var instancesFetchedAt: Long = 0L

    private val failedInstanceCooldown = LruTtlCache<String, Boolean>(
        maxEntries = 32,
        ttlMs = INSTANCE_COOLDOWN_MS
    )

    private fun requestJson(base: String, path: String): JSONObject {
        val connection = (URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Auralis-Android")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IllegalStateException("HTTP $status from $base")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun discoverInstances(): List<String> {
        val now = System.currentTimeMillis()
        if (cachedInstances.isNotEmpty() && now - instancesFetchedAt < INSTANCE_CACHE_MS) {
            return cachedInstances
        }

        val discovered = runCatching {
            val connection = (URL(INSTANCE_DIRECTORY).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2_500
                readTimeout = 3_500
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Auralis-Android")
            }
            try {
                val status = connection.responseCode
                if (status !in 200..299) throw IllegalStateException("Instance directory HTTP $status")
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val array = JSONArray(body)
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val api = item.optString("api_url").trim().trimEnd('/')
                        if (api.startsWith("https://")) add(api)
                    }
                }
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(emptyList())

        val combined = (discovered + fallbackInstances).distinct()
        if (combined.isNotEmpty()) {
            cachedInstances = combined
            instancesFetchedAt = now
        }
        return combined
    }

    private suspend fun <T> withInstance(block: (String) -> T): T = withContext(Dispatchers.IO) {
        val discovered = discoverInstances()
        val healthy = discovered.filter { failedInstanceCooldown.get(it) == null }
        val pool = healthy.ifEmpty {
            failedInstanceCooldown.clear()
            discovered
        }
        val ordered = buildList {
            preferredInstance?.takeIf { it in pool }?.let { add(it) }
            pool.filterNot { it == preferredInstance }.forEach { add(it) }
        }.take(MAX_INSTANCES_PER_CALL)

        var lastError: Exception? = null
        val failures = mutableListOf<String>()
        for (base in ordered) {
            try {
                val result = block(base)
                preferredInstance = base
                failedInstanceCooldown.remove(base)
                return@withContext result
            } catch (error: Exception) {
                lastError = error
                failedInstanceCooldown.put(base, true)
                failures += "${base.removePrefix("https://")}: ${error.message ?: error.javaClass.simpleName}"
            }
        }
        val detail = failures.takeLast(3).joinToString("; ")
        throw IllegalStateException(
            "No Piped instance responded (${ordered.size} tried). Last errors: $detail",
            lastError
        )
    }

    override suspend fun search(query: String): List<OnlineTrack> = withInstance { base ->
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val response = requestJson(base, "/search?q=$encoded&filter=music_songs")
        val items = response.optJSONArray("items") ?: JSONArray()
        val tracks = buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                if (item.optString("type") != "stream") continue
                val videoId = extractVideoId(item.optString("url"))
                if (videoId.isBlank()) continue
                add(
                    OnlineTrack(
                        title = item.optString("title"),
                        artist = item.optString("uploaderName"),
                        pageUrl = "https://www.youtube.com/watch?v=$videoId",
                        thumbnailUrl = item.optString("thumbnail"),
                        durationSeconds = item.optLong("duration"),
                        viewCount = item.optLong("views", -1L),
                        uploadDate = item.optString("uploadedDate"),
                        shortDescription = item.optString("shortDescription"),
                        uploaderUrl = item.optString("uploaderUrl").let {
                            if (it.startsWith("http")) it else "https://www.youtube.com$it"
                        },
                        uploaderVerified = item.optBoolean("uploaderVerified"),
                        serviceId = 0,
                        sourceLabel = "YouTube"
                    )
                )
            }
        }.distinctBy { it.pageUrl }
        MusicOnlyFilter.prioritizeMusic(tracks, strictOrder = false).take(30)
    }

    override suspend fun resolve(pageUrl: String): ResolvedAudio = withInstance { base ->
        val videoId = extractVideoId(pageUrl)
        require(videoId.isNotBlank()) { "This is not a supported YouTube video URL." }
        val info = requestJson(base, "/streams/$videoId")
        val streams = info.optJSONArray("audioStreams") ?: JSONArray()
        val available = buildList {
            for (index in 0 until streams.length()) {
                val stream = streams.optJSONObject(index) ?: continue
                val url = stream.optString("url")
                if (url.startsWith("https://") || url.startsWith("http://")) add(stream)
            }
        }
        val original = available.filter {
            it.optString("audioTrackType").equals("ORIGINAL", ignoreCase = true)
        }
        val hasTrackMetadata = available.any {
            it.has("audioTrackType") && !it.isNull("audioTrackType") &&
                it.optString("audioTrackType").isNotBlank()
        }
        val selectedAudio = (original.ifEmpty {
            if (hasTrackMetadata) available.filter {
                !it.has("audioTrackType") || it.isNull("audioTrackType") ||
                    it.optString("audioTrackType").isBlank()
            } else available
        }).maxByOrNull { it.optLong("bitrate") }
            ?: throw IllegalStateException("Piped could not find the original audio track.")

        val videoStreams = info.optJSONArray("videoStreams") ?: JSONArray()
        val videoObjects = (0 until videoStreams.length()).mapNotNull { videoStreams.optJSONObject(it) }
        val pipedVideo = NetworkVideoPolicy.selectPipedVideoCandidate(videoObjects)
        val pipedHls = info.optString("hls").takeIf { it.startsWith("http") }.orEmpty()
        val resolvedVideoUrl = when {
            pipedVideo != null && !pipedVideo.second -> pipedVideo.first
            pipedHls.isNotBlank() -> pipedHls
            pipedVideo != null -> pipedVideo.first
            else -> ""
        }
        val resolvedVideoIsOnly = pipedVideo != null && pipedVideo.second && pipedHls.isBlank()
        val resolvedVideoMime = when {
            pipedVideo != null && !pipedVideo.second -> pipedVideo.third
            pipedHls.isNotBlank() -> "application/x-mpegURL"
            pipedVideo != null -> pipedVideo.third
            else -> ""
        }
        val rawDate = info.optString("uploadDate").ifBlank { info.optString("uploadedDate") }

        ResolvedAudio(
            audioUrl = selectedAudio.optString("url"),
            videoUrl = resolvedVideoUrl,
            title = info.optString("title"),
            artist = info.optString("uploader"),
            thumbnailUrl = info.optString("thumbnailUrl"),
            durationSeconds = info.optLong("duration"),
            viewCount = info.optLong("views", -1L),
            likeCount = info.optLong("likes", -1L),
            uploadDate = NewPipeSource.formatUploadDate(rawDate),
            description = info.optString("description"),
            uploaderUrl = info.optString("uploaderUrl").let {
                when {
                    it.isBlank() -> ""
                    it.startsWith("http") -> it
                    else -> "https://www.youtube.com$it"
                }
            },
            uploaderVerified = info.optBoolean("uploaderVerified"),
            providerName = "Piped",
            videoIsOnly = resolvedVideoIsOnly,
            videoMimeType = resolvedVideoMime
        )
    }

    suspend fun resolveVideo(pageUrl: String): ResolvedVideo? = withInstance { base ->
        val videoId = extractVideoId(pageUrl)
        if (videoId.isBlank()) return@withInstance null
        val info = requestJson(base, "/streams/$videoId")
        val streams = info.optJSONArray("audioStreams") ?: JSONArray()
        val bestAudio = (0 until streams.length())
            .mapNotNull { streams.optJSONObject(it) }
            .filter { it.optString("url").startsWith("http") }
            .maxByOrNull { it.optLong("bitrate") }
            ?.optString("url")
            .orEmpty()
        val videoStreams = info.optJSONArray("videoStreams") ?: JSONArray()
        val videoObjects = (0 until videoStreams.length()).mapNotNull { videoStreams.optJSONObject(it) }
        val pipedVideo = NetworkVideoPolicy.selectPipedVideoCandidate(videoObjects)
        val pipedHls = info.optString("hls").takeIf { it.startsWith("http") }.orEmpty()
        when {
            pipedVideo != null && !pipedVideo.second -> ResolvedVideo(
                url = pipedVideo.first,
                isVideoOnly = false,
                mimeType = pipedVideo.third,
                audioFallbackUrl = bestAudio
            )
            pipedHls.isNotBlank() -> ResolvedVideo(
                url = pipedHls,
                isVideoOnly = false,
                mimeType = "application/x-mpegURL",
                audioFallbackUrl = bestAudio
            )
            pipedVideo != null -> ResolvedVideo(
                url = pipedVideo.first,
                isVideoOnly = true,
                mimeType = pipedVideo.third,
                audioFallbackUrl = bestAudio
            )
            else -> null
        }
    }

    suspend fun resolveVideoCatalog(pageUrl: String): VideoCatalog? = withInstance { base ->
        val videoId = extractVideoId(pageUrl)
        if (videoId.isBlank()) return@withInstance null
        val info = requestJson(base, "/streams/$videoId")
        val videoStreams = info.optJSONArray("videoStreams") ?: JSONArray()
        val variants = (0 until videoStreams.length())
            .mapNotNull { videoStreams.optJSONObject(it) }
            .mapNotNull { obj ->
                val url = obj.optString("url")
                if (!url.startsWith("http")) return@mapNotNull null
                val h = snapVideoHeight(
                    obj.optInt("width", 0),
                    obj.optInt("height", 0),
                    obj.optString("quality")
                )
                VideoStreamVariant(
                    url = url,
                    height = h,
                    width = obj.optInt("width", 0),
                    fps = obj.optInt("fps", 30).takeIf { it > 0 } ?: 30,
                    mimeType = obj.optString("mimeType"),
                    isHls = false,
                    isVideoOnly = obj.optBoolean("videoOnly", false)
                )
            }
            .groupBy { it.height }
            .values
            .map { group ->
                group.sortedWith(
                    compareByDescending<VideoStreamVariant> { it.mimeType.contains("mp4", ignoreCase = true) }
                        .thenByDescending { it.isVideoOnly }
                        .thenByDescending { it.fps <= 30 }
                ).first()
            }
            .sortedByDescending { it.height }

        val hls = info.optString("hls").takeIf { it.startsWith("http") }?.let { url ->
            VideoStreamVariant(
                url = url,
                height = 720,
                mimeType = "application/x-mpegURL",
                isHls = true,
                isVideoOnly = false
            )
        }
        if (variants.isEmpty() && hls == null) return@withInstance null
        VideoCatalog(
            pageUrl = pageUrl,
            variants = variants,
            hlsVariant = hls
        )
    }

    private fun extractVideoId(value: String): String {
        val match = Regex("(?:v=|youtu\\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})")
            .find(value)
        return match?.groupValues?.getOrNull(1).orEmpty()
    }
}

/**
 * Search spans YouTube, SoundCloud and Bandcamp with balanced music-only filtering.
 * Playback resolves streams directly for ExoPlayer's progressive HTTP / HLS streaming
 * without blocking on extra `bytes=0-0` probe round-trips.
 */
object MusicProviderManager {
    private val soundCloud = NewPipeCatalogProvider(
        id = "soundcloud",
        serviceId = 1,
        displayName = "SoundCloud",
        service = ServiceList.SoundCloud
    )
    private val bandcamp = NewPipeCatalogProvider(
        id = "bandcamp",
        serviceId = 4,
        displayName = "Bandcamp",
        service = ServiceList.Bandcamp
    )

    // Short-lived cache for recently resolved audio URLs (helps rapid replay / skip-back).
    private val resolvedCache = LruTtlCache<String, ResolvedAudio>(
        maxEntries = 24,
        ttlMs = 15 * 60 * 1000L
    )

    @Volatile
    var lastProviderId: String = "newpipe-youtube"
        private set

    fun invalidateResolved(pageUrl: String) {
        resolvedCache.remove(pageUrl)
    }

    fun clearResolvedCache() {
        resolvedCache.clear()
    }

    suspend fun search(query: String): List<OnlineTrack> = coroutineScope {
        val youtube = async { runCatching { searchYouTubeWithFallback(query) }.getOrDefault(emptyList()) }
        val soundCloudResults = async {
            runCatching { soundCloud.search(query) }.getOrDefault(emptyList())
        }
        val bandcampResults = async {
            runCatching { bandcamp.search(query) }.getOrDefault(emptyList())
        }
        val all = listOf(youtube, soundCloudResults, bandcampResults).awaitAll().flatten()
        if (all.isEmpty()) throw IllegalStateException("No music providers returned results.")
        val merged = all.distinctBy { "${it.serviceId}:${it.pageUrl}" }
        MusicOnlyFilter.prioritizeMusic(merged, strictOrder = false).take(50)
    }

    suspend fun relatedYouTubeTracks(pageUrl: String, limit: Int = QueueReducer.MAX_RECOMMENDATIONS): List<OnlineTrack> =
        NewPipeSource.relatedYouTubeTracks(pageUrl, limit)

    suspend fun resolveYouTubeAlternative(title: String, artist: String): ResolvedAudio {
        val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        require(query.isNotBlank()) { "No track details are available for an alternative search." }
        val results = searchYouTubeWithFallback(query)
        val normalizedTitle = title.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim()
        val normalizedArtist = artist.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim()
        val selected = results.maxByOrNull { candidate ->
            val candidateTitle = candidate.title.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim()
            val candidateArtist = candidate.artist.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim()
            val titleScore = if (candidateTitle == normalizedTitle) 4 else if (
                candidateTitle.contains(normalizedTitle) || normalizedTitle.contains(candidateTitle)
            ) 2 else 0
            val artistScore = if (normalizedArtist.isBlank()) 0 else if (
                candidateArtist.contains(normalizedArtist) || normalizedArtist.contains(candidateArtist)
            ) 2 else 0
            titleScore + artistScore
        } ?: throw IllegalStateException("No YouTube alternative was found.")
        return resolveFallback(selected.pageUrl, emptySet()).copy(
            providerName = "YouTube alternative"
        )
    }

    private suspend fun searchYouTubeWithFallback(query: String): List<OnlineTrack> {
        try {
            val results = NewPipeYouTubeProvider.search(query)
            if (results.isNotEmpty()) {
                lastProviderId = NewPipeYouTubeProvider.id
                return results
            }
        } catch (_: Exception) {
        }
        val fallback = PipedMusicProvider.search(query)
        lastProviderId = PipedMusicProvider.id
        return fallback
    }

    /**
     * Resolves a YouTube audio stream across providers without doing an extra
     * blocking `bytes=0-0` Range probe. ExoPlayer connects directly with proper
     * progressive byte-range requests and falls back via [MusicService] only if
     * the actual stream fails to play.
     */
    suspend fun resolveFallback(pageUrl: String, excludedProviders: Set<String>): ResolvedAudio {
        if (excludedProviders.isEmpty()) {
            resolvedCache.get(pageUrl)?.let { cached ->
                if (cached.audioUrl.isNotBlank()) return cached
            }
        }
        var lastError: Exception? = null
        if ("newpipe-youtube" !in excludedProviders) {
            try {
                val result = NewPipeYouTubeProvider.resolve(pageUrl)
                PlaybackRequestHeaders.store(result.audioUrl, result.requestHeaders)
                resolvedCache.put(pageUrl, result)
                lastProviderId = NewPipeYouTubeProvider.id
                return result
            } catch (error: Exception) {
                lastError = error
            }
        }
        if ("innertubex" !in excludedProviders) {
            try {
                val result = InnerTubePlaybackSource.resolve(pageUrl)
                PlaybackRequestHeaders.store(result.audioUrl, result.requestHeaders)
                resolvedCache.put(pageUrl, result)
                lastProviderId = "innertubex"
                return result
            } catch (error: Exception) {
                lastError = error
            }
        }
        if ("piped" !in excludedProviders) {
            try {
                val result = PipedMusicProvider.resolve(pageUrl)
                PlaybackRequestHeaders.store(result.audioUrl, result.requestHeaders)
                resolvedCache.put(pageUrl, result)
                lastProviderId = PipedMusicProvider.id
                return result
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw IllegalStateException(
            "No remaining YouTube playback source succeeded: " + (lastError?.message ?: "all sources exhausted"),
            lastError
        )
    }

    suspend fun resolveVideo(pageUrl: String): ResolvedVideo? {
        runCatching { NewPipeSource.resolveVideoStream(pageUrl) }.getOrNull()?.let {
            if (it.url.isNotBlank()) return it
        }
        runCatching { PipedMusicProvider.resolveVideo(pageUrl) }.getOrNull()?.let {
            if (it.url.isNotBlank()) return it
        }
        val innerUrl = runCatching { InnerTubePlaybackSource.resolveVideoUrl(pageUrl) }
            .getOrNull()
            .orEmpty()
        if (innerUrl.isNotBlank()) {
            val isHls = innerUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            return ResolvedVideo(
                url = innerUrl,
                isVideoOnly = false,
                mimeType = if (isHls) "application/x-mpegURL" else ""
            )
        }
        return null
    }

    suspend fun resolve(pageUrl: String, serviceId: Int = 0): ResolvedAudio {
        if (serviceId == 0) return resolveFallback(pageUrl, emptySet())
        resolvedCache.get(pageUrl)?.let { cached ->
            if (cached.audioUrl.isNotBlank()) return cached
        }
        val provider = when (serviceId) {
            soundCloud.serviceId -> soundCloud
            bandcamp.serviceId -> bandcamp
            else -> throw IllegalArgumentException("This music source is not supported.")
        }
        val result = provider.resolve(pageUrl)
        PlaybackRequestHeaders.store(result.audioUrl, result.requestHeaders)
        resolvedCache.put(pageUrl, result)
        lastProviderId = provider.id
        return result
    }
}
