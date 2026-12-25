package com.aeri.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

data class LyricsResult(
    val timedLines: List<TimedLyric>,
    val plainText: String,
    val sourceLabel: String,
    val statusMessage: String,
    val isSynced: Boolean,
    val cacheable: Boolean = true
) {
    val hasContent: Boolean get() = timedLines.isNotEmpty() || plainText.isNotBlank()

    companion object {
        val Empty = LyricsResult(
            timedLines = emptyList(),
            plainText = "",
            sourceLabel = "",
            statusMessage = "No lyrics found yet. Tap Edit to paste LRC or plain lyrics.",
            isSynced = false,
            cacheable = true
        )

        val NoConnection = LyricsResult(
            timedLines = emptyList(),
            plainText = "",
            sourceLabel = "Offline",
            statusMessage = "No connection — lyrics will load when back online.",
            isSynced = false,
            cacheable = false
        )
    }
}

/**
 * Mochy-style multi-provider lyrics engine featuring:
 * - In-flight request deduplication (rapid skips cancel obsolete lookups cleanly)
 * - Script & Hindi/romanized-Hindi language detection + tiered scoring
 * - Real-artist resolution via JioSaavn & iTunes when YouTube uploader is a record label
 *   (prevents LyricsPlus 400 / BetterLyrics 401 on blank artist queries!)
 * - Wave 1 (parallel fast path): LyricsPlus/YouLyPlus (Apple/QQ/Deezer/lrc.red word & line JSON),
 *   LRCLIB (synced LRC + enhanced word tags + plain), BetterLyrics (TTML word/line XML)
 * - Wave 2 (when Wave 1 lacks settled synced lyrics): JioSaavn (Indian/Bollywood HTML lyrics),
 *   NetEase Cloud Music (LRC w/ credit stripping), Kugou (Base64 LRC), LyricsPlus/LRCLIB resolved-artist retry
 * - Last resort: YouTube timed captions (JSON3) -> lyrics.ovh (plain)
 * - Transient offline failures never poison the cache.
 */
object LyricsEngine {
    private const val PREFS_CACHE = "auralis_lyrics_cache"
    private const val KEY_OFFSET_MAP = "lyrics_offsets_v1"
    private const val KEY_CACHE_MAP = "lyrics_entries_v1"
    private const val MAX_DISK_ENTRIES = 48
    private const val PROVIDER_TIMEOUT_MS = 10_000L
    private const val MAX_CONCURRENT_LOOKUPS = 2

    private const val SCRIPT_WEIGHT = 1_000_000
    private const val TIMED_WEIGHT = 100_000
    private const val HINDI_BONUS = 10_000
    private const val FEATURE_WEIGHT = 1_000

    private val memoryCache = LruTtlCache<String, LyricsResult>(
        maxEntries = 64,
        ttlMs = 12 * 60 * 60 * 1000L
    )

    private val lookupGate = Semaphore(permits = MAX_CONCURRENT_LOOKUPS)
    private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, InFlightEntry>()

    private class InFlightEntry(
        val job: Deferred<LyricsResult>,
        val forced: Boolean,
        val waiters: AtomicInteger = AtomicInteger(0)
    )

    private enum class Script {
        LATIN, DEVANAGARI, GURMUKHI, HAN, KANA, HANGUL, CYRILLIC, ARABIC, UNKNOWN
    }

    private enum class SyncKind(val rank: Int) {
        NONE(0), PLAIN(1), LINE(2), WORD(3)
    }

    private data class Candidate(
        val providerName: String,
        val result: LyricsResult,
        val sync: SyncKind,
        val script: Script,
        val language: String?,
        val order: Int,
        val isLastResort: Boolean = false,
        val isChineseSource: Boolean = false
    )

    private val noiseCaptionRegex = Regex(
        "(?i)^[\\[(](?:music|applause|laughter|cheering|singing|instrumental|silence|intro|outro|beats?|vocalizing|humming)[\\])]$"
    )
    private val ttmlLineRegex = Regex(
        "<p[^>]*begin=\"([^\"]+)\"[^>]*?(?:end=\"([^\"]+)\"[^>]*)?>(.*?)</p>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val ttmlSpanRegex = Regex(
        "<span[^>]*begin=\"([^\"]+)\"[^>]*?(?:end=\"([^\"]+)\"[^>]*)?>(.*?)</span>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val htmlTagRegex = Regex("<[^>]+>")
    private val hindiRomanTokens = setOf(
        "hai", "hain", "nahi", "nhi", "kya", "tera", "teri", "tere", "mera", "meri", "mere",
        "tum", "dil", "pyar", "pyaar", "ishq", "yaad", "raat", "khwaab", "zindagi", "hum",
        "main", "mein", "tujhe", "mujhe", "kabhi", "kuch", "bhi", "aur", "liye", "saath",
        "chaha", "jaan", "sanam", "aankhein", "naina", "duniya", "khuda", "rab", "deewana"
    )
    private val enhancedWordTagRegex = Regex("<\\d{1,2}:\\d{2}[.:]\\d{2,3}>")
    private val labelChannelRegex = Regex(
        "(?i)(?:t-?series|saregama|tips\\s+official|sony\\s+music|zee\\s+music|yrf|yash\\s+raj|aditya\\s+music|eros\\s+now|speed\\s+records|white\\s+hill|desi\\s+music|universal\\s+music|warner\\s+music|vevo|records|official|music\\s+company|entertainment|films|studios|soundtrack|topic)"
    )
    private val netEaseCreditRegex = Regex(
        "^(?:作曲|作词|编曲|制作人?|混音|录音|母带|和声|吉他|贝斯|鼓|弦乐|监制|发行|出品|词|曲|编|混|录|唱|OP|SP)\\s*[:：]"
    )

    fun cacheKey(trackUri: String, title: String, artist: String): String {
        val uriKey = canonicalTrackKey(trackUri)
        return "${uriKey}|${normalize(title)}|${normalize(artist)}"
    }

    fun getSavedOffsetMs(context: Context, trackUri: String): Long {
        val key = canonicalTrackKey(trackUri)
        if (key.isBlank()) return 0L
        return runCatching {
            val raw = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                .getString(KEY_OFFSET_MAP, "{}") ?: "{}"
            JSONObject(raw).optLong(key, 0L)
        }.getOrDefault(0L)
    }

    fun saveOffsetMs(context: Context, trackUri: String, offsetMs: Long) {
        val key = canonicalTrackKey(trackUri)
        if (key.isBlank()) return
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            val json = JSONObject(prefs.getString(KEY_OFFSET_MAP, "{}") ?: "{}")
            if (offsetMs == 0L) json.remove(key) else json.put(key, offsetMs.coerceIn(-15_000L, 15_000L))
            prefs.edit().putString(KEY_OFFSET_MAP, json.toString()).apply()
        }
    }

