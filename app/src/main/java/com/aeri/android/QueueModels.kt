package com.aeri.android

import java.util.UUID

/**
 * Pure-Kotlin, UI- and player-agnostic track model.
 * Marked cleanly as immutable data so Compose can skip redundant recompositions.
 */
data class AeriTrack(
    val title: String,
    val artist: String,
    val uri: String,
    val thumbnailUrl: String = "",
    val durationSeconds: Long = 0L,
    val viewCount: Long = -1L,
    val likeCount: Long = -1L,
    val uploadDate: String = "",
    val description: String = "",
    val uploaderUrl: String = "",
    val uploaderVerified: Boolean = false,
    val sourceLabel: String = "YouTube",
    val streamUrl: String = "",
    val videoUrl: String = "",
    val videoIsOnly: Boolean = false,
    val videoMimeType: String = "",
    val streamProvider: String = "",
    val audioMimeType: String = ""
)

enum class QueueOrigin {
    /** Explicitly chosen or added by the user (seed track, Play Next, Add to Queue). */
    USER,

    /** Automatically appended recommendation from the active seed track. */
    AUTOPLAY
}

/**
 * One entry inside the unified queue. Every row owns an immutable, globally unique
 * [queueItemId] so Compose keys, drag-and-drop, and swipe-to-delete stay stable
 * across insertions, removals, and reorders.
 */
data class QueueItem(
    val queueItemId: String = newQueueItemId(),
    val track: AeriTrack,
    val origin: QueueOrigin = QueueOrigin.USER
) {
    val canonicalKey: String
        get() = canonicalTrackKey(track.uri)
}

fun newQueueItemId(): String = UUID.randomUUID().toString()

/**
 * Normalizes online track URIs so `youtube:<url>` and `online:0:<url>` deduplicate
 * against each other consistently everywhere.
 */
fun canonicalTrackKey(uri: String): String {
    val trimmed = uri.trim()
    return when {
        trimmed.startsWith("online:0:") -> "youtube:" + trimmed.removePrefix("online:0:")
        else -> trimmed
    }
}

/**
 * Authoritative snapshot of the active playback queue.
 * All counts are derived from this single list — never tracked in parallel counters.
 */
data class QueueState(
    val items: List<QueueItem> = emptyList(),
    val activeItemId: String? = null,
    val seedUri: String = "",
    val loadingRecommendations: Boolean = false,
    val version: Long = 0L
) {
    val activeIndex: Int
        get() {
            val id = activeItemId ?: return if (items.isNotEmpty()) 0 else -1
            return items.indexOfFirst { it.queueItemId == id }
        }

    val activeItem: QueueItem?
        get() = items.getOrNull(activeIndex)

    val currentTrack: AeriTrack?
        get() = activeItem?.track

    val userQueuedItems: List<QueueItem>
        get() {
            val idx = activeIndex
            if (idx < 0) return items.filter { it.origin == QueueOrigin.USER }
            return items.drop(idx + 1).filter { it.origin == QueueOrigin.USER }
        }

    val recommendationItems: List<QueueItem>
        get() {
            val idx = activeIndex
            if (idx < 0) return items.filter { it.origin == QueueOrigin.AUTOPLAY }
            return items.drop(idx + 1).filter { it.origin == QueueOrigin.AUTOPLAY }
        }

    val historyItems: List<QueueItem>
        get() {
            val idx = activeIndex
            if (idx <= 0) return emptyList()
            return items.take(idx)
        }

    val upcomingCount: Int
        get() {
            val idx = activeIndex
            return if (idx < 0) items.size else (items.size - idx - 1).coerceAtLeast(0)
        }

    val userQueuedCount: Int get() = userQueuedItems.size
    val recommendationCount: Int get() = recommendationItems.size
}

/**
 * Pure, deterministic state transitions for [QueueState].
 * Keeping all queue math here eliminates races, duplicate keys, off-by-one bugs,
 * and allows fast JUnit verification without Android/Robolectric.
 */
object QueueReducer {
    const val MAX_HISTORY_ITEMS = 25
    const val MAX_RECOMMENDATIONS = 15

