package com.aeri.android

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.util.Locale

private val PlSurface = Color(0xFF141416)
private val PlSurfaceElevated = Color(0xFF1C1C20)
private val PlTextPrimary = Color(0xFFFFFFFF)
private val PlTextSecondary = Color(0xFFA0A0A8)
private val PlHairline = Color(0x14FFFFFF)

private fun formatPlaylistDuration(seconds: Long): String {
    if (seconds <= 0L) return "0 min"
    val hours = seconds / 3600L
    val mins = (seconds % 3600L) / 60L
    return when {
        hours > 0L -> "${hours}h ${mins}m"
        mins > 0L -> "$mins min"
        else -> "${seconds}s"
    }
}

private fun formatTrackDurationShort(seconds: Long): String {
    if (seconds <= 0L) return "—"
    val hours = seconds / 3600L
    val mins = (seconds % 3600L) / 60L
    val secs = seconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

@Composable
fun PlaylistCoverArt(
    artworkUrls: List<String>,
    size: Dp,
    cornerRadius: Dp = 12.dp,
    lowMemory: Boolean = false
) {
    val context = LocalContext.current
    val requestPx = if (lowMemory) 144 else 256
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(PlSurfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        when {
            artworkUrls.isEmpty() -> {
                Icon(
                    imageVector = Icons.Default.PlaylistPlay,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(size * 0.48f)
                )
            }
            artworkUrls.size < 4 -> {
                val url = artworkUrls.first()
                val req = remember(url, lowMemory) {
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(requestPx, requestPx)
                        .crossfade(false)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build()
                }
                AsyncImage(
                    model = req,
                    contentDescription = "Playlist cover",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        repeat(2) { col ->
                            val url = artworkUrls[col]
                            val req = remember(url, lowMemory) {
                                ImageRequest.Builder(context)
                                    .data(url)
                                    .size(requestPx / 2, requestPx / 2)
                                    .crossfade(false)
                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .build()
                            }
                            AsyncImage(
                                model = req,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        repeat(2) { col ->
                            val url = artworkUrls[col + 2]
                            val req = remember(url, lowMemory) {
                                ImageRequest.Builder(context)
                                    .data(url)
                                    .size(requestPx / 2, requestPx / 2)
                                    .crossfade(false)
                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .build()
                            }
                            AsyncImage(
                                model = req,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistsListSection(
    playlists: List<UserPlaylist>,
    lowMemory: Boolean,
    bottomPadding: Dp = 20.dp,
    modifier: Modifier = Modifier,
    onCreateNew: () -> Unit,
    onImportJson: () -> Unit,
    onImportSpotify: () -> Unit,
    onExportAll: () -> Unit,
    onOpenPlaylist: (UserPlaylist) -> Unit,
    onPlayPlaylist: (UserPlaylist, Boolean) -> Unit,
    onAddPlaylistToQueue: (UserPlaylist) -> Unit,
    onExportPlaylist: (UserPlaylist) -> Unit,
    onSharePlaylistJson: (UserPlaylist) -> Unit,
    onDuplicatePlaylist: (UserPlaylist) -> Unit,
    onEditPlaylist: (UserPlaylist) -> Unit,
    onDeletePlaylist: (UserPlaylist) -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onCreateNew,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E0E10)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New playlist", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
                onClick = onImportSpotify,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = PlSurfaceElevated, contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Spotify", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onImportJson,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, PlHairline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Import JSON", maxLines = 1, style = MaterialTheme.typography.labelLarge)
            }
            OutlinedButton(
                onClick = onExportAll,
                enabled = playlists.isNotEmpty(),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, PlHairline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White, disabledContentColor = Color(0xFF71717A)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Export all", maxLines = 1, style = MaterialTheme.typography.labelLarge)
            }
        }

        Spacer(Modifier.height(12.dp))

        if (playlists.isEmpty()) {
            Surface(
                color = PlSurface,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.QueueMusic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Text(
                        text = "No playlists yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = PlTextPrimary
                    )
                    Text(
                        text = "Create your own mix, import an Auralis JSON backup, or bring in a public Spotify playlist.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PlTextSecondary
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(playlists, key = { it.id }) { playlist ->
                    var menuOpen by remember(playlist.id) { mutableStateOf(false) }
                    Surface(
                        color = PlSurface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, PlHairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { onOpenPlaylist(playlist) }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlaylistCoverArt(
                                artworkUrls = playlist.artworkUrls,
                                size = 58.dp,
                                cornerRadius = 12.dp,
                                lowMemory = lowMemory
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = playlist.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PlTextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        append("${playlist.trackCount} ${if (playlist.trackCount == 1) "track" else "tracks"}")
                                        if (playlist.totalDurationSeconds > 0L) {
                                            append(" · ${formatPlaylistDuration(playlist.totalDurationSeconds)}")
                                        }
                                        if (playlist.source == "spotify") append(" · Spotify")
                                        else if (playlist.source == "json") append(" · JSON")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PlTextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onPlayPlaylist(playlist, false) },
                                enabled = playlist.tracks.isNotEmpty()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Play playlist",
                                    tint = if (playlist.tracks.isNotEmpty()) MaterialTheme.colorScheme.primary else PlTextSecondary.copy(alpha = 0.4f)
                                )
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "Playlist options",
                                        tint = PlTextSecondary
                                    )
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Play") },
                                        leadingIcon = { Icon(Icons.Default.PlayArrow, null) },
                                        enabled = playlist.tracks.isNotEmpty(),
                                        onClick = { menuOpen = false; onPlayPlaylist(playlist, false) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Shuffle play") },
                                        leadingIcon = { Icon(Icons.Default.Shuffle, null) },
                                        enabled = playlist.tracks.isNotEmpty(),
                                        onClick = { menuOpen = false; onPlayPlaylist(playlist, true) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add to queue") },
                                        leadingIcon = { Icon(Icons.Default.PlaylistAdd, null) },
                                        enabled = playlist.tracks.isNotEmpty(),
                                        onClick = { menuOpen = false; onAddPlaylistToQueue(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Export JSON") },
                                        leadingIcon = { Icon(Icons.Default.FileUpload, null) },
                                        onClick = { menuOpen = false; onExportPlaylist(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share JSON") },
                                        leadingIcon = { Icon(Icons.Default.Share, null) },
                                        onClick = { menuOpen = false; onSharePlaylistJson(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Edit details") },
                                        leadingIcon = { Icon(Icons.Default.Edit, null) },
                                        onClick = { menuOpen = false; onEditPlaylist(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Duplicate") },
                                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                                        onClick = { menuOpen = false; onDuplicatePlaylist(playlist) }
                                    )
                                    HorizontalDivider(color = PlHairline)
                                    DropdownMenuItem(
                                        text = { Text("Delete", color = Color(0xFFFF6B6B)) },
                                        leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = Color(0xFFFF6B6B)) },
                                        onClick = { menuOpen = false; onDeletePlaylist(playlist) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistDetailScreen(
    playlist: UserPlaylist,
    lowMemory: Boolean,
    onBack: () -> Unit,
    onPlayAll: (Boolean) -> Unit,
    onPlayFromIndex: (Int) -> Unit,
    onAddPlaylistToQueue: () -> Unit,
    onAddTrackNext: (AeriTrack) -> Unit,
    onAddTrackQueue: (AeriTrack) -> Unit,
    onRemoveTrack: (AeriTrack) -> Unit,
    onMoveTrack: (fromIndex: Int, toIndex: Int) -> Unit,
    onSortTracks: (PlaylistSortMode) -> Unit,
    onExportJson: () -> Unit,
    onShareJson: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onClearTracks: () -> Unit,
    onDelete: () -> Unit
) {
    var filterQuery by remember(playlist.id) { mutableStateOf("") }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var draggedUri by remember { mutableStateOf<String?>(null) }
    var dragAccumPx by remember { mutableFloatStateOf(0f) }
    var rowHeightPx by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    val latestPlaylist = rememberUpdatedState(playlist)
    val latestOnMove = rememberUpdatedState(onMoveTrack)

    val filteredTracks = remember(playlist.tracks, filterQuery) {
        val q = filterQuery.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) playlist.tracks
        else playlist.tracks.filter {
            it.title.lowercase(Locale.ROOT).contains(q) ||
                it.artist.lowercase(Locale.ROOT).contains(q)
        }
    }
    val canReorder = filterQuery.isBlank()

    Column(modifier = Modifier.fillMaxSize()) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = PlTextPrimary)
            }
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = PlTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(onClick = { sortMenuOpen = true }, enabled = playlist.tracks.size > 1) {
                    Icon(Icons.Default.Sort, contentDescription = "Sort playlist", tint = PlTextSecondary)
                }
                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                    PlaylistSortMode.values().filter { it != PlaylistSortMode.CUSTOM }.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.label) },
                            onClick = {
                                sortMenuOpen = false
                                onSortTracks(mode)
                            }
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { moreMenuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Playlist actions", tint = PlTextSecondary)
                }
                DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Edit details") },
                        leadingIcon = { Icon(Icons.Default.Edit, null) },
                        onClick = { moreMenuOpen = false; onEdit() }
                    )
                    DropdownMenuItem(
                        text = { Text("Export JSON") },
                        leadingIcon = { Icon(Icons.Default.FileUpload, null) },
                        onClick = { moreMenuOpen = false; onExportJson() }
                    )
                    DropdownMenuItem(
                        text = { Text("Share JSON") },
                        leadingIcon = { Icon(Icons.Default.Share, null) },
                        onClick = { moreMenuOpen = false; onShareJson() }
                    )
                    DropdownMenuItem(
                        text = { Text("Duplicate") },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                        onClick = { moreMenuOpen = false; onDuplicate() }
                    )
                    DropdownMenuItem(
                        text = { Text("Add all to queue") },
                        leadingIcon = { Icon(Icons.Default.PlaylistAdd, null) },
                        enabled = playlist.tracks.isNotEmpty(),
                        onClick = { moreMenuOpen = false; onAddPlaylistToQueue() }
                    )
                    DropdownMenuItem(
                        text = { Text("Clear all tracks") },
                        leadingIcon = { Icon(Icons.Default.Close, null) },
                        enabled = playlist.tracks.isNotEmpty(),
                        onClick = { moreMenuOpen = false; onClearTracks() }
                    )
                    HorizontalDivider(color = PlHairline)
                    DropdownMenuItem(
                        text = { Text("Delete playlist", color = Color(0xFFFF6B6B)) },
                        leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = Color(0xFFFF6B6B)) },
                        onClick = { moreMenuOpen = false; onDelete() }
                    )
                }
            }
        }

        // Cover & metadata hero
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlaylistCoverArt(
                artworkUrls = playlist.artworkUrls,
                size = 86.dp,
                cornerRadius = 16.dp,
                lowMemory = lowMemory
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = playlist.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = PlTextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (playlist.description.isNotBlank()) {
                    Text(
                        text = playlist.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = PlTextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${playlist.trackCount} ${if (playlist.trackCount == 1) "track" else "tracks"} · ${formatPlaylistDuration(playlist.totalDurationSeconds)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Action strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onPlayAll(false) },
                enabled = playlist.tracks.isNotEmpty(),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("Play")
            }
            FilledTonalButton(
                onClick = { onPlayAll(true) },
                enabled = playlist.tracks.isNotEmpty(),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Shuffle, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("Shuffle")
            }
            IconButton(
                onClick = onExportJson,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(PlSurfaceElevated)
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = "Export JSON", tint = PlTextPrimary, modifier = Modifier.size(20.dp))
            }
        }

        if (playlist.tracks.size >= 4) {
            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = { Text("Filter tracks in playlist…", color = PlTextSecondary) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = PlTextSecondary) },
                trailingIcon = {
                    if (filterQuery.isNotEmpty()) {
                        IconButton(onClick = { filterQuery = "" }) {
                            Icon(Icons.Default.Close, "Clear filter", tint = PlTextSecondary)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = PlHairline,
                    focusedContainerColor = PlSurface,
                    unfocusedContainerColor = PlSurface,
                    focusedTextColor = PlTextPrimary,
                    unfocusedTextColor = PlTextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        if (filteredTracks.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.MusicNote, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                    Text(
                        text = if (playlist.tracks.isEmpty()) "This playlist is empty" else "No matching tracks",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PlTextPrimary
                    )
                    Text(
                        text = if (playlist.tracks.isEmpty()) "Tap the menu on any song in Home, Search, or the Player and choose \"Add to playlist\"."
                        else "Try a different filter term.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PlTextSecondary
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    items = filteredTracks,
                    key = { _, t -> canonicalTrackKey(t.uri) }
                ) { displayIdx, track ->
                    val realIdx = playlist.tracks.indexOfFirst {
                        canonicalTrackKey(it.uri) == canonicalTrackKey(track.uri)
                    }.coerceAtLeast(0)
                    val trackKey = canonicalTrackKey(track.uri)
                    val isDragged = draggedUri == trackKey
                    var trackMenuOpen by remember(trackKey) { mutableStateOf(false) }

                    Surface(
                        color = if (isDragged) Color(0xFF28282D) else PlSurface,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem(
                                placementSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                            .zIndex(if (isDragged) 10f else 0f)
                            .onSizeChanged { if (it.height > 0 && rowHeightPx <= 0f) rowHeightPx = it.height.toFloat() }
                            .graphicsLayer {
                                translationY = if (isDragged) dragAccumPx else 0f
                                shadowElevation = if (isDragged) 12f else 0f
                                scaleX = if (isDragged) 1.02f else 1f
                                scaleY = if (isDragged) 1.02f else 1f
                            }
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onPlayFromIndex(realIdx) }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlaylistCoverArt(
                                artworkUrls = listOfNotNull(track.thumbnailUrl.takeIf { it.isNotBlank() }),
                                size = 46.dp,
                                cornerRadius = 10.dp,
                                lowMemory = lowMemory
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = PlTextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = listOfNotNull(
                                        track.artist.takeIf { it.isNotBlank() },
                                        formatTrackDurationShort(track.durationSeconds).takeIf { it != "—" }
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PlTextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (canReorder && playlist.tracks.size > 1) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .pointerInput(trackKey) {
                                            detectVerticalDragGestures(
                                                onDragStart = {
                                                    draggedUri = trackKey
                                                    dragAccumPx = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                },
                                                onVerticalDrag = { change, dragAmount ->
                                                    if (draggedUri == trackKey) {
                                                        change.consume()
                                                        dragAccumPx += dragAmount
                                                        val step = rowHeightPx.takeIf { it > 24f } ?: 160f
                                                        val curList = latestPlaylist.value.tracks
                                                        val curIdx = curList.indexOfFirst { canonicalTrackKey(it.uri) == trackKey }
                                                        if (curIdx >= 0) {
                                                            if (dragAccumPx >= step * 0.65f && curIdx < curList.lastIndex) {
                                                                latestOnMove.value(curIdx, curIdx + 1)
                                                                dragAccumPx -= step
                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            } else if (dragAccumPx <= -step * 0.65f && curIdx > 0) {
                                                                latestOnMove.value(curIdx, curIdx - 1)
                                                                dragAccumPx += step
                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            }
                                                        }
                                                    }
                                                },
                                                onDragEnd = { draggedUri = null; dragAccumPx = 0f },
                                                onDragCancel = { draggedUri = null; dragAccumPx = 0f }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.DragHandle, contentDescription = "Reorder", tint = PlTextSecondary, modifier = Modifier.size(20.dp))
                                }
                            }
                            Box {
                                IconButton(onClick = { trackMenuOpen = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "Track options", tint = PlTextSecondary, modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(expanded = trackMenuOpen, onDismissRequest = { trackMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Play next") },
                                        leadingIcon = { Icon(Icons.Default.SkipNext, null) },
                                        onClick = { trackMenuOpen = false; onAddTrackNext(track) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add to queue") },
                                        leadingIcon = { Icon(Icons.Default.PlaylistAdd, null) },
                                        onClick = { trackMenuOpen = false; onAddTrackQueue(track) }
                                    )
                                    if (canReorder && displayIdx > 0) {
                                        DropdownMenuItem(
                                            text = { Text("Move up") },
                                            leadingIcon = { Icon(Icons.Default.ArrowUpward, null) },
                                            onClick = { trackMenuOpen = false; onMoveTrack(realIdx, realIdx - 1) }
                                        )
                                    }
                                    if (canReorder && displayIdx < filteredTracks.lastIndex) {
                                        DropdownMenuItem(
                                            text = { Text("Move down") },
                                            leadingIcon = { Icon(Icons.Default.ArrowDownward, null) },
                                            onClick = { trackMenuOpen = false; onMoveTrack(realIdx, realIdx + 1) }
                                        )
                                    }
                                    HorizontalDivider(color = PlHairline)
                                    DropdownMenuItem(
                                        text = { Text("Remove from playlist", color = Color(0xFFFF6B6B)) },
                                        leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = Color(0xFFFF6B6B)) },
                                        onClick = { trackMenuOpen = false; onRemoveTrack(track) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(
    track: AeriTrack,
    playlists: List<UserPlaylist>,
    lowMemory: Boolean,
    onDismiss: () -> Unit,
    onSelectPlaylist: (UserPlaylist) -> Unit,
    onCreatePlaylistWithTrack: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val trackKey = canonicalTrackKey(track.uri)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121214),
        contentColor = PlTextPrimary,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Add to playlist",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${track.title} · ${track.artist}",
                style = MaterialTheme.typography.bodySmall,
                color = PlTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onCreatePlaylistWithTrack)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "New playlist with this track",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            HorizontalDivider(color = PlHairline)
            if (playlists.isEmpty()) {
                Text(
                    text = "You haven't created any playlists yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = PlTextSecondary,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(playlists, key = { it.id }) { pl ->
                        val contains = pl.tracks.any { canonicalTrackKey(it.uri) == trackKey }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(PlSurface)
                                .clickable { onSelectPlaylist(pl) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlaylistCoverArt(pl.artworkUrls, 44.dp, 10.dp, lowMemory)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pl.name, fontWeight = FontWeight.SemiBold, color = PlTextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${pl.trackCount} tracks", style = MaterialTheme.typography.bodySmall, color = PlTextSecondary)
                            }
                            if (contains) {
                                Icon(Icons.Default.Check, "Already in playlist", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CreateOrEditPlaylistDialog(
    initialName: String = "",
    initialDescription: String = "",
    title: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, description: String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var description by remember { mutableStateOf(initialDescription) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlSurfaceElevated,
        title = { Text(title, color = PlTextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim(), description.trim()) },
                enabled = name.trim().isNotBlank()
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ImportJsonPlaylistDialog(
    isImporting: Boolean,
    errorMessage: String,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onPickFile: () -> Unit,
    onImportRawJson: (String) -> Unit
) {
    var rawText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        containerColor = PlSurfaceElevated,
        title = { Text("Import JSON playlist", color = PlTextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Choose an exported Auralis `.json` file (max 5 MB) or paste playlist JSON directly below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = PlTextSecondary
                )
                Button(
                    onClick = {
                        onClearError()
                        onPickFile()
                    },
                    enabled = !isImporting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.FileDownload, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pick JSON file")
                }
                OutlinedTextField(
                    value = rawText,
                    onValueChange = {
                        rawText = it
                        if (errorMessage.isNotBlank()) onClearError()
                    },
                    enabled = !isImporting,
                    label = { Text("Or paste JSON") },
                    minLines = 4,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isImporting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (errorMessage.isNotBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFF6B6B)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onImportRawJson(rawText) },
                enabled = !isImporting && rawText.isNotBlank()
            ) { Text("Import") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isImporting) { Text("Cancel") }
        }
    )
}

@Composable
fun ImportSpotifyPlaylistDialog(
    isImporting: Boolean,
    progressText: String,
    progressFraction: Float,
    errorMessage: String,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onCancelImport: () -> Unit,
    onPickCsvFile: () -> Unit,
    onImportUrl: (String) -> Unit,
    onImportCsv: (name: String, csv: String) -> Unit
) {
    var mode by remember { mutableIntStateOf(0) } // 0 = Spotify URL, 1 = Exportify CSV
    var urlInput by remember { mutableStateOf("") }
    var csvName by remember { mutableStateOf("Spotify Import") }
    var csvBody by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        containerColor = PlSurfaceElevated,
        title = { Text("Import Spotify playlist", color = PlTextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (isImporting) {
                    Text(
                        text = progressText.ifBlank { "Fetching Spotify playlist…" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlTextPrimary
                    )
                    if (progressFraction > 0f) {
                        LinearProgressIndicator(
                            progress = { progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        text = "Tracks are matched 2 at a time to keep memory and data usage low.",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlTextSecondary
                    )
                } else {
                    TabRow(
                        selectedTabIndex = mode,
                        containerColor = PlSurface,
                        contentColor = MaterialTheme.colorScheme.primary
                    ) {
                        Tab(selected = mode == 0, onClick = { mode = 0; onClearError() }, text = { Text("Spotify Link") })
                        Tab(selected = mode == 1, onClick = { mode = 1; onClearError() }, text = { Text("CSV File / Paste") })
                    }
                    if (mode == 0) {
                        Text(
                            "Paste a public Spotify playlist URL or `spotify:playlist:` URI. No API key required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PlTextSecondary
                        )
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = {
                                urlInput = it
                                if (errorMessage.isNotBlank()) onClearError()
                            },
                            label = { Text("Playlist link or ID") },
                            placeholder = { Text("https://open.spotify.com/playlist/…") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            "Pick an Exportify .csv file (max 4 MB) or paste CSV text with Track Name & Artist Name(s). Up to 500 tracks per import.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PlTextSecondary
                        )
                        FilledTonalButton(
                            onClick = {
                                onClearError()
                                onPickCsvFile()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Choose .csv file")
                        }
                        OutlinedTextField(
                            value = csvName,
                            onValueChange = {
                                csvName = it
                                if (errorMessage.isNotBlank()) onClearError()
                            },
                            label = { Text("Playlist name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = csvBody,
                            onValueChange = {
                                csvBody = it
                                if (errorMessage.isNotBlank()) onClearError()
                            },
                            label = { Text("Or paste CSV contents") },
                            minLines = 3,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (errorMessage.isNotBlank()) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF6B6B)
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (isImporting) {
                Button(
                    onClick = onCancelImport,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E), contentColor = Color.White)
                ) { Text("Cancel") }
            } else {
                Button(
                    onClick = {
                        if (mode == 0) onImportUrl(urlInput.trim())
                        else onImportCsv(csvName.trim(), csvBody)
                    },
                    enabled = if (mode == 0) urlInput.isNotBlank() else csvBody.isNotBlank()
                ) { Text("Import") }
            }
        },
        dismissButton = {
            if (!isImporting) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}
