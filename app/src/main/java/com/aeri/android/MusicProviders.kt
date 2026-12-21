package com.aeri.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Provider contract used by the app. UI and playback code depend on this contract,
 * not on a specific extractor implementation.
 */
interface MusicProvider {
    val id: String
    suspend fun search(query: String): List<OnlineTrack>
    suspend fun resolve(pageUrl: String): ResolvedAudio
}

private object NewPipeMusicProvider : MusicProvider {
    override val id = "newpipe"
    override suspend fun search(query: String) = NewPipeSource.searchYouTubeMusic(query)
    override suspend fun resolve(pageUrl: String) = NewPipeSource.resolveTrack(pageUrl)
}

/**
 * Piped is an independent remote extraction backend. Multiple public instances are
 * tried in sequence so one unavailable host does not block fallback playback.
 */
private object PipedMusicProvider : MusicProvider {
    override val id = "piped"

    private val instances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://api.piped.yt",
        "https://pipedapi.owo.si",
        "https://pipedapi.darkness.services",
        "https://api.piped.private.coffee"
    )

    @Volatile
    private var preferredInstance: String? = null

    private fun requestJson(base: String, path: String): JSONObject {
        val connection = (URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 10000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Auralis-Android")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IllegalStateException("Piped returned HTTP $status")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun <T> withInstance(block: (String) -> T): T = withContext(Dispatchers.IO) {
        val ordered = buildList {
            preferredInstance?.let { add(it) }
            instances.filterNot { it == preferredInstance }.forEach(::add)
        }
        var lastError: Exception? = null
        for (base in ordered) {
            try {
                val result = block(base)
                preferredInstance = base
                return@withContext result
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw IllegalStateException(
            "All Piped fallback instances are unavailable.",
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
                val id = extractVideoId(item.optString("url"))
                if (id.isBlank()) continue
                add(
                    OnlineTrack(
                        title = item.optString("title"),
                        artist = item.optString("uploaderName"),
                        pageUrl = "https://www.youtube.com/watch?v=$id",
                        thumbnailUrl = item.optString("thumbnail"),
                        durationSeconds = item.optLong("duration"),
                        viewCount = item.optLong("views", -1L),
                        uploadDate = item.optString("uploadedDate"),
                        shortDescription = item.optString("shortDescription"),
                        uploaderUrl = item.optString("uploaderUrl").let {
                            if (it.startsWith("http")) it else "https://www.youtube.com$it"
                        },
                        uploaderVerified = item.optBoolean("uploaderVerified")
                    )
                )
            }
        }.distinctBy { it.pageUrl }.take(30)
    }

    override suspend fun resolve(pageUrl: String): ResolvedAudio = withInstance { base ->
        val videoId = extractVideoId(pageUrl)
        require(videoId.isNotBlank()) { "This is not a supported YouTube video URL." }
        val info = requestJson(base, "/streams/$videoId")
        val audioStreams = info.optJSONArray("audioStreams") ?: JSONArray()
        val availableAudio = buildList {
            for (index in 0 until audioStreams.length()) {
                val stream = audioStreams.optJSONObject(index) ?: continue
                val url = stream.optString("url")
                if (url.startsWith("https://") || url.startsWith("http://")) add(stream)
            }
        }
        val original = availableAudio.filter {
            it.optString("audioTrackType").equals("ORIGINAL", ignoreCase = true)
        }
        val hasTrackMetadata = availableAudio.any {
            it.has("audioTrackType") && !it.isNull("audioTrackType") &&
                it.optString("audioTrackType").isNotBlank()
        }
        val selectedAudio = (original.ifEmpty {
            if (hasTrackMetadata) availableAudio.filter {
                !it.has("audioTrackType") || it.isNull("audioTrackType") ||
                    it.optString("audioTrackType").isBlank()
            } else availableAudio
        }).maxByOrNull { it.optLong("bitrate") }
            ?: throw IllegalStateException("Piped could not find the original audio track.")

        val videoStreams = info.optJSONArray("videoStreams") ?: JSONArray()
        val selectedVideo = (0 until videoStreams.length())
            .mapNotNull { videoStreams.optJSONObject(it) }
            .filter { it.optString("url").startsWith("https://") || it.optString("url").startsWith("http://") }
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
            uploaderVerified = info.optBoolean("uploaderVerified")
        )
    }

    private fun extractVideoId(value: String): String {
        val match = Regex("(?:v=|youtu\\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})")
            .find(value)
        return match?.groupValues?.getOrNull(1).orEmpty()
    }
}

/**
 * Central provider coordinator. NewPipe stays primary; Piped is used only when
 * NewPipe errors or returns no usable search results / stream.
 */
object MusicProviderManager {
    private val providers: List<MusicProvider> by lazy {
        listOf(NewPipeMusicProvider, PipedMusicProvider)
    }

    @Volatile
    var lastProviderId: String = "newpipe"
        private set

    suspend fun search(query: String): List<OnlineTrack> {
        var lastError: Exception? = null
        for (provider in providers) {
            try {
                val results = provider.search(query)
                if (results.isNotEmpty()) {
                    lastProviderId = provider.id
                    return results
                }
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw IllegalStateException(
            "Music search is temporarily unavailable from all providers.",
            lastError
        )
    }

    suspend fun resolve(pageUrl: String): ResolvedAudio {
        var lastError: Exception? = null
        for (provider in providers) {
            try {
                val result = provider.resolve(pageUrl)
                if (result.audioUrl.isNotBlank()) {
                    lastProviderId = provider.id
                    return result
                }
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw IllegalStateException(
            "This track could not be resolved by any available music provider.",
            lastError
        )
    }
}
