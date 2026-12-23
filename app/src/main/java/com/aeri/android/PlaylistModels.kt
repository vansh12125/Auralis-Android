package com.aeri.android

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Immutable user playlist model persisted independently from the active playback queue.
 */
data class UserPlaylist(
    val id: String = newPlaylistId(),
    val name: String,
    val description: String = "",
    val coverUrl: String = "",
    val tracks: List<AeriTrack> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val source: String = "local" // "local", "json", "spotify"
) {
    val trackCount: Int get() = tracks.size
    val totalDurationSeconds: Long get() = tracks.sumOf { it.durationSeconds.coerceAtLeast(0L) }
    val artworkUrls: List<String>
        get() = if (coverUrl.isNotBlank()) listOf(coverUrl)
        else tracks.map { it.thumbnailUrl }.filter { it.isNotBlank() }.distinct().take(4)
}

enum class PlaylistSortMode(val label: String) {
    CUSTOM("Custom"),
    TITLE_ASC("Title A–Z"),
    ARTIST_ASC("Artist A–Z"),
    DURATION_ASC("Shortest"),
    DURATION_DESC("Longest")
}

fun newPlaylistId(): String = "pl_${UUID.randomUUID()}"

/**
 * Pure, deterministic state operations for user playlists.
 * Shared across UI, storage, import/export, and JUnit unit tests.
 */
