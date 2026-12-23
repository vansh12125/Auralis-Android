package com.aeri.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueReducerTest {
    private var seq = 0
    private fun nextId(): String = "q_${++seq}"

    private fun track(id: String, title: String = "Song $id", uri: String = "youtube:https://www.youtube.com/watch?v=$id") =
        AeriTrack(title = title, artist = "Artist $id", uri = uri, durationSeconds = 200L)

    @Test
    fun replaceWithSeed_replacesPreviousQueueAndAutoplay() {
        seq = 0
        val initial = QueueReducer.replaceQueue(QueueState(), listOf(track("1"), track("2")), 0, idGenerator = ::nextId)
        val withRecs = QueueReducer.replaceRecommendations(
            initial,
            initial.seedUri,
            listOf(track("r1"), track("r2")),
            idGenerator = ::nextId
        )
        assertEquals(4, withRecs.items.size)

        val replaced = QueueReducer.replaceWithSeed(withRecs, track("9"), idGenerator = ::nextId)
        assertEquals(1, replaced.items.size)
        assertEquals("Song 9", replaced.currentTrack?.title)
        assertEquals(0, replaced.upcomingCount)
        assertEquals(0, replaced.userQueuedCount)
        assertEquals(0, replaced.recommendationCount)
    }

    @Test
    fun insertUserTrack_playNextAndAppendRespectOrderAndDedup() {
        seq = 0
        var state = QueueReducer.replaceWithSeed(QueueState(), track("seed"), idGenerator = ::nextId)
        state = QueueReducer.replaceRecommendations(
            state,
            state.seedUri,
            listOf(track("rec1"), track("rec2")),
            idGenerator = ::nextId
        )

        val (afterQueue, queueIdx) = QueueReducer.insertUserTrack(state, track("u1"), playNext = false, idGenerator = ::nextId)
        assertEquals(1, queueIdx) // Inserted BEFORE autoplay recommendations
        assertEquals(1, afterQueue.userQueuedCount)
        assertEquals(2, afterQueue.recommendationCount)
        assertEquals(3, afterQueue.upcomingCount)

        val (afterNext, nextIdx) = QueueReducer.insertUserTrack(afterQueue, track("u2"), playNext = true, idGenerator = ::nextId)
        assertEquals(1, nextIdx)
        assertEquals(listOf("seed", "u2", "u1", "rec1", "rec2"), afterNext.items.map { it.track.title.removePrefix("Song ") })

        // Duplicate insertion of already-playing track is ignored
        val (dupActive, dupIdx) = QueueReducer.insertUserTrack(afterNext, track("seed"), playNext = true, idGenerator = ::nextId)
        assertEquals(-1, dupIdx)
        assertEquals(afterNext.items.size, dupActive.items.size)

        // Duplicate insertion of upcoming track moves it instead of duplicating
        val (moved, movedIdx) = QueueReducer.insertUserTrack(afterNext, track("u1"), playNext = true, idGenerator = ::nextId)
        assertEquals(1, movedIdx)
        assertEquals(listOf("seed", "u1", "u2", "rec1", "rec2"), moved.items.map { it.track.title.removePrefix("Song ") })
        assertEquals(2, moved.userQueuedCount)
    }

    @Test
    fun canonicalKeyDeduplicatesYoutubePrefixes() {
        seq = 0
        val ytA = track("abc", uri = "youtube:https://www.youtube.com/watch?v=abc")
        val ytB = track("abc", uri = "online:0:https://www.youtube.com/watch?v=abc")
        val state = QueueReducer.replaceQueue(QueueState(), listOf(ytA, ytB), 0, idGenerator = ::nextId)
        assertEquals(1, state.items.size)
    }

    @Test
    fun recommendationsRespectCapAndPreserveUserQueue() {
        seq = 0
        var state = QueueReducer.replaceWithSeed(QueueState(), track("seed"), idGenerator = ::nextId)
        state = QueueReducer.insertUserTrack(state, track("user1"), playNext = true, idGenerator = ::nextId).first

        val manyRecs = (1..40).map { track("r$it") }
        state = QueueReducer.replaceRecommendations(state, state.seedUri, manyRecs, maxRecommendations = 15, idGenerator = ::nextId)
        assertEquals(1, state.userQueuedCount)
        assertEquals(15, state.recommendationCount)
        assertEquals(16, state.upcomingCount)

        // Appending more when already at cap does not accumulate
        state = QueueReducer.appendRecommendations(state, state.seedUri, listOf(track("extra1"), track("extra2")), maxRecommendations = 15, idGenerator = ::nextId)
        assertEquals(15, state.recommendationCount)
    }

    @Test
    fun removeActiveItemAdvancesCleanly() {
        seq = 0
        val state = QueueReducer.replaceQueue(QueueState(), listOf(track("1"), track("2"), track("3")), 0, idGenerator = ::nextId)
        val firstId = state.items[0].queueItemId
        val result = QueueReducer.removeItem(state, firstId)
        assertTrue(result.removedActive)
        assertEquals(0, result.removedIndex)
        assertEquals("Song 2", result.state.currentTrack?.title)
        assertEquals(2, result.state.items.size)

        val clearLast = QueueReducer.removeItem(
            QueueReducer.removeItem(result.state, result.state.items[0].queueItemId).state,
            result.state.items[1].queueItemId
        )
        assertNull(clearLast.state.activeItemId)
        assertTrue(clearLast.state.items.isEmpty())
    }

    @Test
    fun moveItemPreservesActivePointerAndOrder() {
        seq = 0
        val state = QueueReducer.replaceQueue(QueueState(), listOf(track("1"), track("2"), track("3"), track("4")), 0, idGenerator = ::nextId)
        val activeBefore = state.activeItemId
        assertNotNull(activeBefore)

        val moved = QueueReducer.moveItem(state, fromIndex = 3, toIndex = 1)
        assertEquals(activeBefore, moved.activeItemId)
        assertEquals(listOf("1", "4", "2", "3"), moved.items.map { it.track.title.removePrefix("Song ") })

        val outOfBounds = QueueReducer.moveItem(moved, fromIndex = -1, toIndex = 2)
        assertEquals(moved, outOfBounds)
    }

    @Test
    fun clearUpcomingCanPreserveUserQueueOrClearAll() {
        seq = 0
        var state = QueueReducer.replaceWithSeed(QueueState(), track("seed"), idGenerator = ::nextId)
        state = QueueReducer.insertUserTrack(state, track("u1"), playNext = false, idGenerator = ::nextId).first
        state = QueueReducer.replaceRecommendations(state, state.seedUri, listOf(track("r1"), track("r2")), idGenerator = ::nextId)

        val recsOnlyCleared = QueueReducer.clearUpcoming(state, includeUserQueue = false)
        assertEquals(1, recsOnlyCleared.userQueuedCount)
        assertEquals(0, recsOnlyCleared.recommendationCount)

        val allCleared = QueueReducer.clearUpcoming(state, includeUserQueue = true)
        assertEquals(0, allCleared.upcomingCount)
        assertEquals("Song seed", allCleared.currentTrack?.title)
        assertFalse(allCleared.items.isEmpty())
    }

    @Test
    fun computeNextIndexHandlesRepeatAndEnd() {
        seq = 0
        val state = QueueReducer.replaceQueue(QueueState(), listOf(track("1"), track("2")), 1, idGenerator = ::nextId)
        assertEquals(-1, QueueReducer.computeNextIndex(state, shuffleEnabled = false, repeatMode = 0))
        assertEquals(0, QueueReducer.computeNextIndex(state, shuffleEnabled = false, repeatMode = 1))
    }
}
