/*
 * Shazam-compatible acoustic signature generator for Auralis.
 *
 * Adapted from song-recognizer (GPL-3.0, https://github.com/knighthat/song-recognizer),
 * Metrolist's ShazamSignatureGenerator (GPL-3.0, https://github.com/MetrolistGroup/Metrolist),
 * and SongRec (GPL-3.0, https://github.com/marin-m/SongRec).
 */

package com.aeri.android

import android.util.Base64
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

internal const val SHAZAM_SIGNATURE_RATE = 16_000

/**
 * Binary acoustic fingerprint accepted by Shazam's discovery endpoint.
 */
internal class ShazamSignature(
    val uri: String,
    val sampleMillis: Long,
    val peaks: Int
) {
    companion object {
        fun of(pcm16kMono: ShortArray): ShazamSignature {
            val generator = ShazamFingerprintGenerator()
            generator.process(pcm16kMono)
            val encoded = Base64.encodeToString(generator.encode(), Base64.NO_WRAP)
            return ShazamSignature(
                uri = "data:audio/vnd.shazam.sig;base64,$encoded",
                sampleMillis = pcm16kMono.size * 1000L / SHAZAM_SIGNATURE_RATE,
                peaks = generator.totalPeaks
            )
        }
    }
}

private const val FFT_SIZE = 2048
private const val FFT_BINS = FFT_SIZE / 2 + 1
private const val STEP = 128
private const val RING_SIZE = 256
private const val MAX_PEAKS = 255
private const val MAX_SECONDS = 12
private const val MIN_PEAK = 1.0 / 64.0

private val HANNING_WINDOW = DoubleArray(FFT_SIZE) {
    0.5 * (1.0 - cos(2.0 * PI * (it + 1) / (FFT_SIZE + 1)))
}
private val TIME_SPREAD = intArrayOf(-1, -3, -6)
private val NEIGHBOR_BINS = intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)
private val NEIGHBOR_SPECTRA = intArrayOf(
    -53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249
)

private class FingerprintPeak(val pass: Int, val magnitude: Int, val bin: Int)

private class ShazamFingerprintGenerator {
    private val samples = IntArray(FFT_SIZE)
    private var samplesPos = 0
    private var numSamples = 0

    private val real = DoubleArray(FFT_SIZE)
    private val imaginary = DoubleArray(FFT_SIZE)
    private val spectra = Array(RING_SIZE) { DoubleArray(FFT_BINS) }
    private var spectraPos = 0
    private val spread = Array(RING_SIZE) { DoubleArray(FFT_BINS) }
    private var spreadPos = 0
    private var spreadWritten = 0

    private val bands = Array(4) { mutableListOf<FingerprintPeak>() }
    var totalPeaks: Int = 0
        private set

    fun process(pcm: ShortArray) {
        var offset = 0
        while (offset + STEP <= pcm.size) {
            if (numSamples >= MAX_SECONDS * SHAZAM_SIGNATURE_RATE && totalPeaks >= MAX_PEAKS) break
            for (i in offset until offset + STEP) {
                samples[samplesPos] = pcm[i].toInt()
                samplesPos = (samplesPos + 1) % FFT_SIZE
            }
            numSamples += STEP
            computeSpectrum()
            spreadAndFindPeaks()
            offset += STEP
        }
    }

    private fun computeSpectrum() {
        for (i in 0 until FFT_SIZE) {
            real[i] = samples[(samplesPos + i) % FFT_SIZE] * HANNING_WINDOW[i]
        }
        imaginary.fill(0.0)
        radix2Fft(real, imaginary)
        val out = spectra[spectraPos]
        for (i in 0 until FFT_BINS) {
            out[i] = max((real[i] * real[i] + imaginary[i] * imaginary[i]) / (1 shl 17), 1e-10)
        }
        spectraPos = (spectraPos + 1) % RING_SIZE
    }

