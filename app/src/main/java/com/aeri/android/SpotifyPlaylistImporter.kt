package com.aeri.android

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs

data class SpotifyTrackCandidate(
    val title: String,
    val artist: String,
    val durationMs: Long = 0L
)

data class SpotifyPlaylistMetadata(
    val playlistId: String,
    val name: String,
    val description: String = "",
    val coverUrl: String = "",
    val tracks: List<SpotifyTrackCandidate> = emptyList()
)

data class SpotifyImportResult(
    val playlist: UserPlaylist,
    val matchedCount: Int,
    val totalCount: Int,
    val failedTitles: List<String>
)

/**
 * Public Spotify playlist importer requiring zero user API keys or OAuth secrets.
 * Fetches track metadata from Spotify's public embed page (`__NEXT_DATA__`) with an
 * Exportify CSV / generic JSON fallback, then resolves playable matches gently
 * (bounded concurrency of 2) so low-end devices and slow networks stay responsive.
 */
object SpotifyPlaylistImporter {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val MAX_CONCURRENT_MATCHES = 2

    private val playlistUrlRegex = Regex(
        "(?:spotify\\.com/(?:intl-[a-z-]+/)?playlist/|spotify:playlist:)([A-Za-z0-9]{15,32})"
    )
    private val rawIdRegex = Regex("^[A-Za-z0-9]{22}$")
    private val nextDataRegex = Regex(
        "<script[^>]*id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val ogTitleRegex = Regex(
        "<meta[^>]*property=\"og:title\"[^>]*content=\"([^\"]+)\"",
        RegexOption.IGNORE_CASE
    )
    private val ogImageRegex = Regex(
        "<meta[^>]*property=\"og:image\"[^>]*content=\"([^\"]+)\"",
        RegexOption.IGNORE_CASE
    )

