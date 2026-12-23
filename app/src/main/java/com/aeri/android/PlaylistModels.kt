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
 * Shared validation and bounded-reading helpers for every import flow in Auralis
 * (device audio, JSON playlists, Spotify links, Exportify CSV, and lyrics).
 */
object ImportValidation {
    const val MAX_JSON_BYTES = 5 * 1024 * 1024 // 5 MB
    const val MAX_CSV_BYTES = 4 * 1024 * 1024  // 4 MB
    const val MAX_HTML_BYTES = 3 * 1024 * 1024 // 3 MB
    const val MAX_PLAYLISTS_PER_IMPORT = 100
    const val MAX_TRACKS_PER_PLAYLIST = 2_000
    const val MAX_SPOTIFY_TRACKS_PER_IMPORT = 500
    const val MAX_AUDIO_FILES_PER_IMPORT = 500
    const val MAX_LYRICS_CHARS = 100_000
    private const val MAX_URL_LENGTH = 2_048

    private val allowedTrackPrefixes = listOf(
        "youtube:",
        "online:",
        "content://",
        "file://",
        "https://",
        "http://"
    )

    private val allowedAudioExtensions = setOf(
        "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "webm", "3gp", "amr", "mkv", "mp4", "wma"
    )

    fun sanitizeText(value: String?, maxLength: Int): String {
        if (value == null) return ""
        val cleaned = buildString(value.length.coerceAtMost(maxLength)) {
            for (ch in value) {
                if (length >= maxLength) break
                if (ch == '\u0000' || (ch < ' ' && ch != '\n' && ch != '\t')) continue
                append(ch)
            }
        }
        val trimmed = cleaned.trim()
        return if (trimmed.equals("null", ignoreCase = true) || trimmed.equals("undefined", ignoreCase = true)) {
            ""
        } else {
            trimmed
        }
    }

    fun sanitizeSingleLine(value: String?, maxLength: Int): String =
        sanitizeText(value?.replace('\n', ' ')?.replace('\r', ' ')?.replace('\t', ' '), maxLength)
            .replace(Regex("\\s{2,}"), " ")

    fun isSafeTrackUri(uri: String): Boolean {
        val clean = uri.trim()
        if (clean.isBlank() || clean.length > MAX_URL_LENGTH) return false
        if (clean.any { it == '\u0000' || it == '\n' || it == '\r' }) return false
        val lower = clean.lowercase(Locale.ROOT)
        if (lower.startsWith("online:")) {
            val rest = clean.removePrefix("online:")
            val sep = rest.indexOf(':')
            if (sep <= 0 || sep == rest.lastIndex) return false
            if (rest.substring(0, sep).toIntOrNull() == null) return false
            return rest.substring(sep + 1).isNotBlank()
        }
        if (lower.startsWith("youtube:")) {
            return clean.removePrefix("youtube:").trim().isNotBlank()
        }
        return allowedTrackPrefixes.any { lower.startsWith(it) }
    }

    fun sanitizeHttpUrl(url: String?, httpsOnly: Boolean = false): String {
        val clean = sanitizeSingleLine(url, MAX_URL_LENGTH)
        if (clean.isBlank()) return ""
        val lower = clean.lowercase(Locale.ROOT)
        val ok = if (httpsOnly) lower.startsWith("https://")
        else lower.startsWith("https://") || lower.startsWith("http://")
        return if (ok) clean else ""
    }

    fun isLikelyAudioFile(mimeType: String?, displayName: String?): Boolean {
        val mime = mimeType?.lowercase(Locale.ROOT)?.trim().orEmpty()
        if (mime.startsWith("audio/")) return true
        val ext = displayName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)?.trim().orEmpty()
        if (ext in allowedAudioExtensions) return true
        // When provider omits both mimeType and extension, allow only if mimeType is empty/octet-stream
        return mime.isBlank() || mime == "application/octet-stream"
    }

    fun sanitizeFileDerivedName(fileName: String?, fallback: String): String {
        val base = fileName?.substringBeforeLast('.')
            ?.replace('_', ' ')
            ?.replace('-', ' ')
        return sanitizeSingleLine(base, 80).ifBlank { fallback }
    }

    /**
     * Reads a UTF-8 text stream up to [maxBytes] to protect low-RAM devices from OOM
     * if a user accidentally picks a huge or binary file.
     */
    fun readUtf8Bounded(input: java.io.InputStream, maxBytes: Int, label: String): String {
        val buffer = ByteArray(8 * 1024)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                val maxMb = (maxBytes / (1024 * 1024)).coerceAtLeast(1)
                throw IllegalArgumentException("$label file is too large (max ${maxMb} MB).")
            }
            out.write(buffer, 0, read)
        }
        val bytes = out.toByteArray()
        if (bytes.any { it == 0.toByte() }) {
            throw IllegalArgumentException("Selected $label file appears to be binary, not text.")
        }
        return String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }
}