object PlaylistReducer {
    fun create(
        playlists: List<UserPlaylist>,
        name: String,
        description: String = "",
        tracks: List<AeriTrack> = emptyList(),
        coverUrl: String = "",
        source: String = "local",
        idGenerator: () -> String = ::newPlaylistId,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<UserPlaylist>, UserPlaylist?> {
        val cleanName = name.trim().take(80)
        if (cleanName.isBlank()) return playlists to null
        val deduped = deduplicateTracks(tracks)
        val created = UserPlaylist(
            id = idGenerator(),
            name = cleanName,
            description = description.trim().take(240),
            coverUrl = coverUrl.trim(),
            tracks = deduped,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            source = source
        )
        return (listOf(created) + playlists) to created
    }

    fun rename(
        playlists: List<UserPlaylist>,
        playlistId: String,
        newName: String,
        newDescription: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): List<UserPlaylist> {
        val cleanName = newName.trim().take(80)
        if (cleanName.isBlank()) return playlists
        return playlists.map { pl ->
            if (pl.id == playlistId) {
                pl.copy(
                    name = cleanName,
                    description = newDescription?.trim()?.take(240) ?: pl.description,
                    updatedAtMs = nowMs
                )
            } else pl
        }
    }

    fun delete(playlists: List<UserPlaylist>, playlistId: String): List<UserPlaylist> =
        playlists.filterNot { it.id == playlistId }

    fun duplicate(
        playlists: List<UserPlaylist>,
        playlistId: String,
        idGenerator: () -> String = ::newPlaylistId,
        nowMs: Long = System.currentTimeMillis()
    ): List<UserPlaylist> {
        val original = playlists.firstOrNull { it.id == playlistId } ?: return playlists
        val copy = original.copy(
            id = idGenerator(),
            name = "${original.name} (Copy)".take(80),
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            source = "local"
        )
        return listOf(copy) + playlists
    }

    /**
     * Adds [track] to [playlistId] if not already present (matched by canonical track URI).
     * Returns the updated list and `true` if added, `false` if duplicate or missing playlist.
     */
    fun addTrack(
        playlists: List<UserPlaylist>,
        playlistId: String,
        track: AeriTrack,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<UserPlaylist>, Boolean> {
        val key = canonicalTrackKey(track.uri)
        if (key.isBlank()) return playlists to false
        var added = false
        val safeTrack = track.copy(streamUrl = "")
        val updated = playlists.map { pl ->
            if (pl.id != playlistId) return@map pl
            if (pl.tracks.any { canonicalTrackKey(it.uri) == key }) return@map pl
            added = true
            pl.copy(tracks = pl.tracks + safeTrack, updatedAtMs = nowMs)
        }
        return updated to added
    }

    fun addTracks(
        playlists: List<UserPlaylist>,
        playlistId: String,
        tracks: List<AeriTrack>,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<UserPlaylist>, Int> {
        if (tracks.isEmpty()) return playlists to 0
        var addedCount = 0
        val updated = playlists.map { pl ->
            if (pl.id != playlistId) return@map pl
            val existing = pl.tracks.map { canonicalTrackKey(it.uri) }.toMutableSet()
            val fresh = mutableListOf<AeriTrack>()
            for (track in tracks) {
                val key = canonicalTrackKey(track.uri)
                if (key.isNotBlank() && existing.add(key)) {
                    fresh += track.copy(streamUrl = "")
                }
            }
            if (fresh.isEmpty()) return@map pl
            addedCount = fresh.size
            pl.copy(tracks = pl.tracks + fresh, updatedAtMs = nowMs)
        }
        return updated to addedCount
    }

    fun removeTrack(
        playlists: List<UserPlaylist>,
        playlistId: String,
        trackUri: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<UserPlaylist> {
        val key = canonicalTrackKey(trackUri)
        return playlists.map { pl ->
            if (pl.id != playlistId) return@map pl
            val remaining = pl.tracks.filterNot { canonicalTrackKey(it.uri) == key }
            if (remaining.size == pl.tracks.size) pl else pl.copy(tracks = remaining, updatedAtMs = nowMs)
        }
    }

    fun moveTrack(
        playlists: List<UserPlaylist>,
        playlistId: String,
        fromIndex: Int,
        toIndex: Int,
        nowMs: Long = System.currentTimeMillis()
    ): List<UserPlaylist> {
        if (fromIndex == toIndex) return playlists
        return playlists.map { pl ->
            if (pl.id != playlistId) return@map pl
            if (fromIndex !in pl.tracks.indices || toIndex !in pl.tracks.indices) return@map pl
            val mutable = pl.tracks.toMutableList()
            val item = mutable.removeAt(fromIndex)
            mutable.add(toIndex, item)
            pl.copy(tracks = mutable, updatedAtMs = nowMs)
        }
    }

    fun sortTracks(
        playlists: List<UserPlaylist>,
        playlistId: String,
        mode: PlaylistSortMode,
        nowMs: Long = System.currentTimeMillis()
    ): List<UserPlaylist> {
        if (mode == PlaylistSortMode.CUSTOM) return playlists
        return playlists.map { pl ->
            if (pl.id != playlistId) return@map pl
            val sorted = when (mode) {
                PlaylistSortMode.CUSTOM -> pl.tracks
                PlaylistSortMode.TITLE_ASC -> pl.tracks.sortedBy { it.title.lowercase(Locale.ROOT) }
                PlaylistSortMode.ARTIST_ASC -> pl.tracks.sortedBy { it.artist.lowercase(Locale.ROOT) }
                PlaylistSortMode.DURATION_ASC -> pl.tracks.sortedBy { it.durationSeconds.takeIf { d -> d > 0L } ?: Long.MAX_VALUE }
                PlaylistSortMode.DURATION_DESC -> pl.tracks.sortedByDescending { it.durationSeconds }
            }
            pl.copy(tracks = sorted, updatedAtMs = nowMs)
        }
    }

    fun clearTracks(
        playlists: List<UserPlaylist>,
        playlistId: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<UserPlaylist> = playlists.map { pl ->
        if (pl.id == playlistId && pl.tracks.isNotEmpty()) {
            pl.copy(tracks = emptyList(), updatedAtMs = nowMs)
        } else pl
    }

    fun mergeImported(
        existing: List<UserPlaylist>,
        imported: List<UserPlaylist>,
        idGenerator: () -> String = ::newPlaylistId,
        nowMs: Long = System.currentTimeMillis()
    ): List<UserPlaylist> {
        if (imported.isEmpty()) return existing
        val normalized = imported.map { pl ->
            val freshId = if (pl.id.isBlank() || existing.any { it.id == pl.id }) idGenerator() else pl.id
            pl.copy(
                id = freshId,
                name = pl.name.trim().ifBlank { "Imported Playlist" }.take(80),
                description = pl.description.trim().take(240),
                tracks = deduplicateTracks(pl.tracks),
                updatedAtMs = nowMs
            )
        }
        return normalized + existing
    }

    fun deduplicateTracks(tracks: List<AeriTrack>): List<AeriTrack> {
        val seen = linkedSetOf<String>()
        val result = mutableListOf<AeriTrack>()
        for (track in tracks) {
            val key = canonicalTrackKey(track.uri)
            if (key.isBlank() || !seen.add(key)) continue
            result += track.copy(streamUrl = "")
        }
        return result
    }
}

/**
 * Pure-Kotlin versioned JSON serializer/deserializer for playlist export, import, and storage.
 * Supports:
 * - Auralis bundle JSON (`{ "format": "auralis_playlist", "version": 1, "playlists": [...] }`)
 * - Single Auralis playlist JSON object (`{ "name": "...", "tracks": [...] }`)
 * - Raw JSON array of playlists (`[ { "name": "...", "tracks": [...] } ]`)
 */
object PlaylistJsonCodec {
    const val FORMAT_ID = "auralis_playlist"
    const val SCHEMA_VERSION = 1

    fun trackToJson(track: AeriTrack): JSONObject = JSONObject()
        .put("title", track.title)
        .put("artist", track.artist)
        .put("uri", track.uri)
        .put("thumbnailUrl", track.thumbnailUrl)
        .put("durationSeconds", track.durationSeconds)
        .put("viewCount", track.viewCount)
        .put("likeCount", track.likeCount)
        .put("uploadDate", track.uploadDate)
        .put("description", track.description)
        .put("uploaderUrl", track.uploaderUrl)
        .put("uploaderVerified", track.uploaderVerified)
        .put("sourceLabel", track.sourceLabel)

    fun trackFromJson(json: JSONObject): AeriTrack? {
        val uri = json.optString("uri").ifBlank { json.optString("url") }.trim()
        val title = json.optString("title").ifBlank { json.optString("name") }.trim()
        if (uri.isBlank() || title.isBlank()) return null
        return AeriTrack(
            title = title,
            artist = json.optString("artist", "Unknown artist").ifBlank { "Unknown artist" },
            uri = uri,
            thumbnailUrl = json.optString("thumbnailUrl").ifBlank { json.optString("thumbnail") },
            durationSeconds = json.optLong("durationSeconds", json.optLong("duration", 0L)).coerceAtLeast(0L),
            viewCount = json.optLong("viewCount", -1L),
            likeCount = json.optLong("likeCount", -1L),
            uploadDate = json.optString("uploadDate"),
            description = json.optString("description"),
            uploaderUrl = json.optString("uploaderUrl"),
            uploaderVerified = json.optBoolean("uploaderVerified", false),
            sourceLabel = json.optString("sourceLabel", "YouTube").ifBlank { "YouTube" }
        )
    }

    fun playlistToJson(playlist: UserPlaylist): JSONObject {
        val tracksArray = JSONArray()
        playlist.tracks.forEach { tracksArray.put(trackToJson(it)) }
        return JSONObject()
            .put("id", playlist.id)
            .put("name", playlist.name)
            .put("description", playlist.description)
            .put("coverUrl", playlist.coverUrl)
            .put("source", playlist.source)
            .put("createdAtMs", playlist.createdAtMs)
            .put("updatedAtMs", playlist.updatedAtMs)
            .put("tracks", tracksArray)
    }

    fun playlistFromJson(json: JSONObject): UserPlaylist? {
        val name = json.optString("name").ifBlank { json.optString("title") }.trim()
        if (name.isBlank()) return null
        val tracksJson = json.optJSONArray("tracks") ?: json.optJSONArray("items") ?: JSONArray()
        val tracks = buildList<AeriTrack> {
            for (i in 0 until tracksJson.length()) {
                val obj = tracksJson.optJSONObject(i) ?: continue
                trackFromJson(obj)?.let(::add)
            }
        }
        val now = System.currentTimeMillis()
        return UserPlaylist(
            id = json.optString("id").ifBlank { newPlaylistId() },
            name = name.take(80),
            description = json.optString("description").trim().take(240),
            coverUrl = json.optString("coverUrl").trim(),
            tracks = PlaylistReducer.deduplicateTracks(tracks),
            createdAtMs = json.optLong("createdAtMs", now),
            updatedAtMs = json.optLong("updatedAtMs", now),
            source = json.optString("source", "json").ifBlank { "json" }
        )
    }

    fun exportSingle(playlist: UserPlaylist, exportedAtMs: Long = System.currentTimeMillis()): String =
        exportMultiple(listOf(playlist), exportedAtMs)

    fun exportMultiple(playlists: List<UserPlaylist>, exportedAtMs: Long = System.currentTimeMillis()): String {
        val array = JSONArray()
        playlists.forEach { array.put(playlistToJson(it)) }
        return JSONObject()
            .put("format", FORMAT_ID)
            .put("version", SCHEMA_VERSION)
            .put("exportedAtMs", exportedAtMs)
            .put("playlists", array)
            .toString(2)
    }

    fun parseImport(rawJson: String): List<UserPlaylist> {
        val trimmed = rawJson.trim().removePrefix("\uFEFF")
        if (trimmed.isBlank()) return emptyList()

        return if (trimmed.startsWith("[")) {
            val array = JSONArray(trimmed)
            buildList<UserPlaylist> {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    playlistFromJson(obj)?.let(::add)
                }
            }
        } else {
            val root = JSONObject(trimmed)
            val bundle = root.optJSONArray("playlists")
            if (bundle != null) {
                buildList<UserPlaylist> {
                    for (i in 0 until bundle.length()) {
                        val obj = bundle.optJSONObject(i) ?: continue
                        playlistFromJson(obj)?.let(::add)
                    }
                }
            } else {
                listOfNotNull(playlistFromJson(root))
            }
        }
    }

    /**
     * Generates a safe filesystem filename for exported JSON playlists.
     */
    fun safeExportFileName(name: String): String {
        val slug = name.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "playlist" }
        return "auralis_${slug}.json"
    }
}
