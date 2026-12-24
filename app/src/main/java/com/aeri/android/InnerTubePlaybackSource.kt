package com.aeri.android

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO

/**
 * Direct YouTube playback through InnerTubeX. Unlike Piped this resolves the
 * stream against YouTube itself, so a failing public Piped instance is not the
 * only playback path when NewPipe cannot extract a stream.
 */
internal object InnerTubePlaybackSource {
    private val httpClient by lazy {
        HttpClient(CIO) {
            expectSuccess = false
        }
    }

    private val innerTube by lazy { InnerTube(httpClient) }

    private val extractor by lazy {
        val configStore = RemotePlayerConfigStore(
            httpClient = httpClient,
            repository = PlayerConfigRepository.disabled()
        )
        val cipher = YouTubeCipherService(httpClient, configStore)
        val configParser = YtConfigParserImpl(
            httpClient = httpClient,
            innerTube = innerTube,
            remotePlayerConfigStore = configStore,
            cipherService = cipher
        )
        InnerTubeExtractor(
            configParser = configParser,
            cipherService = cipher,
            innerTube = innerTube
        )
    }

    suspend fun resolve(pageUrl: String): ResolvedAudio {
        val videoId = VIDEO_ID.find(pageUrl)?.groupValues?.getOrNull(1)
            ?: throw IllegalArgumentException("This is not a supported YouTube video URL.")

        val stream = extractor.extract(
            videoId = videoId,
            // Keep HLS enabled: YouTube can reject progressive googlevideo URLs on
            // some VPN exits while its HLS audio segments remain playable. SABR and
            // bounded-range streams need dedicated transports that Auralis does not
            // implement yet, so do not advertise support for those.
            hints = ContentHints(wantVideo = false).withStreamCapabilities(
                allowHls = true,
                allowSabr = false,
                allowBoundedRange = false,
                allowProgressive = true
            ),
            audioQuality = AudioQuality.HIGH
        ) ?: throw IllegalStateException("YouTube did not return a playable audio stream.")

        PlaybackRequestHeaders.store(stream.audioUrl, stream.headers)
        return ResolvedAudio(
            audioUrl = stream.audioUrl,
            videoUrl = stream.videoUrl.orEmpty(),
            // Keep the search-result metadata already held by the UI. The extractor
            // resolves a stream here; it must not replace the song title with its URL.
            title = "",
            artist = "",
            thumbnailUrl = "",
            durationSeconds = 0L,
            viewCount = -1L,
            likeCount = -1L,
            uploadDate = "",
            description = "",
            uploaderUrl = "",
            uploaderVerified = false,
            providerName = "YouTube · InnerTubeX",
            requestHeaders = stream.headers,
            audioMimeType = stream.mimeType.orEmpty()
        )
    }

    suspend fun resolveVideoUrl(pageUrl: String): String {
        val videoId = VIDEO_ID.find(pageUrl)?.groupValues?.getOrNull(1) ?: return ""
        val stream = extractor.extract(
            videoId = videoId,
            hints = ContentHints(wantVideo = true).withStreamCapabilities(
                allowHls = true,
                allowSabr = false,
                allowBoundedRange = false,
                allowProgressive = true
            ),
            audioQuality = AudioQuality.HIGH
        ) ?: return ""
        val vUrl = stream.videoUrl.orEmpty()
        if (vUrl.isNotBlank()) {
            PlaybackRequestHeaders.store(vUrl, stream.headers)
        }
        return vUrl
    }

    private val VIDEO_ID = Regex("(?:[?&]v=|youtu\\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})")
}
