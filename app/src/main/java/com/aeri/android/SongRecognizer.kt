package com.aeri.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class SongExternalLink(
    val label: String,
    val url: String,
    val service: String,
    val isDirect: Boolean = true
)

data class RecognizedSong(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val year: String = "",
    val genre: String = "",
    val label: String = "",
    val coverUrl: String = "",
    val isrc: String = "",
    val explicit: Boolean = false,
    val shazamUrl: String = "",
    val appleMusicUrl: String = "",
    val youtubeUrl: String = "",
    val youtubeMusicUrl: String = "",
    val spotifyUrl: String = "",
    val jioSaavnUrl: String = "",
    val directAppleMusic: Boolean = false,
    val directYouTube: Boolean = false,
    val directYouTubeMusic: Boolean = false,
    val directSpotify: Boolean = false,
    val matchedAtMs: Long = System.currentTimeMillis()
) {
    val searchQuery: String
        get() = listOf(title.trim(), artist.trim()).filter { it.isNotBlank() }.joinToString(" ")

    fun allLinks(): List<SongExternalLink> = buildList<SongExternalLink> {
        if (shazamUrl.isNotBlank()) {
            add(SongExternalLink("Shazam", shazamUrl, "shazam", isDirect = true))
        }
        val ytUrl = youtubeUrl.ifBlank {
            "https://www.youtube.com/results?search_query=${encodeQuery(searchQuery)}"
        }
        add(SongExternalLink("YouTube", ytUrl, "youtube", isDirect = directYouTube))

        val ytmUrl = youtubeMusicUrl.ifBlank {
            "https://music.youtube.com/search?q=${encodeQuery(searchQuery)}"
        }
        add(SongExternalLink("YT Music", ytmUrl, "ytmusic", isDirect = directYouTubeMusic))

        val spUrl = spotifyUrl.ifBlank {
            "https://open.spotify.com/search/${encodePath(searchQuery)}"
        }
        add(SongExternalLink("Spotify", spUrl, "spotify", isDirect = directSpotify))

        val amUrl = appleMusicUrl.ifBlank {
            "https://music.apple.com/search?term=${encodeQuery(searchQuery)}"
        }
        add(SongExternalLink("Apple Music", amUrl, "apple", isDirect = directAppleMusic))

        val jsUrl = jioSaavnUrl.ifBlank {
            "https://www.jiosaavn.com/search/song/${encodePath(searchQuery)}"
        }
        add(SongExternalLink("JioSaavn", jsUrl, "jiosaavn", isDirect = false))
    }

    fun shareText(): String = buildString {
        append(title)
        if (artist.isNotBlank()) append(" — ").append(artist)
        if (album.isNotBlank()) append(" (").append(album).append(")")
        val primaryUrl = shazamUrl
            .ifBlank { youtubeMusicUrl }
            .ifBlank { youtubeUrl }
            .ifBlank { spotifyUrl }
            .ifBlank { appleMusicUrl }
        if (primaryUrl.isNotBlank()) {
            append("\n").append(primaryUrl)
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("year", year)
        put("genre", genre)
        put("label", label)
        put("coverUrl", coverUrl)
        put("isrc", isrc)
        put("explicit", explicit)
        put("shazamUrl", shazamUrl)
        put("appleMusicUrl", appleMusicUrl)
        put("youtubeUrl", youtubeUrl)
        put("youtubeMusicUrl", youtubeMusicUrl)
        put("spotifyUrl", spotifyUrl)
        put("jioSaavnUrl", jioSaavnUrl)
        put("directAppleMusic", directAppleMusic)
        put("directYouTube", directYouTube)
        put("directYouTubeMusic", directYouTubeMusic)
        put("directSpotify", directSpotify)
        put("matchedAtMs", matchedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): RecognizedSong? {
            val title = obj.optString("title").trim()
            if (title.isBlank()) return null
            val artist = obj.optString("artist").trim()
            return RecognizedSong(
                id = obj.optString("id").ifBlank { "${title.lowercase(Locale.ROOT)}|${artist.lowercase(Locale.ROOT)}" },
                title = title,
                artist = artist,
                album = obj.optString("album"),
                year = obj.optString("year"),
                genre = obj.optString("genre"),
                label = obj.optString("label"),
                coverUrl = obj.optString("coverUrl"),
                isrc = obj.optString("isrc"),
                explicit = obj.optBoolean("explicit", false),
                shazamUrl = obj.optString("shazamUrl"),
                appleMusicUrl = obj.optString("appleMusicUrl"),
                youtubeUrl = obj.optString("youtubeUrl"),
                youtubeMusicUrl = obj.optString("youtubeMusicUrl"),
                spotifyUrl = obj.optString("spotifyUrl"),
                jioSaavnUrl = obj.optString("jioSaavnUrl"),
                directAppleMusic = obj.optBoolean("directAppleMusic", false),
                directYouTube = obj.optBoolean("directYouTube", false),
                directYouTubeMusic = obj.optBoolean("directYouTubeMusic", false),
                directSpotify = obj.optBoolean("directSpotify", false),
                matchedAtMs = obj.optLong("matchedAtMs", System.currentTimeMillis())
            )
        }
    }
}

enum class RecognitionErrorKind {
    NoInternet,
    NoMicrophone,
    PermissionDenied,
    AudioInitFailed,
    AudioReadFailed,
    RateLimited,
    NetworkTimeout,
    ServerError,
    InvalidResponse,
    Unknown
}

sealed class SongRecognitionState {
    data object Idle : SongRecognitionState()
    data class Listening(
        val elapsedMs: Long,
        val maxMs: Long,
        val attempt: Int,
        val level: Float,
        val statusText: String
    ) : SongRecognitionState()
    data class Matching(
        val elapsedMs: Long,
        val maxMs: Long,
        val attempt: Int,
        val level: Float
    ) : SongRecognitionState()
    data class Found(val song: RecognizedSong) : SongRecognitionState()
    data class NoMatch(val tooQuiet: Boolean, val peakCount: Int) : SongRecognitionState()
    data class Error(
        val kind: RecognitionErrorKind,
        val message: String,
        val detail: String = ""
    ) : SongRecognitionState()
}

private class RecognizerFailure(
    val kind: RecognitionErrorKind,
    override val message: String,
    val detail: String = "",
    cause: Throwable? = null
) : Exception(message, cause)

object RecognitionHistoryStore {
    private const val PREFS_NAME = "auralis_song_recognition"
    private const val KEY_HISTORY = "history_json"
    private const val KEY_MIC_REQUESTED_ONCE = "mic_permission_requested_once"
    private const val MAX_ITEMS = 20

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasRequestedMicOnce(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MIC_REQUESTED_ONCE, false)

    fun markMicRequestedOnce(context: Context) {
        prefs(context).edit().putBoolean(KEY_MIC_REQUESTED_ONCE, true).apply()
    }

    fun load(context: Context): List<RecognizedSong> {
        val raw = prefs(context).getString(KEY_HISTORY, null).orEmpty()
        if (raw.isBlank()) return emptyList<RecognizedSong>()
        return runCatching {
            val arr = JSONArray(raw)
            buildList<RecognizedSong> {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val item = RecognizedSong.fromJson(obj) ?: continue
                    add(item)
                }
            }
        }.getOrDefault(emptyList<RecognizedSong>())
    }

    fun saveMatch(context: Context, song: RecognizedSong): List<RecognizedSong> {
        val current = load(context)
        val dedupKey = songKey(song)
        val updated = buildList<RecognizedSong> {
            add(song)
            for (item in current) {
                if (songKey(item) != dedupKey) add(item)
                if (size >= MAX_ITEMS) break
            }
        }
        persist(context, updated)
        return updated
    }

    fun remove(context: Context, songId: String): List<RecognizedSong> {
        val updated = load(context).filterNot { it.id == songId }
        persist(context, updated)
        return updated
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }

    private fun persist(context: Context, list: List<RecognizedSong>) {
        val arr = JSONArray()
        list.take(MAX_ITEMS).forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    private fun songKey(song: RecognizedSong): String =
        "${song.title.trim().lowercase(Locale.ROOT)}|${song.artist.trim().lowercase(Locale.ROOT)}"
}

object SongRecognizer {
    private const val SHAZAM_BASE_URL = "https://amp.shazam.com/discovery/v5"
    private const val SHAZAM_USER_AGENT = "Dalvik/2.1.0 (Linux; U; Android 14)"
    private const val SONGLINK_ENDPOINT = "https://api.song.link/v1-alpha.1/links"

    private const val MAX_LISTEN_MS = 12_000L
    private const val MIN_REQUEST_GAP_MS = 2_600L
    private const val CONNECT_TIMEOUT_MS = 7_000
    private const val READ_TIMEOUT_MS = 9_000
    private const val MIN_RMS_THRESHOLD = 0.008 // ~ -42 dBFS; below this is usually room silence

    private val CHECKPOINT_SECONDS = intArrayOf(4, 7, 11)
    private val SAMPLE_RATE_CANDIDATES = intArrayOf(16_000, 44_100, 48_000)

    @Volatile
    private var lastRequestAtMs: Long = 0L

    fun hasMicrophoneHardware(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)

    fun hasRecordAudioPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun hasInternetConnection(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }

    private suspend fun emitState(
        onState: (SongRecognitionState) -> Unit,
        next: SongRecognitionState
    ): SongRecognitionState = withContext(Dispatchers.Main.immediate) {
        onState(next)
        next
    }

    /**
     * Records live microphone audio, builds progressive Shazam fingerprints (~4s, ~7s, ~11s),
     * and returns the final recognized state via [onState]. Always releases the microphone
     * safely on completion, error, or coroutine cancellation.
     */
    suspend fun listenAndRecognize(
        context: Context,
        onState: (SongRecognitionState) -> Unit
    ): SongRecognitionState = withContext(Dispatchers.IO) {
        if (!hasMicrophoneHardware(context)) {
            return@withContext emitState(
                onState,
                SongRecognitionState.Error(
                    kind = RecognitionErrorKind.NoMicrophone,
                    message = "No microphone detected",
                    detail = "This device doesn't report an available microphone."
                )
            )
        }
        if (!hasRecordAudioPermission(context)) {
            return@withContext emitState(
                onState,
                SongRecognitionState.Error(
                    kind = RecognitionErrorKind.PermissionDenied,
                    message = "Microphone access is required",
                    detail = "Allow microphone permission to listen to nearby music."
                )
            )
        }
        if (!hasInternetConnection(context)) {
            return@withContext emitState(
                onState,
                SongRecognitionState.Error(
                    kind = RecognitionErrorKind.NoInternet,
                    message = "No internet connection",
                    detail = "Connect to Wi-Fi or mobile data and try again."
                )
            )
        }

        val session = createAudioRecorder()
            ?: return@withContext emitState(
                onState,
                SongRecognitionState.Error(
                    kind = RecognitionErrorKind.AudioInitFailed,
                    message = "Couldn't open microphone",
                    detail = "Another app or phone call may be using the microphone. Close it and retry."
                )
            )

        val recorder = session.recorder
        val sampleRate = session.sampleRate
        val readChunk = ShortArray((sampleRate / 20).coerceAtLeast(512)) // ~50ms chunks
        val maxSamples = (sampleRate * (MAX_LISTEN_MS / 1000L)).toInt()
        val captured = ShortArray(maxSamples)
        var capturedCount = 0

        var maxRms = 0.0
        var smoothLevel = 0f
        var lastLevelEmitMs = 0L
        var lastPeakCount = 0
        var nextCheckpointIndex = 0
        var consecutiveReadErrors = 0
        var attemptNumber = 0
        val startMs = SystemClock.elapsedRealtime()

        try {
            try {
                recorder.startRecording()
            } catch (e: SecurityException) {
                return@withContext emitState(
                    onState,
                    SongRecognitionState.Error(
                        kind = RecognitionErrorKind.PermissionDenied,
                        message = "Microphone access was revoked",
                        detail = "Re-enable microphone permission in App Settings."
                    )
                )
            } catch (e: IllegalStateException) {
                return@withContext emitState(
                    onState,
                    SongRecognitionState.Error(
                        kind = RecognitionErrorKind.AudioInitFailed,
                        message = "Couldn't start recording",
                        detail = e.message ?: "The microphone is busy right now."
                    )
                )
            }

            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return@withContext emitState(
                    onState,
                    SongRecognitionState.Error(
                        kind = RecognitionErrorKind.AudioInitFailed,
                        message = "Microphone is busy",
                        detail = "Another app may be recording audio. Pause it and try again."
                    )
                )
            }

            emitState(
                onState,
                SongRecognitionState.Listening(
                    elapsedMs = 0L,
                    maxMs = MAX_LISTEN_MS,
                    attempt = 0,
                    level = 0f,
                    statusText = "Listening for music…"
                )
            )

            while (capturedCount < maxSamples) {
                currentCoroutineContext().ensureActive()
                if (SystemClock.elapsedRealtime() - startMs >= MAX_LISTEN_MS + 1_500L) {
                    break
                }

                val read = recorder.read(readChunk, 0, min(readChunk.size, maxSamples - capturedCount))
                if (read < 0) {
                    consecutiveReadErrors++
                    if (consecutiveReadErrors >= 6) {
                        return@withContext emitState(
                            onState,
                            SongRecognitionState.Error(
                                kind = RecognitionErrorKind.AudioReadFailed,
                                message = "Audio capture failed",
                                detail = audioReadErrorLabel(read)
                            )
                        )
                    }
                    continue
                }
                if (read == 0) continue
                consecutiveReadErrors = 0

                System.arraycopy(readChunk, 0, captured, capturedCount, read)
                capturedCount += read

                val rms = computeRms(readChunk, read)
                if (rms > maxRms) maxRms = rms
                val normalizedLevel = rmsToUiLevel(rms)
                smoothLevel = smoothLevel * 0.58f + normalizedLevel * 0.42f

                val nowMs = SystemClock.elapsedRealtime()
                val elapsedMs = (nowMs - startMs).coerceIn(0L, MAX_LISTEN_MS)
                val capturedSeconds = capturedCount.toFloat() / sampleRate

                if (nowMs - lastLevelEmitMs >= 55L) {
                    lastLevelEmitMs = nowMs
                    val prompt = when {
                        elapsedMs > 2_200L && maxRms < MIN_RMS_THRESHOLD -> "Move closer to the speaker…"
                        attemptNumber > 0 -> "Still listening closely…"
                        else -> "Listening for music…"
                    }
                    emitState(
                        onState,
                        SongRecognitionState.Listening(
                            elapsedMs = elapsedMs,
                            maxMs = MAX_LISTEN_MS,
                            attempt = attemptNumber,
                            level = smoothLevel,
                            statusText = prompt
                        )
                    )
                }

                val checkpointTarget = CHECKPOINT_SECONDS.getOrNull(nextCheckpointIndex)
                if (checkpointTarget != null && capturedSeconds >= checkpointTarget) {
                    nextCheckpointIndex++
                    attemptNumber++

                    // Skip network hit if the room is virtually silent so we don't spam Shazam
                    if (maxRms < MIN_RMS_THRESHOLD * 0.7) {
                        continue
                    }

                    emitState(
                        onState,
                        SongRecognitionState.Matching(
                            elapsedMs = elapsedMs,
                            maxMs = MAX_LISTEN_MS,
                            attempt = attemptNumber,
                            level = smoothLevel
                        )
                    )

                    val snapshot = captured.copyOf(capturedCount)
                    val pcm16k = resamplePcmTo16kHz(snapshot, sampleRate)
                    val signature = ShazamSignature.of(pcm16k)
                    lastPeakCount = signature.peaks

                    if (signature.peaks == 0) {
                        continue
                    }

                    val elapsedSinceLast = SystemClock.elapsedRealtime() - lastRequestAtMs
                    if (elapsedSinceLast < MIN_REQUEST_GAP_MS && nextCheckpointIndex < CHECKPOINT_SECONDS.size) {
                        continue
                    }

                    currentCoroutineContext().ensureActive()
                    val matched = queryShazam(signature)
                    if (matched != null) {
                        val enriched = runCatching { enrichWithSonglink(matched) }.getOrDefault(matched)
                        currentCoroutineContext().ensureActive()
                        return@withContext emitState(onState, SongRecognitionState.Found(enriched))
                    }
                }
            }

            // Final check if audio was captured right up to MAX_LISTEN_MS without hitting a final lookup
            if (maxRms < MIN_RMS_THRESHOLD) {
                return@withContext emitState(
                    onState,
                    SongRecognitionState.NoMatch(
                        tooQuiet = true,
                        peakCount = lastPeakCount
                    )
                )
            }

            if (attemptNumber == 0 && capturedCount >= sampleRate * 2) {
                currentCoroutineContext().ensureActive()
                emitState(
                    onState,
                    SongRecognitionState.Matching(
                        elapsedMs = MAX_LISTEN_MS,
                        maxMs = MAX_LISTEN_MS,
                        attempt = 1,
                        level = smoothLevel
                    )
                )
                val pcm16k = resamplePcmTo16kHz(captured.copyOf(capturedCount), sampleRate)
                val signature = ShazamSignature.of(pcm16k)
                lastPeakCount = signature.peaks
                if (signature.peaks > 0) {
                    val matched = queryShazam(signature)
                    if (matched != null) {
                        val enriched = runCatching { enrichWithSonglink(matched) }.getOrDefault(matched)
                        currentCoroutineContext().ensureActive()
                        return@withContext emitState(onState, SongRecognitionState.Found(enriched))
                    }
                }
            }

            emitState(
                onState,
                SongRecognitionState.NoMatch(
                    tooQuiet = lastPeakCount == 0,
                    peakCount = lastPeakCount
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: RecognizerFailure) {
            emitState(
                onState,
                SongRecognitionState.Error(
                    kind = e.kind,
                    message = e.message,
                    detail = e.detail
                )
            )
        } catch (e: SecurityException) {
            emitState(
                onState,
                SongRecognitionState.Error(
                    kind = RecognitionErrorKind.PermissionDenied,
                    message = "Microphone permission required",
                    detail = "Grant microphone access to recognize songs."
                )
            )
        } catch (e: Exception) {
            emitState(
                onState,
                SongRecognitionState.Error(
                    kind = RecognitionErrorKind.Unknown,
                    message = "Recognition failed",
                    detail = e.message?.take(140) ?: "Something unexpected went wrong."
                )
            )
        } finally {
            runCatching {
                if (recorder.state == AudioRecord.STATE_INITIALIZED &&
                    recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
                ) {
                    recorder.stop()
                }
            }
            runCatching { recorder.release() }
        }
    }

    private data class RecorderSession(val recorder: AudioRecord, val sampleRate: Int)

    @SuppressLint("MissingPermission")
    private fun createAudioRecorder(): RecorderSession? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
        for (source in sources) {
            for (rate in SAMPLE_RATE_CANDIDATES) {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE || minBuf <= 0) {
                    continue
                }
                val bufferSize = max(minBuf * 2, rate) // ~0.5s+ cushion against overruns
                val record = runCatching {
                    AudioRecord(
                        source,
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSize
                    )
                }.getOrNull() ?: continue
                if (record.state == AudioRecord.STATE_INITIALIZED) {
                    return RecorderSession(record, rate)
                }
                runCatching { record.release() }
            }
        }
        return null
    }

    private fun computeRms(samples: ShortArray, count: Int): Double {
        if (count <= 0) return 0.0
        var sumSq = 0.0
        for (i in 0 until count) {
            val normalized = samples[i] / 32768.0
            sumSq += normalized * normalized
        }
        return sqrt(sumSq / count)
    }

    private fun rmsToUiLevel(rms: Double): Float {
        if (rms <= 0.0005) return 0f
        val db = 20.0 * log10(rms) // ~ -66 dB to 0 dB
        return ((db + 52.0) / 42.0).toFloat().coerceIn(0f, 1f)
    }

    private fun audioReadErrorLabel(code: Int): String = when (code) {
        AudioRecord.ERROR_INVALID_OPERATION -> "Microphone wasn't ready to record."
        AudioRecord.ERROR_BAD_VALUE -> "Unsupported audio configuration on this device."
        AudioRecord.ERROR_DEAD_OBJECT -> "Audio service restarted. Please try again."
        else -> "Couldn't read microphone audio (code $code)."
    }

    private fun queryShazam(signature: ShazamSignature): RecognizedSong? {
        val locale = Locale.getDefault()
        val lang = locale.language.ifBlank { "en" }
        val country = locale.country.ifBlank { "US" }
        val timeZone = TimeZone.getDefault().id.ifBlank { "UTC" }
        val nowMs = System.currentTimeMillis()
        val requestUuid = UUID.randomUUID().toString().uppercase(Locale.ROOT)
        val deviceUuid = UUID.randomUUID().toString()

        val urlStr = "$SHAZAM_BASE_URL/$lang/$country/android/-/tag/$requestUuid/$deviceUuid" +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"

        val payload = JSONObject().apply {
            put(
                "signature",
                JSONObject().apply {
                    put("uri", signature.uri)
                    put("samplems", signature.sampleMillis)
                    put("timestamp", nowMs)
                }
            )
            put("timestamp", nowMs)
            put("timezone", timeZone)
        }.toString()

        val connection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", SHAZAM_USER_AGENT)
            setRequestProperty("Content-Language", "${lang}_$country")
        }

        return try {
            connection.outputStream.use { os ->
                os.write(payload.toByteArray(Charsets.UTF_8))
                os.flush()
            }
            val code = connection.responseCode
            when {
                code == HttpURLConnection.HTTP_NOT_FOUND -> null
                code == 429 -> throw RecognizerFailure(
                    kind = RecognitionErrorKind.RateLimited,
                    message = "Too many scans right now",
                    detail = "Wait a few seconds before trying again."
                )
                code !in 200..299 -> throw RecognizerFailure(
                    kind = RecognitionErrorKind.ServerError,
                    message = "Recognition service unavailable",
                    detail = "Server responded with HTTP $code."
                )
                else -> {
                    val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    parseShazamResponse(body)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RecognizerFailure) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw RecognizerFailure(
                kind = RecognitionErrorKind.NetworkTimeout,
                message = "Connection timed out",
                detail = "Your network took too long to respond. Try again.",
                cause = e
            )
        } catch (e: UnknownHostException) {
            throw RecognizerFailure(
                kind = RecognitionErrorKind.NoInternet,
                message = "Can't reach recognition server",
                detail = "Check your internet connection and try again.",
                cause = e
            )
        } catch (e: JSONException) {
            throw RecognizerFailure(
                kind = RecognitionErrorKind.InvalidResponse,
                message = "Couldn't read server response",
                detail = "Please try scanning again.",
                cause = e
            )
        } catch (e: IOException) {
            throw RecognizerFailure(
                kind = RecognitionErrorKind.ServerError,
                message = "Network error during lookup",
                detail = e.message?.take(120) ?: "Check your connection and retry.",
                cause = e
            )
        } finally {
            lastRequestAtMs = SystemClock.elapsedRealtime()
            connection.disconnect()
        }
    }

    private fun JSONObject.optCleanString(key: String): String {
        if (!has(key) || isNull(key)) return ""
        val value = optString(key, "").trim()
        return if (value.equals("null", ignoreCase = true)) "" else value
    }

    internal fun parseShazamResponse(rawJson: String): RecognizedSong? {
        val root = JSONObject(rawJson)
        val track = root.optJSONObject("track") ?: return null
        val title = track.optCleanString("title")
        if (title.isBlank()) return null

        val artist = track.optCleanString("subtitle")
        val images = track.optJSONObject("images")
        val coverUrl = (
            images?.optCleanString("coverarthq")?.takeIf { it.isNotBlank() }
                ?: images?.optCleanString("coverart")?.takeIf { it.isNotBlank() }
                ?: images?.optCleanString("background")?.takeIf { it.isNotBlank() }
            ).orEmpty()

        val sections = track.optJSONArray("sections")
        var album = ""
        var year = ""
        var label = ""
        if (sections != null) {
            for (i in 0 until sections.length()) {
                val sec = sections.optJSONObject(i) ?: continue
                if (!sec.optCleanString("type").equals("SONG", ignoreCase = true)) continue
                val meta = sec.optJSONArray("metadata") ?: continue
                for (j in 0 until meta.length()) {
                    val m = meta.optJSONObject(j) ?: continue
                    val key = m.optCleanString("title").lowercase(Locale.ROOT)
                    val value = m.optCleanString("text")
                    if (value.isBlank()) continue
                    when (key) {
                        "album" -> if (album.isBlank()) album = value
                        "released" -> if (year.isBlank()) year = value
                        "label" -> if (label.isBlank()) label = value
                    }
                }
            }
        }

        val genresObj = track.optJSONObject("genres")
        val genre = genresObj?.optCleanString("primary").orEmpty()
        val isrc = track.optCleanString("isrc")
        val shareObj = track.optJSONObject("share")
        val shazamUrl = (
            shareObj?.optCleanString("href")?.takeIf { it.isNotBlank() }
                ?: track.optCleanString("url").takeIf { it.isNotBlank() }
            ).orEmpty()

        val hub = track.optJSONObject("hub")
        val explicit = hub?.optBoolean("explicit", false) == true

        var appleMusicUrl = ""
        var youtubeUrl = ""
        var youtubeMusicUrl = ""
        var spotifyUrl = ""
        var directApple = false
        var directYouTube = false
        var directYtm = false
        var directSpotify = false

        val options = hub?.optJSONArray("options")
        if (options != null) {
            for (i in 0 until options.length()) {
                val opt = options.optJSONObject(i) ?: continue
                val actions = opt.optJSONArray("actions") ?: continue
                for (j in 0 until actions.length()) {
                    val act = actions.optJSONObject(j) ?: continue
                    val uri = act.optCleanString("uri")
                    if (uri.startsWith("https://music.apple.com", ignoreCase = true)) {
                        appleMusicUrl = uri
                        directApple = true
                        break
                    }
                }
            }
        }

        val providers = hub?.optJSONArray("providers")
        if (providers != null) {
            for (i in 0 until providers.length()) {
                val p = providers.optJSONObject(i) ?: continue
                val pType = p.optCleanString("type").uppercase(Locale.ROOT)
                val actions = p.optJSONArray("actions") ?: continue
                for (j in 0 until actions.length()) {
                    val uri = actions.optJSONObject(j)?.optCleanString("uri").orEmpty()
                    if (uri.isBlank()) continue
                    val httpUri = toSafeHttpUrl(uri)
                    when (pType) {
                        "YOUTUBE" -> {
                            if (youtubeUrl.isBlank() && httpUri.isNotBlank()) {
                                youtubeUrl = httpUri
                                directYouTube = !httpUri.contains("/results")
                            }
                        }
                        "YOUTUBEMUSIC" -> {
                            if (youtubeMusicUrl.isBlank() && httpUri.isNotBlank()) {
                                youtubeMusicUrl = httpUri
                                directYtm = !httpUri.contains("/search")
                            }
                        }
                        "SPOTIFY" -> {
                            if (spotifyUrl.isBlank() && httpUri.isNotBlank()) {
                                spotifyUrl = httpUri
                                directSpotify = !httpUri.contains("/search")
                            }
                        }
                    }
                }
            }
        }

        val key = track.optCleanString("key")
        val id = if (key.isNotBlank()) "shazam:$key" else "${title.lowercase(Locale.ROOT)}|${artist.lowercase(Locale.ROOT)}|${System.currentTimeMillis()}"

        return RecognizedSong(
            id = id,
            title = title,
            artist = artist,
            album = album,
            year = year,
            genre = genre,
            label = label,
            coverUrl = coverUrl,
            isrc = isrc,
            explicit = explicit,
            shazamUrl = shazamUrl,
            appleMusicUrl = appleMusicUrl,
            youtubeUrl = youtubeUrl,
            youtubeMusicUrl = youtubeMusicUrl,
            spotifyUrl = spotifyUrl,
            directAppleMusic = directApple,
            directYouTube = directYouTube,
            directYouTubeMusic = directYtm,
            directSpotify = directSpotify,
            matchedAtMs = System.currentTimeMillis()
        )
    }

    /**
     * Best-effort Odesli/Songlink enrichment to turn search links into exact direct track links
     * across YouTube, YouTube Music, Spotify, and Apple Music. Never fails the recognition.
     */
    private fun enrichWithSonglink(song: RecognizedSong): RecognizedSong {
        val seedUrl = song.appleMusicUrl.ifBlank { song.shazamUrl }
        if (seedUrl.isBlank() || !seedUrl.startsWith("https://")) return song
        val apiUrl = "$SONGLINK_ENDPOINT?url=${encodeQuery(seedUrl)}&userCountry=${Locale.getDefault().country.ifBlank { "US" }}"
        val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3_500
            readTimeout = 4_500
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Auralis/0.4.1")
        }
        return try {
            if (conn.responseCode !in 200..299) return song
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val links = JSONObject(body).optJSONObject("linksByPlatform") ?: return song
            val yt = links.optJSONObject("youtube")?.optString("url").orEmpty().trim()
            val ytm = links.optJSONObject("youtubeMusic")?.optString("url").orEmpty().trim()
            val sp = links.optJSONObject("spotify")?.optString("url").orEmpty().trim()
            val am = links.optJSONObject("appleMusic")?.optString("url").orEmpty().trim()
            song.copy(
                youtubeUrl = yt.takeIf { it.startsWith("https://") } ?: song.youtubeUrl,
                directYouTube = yt.startsWith("https://") || song.directYouTube,
                youtubeMusicUrl = ytm.takeIf { it.startsWith("https://") } ?: song.youtubeMusicUrl,
                directYouTubeMusic = ytm.startsWith("https://") || song.directYouTubeMusic,
                spotifyUrl = sp.takeIf { it.startsWith("https://") } ?: song.spotifyUrl,
                directSpotify = sp.startsWith("https://") || song.directSpotify,
                appleMusicUrl = am.takeIf { it.startsWith("https://") } ?: song.appleMusicUrl,
                directAppleMusic = am.startsWith("https://") || song.directAppleMusic
            )
        } catch (_: Exception) {
            song
        } finally {
            conn.disconnect()
        }
    }

    private fun toSafeHttpUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            return trimmed
        }
        if (trimmed.startsWith("spotify:search:", ignoreCase = true)) {
            val q = trimmed.removePrefix("spotify:search:").replace(':', ' ').trim()
            return if (q.isNotBlank()) "https://open.spotify.com/search/${encodePath(q)}" else ""
        }
        if (trimmed.startsWith("spotify:track:", ignoreCase = true)) {
            val id = trimmed.removePrefix("spotify:track:").trim()
            return if (id.isNotBlank()) "https://open.spotify.com/track/$id" else ""
        }
        return ""
    }
}

private fun encodeQuery(value: String): String =
    runCatching { URLEncoder.encode(value.trim(), "UTF-8") }.getOrDefault("")

private fun encodePath(value: String): String =
    encodeQuery(value).replace("+", "%20")
