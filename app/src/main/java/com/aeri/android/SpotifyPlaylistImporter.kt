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
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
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
    val tracks: List<SpotifyTrackCandidate> = emptyList(),
    val truncatedCount: Int = 0
)

data class SpotifyImportResult(
    val playlist: UserPlaylist,
    val matchedCount: Int,
    val totalCount: Int,
    val truncatedCount: Int,
    val failedTitles: List<String>
)

/**
 * Public Spotify playlist importer requiring zero user API keys or OAuth secrets.
 * Fetches track metadata from Spotify's public embed page (`__NEXT_DATA__`) with a
 * validated Exportify CSV fallback, then resolves playable matches gently
 * (bounded concurrency of 2) so low-end devices and slow networks stay responsive.
 */
object SpotifyPlaylistImporter {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val MAX_CONCURRENT_MATCHES = 2
    private const val MAX_DURATION_MS = 12L * 3600L * 1000L // 12 hours sanity cap
    private const val MIN_MATCH_SCORE = 1.5

    private val playlistUrlRegex = Regex(
        "(?:spotify\\.com/(?:intl-[a-z-]+/)?(?:embed/)?playlist/|spotify:playlist:)([A-Za-z0-9]{15,32})"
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
        if (trimmed.isBlank() || trimmed.length > 512) return null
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
            connection.inputStream.use {
                ImportValidation.readUtf8Bounded(it, ImportValidation.MAX_HTML_BYTES, "Spotify page")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: UnknownHostException) {
            throw IllegalStateException("No internet connection. Check your network and try again.", e)
        } catch (e: SocketTimeoutException) {
            throw IllegalStateException("Spotify took too long to respond. Try again or use an Exportify CSV.", e)
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun dedupeAndCapCandidates(
        raw: List<SpotifyTrackCandidate>
    ): Pair<List<SpotifyTrackCandidate>, Int> {
        val seen = linkedSetOf<String>()
        val unique = mutableListOf<SpotifyTrackCandidate>()
        for (cand in raw) {
            val cleanTitle = ImportValidation.sanitizeSingleLine(cand.title, 160)
            if (cleanTitle.isBlank()) continue
            val cleanArtist = ImportValidation.sanitizeSingleLine(cand.artist, 120)
            val key = "${normalize(cleanTitle)}|${normalize(cleanArtist)}"
            if (!seen.add(key)) continue
            unique += SpotifyTrackCandidate(
                title = cleanTitle,
                artist = cleanArtist,
                durationMs = cand.durationMs.coerceIn(0L, MAX_DURATION_MS)
            )
        }
        val cap = ImportValidation.MAX_SPOTIFY_TRACKS_PER_IMPORT
        return if (unique.size > cap) {
            unique.take(cap) to (unique.size - cap)
        } else {
            unique to 0
        }
    }

    /**
     * Parses playlist metadata from a Spotify public embed HTML document (`__NEXT_DATA__`).
     */
    fun parseEmbedHtml(playlistId: String, html: String): SpotifyPlaylistMetadata? {
        if (html.isBlank()) return null
        val scriptJson = nextDataRegex.find(html)?.groupValues?.getOrNull(1) ?: return null
        val root = runCatching { JSONObject(scriptJson) }.getOrNull() ?: return null
        val entity = root
            .optJSONObject("props")
            ?.optJSONObject("pageProps")
            ?.optJSONObject("state")
            ?.optJSONObject("data")
            ?.optJSONObject("entity")
            ?: return null

        val name = ImportValidation.sanitizeSingleLine(
            entity.optString("name").takeIf { !entity.isNull("name") }.orEmpty()
                .ifBlank { entity.optString("title").takeIf { !entity.isNull("title") }.orEmpty() },
            80
        )
        val description = ImportValidation.sanitizeText(
            entity.optString("subtitle").takeIf { !entity.isNull("subtitle") }.orEmpty(),
            240
        )
        val coverSources = entity.optJSONObject("coverArt")?.optJSONArray("sources")
        val coverUrl = if (coverSources != null && coverSources.length() > 0) {
            ImportValidation.sanitizeHttpUrl(
                coverSources.optJSONObject(0)?.optString("url").orEmpty(),
                httpsOnly = true
            )
        } else ""

        val trackList = entity.optJSONArray("trackList") ?: return null
        val rawCandidates = buildList<SpotifyTrackCandidate> {
            for (i in 0 until trackList.length()) {
                val item = trackList.optJSONObject(i) ?: continue
                val title = ImportValidation.sanitizeSingleLine(
                    item.optString("title").takeIf { !item.isNull("title") }.orEmpty()
                        .ifBlank { item.optString("name").takeIf { !item.isNull("name") }.orEmpty() },
                    160
                )
                if (title.isBlank()) continue
                val artist = ImportValidation.sanitizeSingleLine(
                    item.optString("subtitle").takeIf { !item.isNull("subtitle") }.orEmpty()
                        .replace('\u00A0', ' '),
                    120
                )
                val durationMs = item.optLong("duration", 0L).coerceIn(0L, MAX_DURATION_MS)
                add(SpotifyTrackCandidate(title = title, artist = artist, durationMs = durationMs))
            }
        }
        val (candidates, truncated) = dedupeAndCapCandidates(rawCandidates)
        if (candidates.isEmpty()) return null
        return SpotifyPlaylistMetadata(
            playlistId = ImportValidation.sanitizeSingleLine(playlistId, 64).ifBlank { "spotify" },
            name = name.ifBlank { "Spotify Playlist" },
            description = description,
            coverUrl = coverUrl,
            tracks = candidates,
            truncatedCount = truncated
        )
    }

    /**
     * Parses Exportify-style or generic CSV (`Track Name,Artist Name(s),...,Duration (ms)`).
     * Handles UTF-8 BOM, quoted multiline values, escaped quotes, and comma/semicolon/tab delimiters.
     */
    fun parseCsv(rawCsv: String, fallbackName: String = "Spotify Import"): SpotifyPlaylistMetadata? {
        val normalized = rawCsv
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        if (normalized.isBlank()) return null
        if (normalized.contains('\u0000')) {
            throw IllegalArgumentException("Selected CSV file appears to be binary, not text.")
        }

        val delimiter = detectDelimiter(normalized.lineSequence().firstOrNull().orEmpty())
        val rows = parseCsvRows(normalized, delimiter)
            .filter { row -> row.any { it.isNotBlank() } }
        if (rows.size < 2) return null

        val header = rows.first().map {
            ImportValidation.sanitizeSingleLine(it, 80).lowercase(Locale.ROOT)
        }
        val titleCol = header.indexOfFirst {
            it.contains("track name") || it.contains("track title") || it == "song" || it == "title" || it == "name"
        }
        val artistCol = header.indexOfFirst { it.contains("artist") }
        val durationCol = header.indexOfFirst { it.contains("duration") || it == "length" }
        val durationIsSeconds = durationCol >= 0 && (
            header[durationCol].contains("(s)") ||
                header[durationCol].contains("sec")
            )
        if (titleCol < 0) return null

        val rawTracks = buildList<SpotifyTrackCandidate> {
            for (cols in rows.drop(1)) {
                val title = ImportValidation.sanitizeSingleLine(cols.getOrNull(titleCol), 160)
                if (title.isBlank()) continue
                val artist = if (artistCol >= 0) {
                    ImportValidation.sanitizeSingleLine(
                        cols.getOrNull(artistCol)?.replace(";", ", "),
                        120
                    )
                } else ""
                val durationRaw = if (durationCol >= 0) cols.getOrNull(durationCol)?.trim().orEmpty() else ""
                val durationMs = parseDurationMs(durationRaw, durationIsSeconds)
                add(SpotifyTrackCandidate(title = title, artist = artist, durationMs = durationMs))
            }
        }
        val (tracks, truncated) = dedupeAndCapCandidates(rawTracks)
        if (tracks.isEmpty()) return null
        val safeName = ImportValidation.sanitizeSingleLine(fallbackName, 80).ifBlank { "Spotify Import" }
        return SpotifyPlaylistMetadata(
            playlistId = "csv_${System.currentTimeMillis()}",
            name = safeName,
            tracks = tracks,
            truncatedCount = truncated
        )
    }

    private fun detectDelimiter(headerLine: String): Char {
        var inQuotes = false
        var commas = 0
        var semis = 0
        var tabs = 0
        for (ch in headerLine) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                !inQuotes && ch == ',' -> commas++
                !inQuotes && ch == ';' -> semis++
                !inQuotes && ch == '\t' -> tabs++
            }
        }
        return when {
            tabs > commas && tabs >= semis -> '\t'
            semis > commas -> ';'
            else -> ','
        }
    }

