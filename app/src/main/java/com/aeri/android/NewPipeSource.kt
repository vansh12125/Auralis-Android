package com.aeri.android

import io.github.shalva97.initNewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class OnlineTrack(
    val title: String,
    val artist: String,
    val pageUrl: String
)

object NewPipeSource {
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; rv:78.0) Gecko/20100101 Firefox/78.0"

    @Volatile private var initialized = false

    @Synchronized
    private fun ensureInitialized() {
        if (!initialized) {
            initNewPipe()
            initialized = true
        }
    }

    suspend fun searchYouTubeMusic(query: String): List<OnlineTrack> = withContext(Dispatchers.IO) {
        ensureInitialized()
        val extractor = ServiceList.YouTube.getSearchExtractor(query)
        extractor.fetchPage()
        extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .map { item -> OnlineTrack(item.name, item.uploaderName, item.url) }
            .distinctBy { it.pageUrl }
            .take(30)
    }

    suspend fun resolveAudio(pageUrl: String): String = withContext(Dispatchers.IO) {
        ensureInitialized()
        val extractor = ServiceList.YouTube.getStreamExtractor(pageUrl)
        extractor.fetchPage()
        extractor.audioStreams
            .filter { it.content.startsWith("https://") || it.content.startsWith("http://") }
            .maxByOrNull { it.averageBitrate }
            ?.content
            ?: throw IllegalStateException("No compatible audio stream was returned")
    }
}
