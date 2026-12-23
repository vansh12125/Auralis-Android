package com.aeri.android

import android.content.Context
import android.content.SharedPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import org.json.JSONArray
import java.io.File
import java.util.Collections

private const val PREFS_NAME_SHARED = "aeri_player"
private const val FAVORITES_KEY_SHARED = "favorites"

/**
 * Process-wide singleton wrapper around ExoPlayer's [SimpleCache].
 * Prevents `IllegalStateException: Another SimpleCache instance uses the folder`
 * when MusicService restarts quickly on low-memory devices.
 */
@UnstableApi
object AudioCacheProvider {
    private const val MAX_CACHE_BYTES_STANDARD = 128L * 1024L * 1024L // 128 MB standard LRU cap
    private const val MAX_CACHE_BYTES_LOW_END = 64L * 1024L * 1024L   // 64 MB low-RAM / low-storage cap
    private const val LOW_STORAGE_THRESHOLD_BYTES = 1024L * 1024L * 1024L // 1 GB free space threshold
    private var cache: SimpleCache? = null

    @Synchronized
    fun get(context: Context): SimpleCache {
        cache?.let { return it }
        val appContext = context.applicationContext
        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val isLowRam = activityManager?.isLowRamDevice == true
        val cacheDir = File(appContext.cacheDir, "auralis_audio_cache")
        val usableBytes = runCatching { appContext.cacheDir.usableSpace }.getOrDefault(Long.MAX_VALUE)
        val capBytes = if (isLowRam || usableBytes < LOW_STORAGE_THRESHOLD_BYTES) {
            MAX_CACHE_BYTES_LOW_END
        } else {
            MAX_CACHE_BYTES_STANDARD
        }
        val created = SimpleCache(
            cacheDir,
            LeastRecentlyUsedCacheEvictor(capBytes),
            StandaloneDatabaseProvider(appContext)
        )
        cache = created
        return created
    }
}

/**
 * In-memory cache of favourite track canonical keys so notification button updates
 * never parse JSON from SharedPreferences on the main thread.
 */
object FavoritesCache {
    @Volatile
    private var loaded = false

    @Volatile
    private var favoriteKeys: Set<String> = emptySet()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME_SHARED, Context.MODE_PRIVATE)

    @Synchronized
    fun ensureLoaded(context: Context): Set<String> {
        if (loaded) return favoriteKeys
        val raw = prefs(context).getString(FAVORITES_KEY_SHARED, "[]") ?: "[]"
        val parsed = runCatching {
            val array = JSONArray(raw)
            val set = mutableSetOf<String>()
            for (index in 0 until array.length()) {
                val uri = array.optJSONObject(index)?.optString("uri").orEmpty()
                if (uri.isNotBlank()) set += canonicalTrackKey(uri)
            }
            Collections.unmodifiableSet(set)
        }.getOrDefault(emptySet())
        favoriteKeys = parsed
        loaded = true
        return parsed
    }

    fun isFavorite(context: Context, uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        return ensureLoaded(context).contains(canonicalTrackKey(uri))
    }

    @Synchronized
    fun update(uris: Iterable<String>) {
        val set = mutableSetOf<String>()
        for (uri in uris) {
            if (uri.isNotBlank()) set += canonicalTrackKey(uri)
        }
        favoriteKeys = Collections.unmodifiableSet(set)
        loaded = true
    }

    @Synchronized
    fun invalidate() {
        loaded = false
    }
}
