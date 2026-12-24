package com.aeri.android

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.ComponentCallbacks2
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

private const val ACTION_REPEAT = "com.auralis.action.CYCLE_REPEAT"
private const val ACTION_FAVORITE = "com.auralis.action.TOGGLE_FAVORITE"
private const val FAVORITES_KEY = "favorites"
private const val PLAYER_STATE_KEY = "player_state"
private const val PREFS_NAME_SERVICE = "aeri_player"

/**
 * Shared in-process bridge giving Compose a single authoritative queue snapshot
 * and routing every queue/playback mutation directly to [MusicService].
 * Eliminates dual-ownership desynchronization between Activity and Service.
 */
@UnstableApi
object QueueCoordinator {
    private val _queueState = MutableStateFlow(QueueState())
    val queueState: StateFlow<QueueState> = _queueState.asStateFlow()

    private val _statusMessage = MutableStateFlow("Discover something worth replaying.")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _notice = MutableStateFlow("")
    val notice: StateFlow<String> = _notice.asStateFlow()

    private val _isResolving = MutableStateFlow(false)
    val isResolving: StateFlow<Boolean> = _isResolving.asStateFlow()

    private val _videoMode = MutableStateFlow(false)
    val videoMode: StateFlow<Boolean> = _videoMode.asStateFlow()

    private val _isLoadingVideo = MutableStateFlow(false)
    val isLoadingVideo: StateFlow<Boolean> = _isLoadingVideo.asStateFlow()

    private val _restoredPositionMs = MutableStateFlow(0L)
    val restoredPositionMs: StateFlow<Long> = _restoredPositionMs.asStateFlow()

    @Volatile
    private var serviceRef: WeakReference<MusicService>? = null

    fun attach(service: MusicService) {
        serviceRef = WeakReference(service)
    }

    fun detach(service: MusicService) {
        if (serviceRef?.get() === service) {
            serviceRef = null
        }
    }

    internal fun publishState(state: QueueState) {
        _queueState.value = state
    }

    internal fun publishStatus(message: String) {
        _statusMessage.value = message
    }

    internal fun publishResolving(resolving: Boolean) {
        _isResolving.value = resolving
    }

    internal fun publishVideoMode(enabled: Boolean) {
        _videoMode.value = enabled
    }

    internal fun publishLoadingVideo(loading: Boolean) {
        _isLoadingVideo.value = loading
    }

    internal fun publishRestoredPosition(positionMs: Long) {
        _restoredPositionMs.value = positionMs.coerceAtLeast(0L)
    }

    fun emitNotice(message: String) {
        _notice.value = message
    }

    fun clearNotice() {
        _notice.value = ""
    }

    fun replaceWithSeedAndPlay(track: AeriTrack): Boolean {
        val service = serviceRef?.get()
        if (service != null) {
            service.replaceWithSeedAndPlay(track)
            return true
        }
        // Fallback when controller is still connecting: stage queue state immediately.
        _queueState.value = QueueReducer.replaceWithSeed(_queueState.value, track)
        return false
    }

    fun replaceQueueAndPlay(tracks: List<AeriTrack>, startIndex: Int): Boolean {
        val service = serviceRef?.get()
        if (service != null) {
            service.replaceQueueAndPlay(tracks, startIndex)
            return true
        }
        _queueState.value = QueueReducer.replaceQueue(_queueState.value, tracks, startIndex)
        return false
    }

    fun addUserTrack(track: AeriTrack, playNext: Boolean) {
        val service = serviceRef?.get()
        if (service != null) {
            service.addUserTrack(track, playNext)
        } else {
            val (next, idx) = QueueReducer.insertUserTrack(_queueState.value, track, playNext)
            if (idx >= 0) {
                _queueState.value = next
                emitNotice(if (playNext) "Added to play next" else "Added to queue")
            } else {
                emitNotice("This track is already playing.")
            }
        }
    }

    fun playQueueItem(queueItemId: String) {
        val service = serviceRef?.get()
        if (service != null) {
            service.playQueueItem(queueItemId)
        } else {
            _queueState.value = QueueReducer.setActiveById(_queueState.value, queueItemId)
        }
    }

    fun removeQueueItem(queueItemId: String) {
        val service = serviceRef?.get()
        if (service != null) {
            service.removeQueueItem(queueItemId)
        } else {
            _queueState.value = QueueReducer.removeItem(_queueState.value, queueItemId).state
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val service = serviceRef?.get()
        if (service != null) {
            service.moveQueueItem(fromIndex, toIndex)
        } else {
            _queueState.value = QueueReducer.moveItem(_queueState.value, fromIndex, toIndex)
        }
    }

    fun clearUpcoming(includeUserQueue: Boolean = true) {
        val service = serviceRef?.get()
        if (service != null) {
            service.clearUpcoming(includeUserQueue)
        } else {
            _queueState.value = QueueReducer.clearUpcoming(_queueState.value, includeUserQueue)
        }
    }

    fun stopAndClearQueue() {
        val service = serviceRef?.get()
        if (service != null) {
            service.stopAndClearQueue()
        } else {
            _queueState.value = QueueState()
            _restoredPositionMs.value = 0L
            _isResolving.value = false
            _statusMessage.value = "Discover something worth replaying."
        }
    }

    fun skipNext() {
        serviceRef?.get()?.skipNext()
    }

    fun skipPrevious() {
        serviceRef?.get()?.skipPrevious()
    }

    fun togglePlayPause() {
        serviceRef?.get()?.togglePlayPause()
    }

    fun retryActiveTrack(excludedProviders: Set<String> = emptySet()) {
        serviceRef?.get()?.resolveAndPlayActive(excludedProviders)
    }

    fun notifyFavoritesChanged() {
        serviceRef?.get()?.refreshNotificationLayout()
    }

    fun toggleVideoMode(): Boolean = serviceRef?.get()?.toggleVideoMode() ?: false
}

@UnstableApi
class MusicService : MediaSessionService() {
    private var exoPlayer: ExoPlayer? = null
    private var mediaSourceFactory: DefaultMediaSourceFactory? = null
    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activeResolveJob: Job? = null
    private var videoResolveJob: Job? = null
    private var preloadNextJob: Job? = null
    private var recommendationsJob: Job? = null
    private var persistDebounceJob: Job? = null
    private var periodicSaveJob: Job? = null

