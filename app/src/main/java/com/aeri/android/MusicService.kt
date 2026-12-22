package com.aeri.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import java.io.File
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private const val ACTION_REPEAT = "com.auralis.action.CYCLE_REPEAT"
private const val ACTION_FAVORITE = "com.auralis.action.TOGGLE_FAVORITE"
private const val FAVORITES_KEY = "favorites"
private const val PLAYER_STATE_KEY = "player_state"

@UnstableApi
class MusicService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var audioCache: SimpleCache? = null
    private val stateHandler = Handler(Looper.getMainLooper())
    private var persistTask: Runnable? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val relatedLoads = linkedSetOf<String>()
    private val streamRetries = mutableSetOf<String>()

    private val customActions = listOf(ACTION_FAVORITE, ACTION_REPEAT)

    private fun command(action: String) = SessionCommand(action, Bundle.EMPTY)

    private fun notificationButtons(player: Player): List<CommandButton> {
        val favorite = isFavorite(player.currentMediaItem)
        val repeatIcon = when (player.repeatMode) {
            Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
            Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
            else -> CommandButton.ICON_REPEAT_ALL
        }
        val repeatLabel = when (player.repeatMode) {
            Player.REPEAT_MODE_ONE -> "Repeat one"
            Player.REPEAT_MODE_ALL -> "Repeat all"
            else -> "Repeat off"
        }

        // Bind the standard transport buttons to real Player commands. This lets
        // Media3/system controls own Previous, Play/Pause and Next without adding
        // duplicate custom session actions.
        return listOf(
            CommandButton.Builder(CommandButton.ICON_PREVIOUS)
                .setDisplayName("Previous")
                .setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .setSlots(CommandButton.SLOT_BACK)
                .build(),
            CommandButton.Builder(if (player.isPlaying || player.playWhenReady) CommandButton.ICON_PAUSE else CommandButton.ICON_PLAY)
                .setDisplayName(if (player.isPlaying || player.playWhenReady) "Pause" else "Play")
                .setPlayerCommand(Player.COMMAND_PLAY_PAUSE)
                .setSlots(CommandButton.SLOT_CENTRAL)
                .build(),
            CommandButton.Builder(CommandButton.ICON_NEXT)
                .setDisplayName("Next")
                .setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .setSlots(CommandButton.SLOT_FORWARD)
                .build(),
            CommandButton.Builder(if (favorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(if (favorite) "Remove favourite" else "Add to favourites")
                .setSessionCommand(command(ACTION_FAVORITE))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(repeatIcon)
                .setDisplayName(repeatLabel)
                .setSessionCommand(command(ACTION_REPEAT))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()
        )
    }

    private fun isFavorite(item: androidx.media3.common.MediaItem?): Boolean {
        item ?: return false
        val uri = item.mediaId.ifBlank { item.localConfiguration?.uri?.toString().orEmpty() }
        if (uri.isBlank()) return false
        val favorites = runCatching {
            JSONArray(getSharedPreferences("aeri_player", MODE_PRIVATE).getString(FAVORITES_KEY, "[]") ?: "[]")
        }.getOrDefault(JSONArray())
        return (0 until favorites.length()).any { favorites.optJSONObject(it)?.optString("uri") == uri }
    }

    private fun refreshNotificationLayout() {
        mediaSession?.setMediaButtonPreferences(notificationButtons(mediaSession?.player ?: return))
    }

    private fun mediaItemFromResolved(track: OnlineTrack, resolved: ResolvedAudio): androidx.media3.common.MediaItem {
        PlaybackRequestHeaders.store(resolved.audioUrl, resolved.requestHeaders)
        val metadata = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(resolved.title.ifBlank { track.title })
            .setDisplayTitle(resolved.title.ifBlank { track.title })
            .setArtist(resolved.artist.ifBlank { track.artist })
            .setAlbumTitle(if (resolved.providerName == "Piped") "YouTube · Piped" else track.sourceLabel)
            .setSubtitle(resolved.artist.ifBlank { track.artist })
            .apply {
                val artwork = resolved.thumbnailUrl.ifBlank { track.thumbnailUrl }
                if (artwork.startsWith("http")) setArtworkUri(android.net.Uri.parse(artwork))
            }
            .build()
        val mime = resolved.audioMimeType.takeIf { it.isNotBlank() }
            ?: if (resolved.audioUrl.substringBefore('?').endsWith(".m3u8", true))
                androidx.media3.common.MimeTypes.APPLICATION_M3U8 else null
        val mediaId = if (track.serviceId == 0) "youtube:${track.pageUrl}"
            else "online:${track.serviceId}:${track.pageUrl}"
        return androidx.media3.common.MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(resolved.audioUrl)
            .setMimeType(mime)
            .setMediaMetadata(metadata)
            .build()
    }

    /**
     * Keep a small runway of resolved media items inside the service-owned
     * ExoPlayer playlist. This work survives MainActivity/composition teardown.
     */
    private fun prunePlayedHistory(player: ExoPlayer) {
        // Keep a small history window for Previous, but don't let an endless
        // listening session retain every recommendation ever played.
        if (player.repeatMode != Player.REPEAT_MODE_OFF || player.shuffleModeEnabled) return
        val currentIndex = player.currentMediaItemIndex
        val historyToRemove = (currentIndex - 10).coerceAtLeast(0)
        if (historyToRemove > 0) player.removeMediaItems(0, historyToRemove)
    }

    private fun replenishQueue(player: ExoPlayer, current: androidx.media3.common.MediaItem?) {
        current ?: return
        if (player.currentMediaItemIndex < 0) return
        // Repeat-all and shuffle already have a finite user playlist; don't
        // extend it with an endless recommendation stream.
        if (player.repeatMode == Player.REPEAT_MODE_ALL || player.shuffleModeEnabled) return
        // The automatic queue is a short runway, not an ever-growing radio history.
        // Manual items already in the playlist count toward this limit.
        val upcomingCount = player.mediaItemCount - player.currentMediaItemIndex - 1
        if (upcomingCount > 2) return
        val mediaId = current.mediaId
        // Related-track lookup is YouTube-specific. Do not pass SoundCloud,
        // Bandcamp, or other provider URLs into the YouTube related endpoint.
        val pageUrl = when {
            mediaId.startsWith("youtube:") -> mediaId.removePrefix("youtube:")
            mediaId.startsWith("online:0:") -> mediaId.removePrefix("online:0:")
            else -> return
        }
        if (!pageUrl.startsWith("http") || !relatedLoads.add(pageUrl)) return
        while (relatedLoads.size > 50) relatedLoads.remove(relatedLoads.first())
        serviceScope.launch {
            try {
                val suggestions = MusicProviderManager.relatedYouTubeTracks(pageUrl, 20)
                val existing = (0 until player.mediaItemCount)
                    .map { player.getMediaItemAt(it).mediaId }.toMutableSet()
                for (track in suggestions) {
                    if (player.currentMediaItem?.mediaId != mediaId) break
                    if (player.mediaItemCount - player.currentMediaItemIndex - 1 >= 7) break
                    if (track.serviceId != 0) continue
                    val id = "youtube:${track.pageUrl}"
                    if (!existing.add(id)) continue
                    val resolved = runCatching {
                        MusicProviderManager.resolve(track.pageUrl, track.serviceId)
                    }.getOrNull() ?: continue
                    if (player.currentMediaItem?.mediaId != mediaId) break
                    // The service is the sole recommendation producer; the UI mirrors this playlist.
                    val alreadyInserted = (0 until player.mediaItemCount)
                        .any { player.getMediaItemAt(it).mediaId == id }
                    if (alreadyInserted) continue
                    player.addMediaItem(mediaItemFromResolved(track, resolved))
                    if (player.mediaItemCount - player.currentMediaItemIndex >= 7) break
                }
            } catch (_: Exception) {
                // A failed recommendation lookup must not interrupt the current playlist.
                relatedLoads.remove(pageUrl)
            }
        }
    }

    private fun retryFailedStream(player: ExoPlayer, error: androidx.media3.common.PlaybackException) {
        val failed = player.currentMediaItem ?: return
        val mediaId = failed.mediaId
        if (!streamRetries.add(mediaId)) {
            if (player.hasNextMediaItem()) player.seekToNextMediaItem()
            return
        }
        val pageUrl = when {
            mediaId.startsWith("youtube:") -> mediaId.removePrefix("youtube:")
            mediaId.startsWith("online:0:") -> mediaId.removePrefix("online:0:")
            else -> return
        }
        if (!pageUrl.startsWith("http")) return
        serviceScope.launch {
            val replacement = runCatching {
                val resolved = MusicProviderManager.resolveFallback(pageUrl, emptySet())
                val track = OnlineTrack(
                    title = failed.mediaMetadata.title?.toString().orEmpty(),
                    artist = failed.mediaMetadata.artist?.toString().orEmpty(),
                    pageUrl = pageUrl,
                    thumbnailUrl = failed.mediaMetadata.artworkUri?.toString().orEmpty()
                )
                mediaItemFromResolved(track, resolved)
            }.getOrNull()
            if (replacement != null && player.currentMediaItem?.mediaId == mediaId) {
                player.replaceMediaItem(player.currentMediaItemIndex, replacement)
                player.prepare()
                player.play()
            } else if (player.currentMediaItem?.mediaId == mediaId && player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
            }
        }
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
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ) = run {
            val player = session.player
            when (customCommand.customAction) {
                ACTION_REPEAT -> player.repeatMode = when (player.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
                ACTION_FAVORITE -> toggleFavorite(player.currentMediaItem)
            }
            refreshNotificationLayout()
            Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun toggleFavorite(item: androidx.media3.common.MediaItem?) {
        item ?: return
        val metadata = item.mediaMetadata
        val uri = item.mediaId.ifBlank { item.localConfiguration?.uri?.toString().orEmpty() }
        if (uri.isBlank()) return
        val preferences = getSharedPreferences("aeri_player", MODE_PRIVATE)
        val existing = runCatching {
            JSONArray(preferences.getString(FAVORITES_KEY, "[]") ?: "[]")
        }.getOrDefault(JSONArray())
        val updated = JSONArray()
        var removed = false
        for (index in 0 until existing.length()) {
            val entry = existing.optJSONObject(index) ?: continue
            if (entry.optString("uri") == uri && !removed) {
                removed = true
            } else {
                updated.put(entry)
            }
        }
        if (!removed) {
            val artwork = metadata.artworkUri?.toString().orEmpty()
            updated.put(
                JSONObject()
                    .put("title", metadata.title?.toString().orEmpty().ifBlank { "Audio" })
                    .put("artist", metadata.artist?.toString().orEmpty().ifBlank { "Unknown artist" })
                    .put("uri", uri)
                    .put("thumbnailUrl", artwork)
                    .put("durationSeconds", 0L)
                    .put("viewCount", -1L)
                    .put("likeCount", -1L)
                    .put("uploadDate", "")
                    .put("description", "")
                    .put("uploaderUrl", "")
                    .put("uploaderVerified", false)
                    .put("sourceLabel", metadata.albumTitle?.toString().orEmpty().ifBlank { "YouTube" })
            )
        }
        preferences.edit().putString(FAVORITES_KEY, updated.toString()).apply()
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        val upstreamFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(NewPipeSource.USER_AGENT)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setDefaultRequestProperties(
                mapOf(
                    "Referer" to "https://www.youtube.com/",
                    "Origin" to "https://www.youtube.com"
                )
            )
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory = ResolvingDataSource.Factory(upstreamFactory) { dataSpec ->
            if (dataSpec.uri.host.orEmpty().endsWith("googlevideo.com")) {
                dataSpec.buildUpon()
                    .setHttpRequestHeaders(PlaybackRequestHeaders.forStream(dataSpec.uri.toString()))
                    .build()
            } else {
                dataSpec
            }
        }
        // Keep recently played audio bytes on disk. This makes repeat listens and
        // returning to already-buffered parts much faster; the LRU cap protects storage.
        val cache = SimpleCache(
            File(cacheDir, "auralis_audio_cache"),
            LeastRecentlyUsedCacheEvictor(300L * 1024L * 1024L),
            StandaloneDatabaseProvider(this)
        )
        audioCache = cache
        val cachedDataSourceFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(dataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(cachedDataSourceFactory)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()


        fun persistPlayerState() {
            val playlist = JSONArray()
            for (index in 0 until player.mediaItemCount) {
                val item = player.getMediaItemAt(index)
                val streamUri = item.localConfiguration?.uri?.toString().orEmpty()
                if (streamUri.isBlank()) continue
                val metadata = item.mediaMetadata
                playlist.put(
                    JSONObject()
                        .put("mediaId", item.mediaId)
                        .put("streamUri", streamUri)
                        .put("title", metadata.title?.toString().orEmpty())
                        .put("artist", metadata.artist?.toString().orEmpty())
                        .put("album", metadata.albumTitle?.toString().orEmpty())
                        .put("artwork", metadata.artworkUri?.toString().orEmpty())
                )
            }
            if (playlist.length() == 0) return
            val state = JSONObject()
                .put("playlist", playlist)
                .put("currentIndex", player.currentMediaItemIndex.coerceAtLeast(0))
                .put("position", player.currentPosition.coerceAtLeast(0L))
                .put("playWhenReady", player.playWhenReady)
                .put("repeatMode", player.repeatMode)
                .put("shuffle", player.shuffleModeEnabled)
            getSharedPreferences("aeri_player", MODE_PRIVATE)
                .edit().putString(PLAYER_STATE_KEY, state.toString()).apply()
        }

        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = persistPlayerState()
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                streamRetries.remove(mediaItem?.mediaId)
                prunePlayedHistory(player)
                persistPlayerState()
                replenishQueue(player, mediaItem)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) = persistPlayerState()
            override fun onPlaybackStateChanged(playbackState: Int) = persistPlayerState()
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = persistPlayerState()
            override fun onRepeatModeChanged(repeatMode: Int) = persistPlayerState()
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = persistPlayerState()
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                retryFailedStream(player, error)
            }
        })
        persistTask = object : Runnable {
            override fun run() {
                persistPlayerState()
                stateHandler.postDelayed(this, 5_000L)
            }
        }.also { stateHandler.postDelayed(it, 5_000L) }

        val savedState = runCatching {
            JSONObject(getSharedPreferences("aeri_player", MODE_PRIVATE).getString(PLAYER_STATE_KEY, "{}") ?: "{}")
        }.getOrDefault(JSONObject())
        val savedPlaylist = savedState.optJSONArray("playlist") ?: JSONArray()
        val restoredItems = buildList {
            for (index in 0 until savedPlaylist.length()) {
                val entry = savedPlaylist.optJSONObject(index) ?: continue
                val uri = entry.optString("streamUri")
                if (!(uri.startsWith("https://") || uri.startsWith("http://") ||
                        uri.startsWith("file://") || uri.startsWith("content://"))) continue
                add(
                    androidx.media3.common.MediaItem.Builder()
                        .setMediaId(entry.optString("mediaId", uri))
                        .setUri(uri)
                        .setMediaMetadata(
                            androidx.media3.common.MediaMetadata.Builder()
                                .setTitle(entry.optString("title", "Now playing"))
                                .setArtist(entry.optString("artist", ""))
                                .setAlbumTitle(entry.optString("album", "YouTube"))
                                .apply {
                                    entry.optString("artwork").takeIf { it.startsWith("http") }?.let {
                                        setArtworkUri(android.net.Uri.parse(it))
                                    }
                                }
                                .build()
                        )
                        .build()
                )
            }
        }
        if (restoredItems.isNotEmpty()) {
            player.repeatMode = savedState.optInt("repeatMode", Player.REPEAT_MODE_OFF)
                .coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
            player.shuffleModeEnabled = savedState.optBoolean("shuffle", false)
            val currentIndex = savedState.optInt("currentIndex", 0).coerceIn(0, restoredItems.lastIndex)
            player.setMediaItems(restoredItems, currentIndex, savedState.optLong("position", 0L).coerceAtLeast(0L))
            player.prepare()
            if (savedState.optBoolean("playWhenReady", false)) player.play()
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
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .setCallback(sessionCallback)
            .setMediaButtonPreferences(notificationButtons(player))
            .build()

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                refreshNotificationLayout()
                persistPlayerState()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) = refreshNotificationLayout()
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = refreshNotificationLayout()
            override fun onRepeatModeChanged(repeatMode: Int) = refreshNotificationLayout()
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        persistTask?.let { stateHandler.removeCallbacks(it) }
        serviceScope.cancel()
        mediaSession?.run {
            val activePlayer = player
            val playlist = JSONArray()
            for (index in 0 until activePlayer.mediaItemCount) {
                val item = activePlayer.getMediaItemAt(index)
                val uri = item.localConfiguration?.uri?.toString().orEmpty()
                if (uri.isBlank()) continue
                playlist.put(
                    JSONObject()
                        .put("mediaId", item.mediaId)
                        .put("streamUri", uri)
                        .put("title", item.mediaMetadata.title?.toString().orEmpty())
                        .put("artist", item.mediaMetadata.artist?.toString().orEmpty())
                        .put("album", item.mediaMetadata.albumTitle?.toString().orEmpty())
                        .put("artwork", item.mediaMetadata.artworkUri?.toString().orEmpty())
                )
            }
            if (playlist.length() > 0) {
                val state = JSONObject()
                    .put("playlist", playlist)
                    .put("currentIndex", activePlayer.currentMediaItemIndex.coerceAtLeast(0))
                    .put("position", activePlayer.currentPosition.coerceAtLeast(0L))
                    .put("playWhenReady", activePlayer.playWhenReady)
                    .put("repeatMode", activePlayer.repeatMode)
                    .put("shuffle", activePlayer.shuffleModeEnabled)
                getSharedPreferences("aeri_player", MODE_PRIVATE)
                    .edit().putString(PLAYER_STATE_KEY, state.toString()).apply()
            }
            activePlayer.release()
            release()
        }
        mediaSession = null
        audioCache?.release()
        audioCache = null
        super.onDestroy()
    }
}
