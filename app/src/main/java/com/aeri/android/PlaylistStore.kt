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
        val parsed: List<UserPlaylist> = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(appContext.filesDir, FILE_NAME)
                if (!file.exists() || !file.isFile) return@runCatching emptyList<UserPlaylist>()
                val raw = file.inputStream().use {
                    ImportValidation.readUtf8Bounded(it, ImportValidation.MAX_JSON_BYTES, "playlist")
                }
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

    suspend fun update(
        context: Context,
        transform: (List<UserPlaylist>) -> List<UserPlaylist>
    ): List<UserPlaylist> {
        ensureLoaded(context)
        val updated = synchronized(writeLock) {
            val next = transform(_playlists.value)
            _playlists.value = next
            loaded = true
            next
        }
        persistToDisk(context.applicationContext, updated)
        return updated
    }

    suspend fun replaceAndSave(context: Context, updated: List<UserPlaylist>) {
        synchronized(writeLock) {
            _playlists.value = updated
            loaded = true
        }
        persistToDisk(context.applicationContext, updated)
    }

    private suspend fun persistToDisk(appContext: Context, updated: List<UserPlaylist>) {
        withContext(Dispatchers.IO) {
            synchronized(writeLock) {
                val tmp = File(appContext.filesDir, TEMP_FILE_NAME)
                val target = File(appContext.filesDir, FILE_NAME)
                runCatching {
                    val json = PlaylistJsonCodec.exportMultiple(updated)
                    tmp.writeText(json, Charsets.UTF_8)
                    if (!tmp.renameTo(target)) {
                        target.writeText(json, Charsets.UTF_8)
                        tmp.delete()
                    }
                }.onFailure {
                    runCatching { tmp.delete() }
                }
            }
        }
    }
}