    private var currentVideoMode = false
    private val failedProvidersByItemId = LruTtlCache<String, Set<String>>(32, 30 * 60 * 1000L)
    private val recommendedSeedCooldown = LruTtlCache<String, Boolean>(24, 20 * 60 * 1000L)
    private var preloadedNextItemId: String? = null
    private var lastPersistedSignature: String = ""
    private var isLowEndDevice: Boolean = false

    private fun isConstrainedNetwork(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return runCatching {
            cm.isActiveNetworkMetered ||
                cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }.getOrDefault(false)
    }

    private fun shouldDeferPreload(player: ExoPlayer): Boolean {
        if (!player.isPlaying || player.playbackState != Player.STATE_READY) return true
        if (!isLowEndDevice && !isConstrainedNetwork()) return false
        val durationMs = player.duration
        if (durationMs <= 0L) return true
        val remainingMs = (durationMs - player.currentPosition).coerceAtLeast(0L)
        val fraction = player.currentPosition.toFloat() / durationMs.toFloat()
        // On low-RAM or metered/data-saver connections, wait until the last 45s or >70% played
        // so the next track never steals bandwidth or heap during the current track.
        return remainingMs > 45_000L && fraction < 0.70f
    }

    private val customActions = listOf(ACTION_FAVORITE, ACTION_REPEAT)

    private fun command(action: String) = SessionCommand(action, Bundle.EMPTY)

    private val state: QueueState
        get() = QueueCoordinator.queueState.value

    private fun updateQueue(next: QueueState) {
        QueueCoordinator.publishState(next)
        schedulePersistState(immediate = false)
    }

    private fun onlineTrackReference(uri: String): Pair<Int, String>? {
        if (uri.startsWith("youtube:")) return 0 to uri.removePrefix("youtube:")
        if (!uri.startsWith("online:")) return null
        val value = uri.removePrefix("online:")
        val separator = value.indexOf(':')
        if (separator <= 0 || separator == value.lastIndex) return null
        val serviceId = value.substring(0, separator).toIntOrNull() ?: return null
        return serviceId to value.substring(separator + 1)
    }

    private fun mergeResolved(track: AeriTrack, resolved: ResolvedAudio): AeriTrack = track.copy(
        title = resolved.title.ifBlank { track.title },
        artist = resolved.artist.ifBlank { track.artist },
        thumbnailUrl = resolved.thumbnailUrl.ifBlank { track.thumbnailUrl },
        durationSeconds = resolved.durationSeconds.takeIf { it > 0L } ?: track.durationSeconds,
        viewCount = resolved.viewCount.takeIf { it >= 0L } ?: track.viewCount,
        likeCount = resolved.likeCount.takeIf { it >= 0L } ?: track.likeCount,
        uploadDate = resolved.uploadDate.ifBlank { track.uploadDate },
        description = resolved.description.ifBlank { track.description },
        uploaderUrl = resolved.uploaderUrl.ifBlank { track.uploaderUrl },
        uploaderVerified = resolved.uploaderVerified || track.uploaderVerified,
        streamUrl = resolved.audioUrl,
        videoUrl = resolved.videoUrl.ifBlank { track.videoUrl },
        videoIsOnly = if (resolved.videoUrl.isNotBlank()) resolved.videoIsOnly else track.videoIsOnly,
        videoMimeType = if (resolved.videoUrl.isNotBlank()) resolved.videoMimeType else track.videoMimeType,
        sourceLabel = when (resolved.providerName) {
            "NewPipe" -> track.sourceLabel
            "Piped" -> "YouTube · Piped"
            else -> resolved.providerName
        },
        streamProvider = resolved.providerName,
        audioMimeType = resolved.audioMimeType
    )

    private fun onlineTrackToAeri(item: OnlineTrack): AeriTrack {
        val uri = if (item.serviceId == 0) "youtube:${item.pageUrl}"
        else "online:${item.serviceId}:${item.pageUrl}"
        return AeriTrack(
            title = item.title,
            artist = item.artist,
            uri = uri,
            thumbnailUrl = item.thumbnailUrl,
            durationSeconds = item.durationSeconds,
            viewCount = item.viewCount,
            uploadDate = item.uploadDate,
            description = item.shortDescription,
            uploaderUrl = item.uploaderUrl,
            uploaderVerified = item.uploaderVerified,
            sourceLabel = item.sourceLabel
        )
    }

