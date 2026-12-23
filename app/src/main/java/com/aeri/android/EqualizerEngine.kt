package com.aeri.android

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import kotlin.math.roundToInt

private const val EQ_PREFS = "aeri_player"
private const val KEY_EQ_ENABLED = "eq_enabled"
private const val KEY_EQ_PRESET = "eq_preset"
private const val KEY_EQ_BANDS = "eq_bands_mb"
private const val KEY_EQ_BASS = "eq_bass_strength"
private const val KEY_EQ_VIRTUALIZER = "eq_virtualizer_strength"

data class EqBand(
    val index: Int,
    val centerFreqHz: Int,
    val levelMb: Int
)

data class EqPreset(
    val name: String,
    val normalizedLevels: List<Float>, // 5 values mapped across -1f..1f
    val bassStrength: Int = 0,          // 0..1000
    val virtualizerStrength: Int = 0    // 0..1000
)

val defaultEqPresets: List<EqPreset> = listOf(
    EqPreset("Flat", listOf(0f, 0f, 0f, 0f, 0f), 0, 0),
    EqPreset("Bass Boost", listOf(0.75f, 0.45f, 0.0f, 0.05f, 0.1f), 650, 200),
    EqPreset("Vocal", listOf(-0.2f, -0.05f, 0.45f, 0.55f, 0.25f), 100, 150),
    EqPreset("Pop", listOf(0.25f, 0.45f, 0.15f, 0.3f, 0.4f), 300, 250),
    EqPreset("Rock", listOf(0.5f, 0.2f, -0.15f, 0.35f, 0.55f), 400, 200),
    EqPreset("Electronic", listOf(0.65f, 0.3f, -0.1f, 0.3f, 0.6f), 550, 450),
    EqPreset("Jazz", listOf(0.3f, 0.1f, -0.1f, 0.25f, 0.35f), 200, 300),
    EqPreset("Classical", listOf(0.25f, 0.1f, 0.05f, 0.25f, 0.45f), 100, 350)
)

data class EqualizerState(
    val available: Boolean = true,
    val enabled: Boolean = false,
    val presetName: String = "Flat",
    val minLevelMb: Int = -1500,
    val maxLevelMb: Int = 1500,
    val bands: List<EqBand> = listOf(
        EqBand(0, 60, 0),
        EqBand(1, 230, 0),
        EqBand(2, 910, 0),
        EqBand(3, 3600, 0),
        EqBand(4, 14000, 0)
    ),
    val bassStrength: Int = 0,        // 0..1000
    val virtualizerStrength: Int = 0, // 0..1000
    val errorMessage: String = ""
)

/**
 * Singleton audio effect controller attaching Android's real Equalizer, BassBoost,
 * and Virtualizer to ExoPlayer's active audio session ID.
 * Persists user tuning in SharedPreferences and degrades gracefully on devices
 * where audiofx hardware effects are unavailable.
 */
object EqualizerEngine {
    private val _state = MutableStateFlow(EqualizerState())
    val state: StateFlow<EqualizerState> = _state.asStateFlow()

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var currentSessionId: Int = 0
    private var prefsLoaded = false
    private var appContext: Context? = null

    fun ensureLoaded(context: Context) {
        appContext = context.applicationContext
        if (prefsLoaded) return
        prefsLoaded = true
        val prefs = context.applicationContext.getSharedPreferences(EQ_PREFS, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_EQ_ENABLED, false)
        val presetName = prefs.getString(KEY_EQ_PRESET, "Flat") ?: "Flat"
        val bass = prefs.getInt(KEY_EQ_BASS, 0).coerceIn(0, 1000)
        val virt = prefs.getInt(KEY_EQ_VIRTUALIZER, 0).coerceIn(0, 1000)
        val savedBands = runCatching {
            val raw = prefs.getString(KEY_EQ_BANDS, "[]") ?: "[]"
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.optInt(it, 0) }
        }.getOrDefault(emptyList())