    fun clearMemoryCache() {
        memoryCache.clear()
    }

    fun invalidate(trackUri: String, title: String, artist: String) {
        memoryCache.remove(cacheKey(trackUri, title, artist))
    }

    fun saveManualLyrics(context: Context, trackUri: String, title: String, artist: String, raw: String): LyricsResult {
        val trimmed = raw.replace("\u0000", "").take(ImportValidation.MAX_LYRICS_CHARS).trim()
        val parsed = if (trimmed.contains('[')) LyricParser.parseSyncedLyrics(trimmed) else emptyList()
        val result = if (parsed.isNotEmpty()) {
            LyricsResult(
                timedLines = parsed,
                plainText = "",
                sourceLabel = "Custom · LRC",
                statusMessage = "Custom synced lyrics saved",
                isSynced = true
            )
        } else if (trimmed.isNotBlank()) {
            LyricsResult(
                timedLines = emptyList(),
                plainText = trimmed,
                sourceLabel = "Custom · Text",
                statusMessage = "Custom lyrics saved",
                isSynced = false
            )
        } else {
            LyricsResult.Empty
        }
        val key = cacheKey(trackUri, title, artist)
        if (result.hasContent) {
            memoryCache.put(key, result)
            persistToDisk(context, key, result)
        } else {
            memoryCache.remove(key)
        }
        return result
    }

    suspend fun fetch(
        context: Context,
        title: String,
        artist: String,
        durationSeconds: Long,
        trackUri: String = "",
        forceRefresh: Boolean = false
    ): LyricsResult {
        val appContext = context.applicationContext
        val key = cacheKey(trackUri, title, artist)
        if (forceRefresh) {
            memoryCache.remove(key)
        } else {
            memoryCache.get(key)?.let { return it }
            withContext(Dispatchers.IO) { readFromDisk(appContext, key) }?.let {
                memoryCache.put(key, it)
                return it
            }
        }

        val entry = acquireEntry(appContext, key, title, artist, durationSeconds, trackUri, forceRefresh)
        entry.job.start()
        return try {
            entry.job.await()
        } finally {
            if (entry.waiters.decrementAndGet() <= 0 && entry.job.isActive) {
                if (inFlight.remove(key, entry)) {
                    entry.job.cancel()
                }
            }
        }
    }

    private fun acquireEntry(
        appContext: Context,
        key: String,
        title: String,
        artist: String,
        durationSeconds: Long,
        trackUri: String,
        forceRefresh: Boolean
    ): InFlightEntry {
        while (true) {
            val existing = inFlight[key]
            if (existing != null && existing.job.isActive && (!forceRefresh || existing.forced)) {
                existing.waiters.incrementAndGet()
                if (inFlight[key] === existing && existing.job.isActive) return existing
                existing.waiters.decrementAndGet()
                continue
            }
            lateinit var created: InFlightEntry
            val job = lookupScope.async(start = CoroutineStart.LAZY) {
                try {
                    lookup(appContext, key, title, artist, durationSeconds, trackUri)
                } finally {
                    inFlight.remove(key, created)
                }
            }
            created = InFlightEntry(job = job, forced = forceRefresh, waiters = AtomicInteger(1))
            val placed = if (existing == null) {
                inFlight.putIfAbsent(key, created) == null
            } else {
                inFlight.replace(key, existing, created)
            }
            if (placed) {
                if (existing != null && existing.job.isActive) existing.job.cancel()
                return created
            }
            job.cancel()
        }
    }