    private fun parseCsvRows(text: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            when {
                ch == '"' && inQuotes && i + 1 < n && text[i + 1] == '"' -> {
                    field.append('"')
                    i++
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == delimiter && !inQuotes -> {
                    currentRow += field.toString()
                    field.setLength(0)
                }
                ch == '\n' && !inQuotes -> {
                    currentRow += field.toString()
                    field.setLength(0)
                    rows += currentRow.toList()
                    currentRow.clear()
                }
                else -> field.append(ch)
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += field.toString()
            rows += currentRow.toList()
        }
        return rows
    }

    private fun parseDurationMs(raw: String, isSeconds: Boolean): Long {
        if (raw.isBlank()) return 0L
        if (raw.contains(':')) {
            val parts = raw.split(':').mapNotNull { it.trim().toLongOrNull() }
            val seconds = when (parts.size) {
                2 -> parts[0] * 60L + parts[1]
                3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
                else -> 0L
            }
            return (seconds * 1000L).coerceIn(0L, MAX_DURATION_MS)
        }
        val num = raw.toLongOrNull() ?: return 0L
        if (num <= 0L) return 0L
        val ms = if (isSeconds) num * 1000L else num
        return ms.coerceIn(0L, MAX_DURATION_MS)
    }

    suspend fun fetchMetadata(playlistUrlOrId: String): SpotifyPlaylistMetadata {
        val playlistId = extractPlaylistId(playlistUrlOrId)
            ?: throw IllegalArgumentException("Paste a valid Spotify playlist link, URI, or 22-character ID.")

        val embedHtml = fetchUrl("https://open.spotify.com/embed/playlist/$playlistId")
        if (embedHtml != null) {
            parseEmbedHtml(playlistId, embedHtml)?.let { return it }
        }

        // Secondary fallback: inspect standard public page to surface helpful error details if private.
        val pageHtml = fetchUrl("https://open.spotify.com/playlist/$playlistId")
        if (pageHtml != null) {
            parseEmbedHtml(playlistId, pageHtml)?.let { return it }
            val pageTitle = ImportValidation.sanitizeSingleLine(
                ogTitleRegex.find(pageHtml)?.groupValues?.getOrNull(1),
                80
            )
            val pageImage = ogImageRegex.find(pageHtml)?.groupValues?.getOrNull(1).orEmpty()
            if (pageTitle.isNotBlank() && pageImage.isNotBlank()) {
                throw IllegalStateException(
                    "Found \"$pageTitle\", but Spotify blocked its track list. Make sure the playlist is public, or import an Exportify .csv file."
                )
            }
        }
        throw IllegalStateException(
            "Could not load this Spotify playlist. Make sure it is public, or import an Exportify .csv file."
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
                    val matched = try {
                        matchCandidate(candidate)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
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

        val deduped = PlaylistReducer.deduplicateTracks(matchedTracks)
        val summaryDesc = buildString {
            append("Imported from Spotify · ${deduped.size}/$total matched")
            if (metadata.truncatedCount > 0) {
                append(" · ${metadata.truncatedCount} over 500-track limit skipped")
            }
        }
        val playlist = UserPlaylist(
            id = newPlaylistId(),
            name = ImportValidation.sanitizeSingleLine(metadata.name, 80).ifBlank { "Spotify Playlist" },
            description = ImportValidation.sanitizeText(metadata.description, 240).ifBlank { summaryDesc },
            coverUrl = ImportValidation.sanitizeHttpUrl(metadata.coverUrl, httpsOnly = true),
            tracks = deduped,
            source = "spotify"
        )
        SpotifyImportResult(
            playlist = playlist,
            matchedCount = deduped.size,
            totalCount = total,
            truncatedCount = metadata.truncatedCount,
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

        val scored = searchResults
            .filter { it.pageUrl.isNotBlank() && it.title.isNotBlank() }
            .map { item ->
                val candTitle = normalize(item.title)
                val candArtist = normalize(item.artist)
                val titleScore = when {
                    wantedTitle.isNotBlank() && candTitle == wantedTitle -> 4.0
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
                item to (titleScore + artistScore + ytBonus - durationPenalty)
            }
            .maxByOrNull { it.second }
            ?: return null

        if (scored.second < MIN_MATCH_SCORE) return null
        val best = scored.first
        val uri = if (best.serviceId == 0) "youtube:${best.pageUrl}"
        else "online:${best.serviceId}:${best.pageUrl}"
        if (!ImportValidation.isSafeTrackUri(uri)) return null

        return AeriTrack(
            title = ImportValidation.sanitizeSingleLine(best.title, 160),
            artist = ImportValidation.sanitizeSingleLine(best.artist, 120).ifBlank { candidate.artist },
            uri = uri,
            thumbnailUrl = ImportValidation.sanitizeHttpUrl(best.thumbnailUrl),
            durationSeconds = (best.durationSeconds.takeIf { it > 0L } ?: targetSec).coerceAtLeast(0L),
            viewCount = best.viewCount.coerceAtLeast(-1L),
            uploadDate = ImportValidation.sanitizeSingleLine(best.uploadDate, 40),
            description = ImportValidation.sanitizeText(best.shortDescription, 2_000),
            uploaderUrl = ImportValidation.sanitizeHttpUrl(best.uploaderUrl),
            uploaderVerified = best.uploaderVerified,
            sourceLabel = ImportValidation.sanitizeSingleLine(best.sourceLabel, 40).ifBlank { "YouTube" }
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