    private fun buildMediaItem(item: QueueItem, useVideo: Boolean = false): MediaItem {
        val track = item.track
        val chosenUri = if (useVideo && track.videoUrl.isNotBlank()) track.videoUrl else track.streamUrl
        val extras = Bundle().apply {
            putString("track_uri", track.uri)
            putString("queue_item_id", item.queueItemId)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setDisplayTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.sourceLabel)
            .setSubtitle(track.artist)
            .setExtras(extras)
            .apply {
                if (track.thumbnailUrl.startsWith("http")) {
                    setArtworkUri(Uri.parse(track.thumbnailUrl))
                }
            }
            .build()
        val cleanUri = chosenUri.substringBefore('?')
        val mime = if (useVideo && track.videoUrl.isNotBlank()) {
            when {
                track.videoMimeType.contains("mpegURL", ignoreCase = true) ||
                    cleanUri.endsWith(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
                track.videoMimeType.contains("mp4", ignoreCase = true) ||
                    cleanUri.endsWith(".mp4", ignoreCase = true) -> MimeTypes.VIDEO_MP4
                track.videoMimeType.contains("webm", ignoreCase = true) ||
                    cleanUri.endsWith(".webm", ignoreCase = true) -> MimeTypes.VIDEO_WEBM
                track.videoMimeType.isNotBlank() -> track.videoMimeType
                else -> null
            }
        } else {
            track.audioMimeType.takeIf { it.isNotBlank() }
                ?: if (cleanUri.endsWith(".m3u8", ignoreCase = true)) {
                    MimeTypes.APPLICATION_M3U8
                } else null
        }
        return MediaItem.Builder()
            .setMediaId(item.queueItemId)
            .setUri(Uri.parse(chosenUri))
            .setMimeType(mime)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun notificationButtons(player: Player): List<CommandButton> {
        val activeTrack = state.currentTrack
        val favorite = FavoritesCache.isFavorite(this, activeTrack?.uri)
        val repeatIconRes = when (player.repeatMode) {
            Player.REPEAT_MODE_ONE -> R.drawable.ic_auralis_repeat_one
            Player.REPEAT_MODE_ALL -> R.drawable.ic_auralis_repeat_all
            else -> R.drawable.ic_auralis_repeat_off
        }
        val repeatLabel = when (player.repeatMode) {
            Player.REPEAT_MODE_ONE -> "Repeat one"
            Player.REPEAT_MODE_ALL -> "Repeat all"
            else -> "Repeat off"
        }

        // Media3 1.5.1 renders Previous, Play/Pause, and Next natively from ForwardingPlayer;
        // expose Favorite and Repeat via custom layout actions using bundled vector icons.
        return listOf(
            CommandButton.Builder()
                .setDisplayName(if (favorite) "Remove favourite" else "Add to favourites")
                .setSessionCommand(command(ACTION_FAVORITE))
                .setIconResId(if (favorite) R.drawable.ic_auralis_heart_filled else R.drawable.ic_auralis_heart_outline)
                .setEnabled(true)
                .build(),
            CommandButton.Builder()
                .setDisplayName(repeatLabel)
                .setSessionCommand(command(ACTION_REPEAT))
                .setIconResId(repeatIconRes)
                .setEnabled(true)
                .build()
        )
    }

    internal fun refreshNotificationLayout() {
        val player = exoPlayer ?: return
        mediaSession?.setCustomLayout(notificationButtons(player))
    }

    private suspend fun resolveTrackStream(
        track: AeriTrack,
        excludedProviders: Set<String> = emptySet()
    ): AeriTrack {
        val liteMode = runCatching {
            getSharedPreferences(PREFS_NAME_SERVICE, MODE_PRIVATE).getBoolean("lite_mode", false)
        }.getOrDefault(false)
        NetworkVideoPolicy.refresh(this, liteModeOverride = liteMode)
        val ref = onlineTrackReference(track.uri)
        if (ref != null) {
            val resolved = if (ref.first == 1) {
                runCatching {
                    MusicProviderManager.resolve(ref.second, ref.first)
                }.getOrElse { soundCloudError ->
                    runCatching {
                        MusicProviderManager.resolveYouTubeAlternative(track.title, track.artist)
                    }.getOrElse {
                        throw IllegalStateException(
                            "This SoundCloud track is restricted or has no playable stream, and no YouTube alternative was found.",
                            soundCloudError
                        )
                    }
                }
            } else if (ref.first == 0) {
                MusicProviderManager.resolveFallback(ref.second, excludedProviders)
            } else {
                MusicProviderManager.resolve(ref.second, ref.first)
            }
            return mergeResolved(track, resolved)
        }
        return track.copy(streamUrl = track.streamUrl.ifBlank { track.uri })
    }

    internal fun replaceWithSeedAndPlay(track: AeriTrack) {
        cancelBackgroundJobs()
        val next = QueueReducer.replaceWithSeed(state, track)
        updateQueue(next)
        resolveAndPlayActive(emptySet(), startPositionMs = 0L, shouldFetchRecommendations = true)
    }

    internal fun replaceQueueAndPlay(tracks: List<AeriTrack>, startIndex: Int) {
        cancelBackgroundJobs()
        val next = QueueReducer.replaceQueue(state, tracks, startIndex)
        updateQueue(next)
        val shouldAutoplay = tracks.size == 1
        resolveAndPlayActive(emptySet(), startPositionMs = 0L, shouldFetchRecommendations = shouldAutoplay)
    }

    internal fun addUserTrack(track: AeriTrack, playNext: Boolean) {
        val wasEmpty = state.items.isEmpty()
        val (updated, insertIndex) = QueueReducer.insertUserTrack(state, track, playNext)
        if (insertIndex < 0) {
            QueueCoordinator.emitNotice("This track is already playing.")
            return
        }
        updateQueue(updated)
        if (wasEmpty) {
            resolveAndPlayActive(emptySet(), startPositionMs = 0L, shouldFetchRecommendations = true)
            return
        }
        val activeIdx = updated.activeIndex
        if (insertIndex == activeIdx + 1) {
            reconcilePreloadedNext(forceRefresh = true)
        }
        QueueCoordinator.emitNotice(if (playNext) "Added to play next" else "Added to queue")
    }

    internal fun playQueueItem(queueItemId: String) {
        val target = state.items.firstOrNull { it.queueItemId == queueItemId } ?: return
        if (target.queueItemId == state.activeItemId && exoPlayer?.currentMediaItem?.mediaId == queueItemId) {
            val player = exoPlayer ?: return
            player.seekTo(0L)
            player.play()
            return
        }
        activeResolveJob?.cancel()
        preloadNextJob?.cancel()
        updateQueue(QueueReducer.setActiveById(state, queueItemId))
        resolveAndPlayActive(emptySet(), startPositionMs = 0L, shouldFetchRecommendations = false)
    }

    internal fun removeQueueItem(queueItemId: String) {
        val result = QueueReducer.removeItem(state, queueItemId)
        if (result.removedIndex < 0) return
        updateQueue(result.state)

        val player = exoPlayer
        if (result.removedActive) {
            activeResolveJob?.cancel()
            preloadNextJob?.cancel()
            preloadedNextItemId = null
            if (result.state.items.isEmpty()) {
                player?.stop()
                player?.clearMediaItems()
                QueueCoordinator.publishStatus("Queue cleared.")
            } else {
                resolveAndPlayActive(emptySet(), startPositionMs = 0L, shouldFetchRecommendations = false)
            }
        } else if (queueItemId == preloadedNextItemId) {
            removePreloadedNextFromPlayer()
            reconcilePreloadedNext(forceRefresh = true)
        } else {
            reconcilePreloadedNext(forceRefresh = false)
        }
    }

    internal fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val previousNextId = state.items.getOrNull(state.activeIndex + 1)?.queueItemId
        val moved = QueueReducer.moveItem(state, fromIndex, toIndex)
        if (moved === state) return
        updateQueue(moved)
        val newNextId = moved.items.getOrNull(moved.activeIndex + 1)?.queueItemId
        if (previousNextId != newNextId) {
            reconcilePreloadedNext(forceRefresh = true)
        }
    }

    internal fun clearUpcoming(includeUserQueue: Boolean) {
        val cleared = QueueReducer.clearUpcoming(state, includeUserQueue)
        if (cleared === state) return
        updateQueue(cleared)
        if (includeUserQueue) {
            preloadNextJob?.cancel()
            removePreloadedNextFromPlayer()
            QueueCoordinator.emitNotice("Upcoming queue cleared.")
        } else {
            reconcilePreloadedNext(forceRefresh = true)
            QueueCoordinator.emitNotice("Recommendations cleared.")
        }
    }

    internal fun stopAndClearQueue() {
        stopPeriodicSaveLoop()
        persistDebounceJob?.cancel()
        cancelBackgroundJobs()
        currentVideoMode = false
        QueueCoordinator.publishVideoMode(false)
        QueueCoordinator.publishLoadingVideo(false)
        failedProvidersByItemId.clear()
        exoPlayer?.let { player ->
            player.playWhenReady = false
            player.stop()
            player.clearMediaItems()
        }
        QueueCoordinator.publishResolving(false)
        QueueCoordinator.publishRestoredPosition(0L)
        QueueCoordinator.publishStatus("Discover something worth replaying.")
        QueueCoordinator.publishState(QueueState())
        lastPersistedSignature = ""
        getSharedPreferences(PREFS_NAME_SERVICE, MODE_PRIVATE)
            .edit()
            .remove(PLAYER_STATE_KEY)
            .apply()
        refreshNotificationLayout()
    }

    internal fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (player.currentMediaItem == null && state.activeItem != null) {
            resolveAndPlayActive(emptySet(), startPositionMs = QueueCoordinator.restoredPositionMs.value)
            return
        }
        if (player.isPlaying) player.pause() else player.play()
    }