        val initialBands = _state.value.bands.mapIndexed { idx, band ->
            band.copy(levelMb = savedBands.getOrElse(idx) { 0 }.coerceIn(-1500, 1500))
        }
        _state.value = _state.value.copy(
            enabled = enabled,
            presetName = presetName,
            bands = initialBands,
            bassStrength = bass,
            virtualizerStrength = virt
        )
    }

    @Synchronized
    fun attachToSession(context: Context, audioSessionId: Int) {
        ensureLoaded(context)
        if (audioSessionId <= 0 || audioSessionId == currentSessionId) return
        releaseEffects()
        currentSessionId = audioSessionId

        val current = _state.value
        val eq = runCatching { Equalizer(0, audioSessionId) }.getOrNull()
        if (eq == null) {
            _state.value = current.copy(
                available = false,
                errorMessage = "System equalizer is unavailable on this device."
            )
            return
        }

        val minMb = eq.bandLevelRange.getOrNull(0)?.toInt() ?: -1500
        val maxMb = eq.bandLevelRange.getOrNull(1)?.toInt() ?: 1500
        val bandCount = eq.numberOfBands.toInt().coerceAtLeast(1)

        val prefs = context.applicationContext.getSharedPreferences(EQ_PREFS, Context.MODE_PRIVATE)
        val savedLevels = runCatching {
            val arr = JSONArray(prefs.getString(KEY_EQ_BANDS, "[]") ?: "[]")
            (0 until arr.length()).map { arr.optInt(it, 0) }
        }.getOrDefault(emptyList())

        val hardwareBands = (0 until bandCount).map { idx ->
            val centerHz = (eq.getCenterFreq(idx.toShort()) / 1000).coerceAtLeast(20)
            val fallback = current.bands.getOrNull(idx)?.levelMb ?: 0
            val levelMb = savedLevels.getOrElse(idx) { fallback }.coerceIn(minMb, maxMb)
            runCatching { eq.setBandLevel(idx.toShort(), levelMb.toShort()) }
            EqBand(index = idx, centerFreqHz = centerHz, levelMb = levelMb)
        }

        val bass = runCatching {
            BassBoost(0, audioSessionId).apply {
                if (strengthSupported) setStrength(current.bassStrength.toShort())
                enabled = current.enabled
            }
        }.getOrNull()

        val virt = runCatching {
            Virtualizer(0, audioSessionId).apply {
                if (strengthSupported) setStrength(current.virtualizerStrength.toShort())
                enabled = current.enabled
            }
        }.getOrNull()

        runCatching { eq.enabled = current.enabled }

        equalizer = eq
        bassBoost = bass
        virtualizer = virt

        _state.value = current.copy(
            available = true,
            minLevelMb = minMb,
            maxLevelMb = maxMb,
            bands = hardwareBands,
            errorMessage = ""
        )
    }

    fun setEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(enabled = enabled)
        runCatching { equalizer?.enabled = enabled }
        runCatching { bassBoost?.enabled = enabled }
        runCatching { virtualizer?.enabled = enabled }
        persist()
    }

    fun setBandLevel(bandIndex: Int, levelMb: Int) {
        val current = _state.value
        val clamped = levelMb.coerceIn(current.minLevelMb, current.maxLevelMb)
        val updatedBands = current.bands.map { band ->
            if (band.index == bandIndex) band.copy(levelMb = clamped) else band
        }
        _state.value = current.copy(bands = updatedBands, presetName = "Custom")
        runCatching { equalizer?.setBandLevel(bandIndex.toShort(), clamped.toShort()) }
        persist()
    }

    fun setBassStrength(strength: Int) {
        val clamped = strength.coerceIn(0, 1000)
        _state.value = _state.value.copy(bassStrength = clamped, presetName = "Custom")
        runCatching {
            bassBoost?.takeIf { it.strengthSupported }?.setStrength(clamped.toShort())
        }
        persist()
    }

    fun setVirtualizerStrength(strength: Int) {
        val clamped = strength.coerceIn(0, 1000)
        _state.value = _state.value.copy(virtualizerStrength = clamped, presetName = "Custom")
        runCatching {
            virtualizer?.takeIf { it.strengthSupported }?.setStrength(clamped.toShort())
        }
        persist()
    }

    fun applyPreset(preset: EqPreset) {
        val current = _state.value
        val updatedBands = current.bands.mapIndexed { idx, band ->
            val normIdx = if (current.bands.size <= 1) 0f
            else idx.toFloat() / (current.bands.size - 1) * (preset.normalizedLevels.lastIndex)
            val lo = normIdx.toInt().coerceIn(0, preset.normalizedLevels.lastIndex)
            val hi = (lo + 1).coerceIn(0, preset.normalizedLevels.lastIndex)
            val frac = normIdx - lo
            val normalized = preset.normalizedLevels[lo] * (1f - frac) + preset.normalizedLevels[hi] * frac
            val levelMb = if (normalized >= 0f) {
                (normalized * current.maxLevelMb).roundToInt()
            } else {
                (-normalized * current.minLevelMb).roundToInt()
            }.coerceIn(current.minLevelMb, current.maxLevelMb)
            runCatching { equalizer?.setBandLevel(band.index.toShort(), levelMb.toShort()) }
            band.copy(levelMb = levelMb)
        }
        runCatching {
            bassBoost?.takeIf { it.strengthSupported }?.setStrength(preset.bassStrength.toShort())
        }
        runCatching {
            virtualizer?.takeIf { it.strengthSupported }?.setStrength(preset.virtualizerStrength.toShort())
        }
        _state.value = current.copy(
            enabled = true,
            presetName = preset.name,
            bands = updatedBands,
            bassStrength = preset.bassStrength,
            virtualizerStrength = preset.virtualizerStrength
        )
        runCatching { equalizer?.enabled = true }
        runCatching { bassBoost?.enabled = true }
        runCatching { virtualizer?.enabled = true }
        persist()
    }

    fun reset() {
        applyPreset(defaultEqPresets.first())
    }

    private fun persist() {
        val ctx = appContext ?: return
        val current = _state.value
        val bandsJson = JSONArray()
        current.bands.forEach { bandsJson.put(it.levelMb) }
        ctx.getSharedPreferences(EQ_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_EQ_ENABLED, current.enabled)
            .putString(KEY_EQ_PRESET, current.presetName)
            .putString(KEY_EQ_BANDS, bandsJson.toString())
            .putInt(KEY_EQ_BASS, current.bassStrength)
            .putInt(KEY_EQ_VIRTUALIZER, current.virtualizerStrength)
            .apply()
    }

    @Synchronized
    fun releaseEffects() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        currentSessionId = 0
    }
}
