package com.aeri.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Redesigned Queue bottom sheet:
 * - Single authoritative [QueueState] with immutable `queueItemId` Compose keys
 * - Clear sections: Now Playing, Playing Next (user queue), Up Next (recommendations)
 * - Accurate derived counts
 * - Smooth GPU-composited drag-and-drop reorder handle with haptic ticks
 * - Swipe-to-delete whose red background & trash icon render STRICTLY while swiping
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueBottomSheet(
    queueState: QueueState,
    lowMemory: Boolean,
    onDismiss: () -> Unit,
    onPlayItem: (String) -> Unit,
    onRemoveItem: (String) -> Unit,
    onMoveItem: (fromGlobalIndex: Int, toGlobalIndex: Int) -> Unit,
    onClearUpcoming: (includeUserQueue: Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val latestQueueState = rememberUpdatedState(queueState)
    val latestOnMoveItem = rememberUpdatedState(onMoveItem)

    val activeIndex = queueState.activeIndex
    val activeItem = queueState.activeItem
    val upcomingItems = remember(queueState.items, activeIndex) {
        if (activeIndex < 0) queueState.items else queueState.items.drop(activeIndex + 1)
    }

    // Track drag state cleanly in global queue coordinates
    var draggedItemId by remember { mutableStateOf<String?>(null) }
    var dragAccumulatorPx by remember { mutableFloatStateOf(0f) }
    var rowHeightPx by remember { mutableFloatStateOf(0f) }

    val userUpcomingCount = queueState.userQueuedCount
    val recUpcomingCount = queueState.recommendationCount

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121214),
        contentColor = Color(0xFFFFFFFF),
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(bottom = 16.dp)
        ) {
            // Header with accurate counts and clear-upcoming action
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Queue",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = buildQueueSummaryText(
                            userQueuedCount = userUpcomingCount,
                            recommendationCount = recUpcomingCount,
                            loadingRecommendations = queueState.loadingRecommendations
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (upcomingItems.isNotEmpty()) {
                    TextButton(onClick = { onClearUpcoming(true) }) {
                        Icon(
                            imageVector = Icons.Default.ClearAll,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close queue")
                }
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.06f))

            if (activeItem == null && upcomingItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp, horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.QueueMusic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "Your queue is empty",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (queueState.loadingRecommendations) {
                                "Finding music recommendations…"
                            } else {
                                "Tap any song to start listening or add tracks with Play next."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Section 1: Now playing
                    if (activeItem != null) {
                        item(key = "header_now_playing") {
                            QueueSectionLabel("Now playing")
                        }
                        item(key = "active_${activeItem.queueItemId}") {
                            QueueNowPlayingRow(
                                item = activeItem,
                                lowMemory = lowMemory,
                                onClick = { onPlayItem(activeItem.queueItemId) },
                                onRemove = { onRemoveItem(activeItem.queueItemId) }
                            )
                        }
                    }

                    // Split upcoming items into User Queue and Autoplay Recommendations for clarity
                    val firstAutoplayPos = upcomingItems.indexOfFirst { it.origin == QueueOrigin.AUTOPLAY }
                    val hasUserSection = upcomingItems.any { it.origin == QueueOrigin.USER }

                    if (hasUserSection) {
                        item(key = "header_playing_next") {
                            QueueSectionLabel("Playing next · $userUpcomingCount")
                        }
                    } else if (upcomingItems.isNotEmpty() && firstAutoplayPos == 0) {
                        item(key = "header_recommendations_top") {
                            QueueRecommendationsHeader(
                                count = recUpcomingCount,
                                loading = queueState.loadingRecommendations,
                                onClear = { onClearUpcoming(false) }
                            )
                        }
                    }

                    itemsIndexed(
                        items = upcomingItems,
                        key = { _, item -> item.queueItemId }
                    ) { localIdx, item ->
                        val globalIdx = if (activeIndex < 0) localIdx else activeIndex + 1 + localIdx
                        val isFirstAutoplayAfterUser = hasUserSection && localIdx == firstAutoplayPos
                        val isBeingDragged = draggedItemId == item.queueItemId

                        Column(
                            modifier = Modifier
                                .animateItem(
                                    placementSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                                .zIndex(if (isBeingDragged) 10f else 0f)
                        ) {
                            if (isFirstAutoplayAfterUser) {
                                Spacer(Modifier.height(6.dp))
                                QueueRecommendationsHeader(
                                    count = recUpcomingCount,
                                    loading = queueState.loadingRecommendations,
                                    onClear = { onClearUpcoming(false) }
                                )
                                Spacer(Modifier.height(8.dp))
                            }

                            SwipeToDeleteQueueRow(
                                item = item,
                                lowMemory = lowMemory,
                                isDragged = isBeingDragged,
                                dragTranslationY = if (isBeingDragged) dragAccumulatorPx else 0f,
                                onRowHeightMeasured = { height ->
                                    if (height > 0 && rowHeightPx <= 0f) rowHeightPx = height.toFloat()
                                },
                                onClick = { onPlayItem(item.queueItemId) },
                                onDelete = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onRemoveItem(item.queueItemId)
                                },
                                onDragStart = {
                                    draggedItemId = item.queueItemId
                                    dragAccumulatorPx = 0f
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDragDelta = { deltaY ->
                                    if (draggedItemId == item.queueItemId) {
                                        dragAccumulatorPx += deltaY
                                        val step = rowHeightPx.takeIf { it > 24f } ?: 170f
                                        val liveState = latestQueueState.value
                                        val liveActiveIndex = liveState.activeIndex
                                        val currentGlobal = liveState.items.indexOfFirst { it.queueItemId == item.queueItemId }
                                        val minGlobal = (liveActiveIndex + 1).coerceAtLeast(0)
                                        val maxGlobal = liveState.items.lastIndex
                                        if (currentGlobal >= 0 && minGlobal <= maxGlobal) {
                                            if (dragAccumulatorPx >= step * 0.65f && currentGlobal < maxGlobal) {
                                                latestOnMoveItem.value(currentGlobal, currentGlobal + 1)
                                                dragAccumulatorPx -= step
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            } else if (dragAccumulatorPx <= -step * 0.65f && currentGlobal > minGlobal) {
                                                latestOnMoveItem.value(currentGlobal, currentGlobal - 1)
                                                dragAccumulatorPx += step
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    }
                                },
                                onDragEnd = {
                                    draggedItemId = null
                                    dragAccumulatorPx = 0f
                                }
                            )
                        }
                    }

                    if (queueState.loadingRecommendations && recUpcomingCount == 0) {
                        item(key = "loading_recommendations") {
                            Text(
                                text = "Finding music similar to what's playing…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildQueueSummaryText(
    userQueuedCount: Int,
    recommendationCount: Int,
    loadingRecommendations: Boolean
): String {
    val parts = mutableListOf<String>()
    if (userQueuedCount > 0) parts += "$userQueuedCount in queue"
    if (recommendationCount > 0) parts += "$recommendationCount recommended"
    if (parts.isEmpty()) {
        return if (loadingRecommendations) "Loading recommendations…" else "Nothing queued up next"
    }
    return parts.joinToString(" · ")
}

@Composable
private fun QueueSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp)
    )
}

@Composable
private fun QueueRecommendationsHeader(
    count: Int,
    loading: Boolean,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (loading && count == 0) "Up next · finding music" else "Up next · $count recommended",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        if (count > 0) {
            Text(
                text = "Clear",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onClear)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun QueueNowPlayingRow(
    item: QueueItem,
    lowMemory: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val track = item.track
    Surface(
        color = Color(0xFF1C1C20),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            QueueArtworkThumb(track.thumbnailUrl, lowMemory)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = listOfNotNull(
                        track.artist.takeIf { it.isNotBlank() },
                        formatQueueDuration(track.durationSeconds).takeIf { it != "—" }
                    ).joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Icon(
                imageVector = Icons.Default.Equalizer,
                contentDescription = "Now playing",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove current track",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Custom swipe-to-delete row guaranteeing zero red-background bleed at rest.
 * The destructive background and trash icon are only rendered while horizontal drag offset < -2px.
 */
@Composable
private fun SwipeToDeleteQueueRow(
    item: QueueItem,
    lowMemory: Boolean,
    isDragged: Boolean,
    dragTranslationY: Float,
    onRowHeightMeasured: (Int) -> Unit,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 104.dp.toPx() }
    val offsetX = remember(item.queueItemId) { Animatable(0f) }
    var isSwiping by remember(item.queueItemId) { mutableStateOf(false) }
    val latestOnDelete = rememberUpdatedState(onDelete)
    val latestOnDragStart = rememberUpdatedState(onDragStart)
    val latestOnDragDelta = rememberUpdatedState(onDragDelta)
    val latestOnDragEnd = rememberUpdatedState(onDragEnd)

    val showDeleteBackground = isSwiping || offsetX.value < -2f
    val swipeProgress = (abs(offsetX.value) / dismissThresholdPx).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { onRowHeightMeasured(it.height) }
            .graphicsLayer {
                translationY = dragTranslationY
                shadowElevation = if (isDragged) 14f else 0f
                scaleX = if (isDragged) 1.02f else 1f
                scaleY = if (isDragged) 1.02f else 1f
            }
            .clip(RoundedCornerShape(14.dp))
    ) {
        // Destructive swipe backdrop is strictly mounted ONLY during an active swipe gesture.
        if (showDeleteBackground) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color(0xFFB3261E).copy(alpha = 0.25f + 0.75f * swipeProgress))
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.graphicsLayer { alpha = swipeProgress.coerceAtLeast(0.3f) }
                ) {
                    Text(
                        text = "Remove",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remove from queue",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Surface(
            color = if (isDragged) {
                Color(0xFF28282D)
            } else {
                Color(0xFF141416)
            },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offsetX.value }
                .pointerInput(item.queueItemId) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            isSwiping = true
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            val next = (offsetX.value + dragAmount).coerceAtMost(0f)
                            if (next < 0f || offsetX.value < 0f) {
                                change.consume()
                                scope.launch { offsetX.snapTo(next) }
                            }
                        },
                        onDragEnd = {
                            val current = offsetX.value
                            if (current <= -dismissThresholdPx) {
                                scope.launch {
                                    offsetX.animateTo(-dismissThresholdPx * 3f, tween(160))
                                    latestOnDelete.value()
                                    isSwiping = false
                                }
                            } else {
                                scope.launch {
                                    offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                                    isSwiping = false
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                                isSwiping = false
                            }
                        }
                    )
                }
                .clickable(enabled = !showDeleteBackground, onClick = onClick)
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QueueArtworkThumb(item.track.thumbnailUrl, lowMemory)
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.track.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = listOfNotNull(
                            item.track.artist.takeIf { it.isNotBlank() },
                            if (item.origin == QueueOrigin.USER) "Queued" else null,
                            formatQueueDuration(item.track.durationSeconds).takeIf { it != "—" }
                        ).joinToString(" · "),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // Dedicated vertical drag handle so horizontal swipe & vertical drag never conflict
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .pointerInput(item.queueItemId) {
                            detectVerticalDragGestures(
                                onDragStart = { latestOnDragStart.value() },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    latestOnDragDelta.value(dragAmount)
                                },
                                onDragEnd = { latestOnDragEnd.value() },
                                onDragCancel = { latestOnDragEnd.value() }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.DragHandle,
                        contentDescription = "Reorder track",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueArtworkThumb(url: String, lowMemory: Boolean) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            val sizePx = if (lowMemory) 144 else 256
            val request = remember(url, lowMemory) {
                ImageRequest.Builder(context)
                    .data(url)
                    .size(sizePx, sizePx)
                    .crossfade(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = "Track artwork",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().fillMaxHeight()
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

private fun formatQueueDuration(seconds: Long): String {
    if (seconds <= 0L) return "—"
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val remaining = seconds % 60L
    return if (hours > 0L) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, remaining)
    } else {
        String.format(java.util.Locale.US, "%d:%02d", minutes, remaining)
    }
}
