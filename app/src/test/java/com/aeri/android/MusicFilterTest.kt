package com.aeri.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicFilterTest {
    @Test
    fun acceptsStandardSongsAndMusicVideos() {
        assertTrue(
            MusicOnlyFilter.isMusicCandidate(
                title = "Tum Hi Ho (Official Audio)",
                artist = "Arijit Singh - Topic",
                pageUrl = "https://www.youtube.com/watch?v=Umqb9KENgmk",
                durationSeconds = 262L
            )
        )
        assertTrue(
            MusicOnlyFilter.isMusicCandidate(
                title = "Coldplay - Yellow (Official Video)",
                artist = "Coldplay",
                pageUrl = "https://www.youtube.com/watch?v=yKNxeF4KMsY",
                durationSeconds = 272L
            )
        )
        assertTrue(
            MusicOnlyFilter.isMusicCandidate(
                title = "Acoustic Live Session at Sunset",
                artist = "Indie Artist",
                pageUrl = "https://www.youtube.com/watch?v=abcdefghijk",
                durationSeconds = 310L,
                strict = true
            )
        )
    }

    @Test
    fun rejectsShortsOnlyAndAllowsAllOtherResults() {
        assertFalse(
            MusicOnlyFilter.isMusicCandidate(
                title = "Funny singing clip #shorts",
                artist = "Creator",
                pageUrl = "https://www.youtube.com/shorts/abcdefghijk",
                durationSeconds = 30L
            )
        )
        assertFalse(
            MusicOnlyFilter.isMusicCandidate(
                title = "Quick clip #Shorts",
                artist = "Creator",
                pageUrl = "https://www.youtube.com/watch?v=abcdefghijk",
                durationSeconds = 90L
            )
        )
        assertFalse(
            MusicOnlyFilter.isMusicCandidate(
                title = "Mini clip",
                artist = "Creator",
                pageUrl = "https://www.youtube.com/watch?v=abcdefghijk",
                durationSeconds = 42L
            )
        )
        assertFalse(
            MusicOnlyFilter.isMusicCandidate(
                title = "Joe Rogan Podcast Episode 2100",
                artist = "Podcast Clips",
                pageUrl = "https://www.youtube.com/watch?v=abcdefghijk",
                durationSeconds = 400L
            )
        )
        assertTrue(
            MusicOnlyFilter.isMusicCandidate(
                title = "24/7 Lofi Girl Live Stream",
                artist = "Lofi Girl",
                pageUrl = "https://www.youtube.com/watch?v=abcdefghijk",
                durationSeconds = 0L
            )
        )
        assertTrue(
            MusicOnlyFilter.isMusicCandidate(
                title = "Non-Stop Bollywood Party Jukebox 1 Hour Mix",
                artist = "DJ Mix",
                pageUrl = "https://www.youtube.com/watch?v=abcdefghijk",
                durationSeconds = 3600L
            )
        )
        assertTrue(
            MusicOnlyFilter.isMusicCandidate(
                title = "Music Video Reaction",
                artist = "React Channel",
                pageUrl = "https://www.youtube.com/watch?v=abcdefghijk",
                durationSeconds = 420L
            )
        )
    }

    @Test
    fun lruTtlCacheEvictsOldestAndExpires() {
        var now = 1_000L
        val cache = LruTtlCache<String, String>(maxEntries = 2, ttlMs = 500L, clock = { now })
        cache.put("a", "1")
        cache.put("b", "2")
        // Touch "a" so "b" becomes least recently used
        assertEquals("1", cache.get("a"))
        cache.put("c", "3")
        assertEquals("1", cache.get("a"))
        assertEquals(null, cache.get("b"))
        assertEquals("3", cache.get("c"))

        now = 1_600L
        assertEquals(null, cache.get("a"))
        assertEquals(null, cache.get("c"))
    }
}