    private fun spreadAndFindPeaks() {
        val current = spread[spreadPos]
        spectra[ring(spectraPos - 1)].copyInto(current)
        for (bin in 0 until FFT_BINS - 2) {
            current[bin] = maxOf(current[bin], current[bin + 1], current[bin + 2])
        }
        for (bin in 0 until FFT_BINS) {
            var highest = current[bin]
            for (offset in TIME_SPREAD) {
                val earlier = spread[ring(spreadPos + offset)]
                if (earlier[bin] > highest) highest = earlier[bin]
                earlier[bin] = highest
            }
        }
        spreadPos = (spreadPos + 1) % RING_SIZE
        spreadWritten++
        if (spreadWritten < 47) return

        val spectrum = spectra[ring(spectraPos - 46)]
        val spreadSpectrum = spread[ring(spreadPos - 49)]
        for (bin in 10 until FFT_BINS - 8) {
            val value = spectrum[bin]
            if (value < MIN_PEAK || value < spreadSpectrum[bin]) continue
            var highest = 0.0
            for (offset in NEIGHBOR_BINS) {
                highest = max(highest, spreadSpectrum[bin + offset])
            }
            if (value <= highest) continue
            for (offset in NEIGHBOR_SPECTRA) {
                highest = max(highest, spread[ring(spreadPos + offset)][bin - 1])
            }
            if (value <= highest) continue

            val mag = scaleMagnitude(value)
            val before = scaleMagnitude(spectrum[bin - 1])
            val after = scaleMagnitude(spectrum[bin + 1])
            val denom = mag * 2.0 - before - after
            val shift = if (denom == 0.0) 0.0 else (after - before) * 32.0 / denom
            val corrected = bin * 64.0 + shift
            val hertz = corrected * (SHAZAM_SIGNATURE_RATE / 2.0 / 1024.0 / 64.0)
            val band = when {
                hertz < 250.0 -> continue
                hertz < 520.0 -> 0
                hertz < 1450.0 -> 1
                hertz < 3500.0 -> 2
                hertz <= 5500.0 -> 3
                else -> continue
            }
            val safePass = (spreadWritten - 46).coerceAtLeast(0)
            val safeMag = mag.toInt().coerceIn(0, 0xFFFF)
            val safeBin = corrected.toInt().coerceIn(0, 0xFFFF)
            bands[band].add(FingerprintPeak(safePass, safeMag, safeBin))
            totalPeaks++
        }
    }

    fun encode(): ByteArray {
        val contents = LittleEndianBuffer()
        bands.forEachIndexed { band, peaks ->
            if (peaks.isEmpty()) return@forEachIndexed
            val data = LittleEndianBuffer()
            var previous = 0
            for (peak in peaks) {
                if (peak.pass - previous >= 255) {
                    data.writeByte(0xFF)
                    data.writeIntLe(peak.pass)
                    previous = peak.pass
                }
                data.writeByte(peak.pass - previous)
                data.writeShortLe(peak.magnitude)
                data.writeShortLe(peak.bin)
                previous = peak.pass
            }
            val size = data.size
            contents.writeIntLe(0x60030040 + band)
            contents.writeIntLe(size)
            contents.write(data)
            repeat((4 - size % 4) % 4) { contents.writeByte(0) }
        }

        val contentSize = contents.size
        val out = LittleEndianBuffer()
        out.writeIntLe(0xCAFE2580.toInt())
        out.writeIntLe(0) // CRC-32 filled in below
        out.writeIntLe(contentSize + 8)
        out.writeIntLe(0x94119C00.toInt())
        repeat(3) { out.writeIntLe(0) }
        out.writeIntLe(3 shl 27) // 16 kHz sample rate id
        repeat(2) { out.writeIntLe(0) }
        out.writeIntLe(numSamples + (SHAZAM_SIGNATURE_RATE * 0.24).toInt())
        out.writeIntLe((15 shl 19) + 0x40000)
        out.writeIntLe(0x40000000)
        out.writeIntLe(contentSize + 8)
        out.write(contents)

        val bytes = out.toByteArray()
        val crc = computeCrc32(bytes, 8, bytes.size - 8)
        for (i in 0 until 4) {
            bytes[4 + i] = (crc ushr (8 * i)).toByte()
        }
        return bytes
    }

