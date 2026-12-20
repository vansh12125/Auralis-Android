package com.aeri.android

import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AeriApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AeriApp() {
    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var tracks by remember { mutableStateOf(listOf<Pair<String, Uri>>()) }
    var currentTitle by remember { mutableStateOf("Choose music from your device") }
    var playing by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var lrcText by remember { mutableStateOf("") }
    var position by remember { mutableLongStateOf(0L) }

    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, MusicService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({ controller = runCatching { future.get() }.getOrNull() }, MoreExecutors.directExecutor())
        onDispose { MediaController.releaseFuture(future) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val index = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && index >= 0) c.getString(index) else "Audio"
            } ?: "Audio"
            tracks = tracks + (name to uri)
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFFB8A5FF),
        background = androidx.compose.ui.graphics.Color(0xFF101014),
        surface = androidx.compose.ui.graphics.Color(0xFF1B1B22)
    )) {
        Scaffold(
            topBar = { TopAppBar(title = { Text("Aeri", style = MaterialTheme.typography.headlineMedium) }) },
            bottomBar = {
                NavigationBar {
                    listOf("Library", "Lyrics", "Equalizer").forEachIndexed { i, label ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i },
                            icon = { Icon(if (i == 0) Icons.Default.LibraryMusic else if (i == 1) Icons.Default.MusicNote else Icons.Default.Equalizer, null) },
                            label = { Text(label) })
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when (tab) {
                    0 -> {
                        Text("YOUR LIBRARY", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Button(onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Import audio")
                        }
                        if (tracks.isEmpty()) {
                            Text("Import audio files stored on your phone. They remain available offline.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LazyColumn(Modifier.weight(1f)) {
                            itemsIndexed(tracks) { index, track ->
                                ListItem(
                                    headlineContent = { Text(track.first, maxLines = 1) },
                                    leadingContent = { Icon(Icons.Default.MusicNote, null) },
                                    trailingContent = {
                                        IconButton(onClick = {
                                            controller?.setMediaItem(MediaItem.fromUri(track.second))
                                            controller?.prepare()
                                            controller?.play()
                                            currentTitle = track.first
                                            playing = true
                                        }) { Icon(Icons.Default.PlayArrow, "Play") }
                                    }
                                )
                            }
                        }
                    }
                    1 -> {
                        Text("LYRICS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text("Paste LRC timed lyrics below. Automatic provider lookup will be added after the Aeri Rust API audit.")
                        OutlinedTextField(lrcText, { lrcText = it }, Modifier.fillMaxSize(), label = { Text("LRC lyrics") })
                    }
                    2 -> {
                        Text("EQUALIZER", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text("Audio effects will be connected to the active Media3 audio session in the next build.")
                        Text("Playback engine: Android Media3")
                    }
                }
                HorizontalDivider()
                Text(currentTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { controller?.seekToPreviousMediaItem() }) { Icon(Icons.Default.SkipPrevious, "Previous") }
                    FilledIconButton(onClick = {
                        controller?.let { if (it.isPlaying) { it.pause(); playing = false } else { it.play(); playing = true } }
                    }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play pause") }
                    IconButton(onClick = { controller?.seekToNextMediaItem() }) { Icon(Icons.Default.SkipNext, "Next") }
                }
            }
        }
    }
}
