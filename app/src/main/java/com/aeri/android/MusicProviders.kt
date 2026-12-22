package com.aeri.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
        extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .filter { item -> isMusicTrackResult(item.name, item.duration) }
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
            .take(25)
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
        val video = info.videoStreams
            .filter { it.content.startsWith("https://") || it.content.startsWith("http://") }
            .maxByOrNull { it.resolution.filter(Char::isDigit).toIntOrNull() ?: 0 }

        ResolvedAudio(
            audioUrl = audio.content,
            videoUrl = video?.content.orEmpty(),
            title = info.name,
            artist = info.uploaderName,
            thumbnailUrl = NewPipeSource.bestThumbnail(info.thumbnails),
            durationSeconds = info.duration,
            viewCount = info.viewCount,
            likeCount = info.likeCount,
            uploadDate = info.textualUploadDate.orEmpty(),
            description = info.description.content,
            uploaderUrl = info.uploaderUrl,
            uploaderVerified = info.isUploaderVerified,
            providerName = displayName
        )
    }
}

/**
 * Piped is a remote YouTube extraction backend. A small set of currently listed
 * public instances is tried in order, remembering the last successful instance.
 */
private object PipedMusicProvider : MusicProvider {
    override val id = "piped"
    override val serviceId = 0

    // Last-resort seeds keep fallback useful even if the instance directory is unreachable.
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

    @Volatile
    private var preferredInstance: String? = null
    @Volatile
    private var cachedInstances: List<String> = emptyList()
    @Volatile
    private var instancesFetchedAt: Long = 0L

