package com.aeri.android

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private val channelAccentCache = LruTtlCache<String, Color>(
    maxEntries = 24,
    ttlMs = 60 * 60 * 1000L
)

private suspend fun extractChannelTint(imageUrl: String): Color? = withContext(Dispatchers.IO) {
    if (imageUrl.isBlank()) return@withContext null
    channelAccentCache.get(imageUrl)?.let { return@withContext it }
    runCatching {
        val connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 7_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Auralis/0.3.4")
        }
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bitmap = connection.inputStream.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return@withContext null
            try {
                val palette = Palette.from(bitmap).maximumColorCount(10).clearFilters().generate()
                val rgb = palette.dominantSwatch?.rgb
                    ?: palette.mutedSwatch?.rgb
                    ?: palette.vibrantSwatch?.rgb
                rgb?.let { Color(it) }?.also { channelAccentCache.put(imageUrl, it) }
            } finally {
                bitmap.recycle()
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}

private fun channelOnlineToAeriTrack(item: OnlineTrack): AeriTrack = AeriTrack(
    title = item.title,
    artist = item.artist,
    uri = if (item.serviceId == 0) "youtube:${item.pageUrl}" else "online:${item.serviceId}:${item.pageUrl}",
    thumbnailUrl = item.thumbnailUrl,
    durationSeconds = item.durationSeconds,
    viewCount = item.viewCount,
    uploadDate = item.uploadDate,
    description = item.shortDescription,
    uploaderUrl = item.uploaderUrl,
    uploaderVerified = item.uploaderVerified,
    sourceLabel = item.sourceLabel
)

private fun channelFormatCount(value: Long): String = when {
    value < 0L -> ""
    value >= 1_000_000_000L -> String.format(Locale.ROOT, "%.1fB views", value / 1_000_000_000.0)
    value >= 1_000_000L -> String.format(Locale.ROOT, "%.1fM views", value / 1_000_000.0)
    value >= 1_000L -> String.format(Locale.ROOT, "%.1fK views", value / 1_000.0)
    else -> "$value views"
}

private fun channelFormatDuration(seconds: Long): String {
    if (seconds <= 0L) return ""
    val m = seconds / 60
    val s = seconds % 60
    return "$m:${s.toString().padStart(2, '0')}"
}

/**
 * Full-bleed Mochy-style artist / channel page:
 * edge-to-edge hero image blending into the extracted dominant tint, overlaid back/settings
 * buttons, bold channel title + verified badge + subscriber count, Play/Shuffle/Share actions,
 * horizontal New release & About cards, Top songs list, and Videos & uploads shelf.
 */
@Composable
fun ChannelScreen(
    channel: SearchChannelItem,
    lowMemory: Boolean,
    bottomPadding: Dp,
    favoriteKeys: Set<String>,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onPlayTrack: (AeriTrack) -> Unit,
    onPlayCollection: (List<AeriTrack>, Int) -> Unit,
    onPlayNext: (AeriTrack) -> Unit,
    onAddQueue: (AeriTrack) -> Unit,
    onAddToPlaylist: (AeriTrack) -> Unit,
    onFavorite: (AeriTrack) -> Unit,
    onDownload: (AeriTrack) -> Unit,
    onShareChannel: (String, String) -> Unit
) {
    val context = LocalContext.current
    var page by remember(channel.url, channel.name) { mutableStateOf<ChannelPageData?>(null) }
    var loading by remember(channel.url, channel.name) { mutableStateOf(true) }
    var errorText by remember(channel.url, channel.name) { mutableStateOf("") }
    var retryTick by remember { mutableIntStateOf(0) }
    var showBioDialog by remember { mutableStateOf(false) }
    var rawTint by remember(channel.url, channel.name) { mutableStateOf(Color(0xFF2B221B)) }

    LaunchedEffect(channel.url, channel.name, retryTick) {
        loading = true
        errorText = ""
        try {
            val data = NewPipeSource.fetchChannelPage(
                channelUrl = channel.url,
                fallbackName = channel.name,
                fallbackAvatar = channel.thumbnailUrl,
                fallbackVerified = channel.verified
            )
            page = data
        } catch (err: Exception) {
            errorText = err.message?.take(120) ?: "Could not load channel right now."
        } finally {
            loading = false
        }
    }

    val heroImageUrl = remember(page, channel.thumbnailUrl) {
        page?.bannerUrl?.takeIf { it.isNotBlank() }
            ?: page?.avatarUrl?.takeIf { it.isNotBlank() }
            ?: channel.thumbnailUrl
    }

    LaunchedEffect(heroImageUrl) {
        val extracted = extractChannelTint(heroImageUrl)
        if (extracted != null) {
            rawTint = extracted
        }
    }

    val deepTint = remember(rawTint) {
        Color(
            red = (rawTint.red * 0.38f + 0.04f).coerceIn(0f, 1f),
            green = (rawTint.green * 0.34f + 0.03f).coerceIn(0f, 1f),
            blue = (rawTint.blue * 0.32f + 0.03f).coerceIn(0f, 1f),
            alpha = 1f
        )
    }

    val topAeri = remember(page?.topSongs) {
        page?.topSongs.orEmpty().map(::channelOnlineToAeriTrack)
    }
    val videoAeri = remember(page?.videos) {
        page?.videos.orEmpty().map(::channelOnlineToAeriTrack)
    }
    val latestRelease = page?.latestRelease
    val displayName = page?.name?.takeIf { it.isNotBlank() } ?: channel.name
    val displaySubs = page?.subscriberText?.takeIf { it.isNotBlank() }
        ?: channel.subscriberText.ifBlank { if (channel.verified) "Verified artist" else "Channel" }
    val displayVerified = (page?.verified == true) || channel.verified
    val displayUrl = page?.url?.takeIf { it.isNotBlank() } ?: channel.url
    val displayBio = page?.description.orEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to deepTint,
                        0.45f to Color(
                            red = deepTint.red * 0.6f,
                            green = deepTint.green * 0.6f,
                            blue = deepTint.blue * 0.6f,
                            alpha = 1f
                        ),
                        0.82f to Color(0xFF0A0807),
                        1.0f to MochyColors.Bg
                    )
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomPadding + 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Full-bleed Hero Header
            item(key = "channel_hero") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                ) {
                    if (heroImageUrl.isNotBlank()) {
                        val heroReq = remember(heroImageUrl, lowMemory) {
                            ImageRequest.Builder(context)
                                .data(heroImageUrl)
                                .size(if (lowMemory) 512 else 960, if (lowMemory) 360 else 640)
                                .crossfade(false)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .build()
                        }
                        AsyncImage(
                            model = heroReq,
                            contentDescription = displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(deepTint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.25f),
                                modifier = Modifier.size(84.dp)
                            )
                        }
                    }

                    // Smooth vertical scrim blending hero artwork into extracted dominant tint
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Black.copy(alpha = 0.36f),
                                        0.38f to Color.Transparent,
                                        0.72f to deepTint.copy(alpha = 0.72f),
                                        1.0f to deepTint
                                    )
                                )
                            )
                    )

                    // Top Overlaid Back & Profile/Settings Buttons
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MochyCircleIconButton(
                            icon = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            onClick = onBack,
                            size = 38.dp,
                            containerColor = Color(0x991C1C20),
                            iconTint = Color.White
                        )
                        MochyCircleIconButton(
                            icon = Icons.Default.Person,
                            contentDescription = "Settings",
                            onClick = onOpenSettings,
                            size = 38.dp,
                            containerColor = Color(0x991C1C20),
                            iconTint = Color.White
                        )
                    }

                    // Bottom Title, Verified Badge, Subscriber Count & Action Row
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = displayName,
                                color = Color.White,
                                fontSize = 34.sp,
                                lineHeight = 38.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-0.8).sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (displayVerified) {
                                Icon(
                                    imageVector = Icons.Default.Verified,
                                    contentDescription = "Verified",
                                    tint = Color.White.copy(alpha = 0.92f),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Text(
                            text = displaySubs,
                            color = Color.White.copy(alpha = 0.86f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )

                        Spacer(Modifier.height(2.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                color = if (topAeri.isNotEmpty()) Color(0xFFDADADF) else Color(0x66DADADF),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(50))
                                    .clickable(enabled = topAeri.isNotEmpty()) {
                                        onPlayCollection(topAeri, 0)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 20.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Play channel",
                                        tint = Color(0xFF0E0E10),
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = "Play",
                                        color = Color(0xFF0E0E10),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            MochyCircleIconButton(
                                icon = Icons.Default.Shuffle,
                                contentDescription = "Shuffle",
                                onClick = {
                                    if (topAeri.isNotEmpty()) onPlayCollection(topAeri.shuffled(), 0)
                                },
                                size = 40.dp,
                                containerColor = Color.White.copy(alpha = 0.16f),
                                iconTint = Color.White.copy(alpha = if (topAeri.isNotEmpty()) 1f else 0.4f)
                            )

                            MochyCircleIconButton(
                                icon = Icons.Default.Share,
                                contentDescription = "Share channel",
                                onClick = { onShareChannel(displayName, displayUrl) },
                                size = 40.dp,
                                containerColor = Color.White.copy(alpha = 0.16f),
                                iconTint = Color.White
                            )
                        }
                    }
                }
            }

            if (loading) {
                item(key = "channel_loading") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.2.dp,
                            color = Color.White
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Loading channel…",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else if (errorText.isNotBlank() && topAeri.isEmpty()) {
                item(key = "channel_error") {
                    Surface(
                        color = Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = errorText,
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 13.sp
                            )
                            Button(
                                onClick = { retryTick++ },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White,
                                    contentColor = Color(0xFF0E0E10)
                                ),
                                shape = RoundedCornerShape(50)
                            ) {
                                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Retry", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // Horizontal New Release & About Cards (matching Mochy's side-by-side cards)
            if (latestRelease != null || displayBio.isNotBlank()) {
                item(key = "channel_featured_cards") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (latestRelease != null) {
                            val releaseTrack = channelOnlineToAeriTrack(latestRelease.track)
                            item(key = "new_release") {
                                Surface(
                                    color = Color.White.copy(alpha = 0.07f),
                                    shape = RoundedCornerShape(24.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                                    modifier = Modifier
                                        .width(304.dp)
                                        .clip(RoundedCornerShape(24.dp))
                                        .clickable { onPlayTrack(releaseTrack) }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "New release",
                                                color = Color.White,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            if (latestRelease.dateText.isNotBlank()) {
                                                Text(
                                                    text = latestRelease.dateText,
                                                    color = Color.White.copy(alpha = 0.68f),
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            ChannelThumb(
                                                url = latestRelease.thumbnailUrl,
                                                size = 54.dp,
                                                radius = 12.dp,
                                                lowMemory = lowMemory
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = latestRelease.title,
                                                    color = Color.White,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = latestRelease.subtitle,
                                                    color = Color.White.copy(alpha = 0.68f),
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.16f))
                                                    .clickable { onPlayTrack(releaseTrack) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Default.PlayArrow,
                                                    contentDescription = "Play latest release",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.16f))
                                                    .clickable { onAddQueue(releaseTrack) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Default.Add,
                                                    contentDescription = "Add to queue",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(19.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (displayBio.isNotBlank()) {
                            item(key = "channel_about") {
                                Surface(
                                    color = Color.White.copy(alpha = 0.07f),
                                    shape = RoundedCornerShape(24.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                                    modifier = Modifier
                                        .width(236.dp)
                                        .clip(RoundedCornerShape(24.dp))
                                        .clickable { showBioDialog = true }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "About",
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = displayBio,
                                            color = Color.White.copy(alpha = 0.72f),
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Top songs list
            if (topAeri.isNotEmpty()) {
                item(key = "top_songs_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Top songs",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${topAeri.size} tracks",
                            color = Color.White.copy(alpha = 0.58f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                itemsIndexed(
                    items = topAeri,
                    key = { idx, item -> "top_${canonicalTrackKey(item.uri)}_$idx" }
                ) { idx, track ->
                    ChannelSongRow(
                        track = track,
                        lowMemory = lowMemory,
                        isFavorite = favoriteKeys.contains(canonicalTrackKey(track.uri)),
                        onClick = { onPlayCollection(topAeri, idx) },
                        onPlayNext = { onPlayNext(track) },
                        onAddQueue = { onAddQueue(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onDownload = { onDownload(track) },
                        onFavorite = { onFavorite(track) }
                    )
                }
            }

            // Videos & uploads horizontal 16:9 shelf
            if (videoAeri.isNotEmpty()) {
                item(key = "videos_header") {
                    Text(
                        text = "Videos & uploads",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp)
                    )
                }
                item(key = "videos_shelf") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(
                            items = videoAeri,
                            key = { "vid_${canonicalTrackKey(it.uri)}" }
                        ) { track ->
                            Column(
                                modifier = Modifier
                                    .width(196.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onPlayTrack(track) },
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 9f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MochyColors.CardElevated)
                                ) {
                                    if (track.thumbnailUrl.isNotBlank()) {
                                        val req = remember(track.thumbnailUrl, lowMemory) {
                                            ImageRequest.Builder(context)
                                                .data(track.thumbnailUrl)
                                                .size(if (lowMemory) 256 else 480, if (lowMemory) 144 else 270)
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
                                    val dur = channelFormatDuration(track.durationSeconds)
                                    if (dur.isNotBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(8.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0xCC000000))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = dur,
                                                color = Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = track.title,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val meta = listOfNotNull(
                                    channelFormatCount(track.viewCount).takeIf { it.isNotBlank() },
                                    track.uploadDate.takeIf { it.isNotBlank() }
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        text = meta,
                                        color = Color.White.copy(alpha = 0.62f),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBioDialog) {
        AlertDialog(
            onDismissRequest = { showBioDialog = false },
            containerColor = MochyColors.CardElevated,
            titleContentColor = Color.White,
            textContentColor = Color.White.copy(alpha = 0.85f),
            title = {
                Text(
                    text = "About $displayName",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = displaySubs,
                        color = Color.White.copy(alpha = 0.66f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = displayBio,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showBioDialog = false }) {
                    Text("Close", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
private fun ChannelSongRow(
    track: AeriTrack,
    lowMemory: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onAddQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownload: () -> Unit,
    onFavorite: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val subtitle = remember(track.artist, track.durationSeconds, track.viewCount) {
        listOfNotNull(
            channelFormatCount(track.viewCount).takeIf { it.isNotBlank() } ?: track.artist.takeIf { it.isNotBlank() },
            channelFormatDuration(track.durationSeconds).takeIf { it.isNotBlank() }
        ).joinToString(" · ")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChannelThumb(
            url = track.thumbnailUrl,
            size = 48.dp,
            radius = 12.dp,
            lowMemory = lowMemory
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = track.title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle.ifBlank { track.artist },
                color = Color.White.copy(alpha = 0.66f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { menuOpen = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.MoreHoriz,
                    contentDescription = "Track options",
                    tint = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.size(20.dp)
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = MochyColors.CardElevated
            ) {
                DropdownMenuItem(
                    text = { Text("Play next", color = Color.White) },
                    leadingIcon = { Icon(Icons.Default.PlaylistPlay, null, tint = Color.White) },
                    onClick = { menuOpen = false; onPlayNext() }
                )
                DropdownMenuItem(
                    text = { Text("Add to queue", color = Color.White) },
                    leadingIcon = { Icon(Icons.Default.QueueMusic, null, tint = Color.White) },
                    onClick = { menuOpen = false; onAddQueue() }
                )
                DropdownMenuItem(
                    text = { Text("Add to playlist", color = Color.White) },
                    leadingIcon = { Icon(Icons.Default.PlaylistAdd, null, tint = Color.White) },
                    onClick = { menuOpen = false; onAddToPlaylist() }
                )
                DropdownMenuItem(
                    text = { Text("Save offline", color = Color.White) },
                    leadingIcon = { Icon(Icons.Default.Download, null, tint = Color.White) },
                    onClick = { menuOpen = false; onDownload() }
                )
                DropdownMenuItem(
                    text = { Text(if (isFavorite) "Remove favourite" else "Favourite", color = Color.White) },
                    leadingIcon = {
                        Icon(
                            if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            null,
                            tint = if (isFavorite) Color(0xFFFF6B81) else Color.White
                        )
                    },
                    onClick = { menuOpen = false; onFavorite() }
                )
            }
        }
    }
}

@Composable
private fun ChannelThumb(
    url: String,
    size: Dp,
    radius: Dp,
    lowMemory: Boolean
) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(radius))
            .background(MochyColors.CardElevated)
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), RoundedCornerShape(radius)),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            val req = remember(url, lowMemory) {
                ImageRequest.Builder(context)
                    .data(url)
                    .size(if (lowMemory) 144 else 224, if (lowMemory) 144 else 224)
                    .crossfade(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.45f),
                modifier = Modifier.size(size * 0.48f)
            )
        }
    }
}
