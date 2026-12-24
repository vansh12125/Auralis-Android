package com.aeri.android

import java.util.Locale

/**
 * Pure-Kotlin Shorts-only filter for search and recommendations.
 * Excludes YouTube Shorts while allowing all other results (songs, long mixes,
 * full albums, live performances, podcasts, videos, etc.).
 */
object MusicOnlyFilter {
    const val MIN_SHORT_DURATION_THRESHOLD_SECONDS = 60L
    const val MAX_SONG_DURATION_SECONDS = 15 * 60L

    private val shortsUrlPatterns = listOf(
        "/shorts/"
    )

    private val shortsTitleRegex = Regex(
        pattern = "(?i)(?:#shorts\\b|\\byoutube\\s+shorts\\b|\\bshort\\s+video\\b|\\bstatus\\s+video\\b|\\bwhatsapp\\s+status\\b)"
    )

    private val nonMusicNoiseRegex = Regex(
        pattern = "(?i)(?:\\bpodcast\\b|\\bfull\\s+episode\\b|\\bepisode\\s+\\d+\\b|\\bwalkthrough\\b|\\bgameplay\\b|\\bunboxing\\b|\\breview\\b|\\btutorial\\b|\\breaction\\b|\\btrailer\\b|\\bteaser\\b|\\bhighlights\\b|\\bnews\\s+live\\b|\\bbreaking\\s+news\\b|\\binterview\\b|\\bpress\\s+conference\\b)"
    )

    private val musicPositiveRegex = Regex(
        pattern = "(?i)(?:\\bofficial\\s+(?:audio|music\\s+video|video|lyric)\\b|\\blyrics?\\b|\\bsong\\b|\\bmusic\\b|\\bremix\\b|\\bacoustic\\b|\\blofi\\b|\\blo-fi\\b|\\bcover\\b|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bost\\b|\\bsoundtrack\\b|\\balbum\\b|\\bvevo\\b|\\btopic\\b|\\bprod\\.\\b|\\bmix\\b)"
    )

    /**
     * Returns true for likely music candidates. Excludes YouTube Shorts everywhere,
     * and trims podcasts/reactions/trailers/gameplay when they don't carry clear music cues.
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
        if (shortsUrlPatterns.any { lowerUrl.contains(it) }) return false
        if (shortsTitleRegex.containsMatchIn(cleanTitle)) return false

        // Drop ultra-short vertical clips when duration is explicitly reported under 60 seconds.
        if (durationSeconds in 1L until MIN_SHORT_DURATION_THRESHOLD_SECONDS) return false

        val combined = "$cleanTitle $artist"
        val hasMusicCue = musicPositiveRegex.containsMatchIn(combined)
        if (nonMusicNoiseRegex.containsMatchIn(cleanTitle) && !hasMusicCue) {
            return false
        }

        // In strict recommendation mode, avoid hour-long mixes/podcasts so queues stay snappy.
        if (strict && durationSeconds > MAX_SONG_DURATION_SECONDS && !cleanTitle.contains("album", ignoreCase = true)) {
            return false
        }

        return true
    }

    fun filterTracks(tracks: List<OnlineTrack>, strict: Boolean = false): List<OnlineTrack> {
        if (tracks.isEmpty()) return emptyList()
        return tracks.filter { track ->
            if (track.serviceId != 0) {
                track.title.isNotBlank() &&
                    !(track.durationSeconds in 1L until MIN_SHORT_DURATION_THRESHOLD_SECONDS)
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
