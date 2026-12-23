package com.aeri.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricParserTest {
    @Test
    fun parsesSyncedTimestampsAndSortsOutOfOrderLines() {
        val raw = """
            [01:10.50]Second line
            [00:12.00]First line
            [00:25.25][01:45.00]Chorus line
            [00:30.00]
        """.trimIndent()
        val parsed = LyricParser.parseSyncedLyrics(raw)
        assertEquals(4, parsed.size)
        assertEquals(12_000L, parsed[0].timeMs)
        assertEquals("First line", parsed[0].text)
        assertEquals(25_250L, parsed[1].timeMs)
        assertEquals("Chorus line", parsed[1].text)
        assertEquals(70_500L, parsed[2].timeMs)
        assertEquals(105_000L, parsed[3].timeMs)
    }

    @Test
    fun activeIndexUsesBinarySearchCorrectly() {
        val lyrics = listOf(
            TimedLyric(0L, "A"),
            TimedLyric(10_000L, "B"),
            TimedLyric(20_000L, "C")
        )
        assertEquals(0, LyricParser.activeIndex(lyrics, 0L))
        assertEquals(0, LyricParser.activeIndex(lyrics, 9_999L))
        assertEquals(1, LyricParser.activeIndex(lyrics, 10_000L))
        assertEquals(2, LyricParser.activeIndex(lyrics, 25_000L))
        assertEquals(-1, LyricParser.activeIndex(emptyList(), 5_000L))
        assertTrue(LyricParser.parseSyncedLyrics("   ").isEmpty())
    }
}
