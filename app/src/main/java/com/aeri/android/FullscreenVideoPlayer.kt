package com.aeri.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.provider.Settings
import android.text.Html
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.delay

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

private fun fmtVideoClock(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    else "$m:${s.toString().padStart(2, '0')}"
}

private fun fmtVideoStat(value: Long): String = when {
    value < 0L -> "—"
    value >= 1_000_000_000L -> String.format(java.util.Locale.ROOT, "%.1fB", value / 1_000_000_000.0)
    value >= 1_000_000L -> String.format(java.util.Locale.ROOT, "%.1fM", value / 1_000_000.0)
    value >= 1_000L -> String.format(java.util.Locale.ROOT, "%.1fK", value / 1_000.0)
    else -> value.toString()
}

/**
 * Mochy-style fullscreen landscape video player attached to the decoupled [DecoupledVideoSession].
 * Audio continues untouched in MusicService across rotation, buffering, and quality switching.
 */
@Composable
fun FullscreenVideoPlayer(
    track: AeriTrack,
    playing: Boolean,
    isFavorite: Boolean,
    positionState: LongState,
    durationState: LongState,
    scrubbing: Boolean,
    scrubPositionState: FloatState,
    deviceVolume: Float,
    onDeviceVolume: (Float) -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onSeekStart: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: (Float) -> Unit,
    onFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onSelectQuality: (VideoQualityMode) -> Unit,
    onExitFullscreen: () -> Unit,
    onExitVideoMode: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }

    var controlsVisible by remember { mutableStateOf(true) }
    var menuOpen by remember { mutableStateOf(false) }
    var qualityPickerOpen by remember { mutableStateOf(false) }
    var songInfoOpen by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var seekFlashDir by remember { mutableIntStateOf(0) } // -1 back, +1 forward, 0 hidden
    var seekFlashTick by remember { mutableIntStateOf(0) }
    var fillScreen by remember { mutableStateOf(false) } // false = exact 16:9 fit, true = edge-to-edge crop fill

    // Left-side brightness & right-side volume vertical swipe gesture state
    val initialBrightness = remember(activity, context) {
        val winVal = activity?.window?.attributes?.screenBrightness ?: -1f
        if (winVal in 0f..1f) {
            winVal
        } else {
            runCatching {
                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
            }.getOrDefault(0.5f).coerceIn(0.05f, 1f)
        }
    }
    var gestureBrightness by remember { mutableFloatStateOf(initialBrightness) }
    var gestureVolume by remember { mutableFloatStateOf(deviceVolume) }
    var activeSwipeSide by remember { mutableIntStateOf(0) } // -1 left brightness, +1 right volume, 0 none
    var isDraggingSwipe by remember { mutableStateOf(false) }
    var swipeHideTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(deviceVolume, isDraggingSwipe) {
        if (!isDraggingSwipe) gestureVolume = deviceVolume
    }

    LaunchedEffect(swipeHideTick, isDraggingSwipe) {
        if (!isDraggingSwipe && activeSwipeSide != 0) {
            delay(900L)
            activeSwipeSide = 0
        }
    }

    // Rotate to sensor landscape, extend into display cutout, & hide system bars while fullscreen video is open.
    DisposableEffect(activity, view) {
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val prevKeepScreenOn = view.keepScreenOn
        view.keepScreenOn = true
        val window = activity?.window
        val prevBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val prevCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && window != null) {
            window.attributes.layoutInDisplayCutoutMode
        } else 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && window != null) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            view.keepScreenOn = prevKeepScreenOn
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = prevBrightness
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    lp.layoutInDisplayCutoutMode = prevCutoutMode
                }
                window.attributes = lp
            }
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = prevOrientation
        }
    }

    // Auto-hide controls after 3.5s while playing and no overlay is open.
    LaunchedEffect(controlsVisible, playing, menuOpen, qualityPickerOpen, songInfoOpen, interactionTick) {
        if (controlsVisible && playing && !menuOpen && !qualityPickerOpen && !songInfoOpen && !scrubbing) {
            delay(3_500L)
            controlsVisible = false
        }
    }

    LaunchedEffect(seekFlashTick) {
        if (seekFlashDir != 0) {
            delay(750L)
            seekFlashDir = 0
        }
    }

    BackHandler(enabled = true) {
        when {
            songInfoOpen -> songInfoOpen = false
            qualityPickerOpen -> qualityPickerOpen = false
            menuOpen -> menuOpen = false
            else -> onExitFullscreen()
        }
    }

    val videoStalled = DecoupledVideoSession.loading || (DecoupledVideoSession.isStalled && playing)
    val videoError = DecoupledVideoSession.errorMessage
    val videoAspect = DecoupledVideoSession.aspectRatio.coerceIn(0.5f, 2.6f)
    val qualitySummary = DecoupledVideoSession.qualitySummary()
    val availableSizes = DecoupledVideoSession.availableSizes

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        if (menuOpen) {
                            menuOpen = false
                        } else if (qualityPickerOpen) {
                            qualityPickerOpen = false
                        } else {
                            controlsVisible = !controlsVisible
                            interactionTick++
                        }
                    },
                    onDoubleTap = { offset ->
                        if (offset.x < size.width / 2f) {
                            onSeekBack()
                            seekFlashDir = -1
                        } else {
                            onSeekForward()
                            seekFlashDir = 1
                        }
                        seekFlashTick++
                    }
                )
            }
            .pointerInput(menuOpen, qualityPickerOpen, songInfoOpen) {
                if (!menuOpen && !qualityPickerOpen && !songInfoOpen) {
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            val isLeft = startOffset.x < size.width / 2f
                            activeSwipeSide = if (isLeft) -1 else 1
                            isDraggingSwipe = true
                            if (!isLeft) {
                                gestureVolume = deviceVolume
                            }
                        },
                        onDragEnd = {
                            isDraggingSwipe = false
                            swipeHideTick++
                        },
                        onDragCancel = {
                            isDraggingSwipe = false
                            swipeHideTick++
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val rangePx = (size.height * 0.65f).coerceAtLeast(180f)
                            val delta = -dragAmount / rangePx // swipe up increases, swipe down decreases
                            if (activeSwipeSide < 0) {
                                val next = (gestureBrightness + delta).coerceIn(0.02f, 1f)
                                gestureBrightness = next
                                activity?.window?.let { win ->
                                    val lp = win.attributes
                                    lp.screenBrightness = next
                                    win.attributes = lp
                                }
                            } else if (activeSwipeSide > 0) {
                                val next = (gestureVolume + delta).coerceIn(0f, 1f)
                                gestureVolume = next
                                onDeviceVolume(next)
                            }
                        }
                    )
                }
            }
    ) {
        // Decoupled video surface: defaults to crisp exact 16:9 aspect-fit in horizontal fullscreen
        DecoupledVideoSurface(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxSize(),
            videoAspect = videoAspect,
            cropToFill = fillScreen
        )

        // Subtle video-only buffering indicator (audio keeps playing smoothly!)
        if (videoStalled) {
            Surface(
                color = Color(0x99000000),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Text(
                        text = if (DecoupledVideoSession.loading) "Loading video · audio playing" else "Buffering video · audio playing",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        } else if (videoError.isNotBlank()) {
            Surface(
                color = Color(0xB3000000),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
            ) {
                Text(
                    text = videoError,
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // Double-tap seek flash indicator
        AnimatedVisibility(
            visible = seekFlashDir != 0,
            enter = fadeIn(tween(120)) + scaleIn(tween(120), initialScale = 0.85f),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(if (seekFlashDir < 0) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 72.dp)
        ) {
            Surface(
                color = Color(0x99000000),
                shape = CircleShape
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        if (seekFlashDir < 0) Icons.Default.Replay10 else Icons.Default.Forward10,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        if (seekFlashDir < 0) "-10s" else "+10s",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Floating vertical Brightness (left) / Volume (right) swipe indicator HUD
        AnimatedVisibility(
            visible = activeSwipeSide != 0,
            enter = fadeIn(tween(110)) + scaleIn(tween(120), initialScale = 0.92f),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(if (activeSwipeSide < 0) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 36.dp)
        ) {
            val isBrightness = activeSwipeSide < 0
            val level = if (isBrightness) gestureBrightness else gestureVolume
            val percent = (level * 100f).toInt().coerceIn(0, 100)
            val hudIcon = if (isBrightness) {
                when {
                    level < 0.33f -> Icons.Default.BrightnessLow
                    level < 0.68f -> Icons.Default.BrightnessMedium
                    else -> Icons.Default.BrightnessHigh
                }
            } else {
                when {
                    level <= 0.01f -> Icons.Default.VolumeOff
                    level < 0.5f -> Icons.Default.VolumeDown
                    else -> Icons.Default.VolumeUp
                }
            }
            Surface(
                color = Color(0xB80E0E12),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = hudIcon,
                        contentDescription = if (isBrightness) "Brightness" else "Volume",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Box(
                        modifier = Modifier
                            .width(5.dp)
                            .height(110.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.24f)),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((110.dp * level.coerceIn(0f, 1f)))
                                .clip(RoundedCornerShape(50))
                                .background(Color.White)
                        )
                    }
                    Text(
                        text = "$percent%",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                    )
                }
            }
        }

        // Fullscreen controls overlay (matching Mochy Screenshot 2)
        AnimatedVisibility(
            visible = controlsVisible && !menuOpen && !qualityPickerOpen,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(220, easing = FastOutSlowInEasing)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color(0xB3000000),
                                0.35f to Color(0x28000000),
                                0.65f to Color(0x28000000),
                                1.0f to Color(0xC8000000)
                            )
                        )
                    )
                    .padding(horizontal = 28.dp, vertical = 18.dp)
            ) {
                // Top Bar: Cover + Title + Artist on left | Exit Fullscreen + Close Video on right
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                interactionTick++
                                songInfoOpen = true
                            }
                            .padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.14f))
                        ) {
                            if (track.thumbnailUrl.isNotBlank()) {
                                val req = remember(track.thumbnailUrl) {
                                    ImageRequest.Builder(context)
                                        .data(track.thumbnailUrl)
                                        .size(160, 160)
                                        .crossfade(false)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .build()
                                }
                                AsyncImage(
                                    model = req,
                                    contentDescription = track.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = track.title,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = track.artist,
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = if (fillScreen) Color.White else Color.White.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    interactionTick++
                                    fillScreen = !fillScreen
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AspectRatio,
                                    contentDescription = if (fillScreen) "Switch to 16:9 fit" else "Fill screen",
                                    tint = if (fillScreen) Color(0xFF0E0E10) else Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (fillScreen) "Fill" else "16:9",
                                    color = if (fillScreen) Color(0xFF0E0E10) else Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        MochyCircleIconButton(
                            icon = Icons.Default.FullscreenExit,
                            contentDescription = "Exit fullscreen",
                            onClick = onExitFullscreen,
                            size = 36.dp,
                            containerColor = Color.White.copy(alpha = 0.18f),
                            iconTint = Color.White
                        )
                        MochyCircleIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = "Exit video mode",
                            onClick = onExitVideoMode,
                            size = 36.dp,
                            containerColor = Color.White.copy(alpha = 0.18f),
                            iconTint = Color.White
                        )
                    }
                }

                // Center Transport Trio (Previous / Play-Pause / Next)
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(42.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .clickable {
                                interactionTick++
                                onPrevious()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.FastRewind,
                            contentDescription = "Previous",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f))
                            .clickable {
                                interactionTick++
                                onPlayPause()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Play or pause",
                            tint = Color.White,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .clickable {
                                interactionTick++
                                onNext()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.FastForward,
                            contentDescription = "Next",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }

                // Bottom Timeline + Right Chevron Menu Trigger (matching Screenshot 2)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val posMs = positionState.longValue
                        val durMs = durationState.longValue
                        val displayMs = if (scrubbing) (scrubPositionState.floatValue * durMs).toLong() else posMs
                        Text(
                            text = fmtVideoClock(displayMs),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = fmtVideoClock(durMs),
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                            )
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.18f))
                                    .clickable {
                                        interactionTick++
                                        menuOpen = true
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowUp,
                                    contentDescription = "Video options",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    FullscreenSeekBar(
                        positionState = positionState,
                        durationState = durationState,
                        scrubbing = scrubbing,
                        scrubPositionState = scrubPositionState,
                        onSeekStart = {
                            interactionTick++
                            onSeekStart()
                        },
                        onSeekChange = onSeekChange,
                        onSeekFinish = { p ->
                            interactionTick++
                            onSeekFinish(p)
                        }
                    )
                }
            }
        }

        // Floating Glass More Options Card (matching Mochy Screenshot 1!)
        AnimatedVisibility(
            visible = menuOpen,
            enter = fadeIn(tween(150)) + scaleIn(tween(170), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(140), targetScale = 0.95f),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x66000000))
                    .pointerInput(Unit) {
                        detectTapGestures { menuOpen = false }
                    },
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = Color(0xEB141418),
                    shape = RoundedCornerShape(28.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                    modifier = Modifier
                        .widthIn(min = 340.dp, max = 470.dp)
                        .fillMaxWidth(0.68f)
                        .pointerInput(Unit) {
                            detectTapGestures { /* consume taps inside sheet */ }
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Top handle
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(40.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color.White.copy(alpha = 0.28f))
                        )

                        // Header: Thumbnail + Title + Artist + Heart
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.10f))
                            ) {
                                if (track.thumbnailUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(track.thumbnailUrl)
                                            .size(160, 160)
                                            .crossfade(false)
                                            .build(),
                                        contentDescription = track.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = track.title,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = track.artist,
                                    color = Color.White.copy(alpha = 0.68f),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            MochyCircleIconButton(
                                icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Favourite",
                                onClick = onFavorite,
                                size = 38.dp,
                                containerColor = Color.White.copy(alpha = if (isFavorite) 0.28f else 0.14f),
                                iconTint = if (isFavorite) Color(0xFFFF6B81) else Color.White
                            )
                        }

                        // 2-column action cards: Exit video mode & Add to playlist
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                color = Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable {
                                        menuOpen = false
                                        onExitVideoMode()
                                    }
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 14.dp, horizontal = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.FullscreenExit, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                    Text(
                                        text = "Exit video mode",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                            Surface(
                                color = Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable {
                                        menuOpen = false
                                        onAddToPlaylist()
                                    }
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 14.dp, horizontal = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.PlaylistAdd, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                    Text(
                                        text = "Add to playlist",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        // Song info row
                        Surface(
                            color = Color.White.copy(alpha = 0.07f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    menuOpen = false
                                    songInfoOpen = true
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Info, null, tint = Color.White, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text("Song info", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }

                        // Video quality row (e.g., "Auto · 1080p")
                        Surface(
                            color = Color.White.copy(alpha = 0.07f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    menuOpen = false
                                    qualityPickerOpen = true
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Tune, null, tint = Color.White, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    "Video quality",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = qualitySummary,
                                    color = Color.White.copy(alpha = 0.68f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        // Compact volume row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.VolumeUp, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Slider(
                                value = deviceVolume,
                                onValueChange = onDeviceVolume,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = Color.White,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                                )
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${(deviceVolume * 100).toInt()}%",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 11.sp,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                }
            }
        }

        // Video Quality Picker Modal (Auto default + selectable heights)
        if (qualityPickerOpen) {
            AlertDialog(
                onDismissRequest = { qualityPickerOpen = false },
                containerColor = Color(0xFF17171B),
                titleContentColor = Color.White,
                textContentColor = Color.White,
                title = { Text("Video quality", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val options = remember(availableSizes) {
                            if (availableSizes.isEmpty()) {
                                VideoQualityMode.entries
                            } else {
                                VideoQualityMode.entries.filter { mode ->
                                    mode == VideoQualityMode.AUTO ||
                                        availableSizes.any { it <= mode.maxHeight }
                                }
                            }
                        }
                        options.forEach { mode ->
                            val selected = DecoupledVideoSession.qualityMode == mode
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                                    .clickable {
                                        qualityPickerOpen = false
                                        onSelectQuality(mode)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (mode == VideoQualityMode.AUTO && DecoupledVideoSession.playingHeight > 0) {
                                            "Auto (${DecoupledVideoSession.playingHeight}p)"
                                        } else mode.label,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    if (mode == VideoQualityMode.AUTO) {
                                        Text(
                                            text = "Adapts smoothly to network and device",
                                            color = Color.White.copy(alpha = 0.62f),
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { qualityPickerOpen = false }) {
                        Text("Close", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        }

        // Song Info Dialog
        if (songInfoOpen) {
            val formattedDate = remember(track.uploadDate) {
                NewPipeSource.formatUploadDate(track.uploadDate)
            }
            AlertDialog(
                onDismissRequest = { songInfoOpen = false },
                containerColor = Color(0xFF17171B),
                titleContentColor = Color.White,
                textContentColor = Color.White.copy(alpha = 0.85f),
                title = {
                    Text(track.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(track.artist, color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(fmtVideoStat(track.viewCount), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Views", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(fmtVideoStat(track.likeCount), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Likes", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(fmtVideoClock(track.durationSeconds * 1000L), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Length", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                            }
                        }
                        if (formattedDate.isNotBlank()) {
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            Text("Uploaded $formattedDate", color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
                        }
                        if (track.description.isNotBlank()) {
                            Text(
                                text = Html.fromHtml(track.description, Html.FROM_HTML_MODE_COMPACT).toString().trim(),
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { songInfoOpen = false }) {
                        Text("Close", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        }
    }
}

@Composable
private fun FullscreenSeekBar(
    positionState: LongState,
    durationState: LongState,
    scrubbing: Boolean,
    scrubPositionState: FloatState,
    onSeekStart: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: (Float) -> Unit
) {
    val dur = durationState.longValue
    val pos = positionState.longValue
    val progress = if (dur > 0L) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val display = if (scrubbing) scrubPositionState.floatValue.coerceIn(0f, 1f) else progress
    var widthPx by remember { mutableFloatStateOf(1f) }
    var dragFrac by remember { mutableFloatStateOf(progress) }

    LaunchedEffect(progress, scrubbing) {
        if (!scrubbing) dragFrac = progress
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .onSizeChanged { if (it.width > 0) widthPx = it.width.toFloat() }
            .pointerInput(dur) {
                detectTapGestures { offset ->
                    if (dur <= 0L) return@detectTapGestures
                    val frac = (offset.x / widthPx).coerceIn(0f, 1f)
                    dragFrac = frac
                    onSeekFinish(frac)
                }
            }
            .pointerInput(dur) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (dur <= 0L) return@detectHorizontalDragGestures
                        val frac = (offset.x / widthPx).coerceIn(0f, 1f)
                        dragFrac = frac
                        onSeekStart()
                        onSeekChange(frac)
                    },
                    onHorizontalDrag = { change, _ ->
                        if (dur <= 0L) return@detectHorizontalDragGestures
                        change.consume()
                        val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                        dragFrac = frac
                        onSeekChange(frac)
                    },
                    onDragEnd = {
                        if (dur > 0L) onSeekFinish(dragFrac)
                    },
                    onDragCancel = {
                        if (dur > 0L) onSeekFinish(dragFrac)
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.25f))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    scaleX = display
                }
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White)
        )
        val density = LocalDensity.current
        val thumbSizeDp = if (scrubbing) 14.dp else 11.dp
        val thumbPx = with(density) { thumbSizeDp.toPx() }
        val thumbCenter = (widthPx * display).coerceIn(thumbPx / 2f, (widthPx - thumbPx / 2f).coerceAtLeast(thumbPx / 2f))
        Box(
            modifier = Modifier
                .graphicsLayer { translationX = thumbCenter - thumbPx / 2f }
                .size(thumbSizeDp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}