    /**
     * Replace the entire queue with a new seed track list starting at [startIndex].
     * Tapping a song from Home/Search replaces the queue with that track as the anchor;
     * any additional tracks passed in the list follow as USER items (deduplicated).
     * Pass `listOf(selectedTrack)` when replacing with just the seed + fresh autoplay.
     */
    fun replaceQueue(
        state: QueueState,
        tracks: List<AeriTrack>,
        startIndex: Int,
        seedUri: String? = null,
        idGenerator: () -> String = ::newQueueItemId
    ): QueueState {
        if (tracks.isEmpty() || startIndex !in tracks.indices) return state
        val chosen = tracks[startIndex]
        val seen = linkedSetOf<String>()
        val items = mutableListOf<QueueItem>()
        for ((index, track) in tracks.withIndex()) {
            val key = canonicalTrackKey(track.uri)
            if (key.isBlank()) continue
            if (!seen.add(key)) continue
            items += QueueItem(
                queueItemId = idGenerator(),
                track = track,
                origin = QueueOrigin.USER
            )
            // Guard against huge lists passed in directly
            if (items.size >= 100 && index >= startIndex) break
        }
        val activeKey = canonicalTrackKey(chosen.uri)
        val activeItem = items.firstOrNull { it.canonicalKey == activeKey } ?: items.first()
        val resolvedSeed = seedUri ?: if (activeItem.canonicalKey.startsWith("youtube:")) activeItem.canonicalKey else ""
        return QueueState(
            items = items,
            activeItemId = activeItem.queueItemId,
            seedUri = resolvedSeed,
            loadingRecommendations = false,
            version = state.version + 1
        )
    }

    /**
     * Replaces only the active queue with the single selected track (used when tapping
     * a song from Home or Search so fresh related music populates cleanly underneath).
     */
    fun replaceWithSeed(
        state: QueueState,
        track: AeriTrack,
        idGenerator: () -> String = ::newQueueItemId
    ): QueueState = replaceQueue(
        state = state,
        tracks = listOf(track),
        startIndex = 0,
        seedUri = if (canonicalTrackKey(track.uri).startsWith("youtube:")) canonicalTrackKey(track.uri) else "",
        idGenerator = idGenerator
    )

    /**
     * Inserts a user-selected track either immediately after the current track ([playNext] = true)
     * or at the end of the user queue (before autoplay recommendations so user choices always
     * play before automatic suggestions).
     *
     * Deduplication rule:
     * - If the track is already playing right now, ignore duplicate insertion.
     * - If it is already in the upcoming queue, move it to the requested slot instead of duplicating.
     * - If the queue is empty, initialize it with this track as active.
     */
    fun insertUserTrack(
        state: QueueState,
        track: AeriTrack,
        playNext: Boolean,
        idGenerator: () -> String = ::newQueueItemId
    ): Pair<QueueState, Int> {
        val key = canonicalTrackKey(track.uri)
        if (key.isBlank()) return state to -1
        val safeTrack = track.copy(streamUrl = "")
        if (state.items.isEmpty()) {
            val item = QueueItem(queueItemId = idGenerator(), track = safeTrack, origin = QueueOrigin.USER)
            return QueueState(
                items = listOf(item),
                activeItemId = item.queueItemId,
                seedUri = if (key.startsWith("youtube:")) key else "",
                loadingRecommendations = false,
                version = state.version + 1
            ) to 0
        }

        val currentIdx = state.activeIndex.coerceAtLeast(0)
        val currentKey = state.items.getOrNull(currentIdx)?.canonicalKey
        if (currentKey == key) {
            return state to -1
        }

        val mutable = state.items.toMutableList()
        val existingUpcomingIdx = mutable.indexOfFirst { it.canonicalKey == key }
        val existingItem = if (existingUpcomingIdx > currentIdx) {
            mutable.removeAt(existingUpcomingIdx)
        } else {
            null
        }

        val item = existingItem?.copy(track = safeTrack.copy(streamUrl = existingItem.track.streamUrl), origin = QueueOrigin.USER)
            ?: QueueItem(queueItemId = idGenerator(), track = safeTrack, origin = QueueOrigin.USER)

        val updatedActiveIdx = state.activeItemId?.let { id ->
            mutable.indexOfFirst { it.queueItemId == id }
        }?.takeIf { it >= 0 } ?: 0

        val insertAt = if (playNext) {
            (updatedActiveIdx + 1).coerceIn(0, mutable.size)
        } else {
            val firstAutoplayAfterCurrent = mutable.indices.firstOrNull {
                it > updatedActiveIdx && mutable[it].origin == QueueOrigin.AUTOPLAY
            }
            (firstAutoplayAfterCurrent ?: mutable.size).coerceIn(0, mutable.size)
        }
        mutable.add(insertAt, item)
        return state.copy(
            items = mutable,
            activeItemId = mutable.getOrNull(updatedActiveIdx)?.queueItemId,
            version = state.version + 1
        ) to insertAt
    }

