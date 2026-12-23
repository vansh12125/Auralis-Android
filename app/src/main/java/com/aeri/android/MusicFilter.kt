package com.aeri.android

import java.util.Locale

/**
 * Pure-Kotlin balanced music-only filter for YouTube search and recommendations.
 * Excludes Shorts, livestreams, podcasts, interviews, tutorials, reactions, gaming,
 * and overly long mixes/compilations while preserving normal songs, official audio,
 * acoustic/live music performances, and music videos of reasonable length.
 */
object MusicOnlyFilter {
    const val MIN_DURATION_SECONDS = 45L
    const val MAX_DURATION_SECONDS = 15L * 60L // 15 minutes

    private val excludedUrlPatterns = listOf(
        "/shorts/",
        "/live/"
    )

    private val excludedTitleRegex = Regex(
        pattern = "(?i)(?:\\b#?shorts\\b|\\bpodcast\\b|\\binterview\\b|\\bepisode\\s*#?\\d+\\b|\\bep\\.?\\s*\\d+\\b|\\bfull\\s+album\\b|\\bjukebox\\b|\\bnon[-\\s]?stop\\b|\\bmegamix\\b|\\bmashup\\s+mix\\b|\\bcompilation\\b|\\b1\\s*hour\\b|\\b2\\s*hours?\\b|\\b3\\s*hours?\\b|\\blive\\s+stream\\b|\\blivestream\\b|\\breaction\\b|\\breacts?\\s+to\\b|\\breview\\b|\\bunboxing\\b|\\btutorial\\b|\\bhow\\s+to\\b|\\bgameplay\\b|\\bwalkthrough\\b|\\btrailer\\b|\\bteaser\\b|\\bmovie\\s+scene\\b|\\bcomedy\\b|\\bstand[-\\s]?up\\b|\\bvlog\\b|\\bnews\\b|\\bdocumentary\\b|\\bbehind\\s+the\\s+scenes\\b|\\bmaking\\s+of\\b|\\baudiobook\\b|\\bspeech\\b|\\blecture\\b|\\bsermon\\b|\\bq\\s*&\\s*a\\b|\\bexplained\\b|\\bbreakdown\\b)"
    )

    private val excludedChannelRegex = Regex(
        pattern = "(?i)(?:\\bpodcast\\b|\\bnews\\b|\\btv\\s*news\\b|\\bgaming\\b|\\bvlogs?\\b|\\bcomedy\\b|\\bclips\\b|\\binterviews?\\b)"
    )

    private val strongMusicSignalRegex = Regex(
        pattern = "(?i)(?:\\bofficial\\s+(?:audio|music\\s+video|video|lyric(?:s)?\\s+video|visualizer)\\b|\\blyrics?\\b|\\btopic\\b|\\bvevo\\b|\\bft\\.?\\b|\\bfeat\\.?\\b|\\bremix\\b|\\bacoustic\\b|\\bunplugged\\b|\\blive\\s+at\\b|\\blive\\s+session\\b|\\bcover\\b|\\binstrumental\\b|\\bost\\b|\\bsoundtrack\\b|\\bfrom\\s+[\"“']|\\bsingle\\b|\\baudio\\b)"
    )

    /**
     * Returns true when a track passes balanced music-only checks.
     * [strict] can be enabled for recommendations where stray non-music videos
     * are especially disruptive.
     */
    fun isMusicCandidate(
        title: String,
        artist: String,
        pageUrl: String,
        durationSeconds: Long,
        strict: Boolean = false
    ): Boolean {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return false

        val lowerUrl = pageUrl.lowercase(Locale.ROOT)
        if (excludedUrlPatterns.any { lowerUrl.contains(it) }) return false

        // Reject live streams (duration <= 0) and very short clips/Shorts or long mixes.
        if (durationSeconds <= 0L) return false
        if (durationSeconds < MIN_DURATION_SECONDS) return false
        if (durationSeconds > MAX_DURATION_SECONDS) return false

        val hasStrongMusicSignal =
            strongMusicSignalRegex.containsMatchIn(cleanTitle) ||
                artist.contains("- Topic", ignoreCase = true) ||
                artist.contains("VEVO", ignoreCase = true) ||
                artist.contains("Records", ignoreCase = true) ||
                artist.contains("Music", ignoreCase = true)

        if (excludedTitleRegex.containsMatchIn(cleanTitle)) {
            return false
        }

        if (strict && excludedChannelRegex.containsMatchIn(artist) && !hasStrongMusicSignal) {
            return false
        }

        // For 10–15 minute tracks, allow only when there is a music signal (e.g. extended track / live song).
        if (durationSeconds > 10L * 60L && !hasStrongMusicSignal) {
            return false
        }

        return true
    }

    fun filterTracks(tracks: List<OnlineTrack>, strict: Boolean = false): List<OnlineTrack> {
        if (tracks.isEmpty()) return emptyList()
        return tracks.filter { track ->
            // Non-YouTube providers (SoundCloud, Bandcamp) are dedicated music catalogues;
            // still guard against empty titles, Shorts, and extreme durations.
            if (track.serviceId != 0) {
                track.title.isNotBlank() &&
                    (track.durationSeconds <= 0L || track.durationSeconds in MIN_DURATION_SECONDS..MAX_DURATION_SECONDS)
            } else {
                isMusicCandidate(
                    title = track.title,
                    artist = track.artist,
                    pageUrl = track.pageUrl,
                    durationSeconds = track.durationSeconds,
                    strict = strict
                )
            }
        }
    }
}

/**
 * Thread-safe bounded LRU cache with optional time-to-live expiration.
 * Replaces unbounded maps and `clear()`-all-at-once caches across the app.
 */
class LruTtlCache<K, V>(
    private val maxEntries: Int,
    private val ttlMs: Long = Long.MAX_VALUE,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private data class Entry<V>(val value: V, val expiresAt: Long)

    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = map[key] ?: return null
        if (entry.expiresAt < clock()) {
            map.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V, customTtlMs: Long = ttlMs) {
        val expiresAt = if (customTtlMs == Long.MAX_VALUE) Long.MAX_VALUE else clock() + customTtlMs
        map[key] = Entry(value, expiresAt)
    }

    @Synchronized
    fun remove(key: K) {
        map.remove(key)
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size
}

/**
 * Pure-Kotlin timed lyric entry and parser shared between UI and unit tests.
 */
data class TimedLyric(val timeMs: Long, val text: String)

object LyricParser {
    private val timestampRegex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")

    fun parseSyncedLyrics(raw: String): List<TimedLyric> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().flatMap { line ->
            val matches = timestampRegex.findAll(line).toList()
            if (matches.isEmpty()) return@flatMap emptySequence()
            val text = line.substring(matches.last().range.last + 1).trim()
            if (text.isBlank()) return@flatMap emptySequence()
            matches.asSequence().map { match ->
                val mins = match.groupValues[1].toLongOrNull() ?: 0L
                val secs = match.groupValues[2].toLongOrNull() ?: 0L
                val fraction = match.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                TimedLyric((mins * 60L + secs) * 1000L + fraction, text)
            }
        }.sortedBy { it.timeMs }.toList()
    }

    fun activeIndex(lyrics: List<TimedLyric>, positionMs: Long): Int {
        if (lyrics.isEmpty()) return -1
        var low = 0
        var high = lyrics.lastIndex
        var result = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lyrics[mid].timeMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }
}