    private fun switchActiveMediaMode(active: QueueItem, useVideo: Boolean) {
        val player = exoPlayer ?: return
        val resumeAt = player.currentPosition.coerceAtLeast(0L)
        val shouldPlay = player.playWhenReady || player.isPlaying
        currentVideoMode = useVideo
        QueueCoordinator.publishVideoMode(useVideo)
        val factory = mediaSourceFactory
        if (useVideo && active.track.videoIsOnly && active.track.streamUrl.isNotBlank() && factory != null) {
            val videoSource = factory.createMediaSource(buildMediaItem(active, useVideo = true))
            val audioSource = factory.createMediaSource(buildMediaItem(active, useVideo = false))
            player.setMediaSource(MergingMediaSource(videoSource, audioSource), resumeAt)
        } else {
            player.setMediaItem(buildMediaItem(active, useVideo = useVideo), resumeAt)
        }
        player.prepare()
        if (shouldPlay) player.play()
    }

    internal fun toggleVideoMode(): Boolean {
        val player = exoPlayer ?: return false
        val active = state.activeItem ?: return false
        val liteMode = runCatching {
            getSharedPreferences(PREFS_NAME_SERVICE, MODE_PRIVATE).getBoolean("lite_mode", false)
        }.getOrDefault(false)
        NetworkVideoPolicy.refresh(this, liteModeOverride = liteMode)

        // Turning video off: switch back instantaneously to crisp audio stream.
        if (currentVideoMode) {
            videoResolveJob?.cancel()
            QueueCoordinator.publishLoadingVideo(false)
            switchActiveMediaMode(active, useVideo = false)
            return false
        }

        // Fast path: adaptive video URL already resolved for this track.
        if (active.track.videoUrl.isNotBlank()) {
            switchActiveMediaMode(active, useVideo = true)
            QueueCoordinator.emitNotice("Playing video (${NetworkVideoPolicy.qualityLabel} adaptive)")
            return true
        }

        // On-demand path: resolve via NewPipe (muxed -> HLS -> videoOnly), Piped, and InnerTubeX.
        val ref = onlineTrackReference(active.track.uri)
        if (ref == null || ref.first != 0) {
            QueueCoordinator.emitNotice("Video is not available for this track.")
            return false
        }
        videoResolveJob?.cancel()
        QueueCoordinator.publishLoadingVideo(true)
        val targetItemId = active.queueItemId
        videoResolveJob = serviceScope.launch {
            try {
                val resolvedVideo = MusicProviderManager.resolveVideo(ref.second)
                if (state.activeItemId != targetItemId) return@launch
                if (resolvedVideo == null || resolvedVideo.url.isBlank()) {
                    QueueCoordinator.emitNotice("Video stream is unavailable for this track right now.")
                    return@launch
                }
                val latestItem = state.activeItem ?: return@launch
                val updatedTrack = latestItem.track.copy(
                    videoUrl = resolvedVideo.url,
                    videoIsOnly = resolvedVideo.isVideoOnly,
                    videoMimeType = resolvedVideo.mimeType,
                    streamUrl = latestItem.track.streamUrl.ifBlank { resolvedVideo.audioFallbackUrl }
                )
                val updatedItem = latestItem.copy(track = updatedTrack)
                updateQueue(QueueReducer.updateTrack(state, targetItemId, updatedTrack))
                if (player.currentMediaItem != null || updatedTrack.streamUrl.isNotBlank()) {
                    switchActiveMediaMode(updatedItem, useVideo = true)
                    QueueCoordinator.emitNotice("Playing video (${NetworkVideoPolicy.qualityLabel} adaptive)")
                }
            } finally {
                if (state.activeItemId == targetItemId) {
                    QueueCoordinator.publishLoadingVideo(false)
                }
            }
        }
        return false
    }

    internal fun skipNext() {
        val player = exoPlayer ?: return
        val currentState = state
        if (currentState.items.isEmpty()) return

        val nextIndex = QueueReducer.computeNextIndex(
            state = currentState,
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_ONE -> 2
                Player.REPEAT_MODE_ALL -> 1
                else -> 0
            }
        )
        if (nextIndex < 0) {
            player.pause()
            return
        }
        val nextItem = currentState.items[nextIndex]
        // Fast path: if ExoPlayer already has the exact target item preloaded as index 1, advance immediately.
        if (player.mediaItemCount > 1 &&
            player.currentMediaItemIndex == 0 &&
            player.getMediaItemAt(1).mediaId == nextItem.queueItemId
        ) {
            player.seekToNextMediaItem()
            return
        }
        playQueueItem(nextItem.queueItemId)
    }

    internal fun skipPrevious() {
        val player = exoPlayer ?: return
        if (player.currentPosition > 5_000L) {
            player.seekTo(0L)
            return
        }
        val currentIdx = state.activeIndex
        if (currentIdx > 0) {
            val prev = state.items[currentIdx - 1]
            playQueueItem(prev.queueItemId)
        } else {
            player.seekTo(0L)
        }
    }

    private fun cancelBackgroundJobs() {
        activeResolveJob?.cancel()
        videoResolveJob?.cancel()
        preloadNextJob?.cancel()
        recommendationsJob?.cancel()
        preloadedNextItemId = null
    }