    fun extractPlaylistId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return null
        playlistUrlRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        if (rawIdRegex.matches(trimmed)) return trimmed
        return null
    }

    private suspend fun fetchUrl(url: String): String? = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        }
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Parses playlist metadata from a Spotify public embed HTML document (`__NEXT_DATA__`).
     */
    fun parseEmbedHtml(playlistId: String, html: String): SpotifyPlaylistMetadata? {
        val scriptJson = nextDataRegex.find(html)?.groupValues?.getOrNull(1) ?: return null
        val root = runCatching { JSONObject(scriptJson) }.getOrNull() ?: return null
        val entity = root
            .optJSONObject("props")
            ?.optJSONObject("pageProps")
            ?.optJSONObject("state")
            ?.optJSONObject("data")
            ?.optJSONObject("entity")
            ?: return null

        val name = entity.optString("name").ifBlank { entity.optString("title") }.trim()
        val description = entity.optString("subtitle").trim()
        val coverSources = entity.optJSONObject("coverArt")?.optJSONArray("sources")
        val coverUrl = if (coverSources != null && coverSources.length() > 0) {
            coverSources.optJSONObject(0)?.optString("url").orEmpty()
        } else ""

        val trackList = entity.optJSONArray("trackList") ?: return null
        val candidates = buildList<SpotifyTrackCandidate> {
            for (i in 0 until trackList.length()) {
                val item = trackList.optJSONObject(i) ?: continue
                val title = item.optString("title").ifBlank { item.optString("name") }.trim()
                if (title.isBlank()) continue
                val artist = item.optString("subtitle")
                    .replace('\u00A0', ' ')
                    .trim()
                val durationMs = item.optLong("duration", 0L).coerceAtLeast(0L)
                add(SpotifyTrackCandidate(title = title, artist = artist, durationMs = durationMs))
            }
        }
        if (candidates.isEmpty()) return null
        return SpotifyPlaylistMetadata(
            playlistId = playlistId,
            name = name.ifBlank { "Spotify Playlist" }.take(80),
            description = description.take(240),
            coverUrl = coverUrl,
            tracks = candidates
        )
    }

    /**
     * Parses Exportify-style CSV (`Track Name,Artist Name(s),...,Duration (ms)`) pasted by the user.
     */
    fun parseCsv(rawCsv: String, fallbackName: String = "Spotify Import"): SpotifyPlaylistMetadata? {
        val lines = rawCsv.trim().removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
        if (lines.size < 2) return null
        val header = splitCsvLine(lines.first()).map { it.lowercase(Locale.ROOT).trim() }
        val titleCol = header.indexOfFirst { it.contains("track name") || it == "title" || it == "name" }
        val artistCol = header.indexOfFirst { it.contains("artist") }
        val durationCol = header.indexOfFirst { it.contains("duration") }
        if (titleCol < 0) return null

        val tracks = buildList<SpotifyTrackCandidate> {
            for (line in lines.drop(1)) {
                val cols = splitCsvLine(line)
                val title = cols.getOrNull(titleCol)?.trim().orEmpty()
                if (title.isBlank()) continue
                val artist = if (artistCol >= 0) {
                    cols.getOrNull(artistCol)?.replace(";", ", ")?.trim().orEmpty()
                } else ""
                val durationRaw = if (durationCol >= 0) cols.getOrNull(durationCol)?.trim().orEmpty() else ""
                val durationMs = durationRaw.toLongOrNull() ?: 0L
                add(SpotifyTrackCandidate(title = title, artist = artist, durationMs = durationMs))
            }
        }
        if (tracks.isEmpty()) return null
        return SpotifyPlaylistMetadata(
            playlistId = "csv_${System.currentTimeMillis()}",
            name = fallbackName.trim().ifBlank { "Spotify Import" }.take(80),
            tracks = tracks
        )
    }

    private fun splitCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result += current.toString()
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
            i++
        }
        result += current.toString()
        return result
    }

    suspend fun fetchMetadata(playlistUrlOrId: String): SpotifyPlaylistMetadata {
        val playlistId = extractPlaylistId(playlistUrlOrId)
            ?: throw IllegalArgumentException("Paste a valid Spotify playlist link or ID.")

        val embedHtml = fetchUrl("https://open.spotify.com/embed/playlist/$playlistId")
        if (embedHtml != null) {
            parseEmbedHtml(playlistId, embedHtml)?.let { return it }
        }

        // Secondary fallback: try standard public page to surface helpful error info if private.
        val pageHtml = fetchUrl("https://open.spotify.com/playlist/$playlistId")
        if (pageHtml != null) {
            parseEmbedHtml(playlistId, pageHtml)?.let { return it }
            val pageTitle = ogTitleRegex.find(pageHtml)?.groupValues?.getOrNull(1).orEmpty()
            val pageImage = ogImageRegex.find(pageHtml)?.groupValues?.getOrNull(1).orEmpty()
            if (pageTitle.isNotBlank() && pageImage.isNotBlank()) {
                throw IllegalStateException(
                    "Found \"$pageTitle\", but Spotify blocked its track list. Make sure the playlist is public, or import its Exportify CSV/JSON."
                )
            }
        }
        throw IllegalStateException(
            "Could not load this Spotify playlist. Make sure it is public and try again."
        )
    }

    /**
     * Resolves a list of Spotify track candidates into playable Auralis tracks
     * using bounded concurrency (2 workers) and title/artist/duration scoring.
     */
    suspend fun resolveToPlaylist(
        metadata: SpotifyPlaylistMetadata,
        onProgress: (completed: Int, total: Int, currentTitle: String) -> Unit
    ): SpotifyImportResult = coroutineScope {
        val semaphore = Semaphore(MAX_CONCURRENT_MATCHES)
        val total = metadata.tracks.size
        var completed = 0
        val progressLock = Any()

        val results = metadata.tracks.mapIndexed { index, candidate ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val matched = runCatching { matchCandidate(candidate) }.getOrNull()
                    synchronized(progressLock) {
                        completed++
                        onProgress(completed, total, candidate.title)
                    }
                    index to (candidate to matched)
                }
            }
        }.awaitAll().sortedBy { it.first }

        val matchedTracks = mutableListOf<AeriTrack>()
        val failedTitles = mutableListOf<String>()
        for ((_, pair) in results) {
            val (candidate, track) = pair
            if (track != null) {
                matchedTracks += track
            } else {
                failedTitles += candidate.title
            }
        }

        val playlist = UserPlaylist(
            id = newPlaylistId(),
            name = metadata.name,
            description = metadata.description.ifBlank {
                "Imported from Spotify · ${matchedTracks.size}/$total matched"
            },
            coverUrl = metadata.coverUrl,
            tracks = PlaylistReducer.deduplicateTracks(matchedTracks),
            source = "spotify"
        )
        SpotifyImportResult(
            playlist = playlist,
            matchedCount = playlist.tracks.size,
            totalCount = total,
            failedTitles = failedTitles
        )
    }

    private suspend fun matchCandidate(candidate: SpotifyTrackCandidate): AeriTrack? {
        val primaryArtist = candidate.artist.substringBefore(",").trim()
        val query = listOf(candidate.title, primaryArtist).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return null

        val searchResults = try {
            MusicProviderManager.search(query)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            return null
        }
        if (searchResults.isEmpty()) return null

        val wantedTitle = normalize(candidate.title)
        val wantedArtist = normalize(primaryArtist)
        val targetSec = candidate.durationMs / 1000L

        val best = searchResults.maxByOrNull { item ->
            val candTitle = normalize(item.title)
            val candArtist = normalize(item.artist)
            val titleScore = when {
                candTitle == wantedTitle -> 4.0
                wantedTitle.isNotBlank() && (candTitle.contains(wantedTitle) || wantedTitle.contains(candTitle)) -> 2.5
                else -> tokenOverlap(wantedTitle, candTitle) * 2.0
            }
            val artistScore = when {
                wantedArtist.isBlank() -> 0.0
                candArtist.contains(wantedArtist) || wantedArtist.contains(candArtist) -> 2.0
                else -> tokenOverlap(wantedArtist, candArtist) * 1.4
            }
            val durationPenalty = if (targetSec > 0L && item.durationSeconds > 0L) {
                (abs(item.durationSeconds - targetSec).toDouble() / 45.0).coerceAtMost(2.5)
            } else 0.0
            val ytBonus = if (item.serviceId == 0) 0.35 else 0.0
            titleScore + artistScore + ytBonus - durationPenalty
        } ?: return null

        val uri = if (best.serviceId == 0) "youtube:${best.pageUrl}"
        else "online:${best.serviceId}:${best.pageUrl}"
        return AeriTrack(
            title = best.title,
            artist = best.artist.ifBlank { candidate.artist },
            uri = uri,
            thumbnailUrl = best.thumbnailUrl,
            durationSeconds = best.durationSeconds.takeIf { it > 0L } ?: targetSec,
            viewCount = best.viewCount,
            uploadDate = best.uploadDate,
            description = best.shortDescription,
            uploaderUrl = best.uploaderUrl,
            uploaderVerified = best.uploaderVerified,
            sourceLabel = best.sourceLabel
        )
    }

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun tokenOverlap(wanted: String, candidate: String): Double {
        val w = wanted.split(" ").filter { it.length > 1 }.toSet()
        if (w.isEmpty()) return 0.0
        val c = candidate.split(" ").toSet()
        return w.intersect(c).size.toDouble() / w.size
    }
}