    private fun requestJson(base: String, path: String): JSONObject {
        val connection = (URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4500
            readTimeout = 7000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Auralis-Android")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IllegalStateException("HTTP $status from ${base}")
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
                connectTimeout = 3500
                readTimeout = 5000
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
        val ordered = buildList {
            preferredInstance?.let { add(it) }
            discovered.filterNot { it == preferredInstance }.forEach(::add)
        }
        var lastError: Exception? = null
        val failures = mutableListOf<String>()
        // Avoid waiting on a long tail of dead public instances on weak networks.
        for (base in ordered.take(3)) {
            try {
                val result = block(base)
                preferredInstance = base
                return@withContext result
            } catch (error: Exception) {
                lastError = error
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
        buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                if (item.optString("type") != "stream") continue
                if (!isMusicTrackResult(item.optString("title"), item.optLong("duration"))) continue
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
        }.distinctBy { it.pageUrl }.take(25)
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
        val selectedVideo = (0 until videoStreams.length())
            .mapNotNull { videoStreams.optJSONObject(it) }
            .filter {
                it.optString("url").startsWith("https://") ||
                    it.optString("url").startsWith("http://")
            }
            .maxByOrNull { it.optInt("height") }

        ResolvedAudio(
            audioUrl = selectedAudio.optString("url"),
            videoUrl = selectedVideo?.optString("url").orEmpty(),
            title = info.optString("title"),
            artist = info.optString("uploader"),
            thumbnailUrl = info.optString("thumbnailUrl"),
            durationSeconds = info.optLong("duration"),
            viewCount = info.optLong("views", -1L),
            likeCount = info.optLong("likes", -1L),
            uploadDate = info.optString("uploadDate"),
            description = info.optString("description"),
            uploaderUrl = info.optString("uploaderUrl").let {
                if (it.startsWith("http")) it else "https://www.youtube.com$it"
            },
            uploaderVerified = info.optBoolean("uploaderVerified"),
            providerName = "Piped"
        )
    }

    private fun extractVideoId(value: String): String {
        val match = Regex("(?:v=|youtu\\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})")
            .find(value)
        return match?.groupValues?.getOrNull(1).orEmpty()
    }
}

/**
 * Search spans YouTube, SoundCloud and Bandcamp. If YouTube's local extractor
 * fails, Piped is tried automatically. Playback routes to the provider that
 * owns the selected result; YouTube alone gets the Piped stream fallback.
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

    @Volatile
    var lastProviderId: String = "newpipe-youtube"
        private set

    suspend fun search(query: String): List<OnlineTrack> = coroutineScope {
        // Each catalogue gets a bounded budget. One stalled provider must not
        // hold the entire search screen hostage on a weak mobile connection.
        val youtube = async {
            withTimeoutOrNull(9_000L) {
                runCatching { searchYouTubeWithFallback(query) }.getOrDefault(emptyList())
            }.orEmpty()
        }
        val soundCloudResults = async {
            withTimeoutOrNull(6_000L) {
                runCatching { soundCloud.search(query) }.getOrDefault(emptyList())
            }.orEmpty()
        }
        val bandcampResults = async {
            withTimeoutOrNull(6_000L) {
                runCatching { bandcamp.search(query) }.getOrDefault(emptyList())
            }.orEmpty()
        }
        val all = listOf(youtube, soundCloudResults, bandcampResults).awaitAll().flatten()
        if (all.isEmpty()) throw IllegalStateException("No songs found yet. Check your connection and try again.")
        all.distinctBy { "${it.serviceId}:${it.pageUrl}" }.take(40)
    }

    suspend fun relatedYouTubeTracks(pageUrl: String, limit: Int = 18): List<OnlineTrack> =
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
     * Resolve success is not enough on VPNs: a provider can return a signed
     * media URL whose CDN is blocked or rejects the current exit IP. Probe a
     * single byte before handing the URL to Media3 so the next provider can
     * be tried instead of failing later inside the player.
     */
    private suspend fun verifyYouTubeStream(audio: ResolvedAudio): ResolvedAudio =
        withContext(Dispatchers.IO) {
            val connection = (URL(audio.audioUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", NewPipeSource.USER_AGENT)
                setRequestProperty("Referer", "https://www.youtube.com/")
                audio.requestHeaders.forEach { (name, value) -> setRequestProperty(name, value) }
                setRequestProperty("Range", "bytes=0-0")
            }
            try {
                val status = connection.responseCode
                if (status !in 200..299) {
                    throw IllegalStateException("Audio CDN returned HTTP $status")
                }
                connection.inputStream.use { it.read() }
                PlaybackRequestHeaders.store(audio.audioUrl, audio.requestHeaders)
                audio
            } finally {
                connection.disconnect()
            }
        }

    suspend fun resolveFallback(pageUrl: String, excludedProviders: Set<String>): ResolvedAudio {
        var lastError: Exception? = null
        if ("newpipe-youtube" !in excludedProviders) {
            try {
                val result = verifyYouTubeStream(NewPipeYouTubeProvider.resolve(pageUrl))
                lastProviderId = NewPipeYouTubeProvider.id
                return result
            } catch (error: Exception) { lastError = error }
        }
        if ("innertubex" !in excludedProviders) {
            try {
                val result = verifyYouTubeStream(InnerTubePlaybackSource.resolve(pageUrl))
                lastProviderId = "innertubex"
                return result
            } catch (error: Exception) { lastError = error }
        }
        if ("piped" !in excludedProviders) {
            try {
                val result = verifyYouTubeStream(PipedMusicProvider.resolve(pageUrl))
                lastProviderId = PipedMusicProvider.id
                return result
            } catch (error: Exception) { lastError = error }
        }
        throw IllegalStateException("No remaining YouTube playback source succeeded: " + (lastError?.message ?: "all sources exhausted"), lastError)
    }

    suspend fun resolve(pageUrl: String, serviceId: Int = 0): ResolvedAudio {
        if (serviceId == 0) return resolveFallback(pageUrl, emptySet())
        val provider = when (serviceId) {
            soundCloud.serviceId -> soundCloud
            bandcamp.serviceId -> bandcamp
            else -> throw IllegalArgumentException("This music source is not supported.")
        }
        val result = provider.resolve(pageUrl)
        lastProviderId = provider.id
        return result
    }
}