    internal fun resolveAndPlayActive(
        excludedProviders: Set<String> = emptySet(),
        startPositionMs: Long = 0L,
        shouldFetchRecommendations: Boolean = false
    ) {
        val player = exoPlayer ?: return
        val activeItem = state.activeItem ?: return

        activeResolveJob?.cancel()
        videoResolveJob?.cancel()
        preloadNextJob?.cancel()
        preloadedNextItemId = null
        currentVideoMode = false
        QueueCoordinator.publishVideoMode(false)
        QueueCoordinator.publishLoadingVideo(false)

        activeResolveJob = serviceScope.launch {
            QueueCoordinator.publishResolving(true)
            QueueCoordinator.publishStatus("Preparing ${activeItem.track.title}")
            try {
                val resolvedTrack = resolveTrackStream(activeItem.track, excludedProviders)
                // Abort if the user selected another track while resolving.
                if (state.activeItemId != activeItem.queueItemId) return@launch

                val updatedItem = activeItem.copy(track = resolvedTrack)
                updateQueue(QueueReducer.updateTrack(state, activeItem.queueItemId, resolvedTrack))

                player.setMediaItem(buildMediaItem(updatedItem, useVideo = false), startPositionMs.coerceAtLeast(0L))
                player.prepare()
                player.play()
                QueueCoordinator.publishRestoredPosition(0L)
                QueueCoordinator.publishStatus("Playing from ${resolvedTrack.sourceLabel}")

                // Only fetch fresh recommendations when replacing the seed or running low.
                if (shouldFetchRecommendations) {
                    fetchRecommendationsForSeed(updatedItem, replaceStale = true)
                } else {
                    replenishRecommendationsIfNeeded()
                }
                // Lazily prepare at most ONE upcoming track for smooth transitions.
                reconcilePreloadedNext(forceRefresh = true)
            } catch (error: Exception) {
                if (state.activeItemId == activeItem.queueItemId) {
                    val message = error.message?.take(140) ?: "Could not load this track. Try again."
                    QueueCoordinator.publishStatus(message)
                    QueueCoordinator.emitNotice(message)
                }
            } finally {
                if (state.activeItemId == activeItem.queueItemId) {
                    QueueCoordinator.publishResolving(false)
                }
            }
        }
    }

    /**
     * Resolves AT MOST ONE upcoming track (the immediate next track in the queue)
     * strictly when the active track is smoothly playing. On low-RAM or metered/data-saver
     * networks, defers resolution & buffering until the final 45s (or 70% progress).
     */
    private fun reconcilePreloadedNext(forceRefresh: Boolean) {
        val player = exoPlayer ?: return
        if (player.currentMediaItem == null) return
        val currentState = state
        val activeIdx = currentState.activeIndex
        if (activeIdx < 0) return

        val nextItem = currentState.items.getOrNull(activeIdx + 1)
        if (nextItem == null) {
            preloadNextJob?.cancel()
            removePreloadedNextFromPlayer()
            return
        }
        if (!forceRefresh && preloadedNextItemId == nextItem.queueItemId && player.mediaItemCount > 1) {
            return
        }
        if (forceRefresh) {
            preloadNextJob?.cancel()
            removePreloadedNextFromPlayer()
        }
        if (shouldDeferPreload(player)) {
            return
        }
        if (preloadNextJob?.isActive == true && !forceRefresh) return

        preloadNextJob?.cancel()
        val expectedActiveId = currentState.activeItemId
        val targetItemId = nextItem.queueItemId

        preloadNextJob = serviceScope.launch {
            // Settle delay prevents wasted extractions when users skip rapidly or right after start.
            delay(if (isLowEndDevice) 1_800L else 1_200L)
            if (state.activeItemId != expectedActiveId) return@launch
            if (shouldDeferPreload(player)) return@launch
            val currentNext = state.items.getOrNull(state.activeIndex + 1) ?: return@launch
            if (currentNext.queueItemId != targetItemId) return@launch

            val resolved = runCatching { resolveTrackStream(currentNext.track) }.getOrNull() ?: return@launch
            if (resolved.streamUrl.isBlank()) return@launch
            if (state.activeItemId != expectedActiveId) return@launch
            val verifyNext = state.items.getOrNull(state.activeIndex + 1) ?: return@launch
            if (verifyNext.queueItemId != targetItemId) return@launch

            val updatedNext = verifyNext.copy(track = resolved)
            updateQueue(QueueReducer.updateTrack(state, targetItemId, resolved))
            if (player.currentMediaItem?.mediaId == expectedActiveId && player.isPlaying) {
                removePreloadedNextFromPlayer()
                player.addMediaItem(1.coerceAtMost(player.mediaItemCount), buildMediaItem(updatedNext))
                preloadedNextItemId = targetItemId
            }
        }
    }

    private fun removePreloadedNextFromPlayer() {
        val player = exoPlayer ?: return
        preloadedNextItemId = null
        while (player.mediaItemCount > 1) {
            val removeIdx = if (player.currentMediaItemIndex == 0) player.mediaItemCount - 1 else 0
            player.removeMediaItem(removeIdx)
        }
    }

    private fun replenishRecommendationsIfNeeded() {
        val currentState = state
        val active = currentState.activeItem ?: return
        // Only top up when 2 or fewer upcoming autoplay recommendations remain.
        if (currentState.recommendationCount > 2) return
        fetchRecommendationsForSeed(active, replaceStale = false)
    }

    private fun fetchRecommendationsForSeed(seedItem: QueueItem, replaceStale: Boolean) {
        val seedKey = canonicalTrackKey(seedItem.track.uri)
        val ref = onlineTrackReference(seedKey) ?: return
        if (ref.first != 0 || !ref.second.startsWith("http")) return
        if (!replaceStale && recommendedSeedCooldown.get(seedKey) != null) return

        recommendationsJob?.cancel()
        recommendedSeedCooldown.put(seedKey, true)
        val alignedSeed = if (replaceStale) seedKey else state.seedUri.ifBlank { seedKey }
        updateQueue(state.copy(seedUri = alignedSeed, loadingRecommendations = true))

        recommendationsJob = serviceScope.launch {
            try {
                val related = MusicProviderManager.relatedYouTubeTracks(
                    ref.second,
                    QueueReducer.MAX_RECOMMENDATIONS
                ).map(::onlineTrackToAeri)

                if (state.seedUri != alignedSeed) return@launch
                val updated = if (replaceStale) {
                    QueueReducer.replaceRecommendations(
                        state = state,
                        seedUri = alignedSeed,
                        candidates = related,
                        maxRecommendations = QueueReducer.MAX_RECOMMENDATIONS
                    )
                } else {
                    QueueReducer.appendRecommendations(
                        state = state,
                        seedUri = alignedSeed,
                        candidates = related,
                        maxRecommendations = QueueReducer.MAX_RECOMMENDATIONS
                    )
                }
                updateQueue(updated)
                reconcilePreloadedNext(forceRefresh = false)
            } catch (_: Exception) {
                recommendedSeedCooldown.remove(seedKey)
                if (state.seedUri == alignedSeed) {
                    updateQueue(state.copy(loadingRecommendations = false))
                }
            }
        }
    }

