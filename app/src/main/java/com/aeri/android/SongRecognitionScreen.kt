package com.aeri.android

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sin

private val DefaultRecognizeAccent = Color(0xFF4F7CFF)

@Composable
fun SongRecognitionScreen(
    liteMode: Boolean,
    isHostAudioPlaying: Boolean,
    favoriteKeys: Set<String>,
    onPauseHostAudio: () -> Unit,
    onResumeHostAudio: () -> Unit,
    onSearchMatches: suspend (String) -> List<AeriTrack>,
    onExtractAccent: suspend (String) -> Color?,
    onPlayTrack: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onFavorite: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit,
    onDownload: (AeriTrack) -> Unit,
    onOpenLyricsForTrack: (AeriTrack) -> Unit,
    onOpenInSearch: (String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var hasMicHardware by remember { mutableStateOf(SongRecognizer.hasMicrophoneHardware(context)) }
    var micGranted by remember { mutableStateOf(SongRecognizer.hasRecordAudioPermission(context)) }
    var requestedOnce by remember { mutableStateOf(RecognitionHistoryStore.hasRequestedMicOnce(context)) }
    var showRationale by remember { mutableStateOf(false) }

    var state by remember { mutableStateOf<SongRecognitionState>(SongRecognitionState.Idle) }
    var history by remember { mutableStateOf<List<RecognizedSong>>(emptyList<RecognizedSong>()) }
    var listenJob by remember { mutableStateOf<Job?>(null) }
    var pausedPlaybackForScan by remember { mutableStateOf(false) }

    var matchedTracks by remember { mutableStateOf<List<AeriTrack>>(emptyList<AeriTrack>()) }
    var searchingMatches by remember { mutableStateOf(false) }
    var matchSearchError by remember { mutableStateOf("") }
    var matchAccent by remember { mutableStateOf<Color?>(null) }
    var feedbackNotice by remember { mutableStateOf("") }
    var confirmClearHistory by remember { mutableStateOf(false) }

    fun refreshPermissionState() {
        hasMicHardware = SongRecognizer.hasMicrophoneHardware(context)
        micGranted = SongRecognizer.hasRecordAudioPermission(context)
        requestedOnce = RecognitionHistoryStore.hasRequestedMicOnce(context)
        val act = findActivity(context)
        showRationale = !micGranted && act != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(act, Manifest.permission.RECORD_AUDIO)
    }

    fun showNotice(text: String) {
        feedbackNotice = text
    }

    LaunchedEffect(feedbackNotice) {
        if (feedbackNotice.isNotBlank()) {
            delay(2_400L)
            feedbackNotice = ""
        }
    }

    LaunchedEffect(context) {
        history = RecognitionHistoryStore.load(context)
        refreshPermissionState()
    }

    // Re-check microphone permission automatically when returning from Android App Settings.
    DisposableEffect(context) {
        val owner = findLifecycleOwner(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissionState()
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            listenJob?.cancel()
            listenJob = null
            if (pausedPlaybackForScan) {
                pausedPlaybackForScan = false
                onResumeHostAudio()
            }
        }
    }

    fun stopListening(resumeAudio: Boolean) {
        listenJob?.cancel()
        listenJob = null
        if (resumeAudio && pausedPlaybackForScan) {
            pausedPlaybackForScan = false
            onResumeHostAudio()
        }
        if (state is SongRecognitionState.Listening || state is SongRecognitionState.Matching) {
            state = SongRecognitionState.Idle
        }
    }

    fun startListening() {
        refreshPermissionState()
        if (!hasMicHardware) {
            state = SongRecognitionState.Error(
                kind = RecognitionErrorKind.NoMicrophone,
                message = "No microphone detected",
                detail = "This device doesn't have an available microphone for music recognition."
            )
            return
        }
        if (!micGranted) {
            return
        }
        if (!SongRecognizer.hasInternetConnection(context)) {
            state = SongRecognitionState.Error(
                kind = RecognitionErrorKind.NoInternet,
                message = "You're offline",
                detail = "Connect to Wi-Fi or mobile data to recognize songs."
            )
            return
        }

        listenJob?.cancel()
        matchedTracks = emptyList<AeriTrack>()
        matchSearchError = ""
        searchingMatches = false
        matchAccent = null
        confirmClearHistory = false

        if (isHostAudioPlaying) {
            pausedPlaybackForScan = true
            onPauseHostAudio()
        }

        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        listenJob = scope.launch {
            try {
                val finalState = SongRecognizer.listenAndRecognize(context) { next ->
                    state = next
                }
                when (finalState) {
                    is SongRecognitionState.Found -> {
                        pausedPlaybackForScan = false
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        history = RecognitionHistoryStore.saveMatch(context, finalState.song)
                    }
                    is SongRecognitionState.NoMatch,
                    is SongRecognitionState.Error -> {
                        if (pausedPlaybackForScan) {
                            pausedPlaybackForScan = false
                            onResumeHostAudio()
                        }
                    }
                    else -> Unit
                }
            } catch (_: CancellationException) {
                if (pausedPlaybackForScan) {
                    pausedPlaybackForScan = false
                    onResumeHostAudio()
                }
            } finally {
                listenJob = null
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        RecognitionHistoryStore.markMicRequestedOnce(context)
        refreshPermissionState()
        if (granted) {
            startListening()
        } else {
            val act = findActivity(context)
            val canShowRationaleNow = act != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(act, Manifest.permission.RECORD_AUDIO)
            if (!canShowRationaleNow) {
                showNotice("Microphone blocked. Enable it in App Settings.")
            } else {
                showNotice("Microphone permission is needed to listen.")
            }
        }
    }

    fun requestOrStartListening() {
        refreshPermissionState()
        when {
            !hasMicHardware -> startListening()
            micGranted -> startListening()
            requestedOnce && !showRationale -> openAppSettings(context) { showNotice(it) }
            else -> {
                RecognitionHistoryStore.markMicRequestedOnce(context)
                requestedOnce = true
                runCatching {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }.onFailure {
                    showNotice("Couldn't open permission dialog.")
                }
            }
        }
    }

    val foundSong = (state as? SongRecognitionState.Found)?.song
    LaunchedEffect(foundSong?.id) {
        val song = foundSong ?: return@LaunchedEffect
        searchingMatches = true
        matchSearchError = ""
        matchedTracks = emptyList<AeriTrack>()
        matchAccent = null

        launch {
            if (song.coverUrl.isNotBlank()) {
                matchAccent = try {
                    onExtractAccent(song.coverUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }

        val fetchedList: List<AeriTrack>? = try {
            onSearchMatches(song.searchQuery)
        } catch (e: CancellationException) {
            throw e
        } catch (err: Exception) {
            matchSearchError = err.message?.take(120) ?: "Couldn't load playable tracks in Auralis."
            null
        }
        searchingMatches = false
        if (fetchedList != null) {
            val unique = fetchedList.distinctBy { it.uri }.take(5)
            matchedTracks = unique
            if (unique.isEmpty()) {
                matchSearchError = "No stream found inside Auralis yet. Use the links below or search manually."
            }
        }
    }

    val isActiveScan = state is SongRecognitionState.Listening || state is SongRecognitionState.Matching
    val targetAccent = when {
        foundSong != null -> matchAccent ?: DefaultRecognizeAccent
        state is SongRecognitionState.Error -> MochyColors.Danger
        isActiveScan -> DefaultRecognizeAccent
        else -> Color(0xFF3A5BFF)
    }
    val animatedAccent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(durationMillis = if (liteMode) 180 else 550),
        label = "recognize_accent"
    )
    val glowAlpha = when (state) {
        is SongRecognitionState.Listening -> 0.34f
        is SongRecognitionState.Matching -> 0.38f
        is SongRecognitionState.Found -> 0.40f
        is SongRecognitionState.Error -> 0.22f
        else -> 0.16f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MochyColors.Bg)
    ) {
        // Ambient radial gradient backdrop reacting to listening state & album art
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            animatedAccent.copy(alpha = if (liteMode) glowAlpha * 0.65f else glowAlpha),
                            animatedAccent.copy(alpha = if (liteMode) 0.04f else 0.09f),
                            MochyColors.Bg,
                            MochyColors.Bg
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MochyCircleIconButton(
                    icon = Icons.Default.ArrowBack,
                    contentDescription = "Close recognizer",
                    onClick = {
                        stopListening(resumeAudio = true)
                        onClose()
                    },
                    containerColor = Color(0xCC1E1E24)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Recognize Music",
                        color = MochyColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (state) {
                            is SongRecognitionState.Listening -> "Listening nearby audio"
                            is SongRecognitionState.Matching -> "Matching fingerprint…"
                            is SongRecognitionState.Found -> "Match found"
                            else -> "Tap to identify any song"
                        },
                        color = MochyColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (foundSong != null) {
                    MochyCircleIconButton(
                        icon = Icons.Default.Mic,
                        contentDescription = "Scan another song",
                        onClick = { requestOrStartListening() },
                        containerColor = Color(0xCC1E1E24)
                    )
                }
            }

            // Main content area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = foundSong,
                    contentKey = { it?.id },
                    transitionSpec = {
                        (fadeIn(tween(260)) + scaleIn(tween(280), initialScale = 0.96f)) togetherWith
                            fadeOut(tween(180))
                    },
                    label = "recognize_view_switch"
                ) { activeSong ->
                    if (activeSong != null) {
                        FoundSongResultView(
                            song = activeSong,
                            accentColor = animatedAccent,
                            matches = matchedTracks,
                            searchingMatches = searchingMatches,
                            matchError = matchSearchError,
                            favoriteKeys = favoriteKeys,
                            liteMode = liteMode,
                            onPlayTrack = { track ->
                                pausedPlaybackForScan = false
                                onPlayTrack(track)
                                showNotice("Playing \"${track.title}\"")
                            },
                            onPlayNext = { track ->
                                onPlayNext(track)
                                showNotice("Playing next")
                            },
                            onAddQueue = { track ->
                                onAddQueue(track)
                                showNotice("Added to queue")
                            },
                            onFavorite = { track -> onFavorite(track) },
                            onAddToPlaylist = { track -> onAddToPlaylist(track) },
                            onDownload = { track ->
                                onDownload(track)
                                showNotice("Queued for download")
                            },
                            onOpenLyrics = { track ->
                                pausedPlaybackForScan = false
                                onOpenLyricsForTrack(track)
                            },
                            onOpenInSearch = {
                                pausedPlaybackForScan = false
                                stopListening(resumeAudio = false)
                                onOpenInSearch(activeSong.searchQuery)
                            },
                            onOpenUrl = { url, label ->
                                openSafeExternalUrl(context, url) { msg ->
                                    showNotice(msg.ifBlank { "Couldn't open $label" })
                                }
                            },
                            onShare = {
                                shareText(context, activeSong.shareText()) { showNotice(it) }
                            },
                            onCopy = {
                                copyToClipboard(context, activeSong.shareText())
                                showNotice("Song & link copied")
                            },
                            onScanAgain = { requestOrStartListening() }
                        )
                    } else {
                        ScannerStageView(
                            state = state,
                            hasMicHardware = hasMicHardware,
                            micGranted = micGranted,
                            permanentlyDenied = requestedOnce && !showRationale && !micGranted,
                            showRationale = showRationale,
                            accentColor = animatedAccent,
                            liteMode = liteMode,
                            history = history,
                            confirmClearHistory = confirmClearHistory,
                            onOrbClick = {
                                if (isActiveScan) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    stopListening(resumeAudio = true)
                                } else {
                                    requestOrStartListening()
                                }
                            },
                            onOpenAppSettings = {
                                openAppSettings(context) { showNotice(it) }
                            },
                            onRecheckPermission = {
                                refreshPermissionState()
                                if (micGranted) showNotice("Microphone ready!")
                            },
                            onOpenHistorySong = { song ->
                                stopListening(resumeAudio = false)
                                state = SongRecognitionState.Found(song)
                            },
                            onDeleteHistorySong = { songId ->
                                history = RecognitionHistoryStore.remove(context, songId)
                            },
                            onRequestClearHistory = {
                                if (confirmClearHistory) {
                                    RecognitionHistoryStore.clear(context)
                                    history = emptyList<RecognizedSong>()
                                    confirmClearHistory = false
                                    showNotice("History cleared")
                                } else {
                                    confirmClearHistory = true
                                }
                            },
                            onCancelClearHistory = { confirmClearHistory = false }
                        )
                    }
                }
            }
        }

        // Transient bottom feedback pill
        androidx.compose.animation.AnimatedVisibility(
            visible = feedbackNotice.isNotBlank(),
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 24.dp, start = 20.dp, end = 20.dp)
        ) {
            Surface(
                color = MochyColors.CardElevated,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MochyColors.Hairline)
            ) {
                Text(
                    text = feedbackNotice,
                    color = MochyColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun ScannerStageView(
    state: SongRecognitionState,
    hasMicHardware: Boolean,
    micGranted: Boolean,
    permanentlyDenied: Boolean,
    showRationale: Boolean,
    accentColor: Color,
    liteMode: Boolean,
    history: List<RecognizedSong>,
    confirmClearHistory: Boolean,
    onOrbClick: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRecheckPermission: () -> Unit,
    onOpenHistorySong: (RecognizedSong) -> Unit,
    onDeleteHistorySong: (String) -> Unit,
    onRequestClearHistory: () -> Unit,
    onCancelClearHistory: () -> Unit
) {
    val isListening = state is SongRecognitionState.Listening
    val isMatching = state is SongRecognitionState.Matching
    val isActive = isListening || isMatching
    val level = when (state) {
        is SongRecognitionState.Listening -> state.level
        is SongRecognitionState.Matching -> state.level
        else -> 0f
    }
    val progress = when (state) {
        is SongRecognitionState.Listening -> (state.elapsedMs.toFloat() / state.maxMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        is SongRecognitionState.Matching -> (state.elapsedMs.toFloat() / state.maxMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        else -> 0f
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "scanner_orb_stage") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ShazamAnimatedOrb(
                    isListening = isListening,
                    isMatching = isMatching,
                    hasPermission = hasMicHardware && micGranted,
                    level = level,
                    progress = progress,
                    accentColor = accentColor,
                    liteMode = liteMode,
                    onClick = onOrbClick
                )

                Spacer(Modifier.height(22.dp))

                // Title & subtitle for every state
                when {
                    !hasMicHardware -> {
                        Text(
                            text = "No microphone found",
                            color = MochyColors.TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "This device doesn't have an audio input available for recognizing music.",
                            color = MochyColors.TextSecondary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }

                    !micGranted -> {
                        val headline = when {
                            permanentlyDenied -> "Microphone blocked"
                            showRationale -> "Allow microphone access"
                            else -> "Listen to any song"
                        }
                        val body = when {
                            permanentlyDenied ->
                                "You denied microphone access permanently. Open App Settings → Permissions → Microphone to enable music recognition."
                            showRationale ->
                                "Auralis uses your microphone only while scanning to create an acoustic fingerprint. Audio is never stored."
                            else ->
                                "Grant microphone permission so Auralis can identify songs playing around you in seconds."
                        }
                        Text(
                            text = headline,
                            color = MochyColors.TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = body,
                            color = MochyColors.TextSecondary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = Color.White,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        if (permanentlyDenied) onOpenAppSettings() else onOrbClick()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (permanentlyDenied) Icons.Default.Settings else Icons.Default.Mic,
                                        contentDescription = null,
                                        tint = MochyColors.LightPillText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (permanentlyDenied) "Open App Settings" else "Allow Microphone",
                                        color = MochyColors.LightPillText,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            if (permanentlyDenied) {
                                Surface(
                                    color = MochyColors.CardElevated,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, MochyColors.Hairline),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable(onClick = onRecheckPermission)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Re-check permission",
                                        tint = MochyColors.TextPrimary,
                                        modifier = Modifier.padding(12.dp).size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    state is SongRecognitionState.Listening -> {
                        val remainingSec = ((state.maxMs - state.elapsedMs) / 1000L).coerceAtLeast(0L)
                        Text(
                            text = state.statusText,
                            color = MochyColors.TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Hold closer to the speaker · ${remainingSec}s left · tap orb to stop",
                            color = MochyColors.TextSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    state is SongRecognitionState.Matching -> {
                        Text(
                            text = "Identifying track…",
                            color = MochyColors.TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Comparing audio peaks against Shazam catalog (try ${state.attempt})",
                            color = MochyColors.TextSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    state is SongRecognitionState.NoMatch -> {
                        Text(
                            text = if (state.tooQuiet) "Too quiet to hear" else "No match found",
                            color = MochyColors.TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (state.tooQuiet) {
                                "Turn up the music or move closer to the speaker, then tap to try again."
                            } else {
                                "We couldn't find this song. Reduce background noise or let a chorus play and retry."
                            },
                            color = MochyColors.TextSecondary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        Spacer(Modifier.height(14.dp))
                        RetryPillButton(label = "Try again", onClick = onOrbClick)
                    }

                    state is SongRecognitionState.Error -> {
                        val icon = when (state.kind) {
                            RecognitionErrorKind.NoInternet,
                            RecognitionErrorKind.NetworkTimeout -> Icons.Default.WifiOff
                            RecognitionErrorKind.NoMicrophone,
                            RecognitionErrorKind.PermissionDenied -> Icons.Default.MicOff
                            else -> Icons.Default.ErrorOutline
                        }
                        Surface(
                            color = MochyColors.Card,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, MochyColors.Danger.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = MochyColors.Danger,
                                    modifier = Modifier.size(26.dp)
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = state.message,
                                    color = MochyColors.TextPrimary,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                                if (state.detail.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = state.detail,
                                        color = MochyColors.TextSecondary,
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                RetryPillButton(
                                    label = if (state.kind == RecognitionErrorKind.PermissionDenied) "Open App Settings" else "Retry scan",
                                    onClick = {
                                        if (state.kind == RecognitionErrorKind.PermissionDenied) {
                                            onOpenAppSettings()
                                        } else {
                                            onOrbClick()
                                        }
                                    }
                                )
                            }
                        }
                    }

                    else -> {
                        Text(
                            text = "Tap to recognize",
                            color = MochyColors.TextPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.3).sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Free music recognition powered by acoustic fingerprinting. Works with speakers, TV, radio, or live audio.",
                            color = MochyColors.TextSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }

                if (isActive) {
                    Spacer(Modifier.height(16.dp))
                    Surface(
                        color = MochyColors.CardElevated,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MochyColors.Hairline),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onOrbClick)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = null,
                                tint = MochyColors.TextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Cancel",
                                color = MochyColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Recent identifications history
        if (history.isNotEmpty() && !isActive) {
            item(key = "history_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        tint = MochyColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Recent identifications",
                        color = MochyColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    if (confirmClearHistory) {
                        Text(
                            text = "Cancel",
                            color = MochyColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(onClick = onCancelClearHistory)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Text(
                        text = if (confirmClearHistory) "Confirm clear" else "Clear",
                        color = if (confirmClearHistory) MochyColors.Danger else MochyColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onRequestClearHistory)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            items(history.distinctBy { it.id }, key = { it.id }) { song ->
                RecognitionHistoryRow(
                    song = song,
                    liteMode = liteMode,
                    onClick = { onOpenHistorySong(song) },
                    onDelete = { onDeleteHistorySong(song.id) }
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ShazamAnimatedOrb(
    isListening: Boolean,
    isMatching: Boolean,
    hasPermission: Boolean,
    level: Float,
    progress: Float,
    accentColor: Color,
    liteMode: Boolean,
    onClick: () -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "orb_press_scale"
    )
    val smoothLevel by animateFloatAsState(
        targetValue = if (isListening || isMatching) level.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 80),
        label = "orb_level"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "shazam_orb_pulse")
    val wave1 by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isListening || isMatching) 1600 else 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring_1"
    )
    val wave2 by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isListening || isMatching) 1600 else 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
            initialStartOffset = StartOffset(520)
        ),
        label = "ring_2"
    )
    val wave3 by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
            initialStartOffset = StartOffset(1040)
        ),
        label = "ring_3"
    )
    val barPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "bars_phase"
    )

    val orbContainerSize = 264.dp
    val coreSize = 154.dp

    Box(
        modifier = Modifier.size(orbContainerSize),
        contentAlignment = Alignment.Center
    ) {
        // Concentric pulsing ripple rings
        val ringCount = if (liteMode) 1 else if (isListening || isMatching) 3 else 2
        val phases = listOf(wave1, wave2, wave3).take(ringCount)
        phases.forEach { p ->
            val maxExpand = if (isListening || isMatching) 0.58f + smoothLevel * 0.28f else 0.34f
            val scale = 0.72f + p * maxExpand
            val alpha = (1f - p) * when {
                isListening -> 0.42f + smoothLevel * 0.26f
                isMatching -> 0.36f
                else -> 0.20f
            }
            Box(
                modifier = Modifier
                    .size(orbContainerSize)
                    .scale(scale)
                    .alpha(alpha.coerceIn(0f, 0.75f))
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.22f))
                    .border(
                        width = if (isListening || isMatching) 1.5.dp else 1.dp,
                        color = accentColor.copy(alpha = 0.65f),
                        shape = CircleShape
                    )
            )
        }

        // Progress ring while actively listening / matching
        if (isListening || isMatching) {
            CircularProgressIndicator(
                progress = { progress.coerceIn(0.04f, 1f) },
                modifier = Modifier.size(coreSize + 20.dp),
                color = Color.White.copy(alpha = 0.9f),
                trackColor = Color.White.copy(alpha = 0.14f),
                strokeWidth = 3.dp
            )
        }

        // Core interactive Shazam-style orb
        val coreScale = pressScale * (1f + smoothLevel * 0.08f)
        Box(
            modifier = Modifier
                .size(coreSize)
                .scale(coreScale)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            if (hasPermission) accentColor.copy(alpha = 0.96f) else Color(0xFF282830),
                            if (hasPermission) accentColor.copy(alpha = 0.68f) else Color(0xFF1A1A20)
                        )
                    )
                )
                .border(
                    width = 1.5.dp,
                    color = Color.White.copy(alpha = if (isListening || isMatching) 0.42f else 0.20f),
                    shape = CircleShape
                )
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                        },
                        onTap = { onClick() }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            when {
                !hasPermission -> {
                    Icon(
                        imageVector = Icons.Default.MicOff,
                        contentDescription = "Microphone access required",
                        tint = Color.White,
                        modifier = Modifier.size(54.dp)
                    )
                }

                isMatching -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(44.dp),
                            color = Color.White,
                            strokeWidth = 3.dp
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "MATCHING",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp
                        )
                    }
                }

                isListening -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.height(64.dp)
                    ) {
                        for (i in 0 until 5) {
                            val offset = i * 0.85f
                            val wave = ((sin(barPhase + offset) + 1f) * 0.5f)
                            val weight = if (i == 2) 1.0f else if (i == 1 || i == 3) 0.78f else 0.56f
                            val barHeight = (16f + (18f + smoothLevel * 32f) * wave * weight).coerceIn(14f, 62f)
                            Box(
                                modifier = Modifier
                                    .width(7.dp)
                                    .height(barHeight.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White)
                            )
                        }
                    }
                }

                else -> {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = "Tap to recognize music",
                        tint = Color.White,
                        modifier = Modifier.size(64.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RetryPillButton(label: String, onClick: () -> Unit) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                tint = MochyColors.LightPillText,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                color = MochyColors.LightPillText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun RecognitionHistoryRow(
    song: RecognizedSong,
    liteMode: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        color = MochyColors.Card,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MochyColors.Hairline),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RecognizedArtwork(
                url = song.coverUrl,
                size = 48.dp,
                radius = 12.dp,
                liteMode = liteMode
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    color = MochyColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "),
                    color = MochyColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Remove from history",
                    tint = MochyColors.TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun FoundSongResultView(
    song: RecognizedSong,
    accentColor: Color,
    matches: List<AeriTrack>,
    searchingMatches: Boolean,
    matchError: String,
    favoriteKeys: Set<String>,
    liteMode: Boolean,
    onPlayTrack: (AeriTrack) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onFavorite: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit,
    onDownload: (AeriTrack) -> Unit,
    onOpenLyrics: (AeriTrack) -> Unit,
    onOpenInSearch: () -> Unit,
    onOpenUrl: (String, String) -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    onScanAgain: () -> Unit
) {
    val primaryMatch = matches.firstOrNull()
    val isFavorite = primaryMatch?.let { favoriteKeys.contains(canonicalTrackKey(it.uri)) } == true
    val links = remember(song) { song.allLinks() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero card
        item(key = "found_hero") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MochyColors.CardElevated,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
                ) {
                    RecognizedArtwork(
                        url = song.coverUrl.ifBlank { primaryMatch?.thumbnailUrl.orEmpty() },
                        size = 216.dp,
                        radius = 24.dp,
                        liteMode = liteMode
                    )
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    text = song.title,
                    color = MochyColors.TextPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.4).sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (song.artist.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = song.artist,
                        color = MochyColors.TextSecondary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val metaParts = listOf(song.album, song.year, song.genre, song.label)
                    .filter { it.isNotBlank() }
                if (metaParts.isNotEmpty() || song.explicit) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (song.explicit) {
                            MetadataBadge("EXPLICIT", highlight = true)
                        }
                        if (song.album.isNotBlank()) {
                            MetadataBadge(song.album, icon = Icons.Default.Album)
                        }
                        if (song.year.isNotBlank()) {
                            MetadataBadge(song.year)
                        }
                        if (song.genre.isNotBlank()) {
                            MetadataBadge(song.genre)
                        }
                        if (song.label.isNotBlank()) {
                            MetadataBadge(song.label)
                        }
                    }
                }
            }
        }

        // Primary Play CTA + Share/Copy
        item(key = "found_primary_actions") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(enabled = !searchingMatches) {
                                if (primaryMatch != null) onPlayTrack(primaryMatch) else onOpenInSearch()
                            }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (searchingMatches) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MochyColors.LightPillText,
                                    strokeWidth = 2.2.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Finding stream…",
                                    color = MochyColors.LightPillText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            } else {
                                Icon(
                                    imageVector = if (primaryMatch != null) Icons.Default.PlayArrow else Icons.Default.Search,
                                    contentDescription = null,
                                    tint = MochyColors.LightPillText,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (primaryMatch != null) "Play in Auralis" else "Search in Auralis",
                                    color = MochyColors.LightPillText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    MochyCircleIconButton(
                        icon = Icons.Default.Share,
                        contentDescription = "Share song",
                        onClick = onShare,
                        size = 52.dp,
                        containerColor = MochyColors.CardElevated
                    )
                    MochyCircleIconButton(
                        icon = Icons.Default.ContentCopy,
                        contentDescription = "Copy song link",
                        onClick = onCopy,
                        size = 52.dp,
                        containerColor = MochyColors.CardElevated
                    )
                }

                // Track action row when matched inside Auralis
                if (primaryMatch != null) {
                    Surface(
                        color = MochyColors.Card,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MochyColors.Hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            QuickActionTile(
                                icon = Icons.Default.SkipNext,
                                label = "Next",
                                onClick = { onPlayNext(primaryMatch) }
                            )
                            QuickActionTile(
                                icon = Icons.Default.QueueMusic,
                                label = "Queue",
                                onClick = { onAddQueue(primaryMatch) }
                            )
                            QuickActionTile(
                                icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                label = if (isFavorite) "Saved" else "Save",
                                tint = if (isFavorite) MochyColors.Danger else MochyColors.TextPrimary,
                                onClick = { onFavorite(primaryMatch) }
                            )
                            QuickActionTile(
                                icon = Icons.Default.PlaylistAdd,
                                label = "Playlist",
                                onClick = { onAddToPlaylist(primaryMatch) }
                            )
                            QuickActionTile(
                                icon = Icons.Default.Download,
                                label = "Download",
                                onClick = { onDownload(primaryMatch) }
                            )
                            QuickActionTile(
                                icon = Icons.Default.Lyrics,
                                label = "Lyrics",
                                onClick = { onOpenLyrics(primaryMatch) }
                            )
                        }
                    }
                } else if (matchError.isNotBlank() && !searchingMatches) {
                    Surface(
                        color = MochyColors.Card,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MochyColors.Hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = matchError,
                            color = MochyColors.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }
        }

        // All external links section
        item(key = "found_links") {
            Surface(
                color = MochyColors.Card,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MochyColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.OpenInNew,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Open & stream on",
                            color = MochyColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // 2-column grid of clean clickable platform rows
                    val rows = links.chunked(2)
                    rows.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { link ->
                                ExternalLinkCard(
                                    link = link,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenUrl(link.url, link.label) }
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        // Top Auralis playable matches so user can pick studio/official version
        if (matches.size > 1) {
            item(key = "more_matches_header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "More versions in Auralis",
                        color = MochyColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "See all",
                        color = MochyColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onOpenInSearch)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            items(matches.drop(1).distinctBy { it.uri }, key = { it.uri }) { track ->
                MatchedTrackRow(
                    track = track,
                    liteMode = liteMode,
                    onPlay = { onPlayTrack(track) },
                    onAddQueue = { onAddQueue(track) }
                )
            }
        }

        // Bottom rescan button
        item(key = "scan_another") {
            Spacer(Modifier.height(4.dp))
            Surface(
                color = MochyColors.CardElevated,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MochyColors.Hairline),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onScanAgain)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = MochyColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Recognize another song",
                        color = MochyColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    tint: Color = MochyColors.TextPrimary,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(21.dp)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            color = MochyColors.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun ExternalLinkCard(
    link: SongExternalLink,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val serviceColor = when (link.service) {
        "shazam" -> Color(0xFF0088FF)
        "youtube" -> Color(0xFFFF3D3D)
        "ytmusic" -> Color(0xFFFF4E45)
        "spotify" -> Color(0xFF1DB954)
        "apple" -> Color(0xFFFC3C44)
        "jiosaavn" -> Color(0xFF2BC5B4)
        else -> MochyColors.TextSecondary
    }
    val icon = when (link.service) {
        "shazam" -> Icons.Default.GraphicEq
        "youtube" -> Icons.Default.PlayArrow
        "ytmusic" -> Icons.Default.LibraryMusic
        "spotify" -> Icons.Default.Headphones
        "apple" -> Icons.Default.MusicNote
        "jiosaavn" -> Icons.Default.Radio
        else -> Icons.Default.Public
    }

    Surface(
        color = MochyColors.CardElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MochyColors.Hairline),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(serviceColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = serviceColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = link.label,
                    color = MochyColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (link.isDirect) "Direct link" else "Search",
                    color = MochyColors.TextMuted,
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun MatchedTrackRow(
    track: AeriTrack,
    liteMode: Boolean,
    onPlay: () -> Unit,
    onAddQueue: () -> Unit
) {
    Surface(
        color = MochyColors.Card,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MochyColors.Hairline),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onPlay)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RecognizedArtwork(
                url = track.thumbnailUrl,
                size = 46.dp,
                radius = 10.dp,
                liteMode = liteMode
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = MochyColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOf(track.artist, track.sourceLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    color = MochyColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onAddQueue),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.QueueMusic,
                    contentDescription = "Add to queue",
                    tint = MochyColors.TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun MetadataBadge(
    label: String,
    icon: ImageVector? = null,
    highlight: Boolean = false
) {
    Surface(
        color = if (highlight) Color.White.copy(alpha = 0.16f) else MochyColors.Card,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, MochyColors.Hairline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MochyColors.TextSecondary,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = label,
                color = if (highlight) MochyColors.TextPrimary else MochyColors.TextSecondary,
                fontSize = 11.sp,
                fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RecognizedArtwork(
    url: String,
    size: Dp,
    radius: Dp,
    liteMode: Boolean
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(radius))
            .background(MochyColors.CardElevated),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            val context = LocalContext.current
            val px = if (liteMode) 320 else 640
            val request = remember(url, liteMode) {
                ImageRequest.Builder(context)
                    .data(url)
                    .size(px, px)
                    .crossfade(!liteMode)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .networkCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = "Song artwork",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = MochyColors.TextMuted,
                modifier = Modifier.size(size * 0.36f)
            )
        }
    }
}

private fun findActivity(context: Context): Activity? {
    var current: Context = context
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun findLifecycleOwner(context: Context): LifecycleOwner? {
    var current: Context = context
    while (current is ContextWrapper) {
        if (current is LifecycleOwner) return current
        current = current.baseContext
    }
    return null
}

private fun openAppSettings(context: Context, onError: (String) -> Unit) {
    runCatching {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        onError("Couldn't open App Settings.")
    }
}

private fun openSafeExternalUrl(context: Context, rawUrl: String, onError: (String) -> Unit) {
    val trimmed = rawUrl.trim()
    if (!trimmed.startsWith("https://", ignoreCase = true) &&
        !trimmed.startsWith("http://", ignoreCase = true)
    ) {
        onError("Invalid link address.")
        return
    }
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        onError("No app available to open this link.")
    }
}

private fun shareText(context: Context, text: String, onError: (String) -> Unit) {
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(intent, "Share recognized song").apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }.onFailure {
        onError("Couldn't open share sheet.")
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Recognized song", text))
}