    /**
     * Replaces stale autoplay recommendations after user-queued items while preserving
     * history, active track, and every USER-queued track untouched.
     * Strictly enforces [maxRecommendations] and deduplicates against all remaining items.
     */
    fun replaceRecommendations(
        state: QueueState,
        seedUri: String,
        candidates: List<AeriTrack>,
        maxRecommendations: Int = MAX_RECOMMENDATIONS,
        idGenerator: () -> String = ::newQueueItemId
    ): QueueState {
        if (state.seedUri != seedUri || state.items.isEmpty()) return state
        val currentIdx = state.activeIndex.coerceAtLeast(0)
        val preserved = state.items.filterIndexed { index, item ->
            index <= currentIdx || item.origin == QueueOrigin.USER
        }
        val knownKeys = preserved.map { it.canonicalKey }.toMutableSet()
        val fresh = mutableListOf<QueueItem>()
        for (track in candidates) {
            val key = canonicalTrackKey(track.uri)
            if (key.isBlank() || !knownKeys.add(key)) continue
            fresh += QueueItem(
                queueItemId = idGenerator(),
                track = track,
                origin = QueueOrigin.AUTOPLAY
            )
            if (fresh.size >= maxRecommendations) break
        }
        val activeId = state.activeItemId ?: preserved.getOrNull(currentIdx)?.queueItemId
        return state.copy(
            items = preserved + fresh,
            activeItemId = activeId,
            loadingRecommendations = false,
            version = state.version + 1
        )
    }

    /**
     * Appends fresh autoplay recommendations only up to [maxRecommendations] total upcoming
     * autoplay tracks so recommendations never accumulate indefinitely.
     */
    fun appendRecommendations(
        state: QueueState,
        seedUri: String,
        candidates: List<AeriTrack>,
        maxRecommendations: Int = MAX_RECOMMENDATIONS,
        idGenerator: () -> String = ::newQueueItemId
    ): QueueState {
        if (state.seedUri != seedUri || state.items.isEmpty()) return state
        val currentIdx = state.activeIndex.coerceAtLeast(0)
        val existingAutoplayUpcoming = state.items.drop(currentIdx + 1).count { it.origin == QueueOrigin.AUTOPLAY }
        val slots = (maxRecommendations - existingAutoplayUpcoming).coerceAtLeast(0)
        if (slots == 0) return state.copy(loadingRecommendations = false)

        val knownKeys = state.items.map { it.canonicalKey }.toMutableSet()
        val toAdd = mutableListOf<QueueItem>()
        for (track in candidates) {
            val key = canonicalTrackKey(track.uri)
            if (key.isBlank() || !knownKeys.add(key)) continue
            toAdd += QueueItem(
                queueItemId = idGenerator(),
                track = track,
                origin = QueueOrigin.AUTOPLAY
            )
            if (toAdd.size >= slots) break
        }
        if (toAdd.isEmpty()) return state.copy(loadingRecommendations = false)
        return state.copy(
            items = state.items + toAdd,
            loadingRecommendations = false,
            version = state.version + 1
        )
    }

    /**
     * Updates the metadata/resolved stream of a single item matched by [queueItemId]
     * (or canonical URI fallback) without ever altering list ordering or count.
     */
    fun updateTrack(
        state: QueueState,
        queueItemId: String?,
        updatedTrack: AeriTrack
    ): QueueState {
        val targetKey = canonicalTrackKey(updatedTrack.uri)
        var changed = false
        val updated = state.items.map { item ->
            val match = if (queueItemId != null) item.queueItemId == queueItemId else item.canonicalKey == targetKey
            if (match && item.track != updatedTrack) {
                changed = true
                item.copy(track = updatedTrack)
            } else {
                item
            }
        }
        return if (changed) state.copy(items = updated, version = state.version + 1) else state
    }