    private fun handlePlaybackError(player: ExoPlayer, error: PlaybackException) {
        val activeItem = state.activeItem ?: return
        // Graceful instant fallback if adaptive video fails to decode or stream.
        if (currentVideoMode && activeItem.track.streamUrl.isNotBlank()) {
            switchActiveMediaMode(activeItem, useVideo = false)
            QueueCoordinator.emitNotice("Switched back to audio for smoother playback.")
            return
        }
        val ref = onlineTrackReference(activeItem.track.uri)
        if (ref == null) {
            QueueCoordinator.publishStatus("Playback failed (${error.errorCodeName}).")
            QueueCoordinator.emitNotice("Playback failed (${error.errorCodeName}). Try another track.")
            return
        }

        // Invalidate stale cached URL so retries request a fresh signed URL.
        MusicProviderManager.invalidateResolved(ref.second)

        if (ref.first == 1 && activeItem.track.streamProvider != "YouTube alternative") {
            activeResolveJob?.cancel()
            activeResolveJob = serviceScope.launch {
                QueueCoordinator.publishStatus("SoundCloud stream failed; finding a YouTube alternative…")
                try {
                    val alt = MusicProviderManager.resolveYouTubeAlternative(
                        activeItem.track.title,
                        activeItem.track.artist
                    )
                    if (state.activeItemId != activeItem.queueItemId) return@launch
                    val replacement = mergeResolved(activeItem.track, alt)
                    val updatedItem = activeItem.copy(track = replacement)
                    updateQueue(QueueReducer.updateTrack(state, activeItem.queueItemId, replacement))
                    player.replaceMediaItem(player.currentMediaItemIndex.coerceAtLeast(0), buildMediaItem(updatedItem))
                    player.prepare()
                    player.play()
                    QueueCoordinator.publishStatus("Playing YouTube alternative")
                } catch (fallbackError: Exception) {
                    val msg = "SoundCloud playback failed: ${fallbackError.message?.take(100) ?: error.errorCodeName}"
                    QueueCoordinator.publishStatus(msg)
                    QueueCoordinator.emitNotice(msg)
                }
            }
            return
        }

        if (ref.first != 0) {
            QueueCoordinator.publishStatus("Playback failed (${error.errorCodeName}).")
            QueueCoordinator.emitNotice("Playback failed (${error.errorCodeName}). Try another track.")
            return
        }

        val failedProvider = when (activeItem.track.streamProvider) {
            "NewPipe" -> "newpipe-youtube"
            "YouTube · InnerTubeX" -> "innertubex"
            "Piped" -> "piped"
            else -> "unknown"
        }
        val excluded = failedProvidersByItemId.get(activeItem.queueItemId).orEmpty() + failedProvider
        if (excluded.size >= 3) {
            QueueCoordinator.publishStatus("All YouTube playback sources failed (${error.errorCodeName}).")
            QueueCoordinator.emitNotice("All YouTube playback sources failed. Skipping to next track.")
            if (state.activeIndex < state.items.lastIndex) skipNext()
            return
        }
        failedProvidersByItemId.put(activeItem.queueItemId, excluded)
        QueueCoordinator.publishStatus("Stream failed; trying another source…")
        // Replace ONLY the failed track — never wipe the rest of the queue.
        resolveAndPlayActive(excludedProviders = excluded, startPositionMs = player.currentPosition.coerceAtLeast(0L))
    }

    private fun toggleFavoriteCurrent() {
        val track = state.currentTrack ?: return
        val key = canonicalTrackKey(track.uri)
        if (key.isBlank()) return
        serviceScope.launch(Dispatchers.IO) {
            val prefs = getSharedPreferences(PREFS_NAME_SERVICE, MODE_PRIVATE)
            val existing = runCatching {
                JSONArray(prefs.getString(FAVORITES_KEY, "[]") ?: "[]")
            }.getOrDefault(JSONArray())
            val updated = JSONArray()
            val uris = mutableListOf<String>()
            var removed = false
            for (index in 0 until existing.length()) {
                val entry = existing.optJSONObject(index) ?: continue
                val entryUri = entry.optString("uri")
                if (canonicalTrackKey(entryUri) == key && !removed) {
                    removed = true
                } else {
                    updated.put(entry)
                    if (entryUri.isNotBlank()) uris += entryUri
                }
            }
            if (!removed) {
                updated.put(
                    JSONObject()
                        .put("title", track.title.ifBlank { "Audio" })
                        .put("artist", track.artist.ifBlank { "Unknown artist" })
                        .put("uri", track.uri)
                        .put("thumbnailUrl", track.thumbnailUrl)
                        .put("durationSeconds", track.durationSeconds)
                        .put("viewCount", track.viewCount)
                        .put("likeCount", track.likeCount)
                        .put("uploadDate", track.uploadDate)
                        .put("description", track.description)
                        .put("uploaderUrl", track.uploaderUrl)
                        .put("uploaderVerified", track.uploaderVerified)
                        .put("sourceLabel", track.sourceLabel.ifBlank { "YouTube" })
                )
                uris += track.uri
            }
            prefs.edit().putString(FAVORITES_KEY, updated.toString()).apply()
            FavoritesCache.update(uris)
            withContext(Dispatchers.Main.immediate) { refreshNotificationLayout() }
        }
    }

    private fun schedulePersistState(immediate: Boolean) {
        val player = exoPlayer ?: return
        if (immediate) {
            persistDebounceJob?.cancel()
            val snapshot = captureStateSnapshot(player) ?: return
            persistSnapshotAsync(snapshot)
            return
        }
        persistDebounceJob?.cancel()
        persistDebounceJob = serviceScope.launch {
            delay(1_200L)
            val currentPlayer = exoPlayer ?: return@launch
            val snapshot = captureStateSnapshot(currentPlayer) ?: return@launch
            persistSnapshotAsync(snapshot)
        }
    }