data class PlaylistImportResult(
    val playlists: List<UserPlaylist>,
    val skippedTracks: Int = 0,
    val skippedPlaylists: Int = 0,
    val errorMessage: String = ""
)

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
    private const val MAX_DURATION_SECONDS = 86_400L * 7L // 7 days sanity ceiling

    private fun optCleanString(json: JSONObject, key: String, maxLength: Int): String {
        if (!json.has(key) || json.isNull(key)) return ""
        val raw = json.opt(key)
        return when (raw) {
            is String -> ImportValidation.sanitizeText(raw, maxLength)
            is Number -> ImportValidation.sanitizeText(raw.toString(), maxLength)
            else -> ""
        }
    }

    private fun optCleanSingleLine(json: JSONObject, key: String, maxLength: Int): String {
        if (!json.has(key) || json.isNull(key)) return ""
        val raw = json.opt(key)
        return when (raw) {
            is String -> ImportValidation.sanitizeSingleLine(raw, maxLength)
            is Number -> ImportValidation.sanitizeSingleLine(raw.toString(), maxLength)
            else -> ""
        }
    }

    private fun optSafeLong(json: JSONObject, key: String, default: Long): Long {
        if (!json.has(key) || json.isNull(key)) return default
        return when (val raw = json.opt(key)) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull() ?: default
            else -> default
        }
    }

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
        val uri = optCleanSingleLine(json, "uri", 2_048)
            .ifBlank { optCleanSingleLine(json, "url", 2_048) }
        val title = optCleanSingleLine(json, "title", 160)
            .ifBlank { optCleanSingleLine(json, "name", 160) }
        if (title.isBlank() || !ImportValidation.isSafeTrackUri(uri)) return null

        val rawDuration = optSafeLong(json, "durationSeconds", optSafeLong(json, "duration", 0L))
        val rawViews = optSafeLong(json, "viewCount", -1L)
        val rawLikes = optSafeLong(json, "likeCount", -1L)
        return AeriTrack(
            title = title,
            artist = optCleanSingleLine(json, "artist", 120).ifBlank { "Unknown artist" },
            uri = uri,
            thumbnailUrl = ImportValidation.sanitizeHttpUrl(
                optCleanSingleLine(json, "thumbnailUrl", 2_048)
                    .ifBlank { optCleanSingleLine(json, "thumbnail", 2_048) }
            ),
            durationSeconds = rawDuration.coerceIn(0L, MAX_DURATION_SECONDS),
            viewCount = rawViews.coerceAtLeast(-1L),
            likeCount = rawLikes.coerceAtLeast(-1L),
            uploadDate = optCleanSingleLine(json, "uploadDate", 40),
            description = optCleanString(json, "description", 2_000),
            uploaderUrl = ImportValidation.sanitizeHttpUrl(optCleanSingleLine(json, "uploaderUrl", 2_048)),
            uploaderVerified = json.optBoolean("uploaderVerified", false),
            sourceLabel = optCleanSingleLine(json, "sourceLabel", 40).ifBlank { "YouTube" }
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

    fun playlistFromJson(json: JSONObject): UserPlaylist? =
        playlistFromJsonDetailed(json)?.first

    private fun playlistFromJsonDetailed(json: JSONObject): Pair<UserPlaylist, Int>? {
        val name = optCleanSingleLine(json, "name", 80)
            .ifBlank { optCleanSingleLine(json, "title", 80) }
        if (name.isBlank()) return null

        val tracksJson = json.optJSONArray("tracks") ?: json.optJSONArray("items")
        var skippedTracks = 0
        val tracks = buildList<AeriTrack> {
            if (tracksJson != null) {
                val limit = tracksJson.length().coerceAtMost(ImportValidation.MAX_TRACKS_PER_PLAYLIST)
                if (tracksJson.length() > limit) skippedTracks += tracksJson.length() - limit
                for (i in 0 until limit) {
                    val obj = tracksJson.optJSONObject(i)
                    if (obj == null) {
                        skippedTracks++
                        continue
                    }
                    val parsed = trackFromJson(obj)
                    if (parsed != null) add(parsed) else skippedTracks++
                }
            }
        }
        val now = System.currentTimeMillis()
        val rawSource = optCleanSingleLine(json, "source", 20).lowercase(Locale.ROOT)
        val source = if (rawSource in setOf("local", "json", "spotify")) rawSource else "json"
        val created = optSafeLong(json, "createdAtMs", now).takeIf { it > 0L } ?: now
        val updated = optSafeLong(json, "updatedAtMs", now).takeIf { it > 0L } ?: now
        val playlist = UserPlaylist(
            id = optCleanSingleLine(json, "id", 80).ifBlank { newPlaylistId() },
            name = name,
            description = optCleanString(json, "description", 240),
            coverUrl = ImportValidation.sanitizeHttpUrl(optCleanSingleLine(json, "coverUrl", 2_048)),
            tracks = PlaylistReducer.deduplicateTracks(tracks),
            createdAtMs = created,
            updatedAtMs = updated,
            source = source
        )
        return playlist to skippedTracks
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

    fun parseImportDetailed(rawJson: String): PlaylistImportResult {
        val trimmed = rawJson.trim().removePrefix("\uFEFF")
        if (trimmed.isBlank()) {
            return PlaylistImportResult(emptyList(), errorMessage = "Paste playlist JSON or choose a .json file.")
        }
        if (trimmed.toByteArray(Charsets.UTF_8).size > ImportValidation.MAX_JSON_BYTES) {
            return PlaylistImportResult(emptyList(), errorMessage = "Playlist JSON is too large (max 5 MB).")
        }
        if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) {
            return PlaylistImportResult(emptyList(), errorMessage = "Invalid JSON format. Expected a JSON object or array.")
        }

        return try {
            val rawArray: JSONArray?
            val singleRoot: JSONObject?
            if (trimmed.startsWith("[")) {
                rawArray = JSONArray(trimmed)
                singleRoot = null
            } else {
                val root = JSONObject(trimmed)
                val bundle = root.optJSONArray("playlists")
                if (bundle != null) {
                    rawArray = bundle
                    singleRoot = null
                } else {
                    rawArray = null
                    singleRoot = root
                }
            }

            var skippedTracks = 0
            var skippedPlaylists = 0
            val playlists = buildList<UserPlaylist> {
                if (rawArray != null) {
                    val limit = rawArray.length().coerceAtMost(ImportValidation.MAX_PLAYLISTS_PER_IMPORT)
                    if (rawArray.length() > limit) skippedPlaylists += rawArray.length() - limit
                    for (i in 0 until limit) {
                        val obj = rawArray.optJSONObject(i)
                        if (obj == null) {
                            skippedPlaylists++
                            continue
                        }
                        val parsed = playlistFromJsonDetailed(obj)
                        if (parsed != null) {
                            add(parsed.first)
                            skippedTracks += parsed.second
                        } else {
                            skippedPlaylists++
                        }
                    }
                } else if (singleRoot != null) {
                    val parsed = playlistFromJsonDetailed(singleRoot)
                    if (parsed != null) {
                        add(parsed.first)
                        skippedTracks += parsed.second
                    }
                }
            }

            if (playlists.isEmpty()) {
                PlaylistImportResult(
                    emptyList(),
                    skippedTracks = skippedTracks,
                    skippedPlaylists = skippedPlaylists,
                    errorMessage = "No valid playlists were found in that JSON."
                )
            } else {
                PlaylistImportResult(
                    playlists = playlists,
                    skippedTracks = skippedTracks,
                    skippedPlaylists = skippedPlaylists
                )
            }
        } catch (_: Exception) {
            PlaylistImportResult(
                emptyList(),
                errorMessage = "Invalid JSON syntax. Check for missing commas, quotes, or brackets."
            )
        }
    }

    fun parseImport(rawJson: String): List<UserPlaylist> =
        parseImportDetailed(rawJson).playlists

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