    private fun isNetworkConnected(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching true
        val network = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    private suspend fun lookup(
        context: Context,
        key: String,
        title: String,
        artist: String,
        durationSeconds: Long,
        trackUri: String
    ): LyricsResult = withContext(Dispatchers.IO) {
        if (!isNetworkConnected(context)) {
            return@withContext LyricsResult.NoConnection
        }

        val cleanTitle = cleanTitle(title)
        val cleanArtist = cleanArtist(artist)
        val primaryArtist = cleanArtist
            .substringBefore(",")
            .substringBefore(" & ")
            .substringBefore(" x ")
            .substringBefore(" X ")
            .trim()

        val dashParts = cleanTitle.split(Regex("\\s+[-–—|]\\s+"), limit = 2)
        val altArtistFromTitle = if (dashParts.size == 2) this@LyricsEngine.cleanArtist(dashParts[0]) else ""
        val altTitleFromTitle = if (dashParts.size == 2) this@LyricsEngine.cleanTitle(dashParts[1]) else ""
        val flippedArtistFromTitle = if (dashParts.size == 2) this@LyricsEngine.cleanArtist(dashParts[1]) else ""
        val flippedTitleFromTitle = if (dashParts.size == 2) this@LyricsEngine.cleanTitle(dashParts[0]) else ""

        val titleCandidates = linkedSetOf(
            cleanTitle,
            altTitleFromTitle,
            flippedTitleFromTitle,
            title.trim()
        ).filter { it.isNotBlank() }

        val artistCandidates = linkedSetOf(
            cleanArtist,
            primaryArtist,
            altArtistFromTitle,
            flippedArtistFromTitle,
            artist.trim()
        ).filter { it.isNotBlank() }

        val videoId = extractYouTubeVideoId(trackUri)
        val songScript = dominantScript("$title $artist")
        val primaryTitle = titleCandidates.firstOrNull().orEmpty()
        val rawBestArtist = primaryArtist.ifBlank { artistCandidates.firstOrNull().orEmpty() }
        val isLikelyLabel = rawBestArtist.isBlank() ||
            labelChannelRegex.containsMatchIn(artist) ||
            labelChannelRegex.containsMatchIn(cleanArtist)

        return@withContext lookupGate.withPermit {
            val candidates = mutableListOf<Candidate>()

            // Resolve real artist(s) + JioSaavn song ID upfront when uploader is a record label
            // (so LyricsPlus & BetterLyrics never fail with 400/401 from an empty artist param!)
            var saavnMeta: SaavnMatch? = null
            var resolvedArtist = ""
            if (isLikelyLabel && primaryTitle.isNotBlank()) {
                val (sMeta, iArtist) = coroutineScope {
                    val sDef = async(Dispatchers.IO) { resolveJioSaavnMatch(primaryTitle, durationSeconds) }
                    val iDef = async(Dispatchers.IO) { resolveItunesArtist(primaryTitle, durationSeconds) }
                    sDef.await() to iDef.await()
                }
                saavnMeta = sMeta
                resolvedArtist = iArtist.ifBlank { sMeta?.primaryArtist.orEmpty() }
            }

            val waveArtist = when {
                resolvedArtist.isNotBlank() -> resolvedArtist
                !isLikelyLabel -> rawBestArtist
                else -> ""
            }
            val waveArtists = buildList {
                if (resolvedArtist.isNotBlank()) add(resolvedArtist)
                saavnMeta?.primaryArtist?.takeIf { it.isNotBlank() && it !in this }?.let(::add)
                artistCandidates.forEach { if (it.isNotBlank() && it !in this) add(it) }
            }

            // Wave 1 (parallel, fast): LyricsPlus (Apple/QQ/Deezer/lrc.red), LRCLIB, BetterLyrics (TTML)
            val wave1 = coroutineScope {
                listOf(
                    async(Dispatchers.IO) {
                        if (waveArtist.isNotBlank()) {
                            runProvider("LyricsPlus", order = 0) {
                                fetchLyricsPlus(primaryTitle, waveArtist, durationSeconds)
                                    ?: saavnMeta?.primaryArtist?.takeIf { it.isNotBlank() && !it.equals(waveArtist, ignoreCase = true) }?.let { alt ->
                                        fetchLyricsPlus(primaryTitle, alt, durationSeconds)
                                    }
                            }
                        } else null
                    },
                    async(Dispatchers.IO) {
                        runProvider("LRCLIB", order = 1) {
                            fetchLrcLib(titleCandidates, waveArtists, title, durationSeconds)
                        }
                    },
                    async(Dispatchers.IO) {
                        if (waveArtist.isNotBlank()) {
                            runProvider("BetterLyrics", order = 2) {
                                fetchBetterLyrics(primaryTitle, waveArtist, durationSeconds)
                            }
                        } else null
                    }
                ).awaitAll().filterNotNull()
            }
            candidates += wave1

            var best = pickBest(songScript, candidates)

            // Wave 2 (when Wave 1 lacks settled synced match): resolve artist if we hadn't yet + JioSaavn, NetEase, Kugou
            if (!isSettled(songScript, best)) {
                if (saavnMeta == null && primaryTitle.isNotBlank()) {
                    saavnMeta = resolveJioSaavnMatch(primaryTitle, durationSeconds)
                }
                val fallbackArtist = resolvedArtist
                    .ifBlank { saavnMeta?.primaryArtist.orEmpty() }
                    .ifBlank { rawBestArtist }

                val wave2 = coroutineScope {
                    listOf(
                        async(Dispatchers.IO) {
                            val meta = saavnMeta
                            if (meta != null && meta.hasLyrics) {
                                runProvider("JioSaavn", order = 3) {
                                    fetchJioSaavnLyrics(meta.id)
                                }
                            } else null
                        },
                        async(Dispatchers.IO) {
                            runProvider("NetEase", order = 4, isChineseSource = true) {
                                fetchNetEase(primaryTitle, fallbackArtist, durationSeconds)
                            }
                        },
                        async(Dispatchers.IO) {
                            runProvider("Kugou", order = 5, isChineseSource = true) {
                                fetchKugou(primaryTitle, fallbackArtist, durationSeconds)
                            }
                        },
                        async(Dispatchers.IO) {
                            if (fallbackArtist.isNotBlank() && !fallbackArtist.equals(waveArtist, ignoreCase = true)) {
                                runProvider("LyricsPlus", order = 6) {
                                    fetchLyricsPlus(primaryTitle, fallbackArtist, durationSeconds)
                                }
                            } else null
                        }
                    ).awaitAll().filterNotNull()
                }
                candidates += wave2
                best = pickBest(songScript, candidates)
            }

            // Wave 3 (last resort): YouTube timed captions from this exact video, then lyrics.ovh
            if (best == null || best.sync < SyncKind.LINE) {
                val yt = if (!videoId.isNullOrBlank()) {
                    runProvider("YouTubeCaptions", order = 7, isLastResort = true) {
                        fetchYouTubeCaptions(trackUri)
                    }
                } else null
                if (yt != null) {
                    candidates += yt
                    best = pickBest(songScript, candidates)
                }
            }

            if (best == null) {
                val ovhArtists = buildList {
                    if (resolvedArtist.isNotBlank()) add(resolvedArtist)
                    saavnMeta?.primaryArtist?.takeIf { it.isNotBlank() && it !in this }?.let(::add)
                    artistCandidates.forEach { if (it.isNotBlank() && it !in this) add(it) }
                }
                val ovh = runProvider("lyrics.ovh", order = 8, isLastResort = true) {
                    fetchLyricsOvh(ovhArtists, titleCandidates)
                }
                if (ovh != null) {
                    candidates += ovh
                    best = pickBest(songScript, candidates)
                }
            }

            if (best == null) {
                val miss = LyricsResult.Empty
                memoryCache.put(key, miss, customTtlMs = 4 * 60 * 1000L)
                return@withPermit miss
            }

            storeAndReturn(context, key, best.result)
        }
    }

    private suspend fun runProvider(
        name: String,
        order: Int,
        isLastResort: Boolean = false,
        isChineseSource: Boolean = false,
        block: () -> Pair<LyricsResult, Boolean>?
    ): Candidate? {
        return try {
            val pair = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                withContext(Dispatchers.IO) { block() }
            } ?: return null
            val (result, isWordSynced) = pair
            if (!result.hasContent) return null
            val sampleText = if (result.timedLines.isNotEmpty()) {
                result.timedLines.joinToString("\n") { it.text }
            } else result.plainText
            val sync = when {
                isWordSynced && result.isSynced -> SyncKind.WORD
                result.isSynced && result.timedLines.isNotEmpty() -> SyncKind.LINE
                result.plainText.isNotBlank() -> SyncKind.PLAIN
                else -> SyncKind.NONE
            }
            if (sync == SyncKind.NONE) return null
            Candidate(
                providerName = name,
                result = result,
                sync = sync,
                script = dominantScript(sampleText),
                language = detectLatinLanguage(sampleText),
                order = order,
                isLastResort = isLastResort,
                isChineseSource = isChineseSource
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun isSettled(songScript: Script, best: Candidate?): Boolean {
        if (best == null || best.sync < SyncKind.LINE) return false
        val native = songScript != Script.LATIN && songScript != Script.UNKNOWN
        if (!native) return true
        return best.script == songScript ||
            (songScript == Script.DEVANAGARI && best.language == "hi-Latn") ||
            (songScript == Script.HAN && best.script == Script.KANA)
    }

    private fun pickBest(songScript: Script, candidates: List<Candidate>): Candidate? {
        if (candidates.isEmpty()) return null
        val chineseSong = songScript == Script.HAN
        val regular = candidates.filterNot { it.isLastResort }
        val pool = if (regular.isNotEmpty()) regular else candidates

        // Don't let Han-script Chinese-provider lyrics beat everything on non-Chinese songs
        val filteredPool = if (!chineseSong) {
            pool.filterNot { it.isChineseSource && it.script == Script.HAN }.ifEmpty { pool }
        } else pool

        val isNativeSong = songScript != Script.LATIN && songScript != Script.UNKNOWN
        return filteredPool.maxByOrNull { c ->
            var score = 0
            // 1) Script / language match dominates (Mochy weighting)
            val scriptMatch = when {
                !isNativeSong -> c.script == Script.LATIN || c.script == Script.UNKNOWN
                c.script == songScript -> true
                songScript == Script.DEVANAGARI && c.language == "hi-Latn" -> true
                songScript == Script.HAN && c.script == Script.KANA -> true
                else -> false
            }
            if (scriptMatch) score += SCRIPT_WEIGHT

            // 2) Timing tier: word > line > plain
            score += c.sync.rank * TIMED_WEIGHT

            // 3) Mochy prefers LyricsPlus / BetterLyrics for Hindi & Bollywood tracks
            if (songScript == Script.DEVANAGARI && (c.providerName == "LyricsPlus" || c.providerName == "BetterLyrics")) {
                score += HINDI_BONUS
            } else if (c.language == "hi-Latn" && (c.providerName == "LyricsPlus" || c.providerName == "BetterLyrics")) {
                score += HINDI_BONUS / 2
            }

            // 4) Word-sync feature boost & provider order tie-break
            if (c.sync == SyncKind.WORD) score += FEATURE_WEIGHT * 3
            score += (100 - c.order * 10)
            score
        }
    }

    private data class SaavnMatch(val id: String, val primaryArtist: String, val hasLyrics: Boolean)

    // Resolves the true singer/composer & lyrics ID from JioSaavn (essential for Bollywood / label-uploaded tracks)
    private fun resolveJioSaavnMatch(title: String, durationSeconds: Long): SaavnMatch? {
        if (title.isBlank()) return null
        val url = "https://www.jiosaavn.com/api.php?__call=search.getResults&q=${enc(title)}&p=1&n=5&_format=json&_marker=0&api_version=4&ctx=web6dot0"
        val body = requestText(url) ?: return null
        val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return null
        if (results.length() == 0) return null

        val wanted = normalize(title)
        val best = (0 until results.length())
            .mapNotNull { results.optJSONObject(it) }
            .maxByOrNull { obj ->
                val t = normalize(obj.optString("title"))
                val hasL = obj.optJSONObject("more_info")?.optString("has_lyrics") == "true"
                val dur = obj.optJSONObject("more_info")?.optString("duration")?.toLongOrNull() ?: 0L
                var score = 0.0
                if (t == wanted) score += 5.0
                else if (wanted.length >= 3 && (t.contains(wanted) || wanted.contains(t))) score += 2.5
                if (hasL) score += 1.2
                if (durationSeconds > 0L && dur > 0L) {
                    val diff = abs(dur - durationSeconds)
                    score += when {
                        diff <= 6L -> 2.0
                        diff <= 20L -> 0.8
                        diff > 60L -> -1.5
                        else -> 0.0
                    }
                }
                score
            } ?: return null

        val id = best.optString("id")
        if (id.isBlank()) return null
        val subtitle = best.optString("subtitle")
        val primary = subtitle.substringBefore(" - ").substringBefore(",").trim()
        val hasLyrics = best.optJSONObject("more_info")?.optString("has_lyrics") == "true"
        return SaavnMatch(id = id, primaryArtist = primary, hasLyrics = hasLyrics)
    }

    // Resolves the true primary artist from iTunes Search API (global + Indian catalog)
    private fun resolveItunesArtist(title: String, durationSeconds: Long): String {
        if (title.isBlank()) return ""
        val url = "https://itunes.apple.com/search?term=${enc(title)}&entity=song&limit=5"
        val body = requestText(url) ?: return ""
        val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return ""
        if (results.length() == 0) return ""

        val wanted = normalize(title)
        val best = (0 until results.length())
            .mapNotNull { results.optJSONObject(it) }
            .maxByOrNull { obj ->
                val t = normalize(cleanTitle(obj.optString("trackName")))
                val durSec = obj.optLong("trackTimeMillis", 0L) / 1000L
                var score = 0.0
                if (t == wanted) score += 5.0
                else if (wanted.length >= 3 && (t.contains(wanted) || wanted.contains(t))) score += 2.5
                if (durationSeconds > 0L && durSec > 0L) {
                    val diff = abs(durSec - durationSeconds)
                    score += when {
                        diff <= 6L -> 2.5
                        diff <= 20L -> 1.0
                        diff > 60L -> -1.5
                        else -> 0.0
                    }
                }
                score
            } ?: return ""

        return best.optString("artistName")
            .substringBefore(",")
            .substringBefore(" & ")
            .trim()
    }

    // ─── Provider 1: LyricsPlus / YouLyPlus (Apple/QQ/Deezer/lrc.red JSON) ────
    private fun fetchLyricsPlus(title: String, artist: String, durationSeconds: Long): Pair<LyricsResult, Boolean>? {
        if (title.isBlank() || artist.isBlank()) return null
        val url = buildString {
            append("https://lyricsplus.binimum.org/v2/lyrics/get?title=")
            append(enc(title))
            append("&artist=").append(enc(artist))
            if (durationSeconds > 0L) append("&duration=").append(durationSeconds)
        }
        val body = requestText(url) ?: return null
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val arr = root.optJSONArray("lyrics") ?: return null
        if (arr.length() == 0) return null

        val type = root.optString("type").lowercase(Locale.ROOT)
        val isWord = type == "word"
        val sourceRaw = root.optJSONObject("metadata")?.optString("source").orEmpty()
            .ifBlank { "LyricsPlus" }

        val rawLines = buildList<TimedLyric> {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val timeMs = obj.optLong("time", 0L).coerceAtLeast(0L)
                val durationMs = obj.optLong("duration", 0L).coerceAtLeast(0L)
                val text = obj.optString("text")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (text.isBlank()) continue
                val syllabusArr = obj.optJSONArray("syllabus")
                val words: List<TimedWord> = if (syllabusArr != null && syllabusArr.length() > 0) {
                    buildList<TimedWord> {
                        for (j in 0 until syllabusArr.length()) {
                            val wObj = syllabusArr.optJSONObject(j) ?: continue
                            val wStart = wObj.optLong("time", timeMs).coerceAtLeast(0L)
                            val wDur = wObj.optLong("duration", 0L).coerceAtLeast(0L)
                            val wText = wObj.optString("text")
                            if (wText.isNotEmpty()) {
                                add(TimedWord(wStart, if (wDur > 0L) wStart + wDur else wStart, wText))
                            }
                        }
                    }
                } else {
                    emptyList()
                }
                val endMs = when {
                    durationMs > 0L -> timeMs + durationMs
                    words.isNotEmpty() -> words.last().endMs.coerceAtLeast(timeMs)
                    else -> 0L
                }
                add(TimedLyric(timeMs, text, words = words, endTimeMs = endMs))
            }
        }
        if (rawLines.isEmpty()) return null

        val hasRealTiming = (type == "word" || type == "line") ||
            rawLines.count { it.timeMs > 0L } >= 2
        if (!hasRealTiming) {
            return LyricsResult(
                timedLines = emptyList(),
                plainText = rawLines.joinToString("\n") { it.text },
                sourceLabel = "$sourceRaw · Plain",
                statusMessage = "Lyrics · $sourceRaw",
                isSynced = false
            ) to false
        }

        val sorted = rawLines.sortedBy { it.timeMs }
        val label = if (isWord) "$sourceRaw · Word" else "$sourceRaw · Synced"
        return LyricsResult(
            timedLines = sorted,
            plainText = "",
            sourceLabel = label,
            statusMessage = "Synced lyrics · $sourceRaw",
            isSynced = true
        ) to isWord
    }

    // ─── Provider 1a: JioSaavn (massive Indian / Bollywood HTML lyrics) ──────
    private fun fetchJioSaavnLyrics(songId: String): Pair<LyricsResult, Boolean>? {
        if (songId.isBlank()) return null
        val url = "https://www.jiosaavn.com/api.php?__call=lyrics.getLyrics&lyrics_id=${enc(songId)}&ctx=web6dot0&api_version=4&_format=json&_marker=0"
        val body = requestText(url) ?: return null
        val raw = runCatching { JSONObject(body).optString("lyrics") }.getOrNull().orEmpty()
        if (raw.isBlank()) return null
        val plain = raw
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(htmlTagRegex, "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace(Regex("\n{3,}"), "\n\n")
            .lines()
            .joinToString("\n") { it.trim() }
            .trim()
        if (plain.length < 24) return null
        return LyricsResult(
            timedLines = emptyList(),
            plainText = plain,
            sourceLabel = "JioSaavn · Lyrics",
            statusMessage = "Lyrics · JioSaavn",
            isSynced = false
        ) to false
    }

    // ─── Provider 1b: NetEase Cloud Music (broad global + Indian catalog) ─────
    private fun fetchNetEase(title: String, artist: String, durationSeconds: Long): Pair<LyricsResult, Boolean>? {
        if (title.isBlank()) return null
        val keyword = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        val searchUrl = "https://music.163.com/api/cloudsearch/pc?s=${enc(keyword)}&type=1&limit=5"
        val searchBody = requestText(searchUrl, referer = "https://music.163.com/") ?: return null
        val songs = runCatching {
            JSONObject(searchBody).optJSONObject("result")?.optJSONArray("songs")
        }.getOrNull() ?: return null
        if (songs.length() == 0) return null

        val wantedTitle = normalize(title)
        val targetMs = if (durationSeconds > 0L) durationSeconds * 1000L else 0L
        val bestSong = (0 until songs.length())
            .mapNotNull { songs.optJSONObject(it) }
            .maxByOrNull { song ->
                val sName = normalize(song.optString("name"))
                val dt = song.optLong("dt", 0L)
                var score = 0.0
                if (sName == wantedTitle) score += 4.0
                else if (wantedTitle.length >= 3 && (sName.contains(wantedTitle) || wantedTitle.contains(sName))) score += 2.5
                if (targetMs > 0L && dt > 0L) {
                    val diffSec = abs(dt - targetMs) / 1000.0
                    score += when {
                        diffSec <= 4.0 -> 2.5
                        diffSec <= 12.0 -> 1.2
                        diffSec <= 30.0 -> 0.0
                        else -> -2.0
                    }
                }
                score
            } ?: return null

        val songId = bestSong.optLong("id", 0L)
        if (songId <= 0L) return null
        val lyricUrl = "https://music.163.com/api/song/lyric?id=$songId&lv=1&tv=-1"
        val lyricBody = requestText(lyricUrl, referer = "https://music.163.com/") ?: return null
        val lrcRaw = runCatching {
            JSONObject(lyricBody).optJSONObject("lrc")?.optString("lyric")
        }.getOrNull().orEmpty()
        if (lrcRaw.isBlank()) return null

        val parsed = LyricParser.parseSyncedLyrics(lrcRaw)
            .filterNot { netEaseCreditRegex.containsMatchIn(it.text.trim()) }
        if (parsed.size < 4) return null
        return LyricsResult(
            timedLines = parsed,
            plainText = "",
            sourceLabel = "NetEase · Synced",
            statusMessage = "Synced lyrics · NetEase",
            isSynced = true
        ) to false
    }

    // ─── Provider 2: BetterLyrics (TTML word-level / LRC) ────────────────────
    private fun fetchBetterLyrics(title: String, artist: String, durationSeconds: Long): Pair<LyricsResult, Boolean>? {
        if (title.isBlank()) return null
        val url = buildString {
            append("https://lyrics-api.boidu.dev/getLyrics?s=")
            append(enc(title))
            if (artist.isNotBlank()) append("&a=").append(enc(artist))
            if (durationSeconds > 0L) append("&d=").append(durationSeconds)
        }
        val body = requestText(url) ?: return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val ttml = cleanJsonText(json, "ttml")
        if (ttml != null) {
            val parsed = parseTtml(ttml)
            if (parsed.isNotEmpty()) {
                val isWord = ttml.contains("<span", ignoreCase = true) && ttml.contains("begin=", ignoreCase = true)
                return LyricsResult(
                    timedLines = parsed,
                    plainText = "",
                    sourceLabel = if (isWord) "BetterLyrics · Synced" else "BetterLyrics",
                    statusMessage = "Synced lyrics · BetterLyrics",
                    isSynced = true
                ) to isWord
            }
        }
        val lrc = cleanJsonText(json, "lyrics") ?: cleanJsonText(json, "syncedLyrics") ?: return null
        val parsed = LyricParser.parseSyncedLyrics(lrc.replace(enhancedWordTagRegex, ""))
        return if (parsed.isNotEmpty()) {
            LyricsResult(
                timedLines = parsed,
                plainText = "",
                sourceLabel = "BetterLyrics · Synced",
                statusMessage = "Synced lyrics · BetterLyrics",
                isSynced = true
            ) to enhancedWordTagRegex.containsMatchIn(lrc)
        } else null
    }

    private fun parseTtml(ttml: String): List<TimedLyric> {
        val out = mutableListOf<TimedLyric>()
        for (match in ttmlLineRegex.findAll(ttml)) {
            val timeMs = parseTtmlTimeMs(match.groupValues[1]) ?: continue
            val pEndMs = parseTtmlTimeMs(match.groupValues[2]) ?: 0L
            val innerHtml = match.groupValues[3]
            val words: List<TimedWord> = buildList<TimedWord> {
                for (span in ttmlSpanRegex.findAll(innerHtml)) {
                    val ws = parseTtmlTimeMs(span.groupValues[1]) ?: continue
                    val we = parseTtmlTimeMs(span.groupValues[2]) ?: ws
                    val wt = span.groupValues[3]
                        .replace(htmlTagRegex, "")
                        .replace("&amp;", "&")
                        .replace("&apos;", "'")
                        .replace("&quot;", "\"")
                        .replace("&#39;", "'")
                    if (wt.isNotBlank()) add(TimedWord(ws, maxOf(we, ws), wt))
                }
            }
            val text = innerHtml
                .replace(htmlTagRegex, " ")
                .replace("&amp;", "&")
                .replace("&apos;", "'")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (text.isNotBlank()) {
                val endMs = if (pEndMs > timeMs) pEndMs else words.lastOrNull()?.endMs ?: 0L
                out += TimedLyric(timeMs, text, words = words, endTimeMs = endMs)
            }
        }
        return out.sortedBy { it.timeMs }
    }

    private fun parseTtmlTimeMs(raw: String): Long? {
        val clean = raw.trim()
        if (clean.isBlank()) return null
        if (clean.endsWith("ms")) {
            return clean.removeSuffix("ms").toDoubleOrNull()?.toLong()
        }
        if (clean.endsWith("s")) {
            return (clean.removeSuffix("s").toDoubleOrNull() ?: return null).times(1000.0).toLong()
        }
        val parts = clean.split(":")
        return when (parts.size) {
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val s = parts[1].toDoubleOrNull() ?: return null
                m * 60_000L + (s * 1000.0).toLong()
            }
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val s = parts[2].toDoubleOrNull() ?: return null
                h * 3_600_000L + m * 60_000L + (s * 1000.0).toLong()
            }
            else -> clean.toDoubleOrNull()?.times(1000.0)?.toLong()
        }
    }

    // ─── Provider 3: LRCLIB (exact + fuzzy duration-scored search) ───────────
    private fun fetchLrcLib(
        titleCandidates: List<String>,
        artistCandidates: List<String>,
        rawTitle: String,
        durationSeconds: Long
    ): Pair<LyricsResult, Boolean>? {
        val lrclibBase = "https://lrclib.net/api"

        for (cTitle in titleCandidates.take(2)) {
            for (cArtist in artistCandidates.take(2)) {
                if (durationSeconds > 0L) {
                    val url = "$lrclibBase/get?track_name=${enc(cTitle)}&artist_name=${enc(cArtist)}&duration=$durationSeconds"
                    val body = requestText(url)
                    if (body != null) {
                        val parsed = runCatching { fromLrcLibRecord(JSONObject(body)) }.getOrNull()
                        if (parsed != null && parsed.isSynced) {
                            return parsed to false
                        }
                    }
                }
            }
        }

        var bestPlain: LyricsResult? = null
        val queries = linkedSetOf(
            listOf(titleCandidates.firstOrNull().orEmpty(), artistCandidates.firstOrNull().orEmpty())
                .filter { it.isNotBlank() }.joinToString(" "),
            titleCandidates.firstOrNull().orEmpty(),
            rawTitle.trim()
        ).filter { it.isNotBlank() }

        val wantedTitles = titleCandidates.map(::normalize).filter { it.isNotBlank() }
        val wantedArtists = artistCandidates.map(::normalize).filter { it.isNotBlank() }

        for (q in queries.take(3)) {
            val body = requestText("$lrclibBase/search?q=${enc(q)}") ?: continue
            val records = runCatching { JSONArray(body) }.getOrNull() ?: continue
            val scored = (0 until records.length())
                .mapNotNull { records.optJSONObject(it) }
                .mapNotNull { record ->
                    val rTitle = normalize(record.optString("trackName", record.optString("name")))
                    val rArtist = normalize(record.optString("artistName"))
                    val hasSynced = cleanJsonText(record, "syncedLyrics") != null
                    val hasPlain = cleanJsonText(record, "plainLyrics") != null
                    if (!hasSynced && !hasPlain) return@mapNotNull null

                    val exactTitle = wantedTitles.any { it == rTitle }
                    val containsTitle = wantedTitles.any { w -> w.length >= 3 && (rTitle.contains(w) || w.contains(rTitle)) }
                    val overlap = wantedTitles.maxOfOrNull { w ->
                        val wt = w.split(" ").filter { it.length > 1 }.toSet()
                        val rt = rTitle.split(" ").toSet()
                        if (wt.isEmpty()) 0.0 else wt.intersect(rt).size.toDouble() / wt.size.toDouble()
                    } ?: 0.0

                    if (!exactTitle && !containsTitle && overlap < 0.5) return@mapNotNull null

                    val artistScore = when {
                        wantedArtists.isEmpty() -> 0.5
                        wantedArtists.any { it == rArtist } -> 2.0
                        wantedArtists.any { w -> w.length >= 3 && (rArtist.contains(w) || w.contains(rArtist)) } -> 1.4
                        wantedArtists.any { w -> w.split(" ").any { tok -> tok.length > 2 && rArtist.contains(tok) } } -> 0.8
                        else -> -0.6
                    }

                    val rDuration = record.optDouble("duration", -1.0)
                    val durationDiff = if (durationSeconds > 0L && rDuration > 0.0) abs(rDuration - durationSeconds) else -1.0
                    val durationScore = when {
                        durationDiff < 0.0 -> 0.0
                        durationDiff <= 3.0 -> 2.0
                        durationDiff <= 8.0 -> 1.2
                        durationDiff <= 20.0 -> 0.4
                        durationDiff <= 45.0 -> -0.8
                        else -> -2.2
                    }

                    val total = (if (exactTitle) 3.5 else if (containsTitle) 2.5 else overlap * 2.0) +
                        artistScore + durationScore + (if (hasSynced) 1.6 else 0.0)
                    record to total
                }
                .sortedByDescending { it.second }

            val top = scored.firstOrNull()
            if (top != null && top.second >= 2.2) {
                val candidate = fromLrcLibRecord(top.first)
                if (candidate != null) {
                    if (candidate.isSynced) return candidate to false
                    if (bestPlain == null) bestPlain = candidate
                }
            }
        }

        for (cTitle in titleCandidates.take(2)) {
            for (cArtist in artistCandidates.take(1)) {
                val body = requestText("$lrclibBase/get?track_name=${enc(cTitle)}&artist_name=${enc(cArtist)}") ?: continue
                val parsed = runCatching { fromLrcLibRecord(JSONObject(body)) }.getOrNull()
                if (parsed != null) {
                    if (parsed.isSynced) return parsed to false
                    if (bestPlain == null) bestPlain = parsed
                }
            }
        }

        return bestPlain?.let { it to false }
    }

    // ─── Provider 4: Kugou LRC (secondary fallback) ──────────────────────────
    private fun fetchKugou(title: String, artist: String, durationSeconds: Long): Pair<LyricsResult, Boolean>? {
        if (title.isBlank()) return null
        val keyword = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        val durMs = if (durationSeconds > 0L) durationSeconds * 1000L else 0L
        val searchUrl = "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=${enc(keyword)}" +
            if (durMs > 0L) "&duration=$durMs" else ""
        val searchBody = requestText(searchUrl) ?: return null
        val candidates = runCatching { JSONObject(searchBody).optJSONArray("candidates") }.getOrNull() ?: return null
        if (candidates.length() == 0) return null

        val best = (0 until candidates.length())
            .mapNotNull { candidates.optJSONObject(it) }
            .minByOrNull { obj ->
                val d = obj.optLong("duration", 0L)
                if (durMs > 0L && d > 0L) abs(d - durMs) else 0L
            } ?: return null

        val id = best.optString("id")
        val accessKey = best.optString("accesskey")
        if (id.isBlank() || accessKey.isBlank()) return null
        val dlUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=${enc(id)}&accesskey=${enc(accessKey)}&fmt=lrc&charset=utf8"
        val dlBody = requestText(dlUrl) ?: return null
        val contentB64 = runCatching { JSONObject(dlBody).optString("content") }.getOrNull().orEmpty()
        if (contentB64.isBlank()) return null
        val lrc = runCatching { String(Base64.decode(contentB64, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull().orEmpty()
        val parsed = LyricParser.parseSyncedLyrics(lrc)
        return if (parsed.isNotEmpty()) {
            LyricsResult(
                timedLines = parsed,
                plainText = "",
                sourceLabel = "Kugou · Synced",
                statusMessage = "Synced lyrics · Kugou",
                isSynced = true
            ) to false
        } else null
    }

    private fun storeAndReturn(context: Context, key: String, result: LyricsResult): LyricsResult {
        if (result.cacheable) {
            memoryCache.put(key, result)
            persistToDisk(context, key, result)
        }
        return result
    }

    private fun fromLrcLibRecord(json: JSONObject): LyricsResult? {
        val syncedRaw = cleanJsonText(json, "syncedLyrics")
        if (syncedRaw != null) {
            val parsed = LyricParser.parseSyncedLyrics(syncedRaw)
            if (parsed.isNotEmpty()) {
                return LyricsResult(
                    timedLines = parsed,
                    plainText = "",
                    sourceLabel = "LRCLIB · Synced",
                    statusMessage = "Synced lyrics · LRCLIB",
                    isSynced = true
                )
            }
        }
        val plainRaw = cleanJsonText(json, "plainLyrics")
        if (plainRaw != null) {
            return LyricsResult(
                timedLines = emptyList(),
                plainText = plainRaw.replace("\r\n", "\n").trim(),
                sourceLabel = "LRCLIB · Plain",
                statusMessage = "Lyrics · LRCLIB",
                isSynced = false
            )
        }
        return null
    }

    private fun fetchYouTubeCaptions(trackUri: String): Pair<LyricsResult, Boolean>? {
        val videoId = extractYouTubeVideoId(trackUri) ?: return null
        val html = requestText("https://www.youtube.com/watch?v=$videoId") ?: return null
        val match = Regex("\"captionTracks\":(\\[.*?\\])(?:,\"audioTracks\"|,\"translationLanguages\"|})", RegexOption.DOT_MATCHES_ALL)
            .find(html) ?: return null
        val tracks = runCatching { JSONArray(match.groupValues[1]) }.getOrNull() ?: return null
        if (tracks.length() == 0) return null

        val preferredLang = Locale.getDefault().language.lowercase(Locale.ROOT)
        val bestTrack = (0 until tracks.length())
            .mapNotNull { tracks.optJSONObject(it) }
            .maxByOrNull { obj ->
                val lang = obj.optString("languageCode").lowercase(Locale.ROOT)
                val kind = obj.optString("kind").lowercase(Locale.ROOT)
                var score = 0
                if (lang.startsWith(preferredLang)) score += 3
                if (lang.startsWith("en")) score += 4
                if (lang.startsWith("hi")) score += 3
                if (kind != "asr") score += 4
                score
            } ?: return null

        val baseUrl = bestTrack.optString("baseUrl").replace("\\u0026", "&").replace("&amp;", "&")
        if (!baseUrl.startsWith("https://")) return null

        val jsonUrl = if (baseUrl.contains("fmt=")) {
            baseUrl.replace(Regex("fmt=[^&]+"), "fmt=json3")
        } else {
            "$baseUrl&fmt=json3"
        }
        val body = requestText(jsonUrl) ?: return null
        val events = runCatching { JSONObject(body).optJSONArray("events") }.getOrNull() ?: return null
        val lines = buildList<TimedLyric> {
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val startMs = ev.optLong("tStartMs", -1L)
                if (startMs < 0L) continue
                val segs = ev.optJSONArray("segs") ?: continue
                val line = buildString {
                    for (j in 0 until segs.length()) {
                        append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
                    }
                }
                    .replace('\n', ' ')
                    .replace("♪", "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (line.isBlank() || noiseCaptionRegex.matches(line)) continue
                if (lastOrNull()?.text.equals(line, ignoreCase = true)) continue
                add(TimedLyric(startMs, line))
            }
        }
        if (lines.size < 4) return null
        return LyricsResult(
            timedLines = lines,
            plainText = "",
            sourceLabel = "YouTube · Captions",
            statusMessage = "Synced captions · YouTube",
            isSynced = true
        ) to false
    }

    private fun fetchLyricsOvh(artists: List<String>, titles: List<String>): Pair<LyricsResult, Boolean>? {
        fun encPath(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        for (a in artists.take(2)) {
            for (t in titles.take(2)) {
                if (a.isBlank() || t.isBlank()) continue
                val body = requestText("https://api.lyrics.ovh/v1/${encPath(a)}/${encPath(t)}") ?: continue
                val text = runCatching { JSONObject(body).optString("lyrics") }.getOrNull()
                    ?.replace("\r\n", "\n")
                    ?.trim()
                if (!text.isNullOrBlank()) {
                    return LyricsResult(
                        timedLines = emptyList(),
                        plainText = text,
                        sourceLabel = "lyrics.ovh · Plain",
                        statusMessage = "Lyrics · lyrics.ovh",
                        isSynced = false
                    ) to false
                }
            }
        }
        return null
    }

    private fun dominantScript(text: String): Script {
        val counts = IntArray(Script.entries.size)
        for (ch in text) {
            val code = ch.code
            when {
                code in 0x0900..0x097F -> counts[Script.DEVANAGARI.ordinal]++
                code in 0x0A00..0x0A7F -> counts[Script.GURMUKHI.ordinal]++
                code in 0x3040..0x30FF -> counts[Script.KANA.ordinal]++
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF -> counts[Script.HANGUL.ordinal]++
                code in 0x4E00..0x9FFF -> counts[Script.HAN.ordinal]++
                code in 0x0400..0x04FF -> counts[Script.CYRILLIC.ordinal]++
                code in 0x0600..0x06FF -> counts[Script.ARABIC.ordinal]++
                ch.isLetter() && code < 0x0250 -> counts[Script.LATIN.ordinal]++
            }
        }
        val best = counts.indices.maxByOrNull { counts[it] } ?: return Script.UNKNOWN
        return if (counts[best] == 0) Script.UNKNOWN else Script.entries[best]
    }

    private fun detectLatinLanguage(text: String): String? {
        if (dominantScript(text) != Script.LATIN) return null
        val tokens = normalize(text).split(" ").filter { it.length >= 2 }
        if (tokens.isEmpty()) return null
        val hiHits = tokens.count { it in hindiRomanTokens }
        return if (hiHits >= 3) "hi-Latn" else null
    }

    private fun requestText(url: String, referer: String? = null): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 7_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Auralis/0.3.4")
                setRequestProperty("Accept", "*/*")
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
            }
            if (connection.responseCode !in 200..299) null
            else connection.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun persistToDisk(context: Context, key: String, result: LyricsResult) {
        if (!result.hasContent || !result.cacheable) return
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            val root = runCatching {
                JSONObject(prefs.getString(KEY_CACHE_MAP, "{}") ?: "{}")
            }.getOrDefault(JSONObject())

            val linesArr = JSONArray()
            result.timedLines.forEach { line ->
                val obj = JSONObject()
                    .put("t", line.timeMs)
                    .put("s", line.text)
                if (line.endTimeMs > 0L) obj.put("e", line.endTimeMs)
                if (line.words.isNotEmpty()) {
                    val wArr = JSONArray()
                    line.words.forEach { w ->
                        wArr.put(JSONObject().put("b", w.startMs).put("e", w.endMs).put("w", w.text))
                    }
                    obj.put("w", wArr)
                }
                linesArr.put(obj)
            }
            val entry = JSONObject()
                .put("timed", linesArr)
                .put("plain", result.plainText)
                .put("source", result.sourceLabel)
                .put("status", result.statusMessage)
                .put("synced", result.isSynced)
                .put("ts", System.currentTimeMillis())

            root.put(key, entry)
            if (root.length() > MAX_DISK_ENTRIES) {
                val keys = buildList<Pair<String, Long>> {
                    val it = root.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        add(k to (root.optJSONObject(k)?.optLong("ts", 0L) ?: 0L))
                    }
                }.sortedBy { it.second }
                keys.take(root.length() - MAX_DISK_ENTRIES).forEach { root.remove(it.first) }
            }
            prefs.edit().putString(KEY_CACHE_MAP, root.toString()).apply()
        }
    }

    private fun readFromDisk(context: Context, key: String): LyricsResult? = runCatching {
        val prefs = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
        val root = JSONObject(prefs.getString(KEY_CACHE_MAP, "{}") ?: "{}")
        val entry = root.optJSONObject(key) ?: return null
        val arr = entry.optJSONArray("timed") ?: JSONArray()
        val timed = buildList<TimedLyric> {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("s")
                if (text.isBlank()) continue
                val wArr = obj.optJSONArray("w")
                val words: List<TimedWord> = if (wArr != null && wArr.length() > 0) {
                    buildList<TimedWord> {
                        for (j in 0 until wArr.length()) {
                            val wObj = wArr.optJSONObject(j) ?: continue
                            val wt = wObj.optString("w")
                            if (wt.isNotEmpty()) {
                                add(TimedWord(wObj.optLong("b", 0L), wObj.optLong("e", 0L), wt))
                            }
                        }
                    }
                } else {
                    emptyList()
                }
                add(TimedLyric(obj.optLong("t", 0L), text, words = words, endTimeMs = obj.optLong("e", 0L)))
            }
        }
        val plain = entry.optString("plain")
        if (timed.isEmpty() && plain.isBlank()) return null
        LyricsResult(
            timedLines = timed,
            plainText = plain,
            sourceLabel = entry.optString("source", "Cached"),
            statusMessage = entry.optString("status", "Cached lyrics"),
            isSynced = entry.optBoolean("synced", timed.isNotEmpty())
        )
    }.getOrNull()

    private fun cleanJsonText(json: JSONObject, key: String): String? =
        json.optString(key).takeIf { it.isNotBlank() && it != "null" && it != "undefined" }

    private fun cleanTitle(raw: String): String = raw
        .replace(Regex("(?i)\\s*\\((?:from|official|lyrics?|audio|video|visualizer|hd|4k|8k|remaster(?:ed)?|live|slowed|reverb|sped up|feat\\.?|ft\\.?|music video|full song)[^)]*\\)"), "")
        .replace(Regex("(?i)\\s*\\[(?:official|lyrics?|audio|video|visualizer|hd|4k|8k|remaster(?:ed)?|live|full song|music video|lyric video)[^]]*]"), "")
        .replace(Regex("(?i)\\s*[-–—|]\\s*(?:official\\s+)?(?:music\\s+)?(?:video|lyrics?|audio|visualizer|full\\s+(?:song|video)|hd|4k|8k).*$"), "")
        .replace(Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|prod\\.?)\\s+.*$"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun cleanArtist(raw: String): String = raw
        .substringBefore(" • ")
        .substringBefore(" | ")
        .replace(Regex("(?i)\\s*-\\s*topic$"), "")
        .replace(Regex("(?i)\\s*vevo$"), "")
        .replace(Regex("(?i)\\s*official$"), "")
        .replace(Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|with)\\s+.*$"), "")
        .trim()

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun extractYouTubeVideoId(trackUri: String): String? {
        val raw = when {
            trackUri.startsWith("youtube:") -> trackUri.removePrefix("youtube:")
            trackUri.startsWith("online:0:") -> trackUri.removePrefix("online:0:")
            else -> trackUri
        }
        val patterns = listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("/embed/([A-Za-z0-9_-]{11})")
        )
        for (p in patterns) {
            p.find(raw)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }
}
