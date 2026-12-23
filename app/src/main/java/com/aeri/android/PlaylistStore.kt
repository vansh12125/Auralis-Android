package com.aeri.android

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Atomic file-backed playlist store (`filesDir/auralis_playlists.json`).
 * Avoids bloating SharedPreferences XML on low-end devices and keeps all disk I/O off the main thread.
 */
object PlaylistStore {
    private const val FILE_NAME = "auralis_playlists.json"
    private const val TEMP_FILE_NAME = "auralis_playlists.json.tmp"

    private val _playlists = MutableStateFlow<List<UserPlaylist>>(emptyList())
    val playlists: StateFlow<List<UserPlaylist>> = _playlists.asStateFlow()

    @Volatile
    private var loaded = false

    private val writeLock = Any()

    suspend fun ensureLoaded(context: Context) {
        if (loaded) return
        val appContext = context.applicationContext
        val parsed = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(appContext.filesDir, FILE_NAME)
                if (!file.exists()) return@runCatching emptyList()
                val raw = file.readText(Charsets.UTF_8)
                PlaylistJsonCodec.parseImport(raw)
            }.getOrDefault(emptyList())
        }
        synchronized(writeLock) {
            if (!loaded) {
                _playlists.value = parsed
                loaded = true
            }
        }
    }

    suspend fun replaceAndSave(context: Context, updated: List<UserPlaylist>) {
        val appContext = context.applicationContext
        _playlists.value = updated
        loaded = true
        withContext(Dispatchers.IO) {
            synchronized(writeLock) {
                runCatching {
                    val json = PlaylistJsonCodec.exportMultiple(updated)
                    val target = File(appContext.filesDir, FILE_NAME)
                    val tmp = File(appContext.filesDir, TEMP_FILE_NAME)
                    tmp.writeText(json, Charsets.UTF_8)
                    if (!tmp.renameTo(target)) {
                        target.writeText(json, Charsets.UTF_8)
                        tmp.delete()
                    }
                }
            }
        }
    }
}
