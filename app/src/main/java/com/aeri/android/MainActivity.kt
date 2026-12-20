package com.aeri.android

import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL

private data class Track(val title: String, val artist: String, val uri: String)
private data class AeriTheme(val name: String, val accent: Long, val bg: Long, val surface: Long)
private val aeriThemes = listOf(
    AeriTheme("Violet", 0xFFB8A5FF, 0xFF101014, 0xFF1B1B22),
    AeriTheme("AMOLED", 0xFF69E0C0, 0xFF000000, 0xFF101010),
    AeriTheme("Ocean", 0xFF80CFFF, 0xFF07131F, 0xFF102538),
    AeriTheme("Rose", 0xFFFF9EB5, 0xFF1A1015, 0xFF2B1A23),
    AeriTheme("Light", 0xFF6650A4, 0xFFF7F5FC, 0xFFFFFFFF)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AeriApp() }
    }
}

private suspend fun searchArchive(query: String): List<Track> = withContext(Dispatchers.IO) {
    val q = URLEncoder.encode("mediatype:audio AND " + query, "UTF-8")
    val url = URL("https://archive.org/advancedsearch.php?q=" + q + "&fl[]=identifier,title,creator&rows=30&page=1&output=json")
    val c = url.openConnection() as HttpURLConnection
    c.connectTimeout = 12000
    c.readTimeout = 12000
    try {
        val root = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val docs = root.getJSONObject("response").getJSONArray("docs")
        buildList {
            for (i in 0 until docs.length()) {
                val d = docs.getJSONObject(i)
                val id = d.optString("identifier")
                if (id.isNotBlank()) add(Track(d.optString("title", id), d.optString("creator", "Internet Archive"), "archive:" + id))
            }
        }
    } finally { c.disconnect() }
}