    private data class PersistSnapshot(
        val json: String,
        val signature: String
    )

    /**
     * Captures lightweight metadata on the main thread; JSON serialization happens on IO.
     * Deliberately omits signed `streamUrl`s so restored sessions never replay expired URLs.
     */
    private fun captureStateSnapshot(player: ExoPlayer): PersistSnapshot? {
        val currentState = state
        if (currentState.items.isEmpty()) return null
        val position = player.currentPosition.coerceAtLeast(0L)
        val repeatMode = player.repeatMode
        val shuffle = player.shuffleModeEnabled
        val signature = "${currentState.version}|${currentState.activeItemId}|$repeatMode|$shuffle|${position / 5000L}"
        if (signature == lastPersistedSignature) return null

        val itemsArray = JSONArray()
        for (item in currentState.items) {
            val t = item.track
            itemsArray.put(
                JSONObject()
                    .put("queueItemId", item.queueItemId)
                    .put("origin", item.origin.name)
                    .put("uri", t.uri)
                    .put("title", t.title)
                    .put("artist", t.artist)
                    .put("thumbnailUrl", t.thumbnailUrl)
                    .put("durationSeconds", t.durationSeconds)
                    .put("sourceLabel", t.sourceLabel)
            )
        }
        val root = JSONObject()
            .put("items", itemsArray)
            .put("activeItemId", currentState.activeItemId.orEmpty())
            .put("seedUri", currentState.seedUri)
            .put("position", position)
            .put("repeatMode", repeatMode)
            .put("shuffle", shuffle)
        return PersistSnapshot(root.toString(), signature)
    }

    private fun persistSnapshotAsync(snapshot: PersistSnapshot) {
        lastPersistedSignature = snapshot.signature
        serviceScope.launch(Dispatchers.IO) {
            getSharedPreferences(PREFS_NAME_SERVICE, MODE_PRIVATE)
                .edit()
                .putString(PLAYER_STATE_KEY, snapshot.json)
                .apply()
        }
    }

    private fun restoreMetadataOnlyState(player: ExoPlayer) {
        serviceScope.launch(Dispatchers.IO) {
            FavoritesCache.ensureLoaded(this@MusicService)
            val raw = getSharedPreferences(PREFS_NAME_SERVICE, MODE_PRIVATE)
                .getString(PLAYER_STATE_KEY, "{}") ?: "{}"
            val saved = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
            val itemsArray = saved.optJSONArray("items") ?: JSONArray()
            val restoredItems = buildList {
                for (index in 0 until itemsArray.length()) {
                    val entry = itemsArray.optJSONObject(index) ?: continue
                    val uri = entry.optString("uri")
                    if (uri.isBlank()) continue
                    val origin = runCatching {
                        QueueOrigin.valueOf(entry.optString("origin", QueueOrigin.USER.name))
                    }.getOrDefault(QueueOrigin.USER)
                    add(
                        QueueItem(
                            queueItemId = entry.optString("queueItemId").ifBlank { newQueueItemId() },
                            origin = origin,
                            track = AeriTrack(
                                title = entry.optString("title", "Audio"),
                                artist = entry.optString("artist"),
                                uri = uri,
                                thumbnailUrl = entry.optString("thumbnailUrl"),
                                durationSeconds = entry.optLong("durationSeconds", 0L),
                                sourceLabel = entry.optString("sourceLabel", "YouTube")
                            )
                        )
                    )
                }
            }
            if (restoredItems.isEmpty()) return@launch
            val activeId = saved.optString("activeItemId")
                .takeIf { id -> restoredItems.any { it.queueItemId == id } }
                ?: restoredItems.first().queueItemId
            val restoredState = QueueState(
                items = restoredItems,
                activeItemId = activeId,
                seedUri = saved.optString("seedUri"),
                loadingRecommendations = false,
                version = 1L
            )
            val position = saved.optLong("position", 0L).coerceAtLeast(0L)
            val repeatMode = saved.optInt("repeatMode", Player.REPEAT_MODE_OFF)
                .coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
            val shuffle = saved.optBoolean("shuffle", false)

            withContext(Dispatchers.Main.immediate) {
                if (state.items.isEmpty()) {
                    QueueCoordinator.publishState(restoredState)
                    QueueCoordinator.publishRestoredPosition(position)
                    player.repeatMode = repeatMode
                    player.shuffleModeEnabled = shuffle
                    refreshNotificationLayout()
                }
            }
        }
    }

    private fun startPeriodicSaveLoop() {
        periodicSaveJob?.cancel()
        periodicSaveJob = serviceScope.launch {
            while (isActive) {
                delay(if (isLowEndDevice) 10_000L else 12_000L)
                val player = exoPlayer ?: break
                if (player.isPlaying) {
                    schedulePersistState(immediate = true)
                    // Re-check deferred lazy preload as the track nears completion.
                    reconcilePreloadedNext(forceRefresh = false)
                }
            }
        }
    }

