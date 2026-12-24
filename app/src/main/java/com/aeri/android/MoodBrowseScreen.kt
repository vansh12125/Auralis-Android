package com.aeri.android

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

data class MoodCommunityPack(
    val title: String,
    val tracks: List<AeriTrack>
)

data class MoodBrowseData(
    val primaryHeading: String,
    val primaryTracks: List<AeriTrack>,
    val secondaryHeading: String,
    val secondaryTracks: List<AeriTrack>,
    val communityPacks: List<MoodCommunityPack>
)

private val moodBrowseCache = LruTtlCache<String, MoodBrowseData>(
    maxEntries = 12,
    ttlMs = 15 * 60 * 1000L
)

private fun moodSubQueries(mood: MochyMoodCategory): Triple<Pair<String, String>, Pair<String, String>, List<Pair<String, String>>> {
    return when (mood.title.lowercase()) {
        "party" -> Triple(
            "Indian party" to "bollywood punjabi party dance hits",
            "Global dance floor" to "english club party dance songs",
            listOf(
                "Tollywood Dance Essentials" to "telugu mass party dance songs",
                "Punjabi Dance Essentials" to "punjabi party dance songs hits",
                "Bollywood Club Mix" to "bollywood dj remix party songs"
            )
        )
        "chill" -> Triple(
            "Late night chill" to "chill lo-fi indie music",
            "Acoustic unwind" to "soft acoustic chill songs",
            listOf(
                "Hindi Lo-Fi Nights" to "hindi lofi chill songs",
                "Coffeehouse Vibes" to "english coffee shop acoustic chill",
                "Rainy Day Chill" to "rainy day ambient chill songs"
            )
        )
        "commute" -> Triple(
            "Highway drive" to "feel good road trip songs",
            "Sunset cruise" to "chill drive bollywood english songs",
            listOf(
                "Desi Road Trip" to "bollywood long drive songs",
                "Night Drive Essentials" to "night drive synthwave pop songs",
                "Window Down Classics" to "upbeat classic road trip hits"
            )
        )
        "energize" -> Triple(
            "Workout & gym" to "high energy workout hype songs",
            "Power cardio" to "fast beat running gym music",
            listOf(
                "Punjabi Gym Anthems" to "punjabi workout hype gym songs",
                "Beast Mode Hip-Hop" to "hip hop workout motivation songs",
                "EDM Energy Boost" to "energetic edm festival hits"
            )
        )
        "feel good" -> Triple(
            "Feel-good hits" to "happy upbeat feel good pop songs",
            "Good vibes only" to "positive cheerful bollywood hits",
            listOf(
                "Morning Sunshine" to "morning happy acoustic pop songs",
                "Weekend Mood" to "weekend happy dance pop hits",
                "Indie Smile" to "feel good indie pop playlist"
            )
        )
        "focus" -> Triple(
            "Deep focus" to "deep focus instrumental study music",
            "Code & study" to "lo-fi beats study concentration",
            listOf(
                "Piano Focus" to "calm piano study instrumental",
                "Ambient Flow" to "ambient electronic focus music",
                "Binaural Calm" to "soft instrumental concentration music"
            )
        )
        "gaming" -> Triple(
            "Gaming bass" to "gaming electronic bass drop music",
            "Esports hype" to "phonk trap gaming montage songs",
            listOf(
                "Phonk & Drift" to "drift phonk bass boosted music",
                "Synthwave Arena" to "retrowave synthwave gaming music",
                "NCS & Electronic" to "best electronic gaming music"
            )
        )
        "romance" -> Triple(
            "Romantic favourites" to "romantic love songs bollywood hits",
            "Soft ballads" to "english romantic acoustic love songs",
            listOf(
                "Arijit & Soulful Love" to "arijit singh romantic songs",
                "Timeless Love Songs" to "classic love songs evergreen",
                "Late Night Romance" to "slow romantic r&b songs"
            )
        )
        "sad" -> Triple(
            "Heartbreak & rain" to "sad emotional acoustic songs",
            "Quiet nights" to "sad hindi soulful songs",
            listOf(
                "Soulful Sad Hits" to "emotional hindi sad songs",
                "Indie Melancholy" to "sad indie acoustic ballads",
                "2 AM Thoughts" to "slow sad lofi songs"
            )
        )
        "sleep" -> Triple(
            "Calm sleep" to "calm ambient sleep music",
            "Dreamy piano" to "soft sleep piano lullaby music",
            listOf(
                "Deep Rest Ambient" to "deep sleep relaxing ambient sound",
                "Soft Rain & Piano" to "rain sounds soft piano sleep",
                "Acoustic Lullabies" to "gentle instrumental night music"
            )
        )
        else -> Triple(
            "Popular ${mood.title}" to mood.query,
            "More to explore" to "${mood.title} playlist songs",
            listOf(
                "${mood.title} Essentials" to "${mood.title} best hits",
                "Community Mix" to "${mood.title} trending songs"
            )
        )
    }
}