    /**
     * Removes a single item by its stable [queueItemId].
     * Returns the updated state, the removed index (or -1), and whether the active item was removed.
     */
    data class RemovalResult(
        val state: QueueState,
        val removedIndex: Int,
        val removedActive: Boolean
    )

    fun removeItem(state: QueueState, queueItemId: String): RemovalResult {
        val removeIdx = state.items.indexOfFirst { it.queueItemId == queueItemId }
        if (removeIdx < 0) return RemovalResult(state, -1, false)
        val wasActive = state.items[removeIdx].queueItemId == state.activeItemId
        val mutable = state.items.toMutableList()
        mutable.removeAt(removeIdx)
        val nextActiveId = when {
            mutable.isEmpty() -> null
            !wasActive -> state.activeItemId
            removeIdx < mutable.size -> mutable[removeIdx].queueItemId
            else -> mutable.last().queueItemId
        }
        return RemovalResult(
            state = state.copy(
                items = mutable,
                activeItemId = nextActiveId,
                version = state.version + 1
            ),
            removedIndex = removeIdx,
            removedActive = wasActive
        )
    }

    /**
     * Moves an item from [fromIndex] to [toIndex] atomically while keeping [activeItemId]
     * anchored to the same track (even when dragging across the active item).
     */
    fun moveItem(state: QueueState, fromIndex: Int, toIndex: Int): QueueState {
        if (fromIndex !in state.items.indices || toIndex !in state.items.indices || fromIndex == toIndex) {
            return state
        }
        val mutable = state.items.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return state.copy(
            items = mutable,
            version = state.version + 1
        )
    }

    /**
     * Clears upcoming tracks (everything after the active item).
     * When [includeUserQueue] is false, clears only autoplay recommendations.
     */
    fun clearUpcoming(state: QueueState, includeUserQueue: Boolean = true): QueueState {
        val currentIdx = state.activeIndex
        if (currentIdx < 0) {
            return if (includeUserQueue) QueueState(version = state.version + 1)
            else state.copy(items = state.items.filter { it.origin == QueueOrigin.USER }, version = state.version + 1)
        }
        val kept = state.items.filterIndexed { index, item ->
            index <= currentIdx || (!includeUserQueue && item.origin == QueueOrigin.USER)
        }
        if (kept.size == state.items.size) return state
        return state.copy(
            items = kept,
            version = state.version + 1
        )
    }

    /**
     * Advances the active pointer to [queueItemId] (or [index]) and trims excessive history.
     */
    fun setActiveById(state: QueueState, queueItemId: String): QueueState {
        val idx = state.items.indexOfFirst { it.queueItemId == queueItemId }
        if (idx < 0) return state
        return trimHistory(state.copy(activeItemId = queueItemId, version = state.version + 1))
    }

    fun setActiveByMediaId(state: QueueState, mediaId: String): QueueState {
        val key = canonicalTrackKey(mediaId)
        val item = state.items.firstOrNull { it.queueItemId == mediaId }
            ?: state.items.firstOrNull { it.canonicalKey == key }
            ?: return state
        return trimHistory(state.copy(activeItemId = item.queueItemId, version = state.version + 1))
    }

    private fun trimHistory(state: QueueState): QueueState {
        val currentIdx = state.activeIndex
        val excess = currentIdx - MAX_HISTORY_ITEMS
        if (excess <= 0) return state
        return state.copy(items = state.items.drop(excess))
    }

    /**
     * Computes the next index considering shuffle/repeat rules.
     */
    fun computeNextIndex(
        state: QueueState,
        shuffleEnabled: Boolean,
        repeatMode: Int,
        randomIndex: (Int) -> Int = { kotlin.random.Random.nextInt(it) }
    ): Int {
        if (state.items.isEmpty()) return -1
        val currentIdx = state.activeIndex.coerceAtLeast(0)
        return when {
            shuffleEnabled && state.items.size > 1 -> {
                var candidate = currentIdx
                var attempts = 0
                while (candidate == currentIdx && attempts < 10) {
                    candidate = randomIndex(state.items.size)
                    attempts++
                }
                if (candidate == currentIdx) (currentIdx + 1) % state.items.size else candidate
            }
            currentIdx < state.items.lastIndex -> currentIdx + 1
            repeatMode == 1 -> 0
            else -> -1
        }
    }
}
