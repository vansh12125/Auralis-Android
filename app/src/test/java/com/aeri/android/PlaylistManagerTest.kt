package com.aeri.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistManagerTest {
    private var seq = 0
    private fun nextId(): String = "pl_${++seq}"

    private fun track(
        id: String,
        title: String = "Song $id",
        artist: String = "Artist $id",
        durationSeconds: Long = 180L,
        uri: String = "youtube:https://www.youtube.com/watch?v=$id"
    ) = AeriTrack(
        title = title,
        artist = artist,
        uri = uri,
        thumbnailUrl = "https://example.com/$id.jpg",
        durationSeconds = durationSeconds,
        streamUrl = "https://ephemeral.example/$id.m4a"
    )

    @Test
    fun reducer_createRenameDuplicateDelete() {
        seq = 0
        val (blank, blankCreated) = PlaylistReducer.create(emptyList(), "   ", idGenerator = ::nextId, nowMs = 100L)
        assertTrue(blank.isEmpty())
        assertNull(blankCreated)

        val (list1, created) = PlaylistReducer.create(
            playlists = emptyList(),
            name = "Late Night",
            description = "Ambient cuts",
            tracks = listOf(track("a"), track("b")),
            idGenerator = ::nextId,
            nowMs = 100L
        )
        assertNotNull(created)
        assertEquals(1, list1.size)
        assertEquals("pl_1", created!!.id)
        assertEquals("", created.tracks.first().streamUrl)

        val renamed = PlaylistReducer.rename(list1, "pl_1", "After Hours", "Chill beats", nowMs = 200L)
        assertEquals("After Hours", renamed.first().name)
        assertEquals("Chill beats", renamed.first().description)
        assertEquals(200L, renamed.first().updatedAtMs)

        val duplicated = PlaylistReducer.duplicate(renamed, "pl_1", idGenerator = ::nextId, nowMs = 300L)
        assertEquals(2, duplicated.size)
        assertEquals("pl_2", duplicated.first().id)
        assertEquals("After Hours (Copy)", duplicated.first().name)
        assertEquals(2, duplicated.first().trackCount)

        val deleted = PlaylistReducer.delete(duplicated, "pl_1")
        assertEquals(1, deleted.size)
        assertEquals("pl_2", deleted.first().id)
    }

    @Test
    fun reducer_addDeduplicatesByCanonicalUri_removeMoveSortClear() {
        seq = 0
        val (initial, _) = PlaylistReducer.create(
            emptyList(),
            "Mix",
            tracks = listOf(
                track("1", title = "Delta", artist = "Zed", durationSeconds = 250L),
                track("2", title = "Alpha", artist = "Amy", durationSeconds = 120L)
            ),
            idGenerator = ::nextId,
            nowMs = 100L
        )

        val (afterDup, addedDup) = PlaylistReducer.addTrack(
            initial,
            "pl_1",
            track("1", uri = "online:0:https://www.youtube.com/watch?v=1"),
            nowMs = 110L
        )
        assertFalse(addedDup)
        assertEquals(2, afterDup.first().trackCount)

        val (afterNew, addedNew) = PlaylistReducer.addTrack(
            afterDup,
            "pl_1",
            track("3", title = "Bravo", artist = "Ben", durationSeconds = 200L),
            nowMs = 120L
        )
        assertTrue(addedNew)
        assertEquals(3, afterNew.first().trackCount)

        val moved = PlaylistReducer.moveTrack(afterNew, "pl_1", fromIndex = 2, toIndex = 0, nowMs = 130L)
        assertEquals(listOf("Bravo", "Delta", "Alpha"), moved.first().tracks.map { it.title })

        val outOfBounds = PlaylistReducer.moveTrack(moved, "pl_1", fromIndex = -1, toIndex = 1, nowMs = 140L)
        assertEquals(moved, outOfBounds)

        val byTitle = PlaylistReducer.sortTracks(moved, "pl_1", PlaylistSortMode.TITLE_ASC, nowMs = 150L)
        assertEquals(listOf("Alpha", "Bravo", "Delta"), byTitle.first().tracks.map { it.title })

        val byDurationDesc = PlaylistReducer.sortTracks(byTitle, "pl_1", PlaylistSortMode.DURATION_DESC, nowMs = 160L)
        assertEquals(listOf(250L, 200L, 120L), byDurationDesc.first().tracks.map { it.durationSeconds })

        val removed = PlaylistReducer.removeTrack(byDurationDesc, "pl_1", "youtube:https://www.youtube.com/watch?v=2", nowMs = 170L)
        assertEquals(2, removed.first().trackCount)

        val cleared = PlaylistReducer.clearTracks(removed, "pl_1", nowMs = 180L)
        assertEquals(0, cleared.first().trackCount)
    }

    @Test
    fun reducer_mergeImportedAssignsFreshIdOnCollision() {
        seq = 0
        val existing = listOf(UserPlaylist(id = "pl_existing", name = "Existing", tracks = listOf(track("1"))))
        val incoming = listOf(UserPlaylist(id = "pl_existing", name = "Imported", tracks = listOf(track("2"), track("2"))))

        val merged = PlaylistReducer.mergeImported(existing, incoming, idGenerator = ::nextId, nowMs = 500L)
        assertEquals(2, merged.size)
        assertEquals("pl_1", merged.first().id)
        assertEquals(1, merged.first().trackCount)
        assertEquals("pl_existing", merged.last().id)
    }

    @Test
    fun jsonCodec_roundTripsBundleSingleAndRawArray() {
        val original = UserPlaylist(
            id = "pl_test",
            name = "Road Trip 2026!",
            description = "Windows down",
            tracks = listOf(track("x1", title = "Highway", artist = "Driver", durationSeconds = 215L)),
            createdAtMs = 1000L,
            updatedAtMs = 2000L,
            source = "local"
        )

        val exportedSingle = PlaylistJsonCodec.exportSingle(original, exportedAtMs = 3000L)
        val parsedBundle = PlaylistJsonCodec.parseImport(exportedSingle)
        assertEquals(1, parsedBundle.size)
        assertEquals("Road Trip 2026!", parsedBundle.first().name)
        assertEquals("Windows down", parsedBundle.first().description)
        assertEquals(1, parsedBundle.first().trackCount)
        assertEquals("Highway", parsedBundle.first().tracks.first().title)
        assertEquals(215L, parsedBundle.first().tracks.first().durationSeconds)

        val rawSingleJson = """
            {"name":"Solo","tracks":[{"title":"Track A","artist":"Art A","url":"https://www.youtube.com/watch?v=aaa","duration":190}]}
        """.trimIndent()
        val parsedSingle = PlaylistJsonCodec.parseImport(rawSingleJson)
        assertEquals(1, parsedSingle.size)
        assertEquals("Solo", parsedSingle.first().name)
        assertEquals("https://www.youtube.com/watch?v=aaa", parsedSingle.first().tracks.first().uri)
        assertEquals(190L, parsedSingle.first().tracks.first().durationSeconds)

        val rawArrayJson = """
            [
              {"name":"First","tracks":[{"title":"One","uri":"youtube:https://www.youtube.com/watch?v=1"}]},
              {"name":"Second","tracks":[{"title":"Two","uri":"youtube:https://www.youtube.com/watch?v=2"}]}
            ]
        """.trimIndent()
        val parsedArray = PlaylistJsonCodec.parseImport(rawArrayJson)
        assertEquals(2, parsedArray.size)
        assertEquals(listOf("First", "Second"), parsedArray.map { it.name })

        assertEquals("auralis_road_trip_2026.json", PlaylistJsonCodec.safeExportFileName("Road Trip 2026!"))
        assertEquals("auralis_playlist.json", PlaylistJsonCodec.safeExportFileName("!!!"))
    }

    @Test
    fun spotifyImporter_extractsPlaylistIdFromSupportedFormats() {
        val id = "37i9dQZF1DXcBWIGoYBM5M"
        assertEquals(id, SpotifyPlaylistImporter.extractPlaylistId("https://open.spotify.com/playlist/$id?si=abc123"))
        assertEquals(id, SpotifyPlaylistImporter.extractPlaylistId("https://open.spotify.com/intl-de/playlist/$id"))
        assertEquals(id, SpotifyPlaylistImporter.extractPlaylistId("spotify:playlist:$id"))
        assertEquals(id, SpotifyPlaylistImporter.extractPlaylistId(id))
        assertNull(SpotifyPlaylistImporter.extractPlaylistId("https://example.com/not-a-playlist"))
        assertNull(SpotifyPlaylistImporter.extractPlaylistId("   "))
    }

    @Test
    fun spotifyImporter_parsesEmbedNextDataHtml() {
        val html = """
            <html><head></head><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "state": {
                    "data": {
                      "entity": {
                        "name": "Focus Flow",
                        "subtitle": "Deep work picks",
                        "coverArt": { "sources": [{ "url": "https://i.scdn.co/image/cover" }] },
                        "trackList": [
                          { "title": "Weightless", "subtitle": "Marconi\u00A0Union", "duration": 480000 },
                          { "title": "Sunrise", "subtitle": "Tycho", "duration": 210000 }
                        ]
                      }
                    }
                  }
                }
              }
            }
            </script>
            </body></html>
        """.trimIndent()

        val meta = SpotifyPlaylistImporter.parseEmbedHtml("pl123", html)
        assertNotNull(meta)
        assertEquals("Focus Flow", meta!!.name)
        assertEquals("Deep work picks", meta.description)
        assertEquals("https://i.scdn.co/image/cover", meta.coverUrl)
        assertEquals(2, meta.tracks.size)
        assertEquals("Marconi Union", meta.tracks[0].artist)
        assertEquals(480000L, meta.tracks[0].durationMs)
    }

    @Test
    fun spotifyImporter_parsesExportifyCsvWithQuotedCommasAndSemicolons() {
        val csv = listOf(
            "Track Name,Artist Name(s),Album Name,Duration (ms)",
            "\"Hello, World\",\"Artist A;Artist B\",\"Debut\",195000",
            "\"Midnight \"\"Echo\"\"\",\"Solo Artist\",\"Night\",240000"
        ).joinToString("\n")

        val meta = SpotifyPlaylistImporter.parseCsv(csv, fallbackName = "CSV Mix")
        assertNotNull(meta)
        assertEquals("CSV Mix", meta!!.name)
        assertEquals(2, meta.tracks.size)
        assertEquals("Hello, World", meta.tracks[0].title)
        assertEquals("Artist A, Artist B", meta.tracks[0].artist)
        assertEquals(195000L, meta.tracks[0].durationMs)
        assertEquals("Midnight \"Echo\"", meta.tracks[1].title)
        assertEquals(240000L, meta.tracks[1].durationMs)
    }

    @Test
    fun validation_rejectsUnsafeUrisMalformedJsonAndBinaryInputs() {
        assertTrue(ImportValidation.isSafeTrackUri("youtube:https://www.youtube.com/watch?v=abc"))
        assertTrue(ImportValidation.isSafeTrackUri("online:1:https://soundcloud.com/a/b"))
        assertTrue(ImportValidation.isSafeTrackUri("content://media/external/audio/media/42"))
        assertFalse(ImportValidation.isSafeTrackUri("javascript:alert(1)"))
        assertFalse(ImportValidation.isSafeTrackUri("online:notanumber:https://example.com"))
        assertFalse(ImportValidation.isSafeTrackUri("youtube:   "))
        assertFalse(ImportValidation.isSafeTrackUri(""))

        val badSyntax = PlaylistJsonCodec.parseImportDetailed("{not valid json")
        assertTrue(badSyntax.playlists.isEmpty())
        assertTrue(badSyntax.errorMessage.isNotBlank())

        val partial = PlaylistJsonCodec.parseImportDetailed(
            """
            {
              "name": "Mixed",
              "tracks": [
                {"title": "Good", "uri": "youtube:https://www.youtube.com/watch?v=ok", "thumbnailUrl": "javascript:bad"},
                {"title": "Evil", "uri": "javascript:alert(1)"},
                {"title": null, "uri": "youtube:https://www.youtube.com/watch?v=nope"},
                "garbage"
              ]
            }
            """.trimIndent()
        )
        assertEquals(1, partial.playlists.size)
        assertEquals(1, partial.playlists.first().trackCount)
        assertEquals("", partial.playlists.first().tracks.first().thumbnailUrl)
        assertEquals(3, partial.skippedTracks)

        assertTrue(ImportValidation.isLikelyAudioFile("audio/mpeg", "song.unknown"))
        assertTrue(ImportValidation.isLikelyAudioFile("application/octet-stream", "track.flac"))
        assertFalse(ImportValidation.isLikelyAudioFile("image/png", "cover.png"))
        assertEquals("Chill Mix", ImportValidation.sanitizeFileDerivedName("Chill_Mix.csv", "Fallback"))
    }

    @Test
    fun spotifyImporter_handlesSemicolonCsvQuotedNewlinesAndMmSsDurations() {
        val csv = listOf(
            "Title;Artist;Duration",
            "\"Line 1",
            "Line 2\";\"Band;One\";3:45",
            "Duplicate;Band One;03:45",
            "Duplicate;Band One;03:45"
        ).joinToString("\n")

        val meta = SpotifyPlaylistImporter.parseCsv(csv, "Euro Export")
        assertNotNull(meta)
        assertEquals(2, meta!!.tracks.size)
        assertEquals("Line 1 Line 2", meta.tracks[0].title)
        assertEquals(225000L, meta.tracks[0].durationMs)
        assertEquals(225000L, meta.tracks[1].durationMs)
        assertEquals(
            "37i9dQZF1DXcBWIGoYBM5M",
            SpotifyPlaylistImporter.extractPlaylistId("https://open.spotify.com/embed/playlist/37i9dQZF1DXcBWIGoYBM5M?utm_source=x")
        )
    }
}
