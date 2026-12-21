package com.aeri.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import org.json.JSONArray
import org.json.JSONObject

private const val ACTION_REWIND = "com.auralis.action.REWIND_10"
private const val ACTION_FORWARD = "com.auralis.action.FORWARD_10"
private const val ACTION_REPEAT = "com.auralis.action.CYCLE_REPEAT"
private const val ACTION_SHUFFLE = "com.auralis.action.TOGGLE_SHUFFLE"
private const val ACTION_FAVORITE = "com.auralis.action.TOGGLE_FAVORITE"
private const val FAVORITES_KEY = "favorites"

@UnstableApi
class MusicService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    private val customActions = listOf(
        ACTION_REWIND, ACTION_FORWARD, ACTION_REPEAT, ACTION_SHUFFLE, ACTION_FAVORITE
    )

    private fun command(action: String) = SessionCommand(action, Bundle.EMPTY)

    private fun notificationButtons(): List<CommandButton> = listOf(
        CommandButton.Builder(CommandButton.ICON_SKIP_BACK_10)
            .setDisplayName("Rewind 10 seconds")
            .setSessionCommand(command(ACTION_REWIND))
            .build(),
        CommandButton.Builder(CommandButton.ICON_REPEAT_ALL)
            .setDisplayName("Repeat")
            .setSessionCommand(command(ACTION_REPEAT))
            .build(),
        CommandButton.Builder(CommandButton.ICON_SHUFFLE_ON)
            .setDisplayName("Shuffle")
            .setSessionCommand(command(ACTION_SHUFFLE))
            .build(),
        CommandButton.Builder(CommandButton.ICON_HEART_UNFILLED)
            .setDisplayName("Add to favourites")
            .setSessionCommand(command(ACTION_FAVORITE))
            .build(),
        CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_10)
            .setDisplayName("Forward 10 seconds")
            .setSessionCommand(command(ACTION_FORWARD))
            .build()
    )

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
                ACTION_REWIND -> player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                ACTION_FORWARD -> {
                    val target = player.currentPosition + 10_000L
                    val duration = player.duration
                    player.seekTo(if (duration > 0L) target.coerceAtMost(duration) else target)
                }
                ACTION_REPEAT -> player.repeatMode = when (player.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
                ACTION_SHUFFLE -> player.shuffleModeEnabled = !player.shuffleModeEnabled
                ACTION_FAVORITE -> toggleFavorite(player.currentMediaItem)
            }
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
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(dataSourceFactory)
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
            .setCustomLayout(notificationButtons())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