    private fun ring(index: Int): Int = ((index % RING_SIZE) + RING_SIZE) % RING_SIZE

    private fun scaleMagnitude(value: Double): Double = ln(max(MIN_PEAK, value)) * 1477.3 + 6144.0
}

private val CRC32_TABLE = IntArray(256) { n ->
    var c = n
    repeat(8) {
        c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1
    }
    c
}

private fun computeCrc32(bytes: ByteArray, offset: Int, length: Int): Int {
    var crc = -1
    for (i in offset until offset + length) {
        crc = CRC32_TABLE[(crc xor bytes[i].toInt()) and 0xFF] xor (crc ushr 8)
    }
    return crc.inv()
}

private fun radix2Fft(real: DoubleArray, imaginary: DoubleArray) {
    val n = real.size
    var j = 0
    for (i in 1 until n) {
        var bit = n ushr 1
        while (j and bit != 0) {
            j = j xor bit
            bit = bit ushr 1
        }
        j = j xor bit
        if (i < j) {
            val tr = real[i]
            real[i] = real[j]
            real[j] = tr
            val ti = imaginary[i]
            imaginary[i] = imaginary[j]
            imaginary[j] = ti
        }
    }
    var length = 2
    while (length <= n) {
        val half = length / 2
        val angle = -PI / half
        val stepReal = cos(angle)
        val stepImag = sin(angle)
        var start = 0
        while (start < n) {
            var wReal = 1.0
            var wImag = 0.0
            for (k in 0 until half) {
                val u = start + k
                val v = u + half
                val oddReal = real[v] * wReal - imaginary[v] * wImag
                val oddImag = real[v] * wImag + imaginary[v] * wReal
                real[v] = real[u] - oddReal
                imaginary[v] = imaginary[u] - oddImag
                real[u] += oddReal
                imaginary[u] += oddImag
                val nextReal = wReal * stepReal - wImag * stepImag
                wImag = wReal * stepImag + wImag * stepReal
                wReal = nextReal
            }
            start += length
        }
        length *= 2
    }
}

/**
 * Resamples mono PCM16 audio to 16 kHz via linear interpolation.
 */
internal fun resamplePcmTo16kHz(pcm: ShortArray, fromRate: Int): ShortArray {
    if (fromRate == SHAZAM_SIGNATURE_RATE || pcm.isEmpty()) return pcm
    val ratio = fromRate.toDouble() / SHAZAM_SIGNATURE_RATE
    val outSize = (pcm.size / ratio).toInt().coerceAtLeast(1)
    return ShortArray(outSize) { i ->
        val source = i * ratio
        val base = source.toInt().coerceAtMost(pcm.lastIndex)
        val next = (base + 1).coerceAtMost(pcm.lastIndex)
        val fraction = source - base
        (pcm[base] + (pcm[next] - pcm[base]) * fraction).toInt().toShort()
    }
}

private class LittleEndianBuffer {
    private var bytes = ByteArray(1024)
    var size: Int = 0
        private set

    fun writeByte(value: Int) {
        if (size == bytes.size) bytes = bytes.copyOf(size * 2)
        bytes[size++] = value.toByte()
    }

    fun writeShortLe(value: Int) {
        writeByte(value)
        writeByte(value ushr 8)
    }

    fun writeIntLe(value: Int) {
        for (i in 0 until 4) writeByte(value ushr (8 * i))
    }

    fun write(other: LittleEndianBuffer) {
        for (i in 0 until other.size) writeByte(other.bytes[i].toInt())
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)
}