@Composable
fun MoodBrowseScreen(
    mood: MochyMoodCategory,
    lowMemory: Boolean,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onPlayTrack: (AeriTrack) -> Unit,
    onPlayCollection: (List<AeriTrack>, Int) -> Unit
) {
    var data by remember(mood.title) { mutableStateOf(moodBrowseCache.get(mood.title)) }
    var loading by remember(mood.title) { mutableStateOf(data == null) }
    var errorText by remember(mood.title) { mutableStateOf("") }
    var retryTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(mood.title, retryTick) {
        val cached = moodBrowseCache.get(mood.title)
        if (cached != null && retryTick == 0) {
            data = cached
            loading = false
            return@LaunchedEffect
        }
        loading = true
        errorText = ""
        val (primaryDef, secondaryDef, packDefs) = moodSubQueries(mood)
        val loaded = runCatching {
            coroutineScope {
                val pJob = async {
                    runCatching { MusicProviderManager.search(primaryDef.second).take(12) }.getOrDefault(emptyList())
                }
                val sJob = async {
                    runCatching { MusicProviderManager.search(secondaryDef.second).take(12) }.getOrDefault(emptyList())
                }
                val packJobs = packDefs.map { (packTitle, packQuery) ->
                    async {
                        val tracks = runCatching { MusicProviderManager.search(packQuery).take(14) }.getOrDefault(emptyList())
                        MoodCommunityPack(packTitle, tracks)
                    }
                }
                val pTracks = pJob.await().map { item ->
                    AeriTrack(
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
                }
                val sTracks = sJob.await().map { item ->
                    AeriTrack(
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
                }
                val packs = packJobs.mapNotNull { job ->
                    val raw = job.await()
                    if (raw.tracks.isEmpty()) null else raw
                }
                MoodBrowseData(
                    primaryHeading = primaryDef.first,
                    primaryTracks = pTracks,
                    secondaryHeading = secondaryDef.first,
                    secondaryTracks = sTracks,
                    communityPacks = packs
                )
            }
        }.getOrNull()

        if (loaded != null && (loaded.primaryTracks.isNotEmpty() || loaded.secondaryTracks.isNotEmpty() || loaded.communityPacks.isNotEmpty())) {
            moodBrowseCache.put(mood.title, loaded)
            data = loaded
        } else {
            errorText = "Couldn't load ${mood.title.lowercase()} mixes right now."
        }
        loading = false
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MochyColors.Bg),
        contentPadding = PaddingValues(top = 12.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        item(key = "mood_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MochyCircleIconButton(
                    icon = Icons.Default.ArrowBack,
                    contentDescription = "Back to search",
                    onClick = onBack,
                    size = 40.dp,
                    containerColor = MochyColors.CardElevated
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = mood.title,
                    color = MochyColors.TextPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.4).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (loading && data == null) {
            item(key = "mood_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.4.dp, modifier = Modifier.size(28.dp))
                        Text("Curating ${mood.title.lowercase()} mixes…", color = MochyColors.TextSecondary, fontSize = 13.sp)
                    }
                }
            }
        } else if (errorText.isNotBlank() && data == null) {
            item(key = "mood_error") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(errorText, color = MochyColors.TextSecondary, fontSize = 14.sp)
                    Button(
                        onClick = { retryTick++ },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MochyColors.CardElevated,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Try again")
                    }
                }
            }
        }

        data?.let { loaded ->
            if (loaded.primaryTracks.isNotEmpty()) {
                item(key = "primary_shelf") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = loaded.primaryHeading,
                            color = MochyColors.TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(loaded.primaryTracks, key = { "p_${canonicalTrackKey(it.uri)}" }) { track ->
                                MoodSquareCard(
                                    track = track,
                                    lowMemory = lowMemory,
                                    onClick = { onPlayTrack(track) }
                                )
                            }
                        }
                    }
                }
            }

            if (loaded.communityPacks.isNotEmpty()) {
                item(key = "community_shelf") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "From the community",
                            color = MochyColors.TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(loaded.communityPacks, key = { it.title }) { pack ->
                                MoodCollageCard(
                                    pack = pack,
                                    mood = mood,
                                    lowMemory = lowMemory,
                                    onClick = { onPlayCollection(pack.tracks, 0) }
                                )
                            }
                        }
                    }
                }
            }

            if (loaded.secondaryTracks.isNotEmpty()) {
                item(key = "secondary_shelf") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = loaded.secondaryHeading,
                            color = MochyColors.TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(loaded.secondaryTracks, key = { "s_${canonicalTrackKey(it.uri)}" }) { track ->
                                MoodSquareCard(
                                    track = track,
                                    lowMemory = lowMemory,
                                    onClick = { onPlayTrack(track) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoodSquareCard(
    track: AeriTrack,
    lowMemory: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .width(156.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            modifier = Modifier
                .size(156.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MochyColors.CardElevated)
        ) {
            if (track.thumbnailUrl.isNotBlank()) {
                val req = remember(track.thumbnailUrl, lowMemory) {
                    ImageRequest.Builder(context)
                        .data(track.thumbnailUrl)
                        .size(if (lowMemory) 240 else 360)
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
            // Small translucent top-left play badge matching Mochy's curated mood shelf
            Box(
                modifier = Modifier
                    .padding(8.dp)
                    .size(26.dp)
                    .align(Alignment.TopStart)
                    .clip(CircleShape)
                    .background(Color(0x88000000))
                    .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = track.title,
                color = MochyColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist.ifBlank { track.sourceLabel },
                color = MochyColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MoodCollageCard(
    pack: MoodCommunityPack,
    mood: MochyMoodCategory,
    lowMemory: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val thumbs = remember(pack.tracks) {
        pack.tracks.map { it.thumbnailUrl }.filter { it.isNotBlank() }.distinct().take(4)
    }

    Surface(
        color = MochyColors.Card,
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(1.dp, MochyColors.Hairline),
        modifier = Modifier
            .width(248.dp)
            .height(276.dp)
            .clip(RoundedCornerShape(26.dp))
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 4-tile tilted collage occupying top portion of card like Mochy's "From the community"
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(186.dp)
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(mood.startColor.copy(alpha = 0.55f), MochyColors.Card)
                        )
                    )
            ) {
                val tileSpecs = listOf(
                    Triple(16.dp, 26.dp, -14f),
                    Triple(118.dp, (-6).dp, 12f),
                    Triple(104.dp, 76.dp, 10f),
                    Triple((-10).dp, (-26).dp, -18f)
                )
                tileSpecs.forEachIndexed { idx, (ox, oy, rot) ->
                    val url = thumbs.getOrNull(idx)
                    Box(
                        modifier = Modifier
                            .offset(x = ox, y = oy)
                            .size(110.dp)
                            .rotate(rot)
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        if (idx % 2 == 0) mood.tileAColor else mood.tileBColor,
                                        MochyColors.CardElevated
                                    )
                                )
                            )
                            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), RoundedCornerShape(18.dp))
                    ) {
                        if (!url.isNullOrBlank()) {
                            val req = remember(url, lowMemory) {
                                ImageRequest.Builder(context)
                                    .data(url)
                                    .size(if (lowMemory) 180 else 280)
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
                        }
                    }
                }
                // Soft dark fade into the bottom typography area
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(listOf(Color.Transparent, MochyColors.Card))
                        )
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = pack.title,
                    color = MochyColors.TextPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 25.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${pack.tracks.size} songs",
                    color = MochyColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1
                )
            }
        }
    }
}