    private fun stopPeriodicSaveLoop() {
        periodicSaveJob?.cancel()
        periodicSaveJob = null
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().apply {
                customActions.forEach { add(command(it)) }
            }.build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setCustomLayout(notificationButtons(session.player))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val player = exoPlayer ?: session.player
            when (customCommand.customAction) {
                ACTION_REPEAT -> player.repeatMode = when (player.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
                ACTION_FAVORITE -> toggleFavoriteCurrent()
            }
            refreshNotificationLayout()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem != null && mediaItem.mediaId != state.activeItemId) {
                val updated = QueueReducer.setActiveById(state, mediaItem.mediaId)
                updateQueue(updated)
                currentVideoMode = false
                QueueCoordinator.publishVideoMode(false)
                QueueCoordinator.publishLoadingVideo(false)
                failedProvidersByItemId.remove(mediaItem.mediaId)
                preloadedNextItemId = null
                // Trim the previously played item out of ExoPlayer so at most [active, next] remain.
                val player = exoPlayer
                if (player != null && player.currentMediaItemIndex > 0) {
                    player.removeMediaItems(0, player.currentMediaItemIndex)
                }
                replenishRecommendationsIfNeeded()
                reconcilePreloadedNext(forceRefresh = true)
            }
            refreshNotificationLayout()
            schedulePersistState(immediate = false)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                QueueCoordinator.publishStatus("Playing")
                startPeriodicSaveLoop()
                reconcilePreloadedNext(forceRefresh = false)
            } else {
                stopPeriodicSaveLoop()
            }
            refreshNotificationLayout()
            schedulePersistState(immediate = false)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            refreshNotificationLayout()
            schedulePersistState(immediate = false)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer ?: return
            when (playbackState) {
                Player.STATE_BUFFERING -> QueueCoordinator.publishStatus("Buffering audio…")
                Player.STATE_ENDED -> {
                    if (player.repeatMode == Player.REPEAT_MODE_ONE) {
                        player.seekTo(0L)
                        player.play()
                    } else if (state.activeIndex < state.items.lastIndex || player.repeatMode == Player.REPEAT_MODE_ALL) {
                        skipNext()
                    }
                }
            }
            schedulePersistState(immediate = false)
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            refreshNotificationLayout()
            schedulePersistState(immediate = false)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            schedulePersistState(immediate = false)
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            EqualizerEngine.attachToSession(this@MusicService, audioSessionId)
        }

        override fun onPlayerError(error: PlaybackException) {
            val player = exoPlayer ?: return
            handlePlaybackError(player, error)
        }
    }

    override fun onCreate() {
        super.onCreate()
        QueueCoordinator.attach(this)
        EqualizerEngine.ensureLoaded(this)

        val defaultHeaders = mapOf(
            "User-Agent" to NewPipeSource.USER_AGENT,
            "Referer" to "https://www.youtube.com/",
            "Origin" to "https://www.youtube.com"
        )
        val upstreamFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(NewPipeSource.USER_AGENT)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(20_000)
            .setDefaultRequestProperties(defaultHeaders)
            .setAllowCrossProtocolRedirects(true)

        // Merge default headers with per-stream overrides instead of wiping defaults.
        val dataSourceFactory = ResolvingDataSource.Factory(upstreamFactory) { dataSpec ->
            if (dataSpec.uri.host.orEmpty().endsWith("googlevideo.com")) {
                val overrides = PlaybackRequestHeaders.forStream(dataSpec.uri.toString())
                if (overrides.isNotEmpty()) {
                    dataSpec.buildUpon()
                        .setHttpRequestHeaders(defaultHeaders + overrides)
                        .build()
                } else {
                    dataSpec
                }
            } else {
                dataSpec
            }
        }

        // Safe process-wide LRU cache (128 MB cap) for repeat listens and instant scrubbing.
        val cache = AudioCacheProvider.get(this)
        val cachedDataSourceFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(dataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val factory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(cachedDataSourceFactory)
        mediaSourceFactory = factory

        val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager
        val heapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        isLowEndDevice = am?.isLowRamDevice == true || heapMb <= 192L

        // Adaptive LoadControl: tighter heap & back-buffer caps on low-RAM Android devices
        // while keeping fast 1.5s startup and safe 3s rebuffer recovery.
        val loadControl = if (isLowEndDevice) {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 12_000,
                    /* maxBufferMs = */ 30_000,
                    /* bufferForPlaybackMs = */ 1_500,
                    /* bufferForPlaybackAfterRebufferMs = */ 3_000
                )
                .setBackBuffer(/* backBufferDurationMs = */ 5_000, /* retainBackBufferFromKeyframe = */ false)
                .setTargetBufferBytes(8 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()
        } else {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 15_000,
                    /* maxBufferMs = */ 45_000,
                    /* bufferForPlaybackMs = */ 1_500,
                    /* bufferForPlaybackAfterRebufferMs = */ 3_000
                )
                .setBackBuffer(/* backBufferDurationMs = */ 10_000, /* retainBackBufferFromKeyframe = */ false)
                .setTargetBufferBytes(12 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val realPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(factory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exoPlayer = realPlayer
        realPlayer.addListener(playerListener)
        val initialSessionId = realPlayer.audioSessionId
        if (initialSessionId != C.AUDIO_SESSION_ID_UNSET && initialSessionId > 0) {
            EqualizerEngine.attachToSession(this, initialSessionId)
        }

        // Wrap ExoPlayer in a ForwardingPlayer so MediaSession / notification / Bluetooth
        // Next & Previous buttons drive the unified QueueCoordinator seamlessly.
        val sessionPlayer = object : ForwardingPlayer(realPlayer) {
            override fun hasNextMediaItem(): Boolean {
                val s = state
                return s.items.isNotEmpty() &&
                    (s.activeIndex < s.items.lastIndex || realPlayer.repeatMode == Player.REPEAT_MODE_ALL)
            }

            override fun hasPreviousMediaItem(): Boolean {
                val s = state
                return s.items.isNotEmpty() && (s.activeIndex > 0 || realPlayer.currentPosition > 5_000L)
            }

            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean = when (command) {
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_PREVIOUS -> state.items.isNotEmpty()
                else -> super.isCommandAvailable(command)
            }

            override fun play() {
                if (realPlayer.currentMediaItem == null && state.activeItem != null) {
                    resolveAndPlayActive(emptySet(), QueueCoordinator.restoredPositionMs.value)
                } else {
                    super.play()
                }
            }

            override fun seekToNext() = skipNext()
            override fun seekToNextMediaItem() = skipNext()
            override fun seekToPrevious() = skipPrevious()
            override fun seekToPreviousMediaItem() = skipPrevious()
        }

        val openPlayerIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_player", true)
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            1001,
            openPlayerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(sessionActivity)
            .setCallback(sessionCallback)
            .build()
            .also { it.setCustomLayout(notificationButtons(realPlayer)) }

        restoreMetadataOnlyState(realPlayer)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) {
            preloadNextJob?.cancel()
            removePreloadedNextFromPlayer()
            MusicProviderManager.clearResolvedCache()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = exoPlayer
        if (player == null || !player.playWhenReady || state.items.isEmpty() || player.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        stopPeriodicSaveLoop()
        cancelBackgroundJobs()
        persistDebounceJob?.cancel()
        exoPlayer?.let { player ->
            val snapshot = captureStateSnapshot(player)
            if (snapshot != null) {
                getSharedPreferences(PREFS_NAME_SERVICE, MODE_PRIVATE)
                    .edit()
                    .putString(PLAYER_STATE_KEY, snapshot.json)
                    .apply()
            }
            player.removeListener(playerListener)
        }
        serviceScope.cancel()
        EqualizerEngine.releaseEffects()
        mediaSession?.release()
        mediaSession = null
        exoPlayer?.release()
        exoPlayer = null
        QueueCoordinator.detach(this)
        super.onDestroy()
    }
}