private suspend fun resolveArchive(id: String, title: String, artist: String): Track? = withContext(Dispatchers.IO) {
    val c = URL("https://archive.org/metadata/" + id).openConnection() as HttpURLConnection
    c.connectTimeout = 12000
    c.readTimeout = 15000
    try {
        val root = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val licence = root.optJSONObject("metadata")?.optString("licenseurl").orEmpty().lowercase()
        if (!licence.contains("creativecommons.org") && !licence.contains("publicdomain")) return@withContext null
        val files = root.optJSONArray("files") ?: return@withContext null
        var filename: String? = null
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val name = f.optString("name")
            if ((name.endsWith(".mp3", true) || name.endsWith(".ogg", true) || name.endsWith(".m4a", true) || name.endsWith(".flac", true)) &&
                f.optString("private") != "true" && !name.contains("spectrogram")) {
                filename = name
                if (name.endsWith(".mp3", true)) break
            }
        }
        val file = filename ?: return@withContext null
        val path = file.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") }
        Track(title, artist, "https://archive.org/download/" + id + "/" + path)
    } finally { c.disconnect() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AeriApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var player by remember { mutableStateOf<MediaController?>(null) }
    var local by remember { mutableStateOf(listOf<Pair<String, Uri>>()) }
    var results by remember { mutableStateOf(listOf<Track>()) }
    var query by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Discover music without creating an account") }
    var busy by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("Welcome to Aeri") }
    var artist by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }
    var themeIndex by remember { mutableIntStateOf(context.getSharedPreferences("aeri", 0).getInt("theme", 0).coerceIn(0, aeriThemes.lastIndex)) }
    val theme = aeriThemes[themeIndex]

    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, MusicService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({ player = runCatching { future.get() }.getOrNull() }, MoreExecutors.directExecutor())
        onDispose { MediaController.releaseFuture(future) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val index = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && index >= 0) c.getString(index) else "Audio"
            } ?: "Audio"
            local = local + (name to uri)
        }
    }

    fun start(track: Track) {
        scope.launch {
            busy = true
            status = "Preparing " + track.title
            val playable = if (track.uri.startsWith("youtube:")) {
                runCatching {
                    Track(track.title, track.artist, NewPipeSource.resolveAudio(track.uri.removePrefix("youtube:")))
                }.getOrNull()
            } else track
            if (playable == null) {
                status = "Could not resolve audio. The source may be temporarily unavailable."
            } else {
                player?.let {
                    it.setMediaItem(MediaItem.Builder().setUri(playable.uri)
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(playable.title).setArtist(playable.artist).build()).build())
                    it.prepare()
                    it.play()
                    title = playable.title
                    artist = playable.artist
                    playing = true
                    status = if (track.uri.startsWith("youtube:")) "Playing via NewPipe Extractor" else "Playing local audio"
                } ?: run { status = "Player is connecting. Try again in a moment." }
            }
            busy = false
        }
    }

    MaterialTheme(colorScheme = if (theme.name == "Light") lightColorScheme(primary = Color(theme.accent), background = Color(theme.bg), surface = Color(theme.surface))
        else darkColorScheme(primary = Color(theme.accent), background = Color(theme.bg), surface = Color(theme.surface))) {
        Scaffold(
            topBar = { TopAppBar(title = { Text("Aeri", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }) },
            bottomBar = {
                NavigationBar {
                    val labels = listOf("Discover", "Library", "Lyrics", "Themes", "Equalizer")
                    val icons = listOf(Icons.Default.Explore, Icons.Default.LibraryMusic, Icons.Default.MusicNote, Icons.Default.Palette, Icons.Default.Equalizer)
                    labels.forEachIndexed { i, label ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icons[i], null) }, label = { Text(label) })
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (tab) {
                    0 -> {
                        Text("YOUTUBE MUSIC · NEWPIPE", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Search songs or artists") },
                            trailingIcon = {
                                IconButton(
                                    enabled = query.isNotBlank() && !busy,
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            status = "Searching YouTube via NewPipe…"
                                            results = runCatching {
                                                NewPipeSource.searchYouTubeMusic(query.trim()).map {
                                                    Track(it.title, it.artist, "youtube:" + it.pageUrl)
                                                }
                                            }.getOrElse {
                                                status = "NewPipe search failed: " + (it.message ?: "network error")
                                                emptyList()
                                            }
                                            if (results.isNotEmpty()) status = results.size.toString() + " YouTube results found"
                                            else if (!status.startsWith("NewPipe search failed")) status = "No results. Try another search."
                                            busy = false
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Search, "Search")
                                }
                            }
                        )
                        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        LazyColumn(Modifier.weight(1f)) {
                            items(results) { track ->
                                ListItem(headlineContent = { Text(track.title, maxLines = 1) },
                                    supportingContent = { Text(track.artist, maxLines = 1) },
                                    leadingContent = { Icon(Icons.Default.Public, null) },
                                    trailingContent = { IconButton(onClick = { start(track) }) { Icon(Icons.Default.PlayArrow, "Play") } },
                                    modifier = Modifier.clickable { start(track) })
                            }
                        }
                        Text("Powered by NewPipe Extractor. Playback availability depends on the source and may change.", style = MaterialTheme.typography.bodySmall)
                    }
                    1 -> {
                        Text("YOUR LIBRARY", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        Button(onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Import audio") }
                        LazyColumn(Modifier.weight(1f)) {
                            items(local) { track ->
                                ListItem(headlineContent = { Text(track.first, maxLines = 1) },
                                    trailingContent = { IconButton(onClick = {
                                        player?.setMediaItem(MediaItem.fromUri(track.second)); player?.prepare(); player?.play()
                                        title = track.first; artist = "On this device"; playing = true
                                    }) { Icon(Icons.Default.PlayArrow, "Play") } })
                            }
                        }
                    }
                    2 -> {
                        Text("LYRICS", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        Text("Paste LRC timed lyrics here.")
                        OutlinedTextField(lyrics, { lyrics = it }, Modifier.fillMaxSize(), label = { Text("LRC lyrics") })
                    }
                    3 -> {
                        Text("AERI THEMES", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        aeriThemes.forEachIndexed { index, choice ->
                            Row(Modifier.fillMaxWidth().background(Color(choice.bg), RoundedCornerShape(16.dp))
                                .clickable {
                                    themeIndex = index
                                    context.getSharedPreferences("aeri", 0).edit().putInt("theme", index).apply()
                                }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(34.dp).background(Color(choice.accent), RoundedCornerShape(50)))
                                Spacer(Modifier.width(12.dp))
                                Text(choice.name, color = if (choice.name == "Light") Color.Black else Color.White, modifier = Modifier.weight(1f))
                                if (themeIndex == index) Icon(Icons.Default.CheckCircle, null, tint = Color(choice.accent))
                            }
                        }
                    }
                    4 -> {
                        Text("EQUALIZER", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        Text("The current prototype keeps the Android audio-effects screen as a placeholder. Device-specific equalizer integration is the next audio-engine task.")
                    }
                }
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)).padding(12.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    if (artist.isNotBlank()) Text(artist, style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { player?.seekToPreviousMediaItem() }) { Icon(Icons.Default.SkipPrevious, "Previous") }
                        FilledIconButton(onClick = { player?.let { if (it.isPlaying) { it.pause(); playing = false } else { it.play(); playing = true } } }) {
                            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play pause")
                        }
                        IconButton(onClick = { player?.seekToNextMediaItem() }) { Icon(Icons.Default.SkipNext, "Next") }
                    }
                }
            }
        }
    }
}
