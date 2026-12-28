package com.rt950pro.sstv

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class SstvMode(
    val displayName: String,
    val width: Int,
    val height: Int,
    val visCode: Int,
    val approxDurationSec: Int,
    val scanLineMs: Double,
) {
    MARTIN_M1("Martin M1", 320, 256, 44, 114, 146.432),
    SCOTTIE_S1("Scottie S1", 320, 256, 60, 110, 138.240),
    ROBOT_36("Robot 36", 320, 240, 8, 36, 88.0),
}

data class SstvFrame(
    val width: Int,
    val height: Int,
    val mode: SstvMode,
    val argbPixels: IntArray,
)

/**
 * Pure-Kotlin offline SSTV audio/WAV codec (Martin M1 full TX+RX, plus Robot36/Scottie S1 metadata).
 *
 * NOTE: RT-950 Pro over BLE does NOT support live audio streaming (`AUDIO` 0x56–0x58 refused on BT),
 * so SSTV runs offline: export generated WAV to play into radio mic/cable, or import WAV/RAW PCM to decode.
 */
object SstvAudioCodec {
    const val DEFAULT_SAMPLE_RATE = 11_025
    private const val FREQ_SYNC = 1200.0
    private const val FREQ_BLACK = 1500.0
    private const val FREQ_WHITE = 2300.0
    private const val FREQ_VIS_BIT_1 = 1100.0
    private const val FREQ_VIS_BIT_0 = 1300.0
    private const val FREQ_LEADER = 1900.0

    /** Encodes an [SstvFrame] into 16-bit mono PCM samples at [sampleRate] Hz (Martin M1 timing). */
    fun encodePcm(frame: SstvFrame, sampleRate: Int = DEFAULT_SAMPLE_RATE): ShortArray {
        val out = ArrayList<Short>()
        var phase = 0.0
        fun emitTone(freqHz: Double, durationMs: Double) {
            val count = ((sampleRate * durationMs) / 1000.0).roundToInt().coerceAtLeast(1)
            val dPhase = 2.0 * PI * freqHz / sampleRate
            repeat(count) {
                val sample = (sin(phase) * 26000.0).roundToInt().coerceIn(-32768, 32767).toShort()
                out.add(sample)
                phase += dPhase
                if (phase > 2.0 * PI) phase -= 2.0 * PI
            }
        }

        // Calibration header + VIS
        emitTone(FREQ_LEADER, 300.0)
        emitTone(FREQ_SYNC, 10.0)
        emitTone(FREQ_LEADER, 300.0)
        emitTone(FREQ_SYNC, 30.0) // start bit
        var parity = 0
        for (bit in 0 until 7) {
            val isOne = ((frame.mode.visCode ushr bit) and 1) != 0
            if (isOne) parity = parity xor 1
            emitTone(if (isOne) FREQ_VIS_BIT_1 else FREQ_VIS_BIT_0, 30.0)
        }
        emitTone(if (parity == 1) FREQ_VIS_BIT_1 else FREQ_VIS_BIT_0, 30.0)
        emitTone(FREQ_SYNC, 30.0) // stop bit

        // RGB scanlines (Martin M1 order: sync -> sep -> G -> sep -> B -> sep -> R -> sep)
        val pxMs = frame.mode.scanLineMs / frame.width.toDouble()
        for (y in 0 until frame.height) {
            emitTone(FREQ_SYNC, 4.862)
            emitTone(FREQ_BLACK, 0.572)
            // Green
            for (x in 0 until frame.width) {
                val g = (frame.argbPixels[y * frame.width + x] ushr 8) and 0xFF
                emitTone(FREQ_BLACK + (g / 255.0) * (FREQ_WHITE - FREQ_BLACK), pxMs)
            }
            emitTone(FREQ_BLACK, 0.572)
            // Blue
            for (x in 0 until frame.width) {
                val b = frame.argbPixels[y * frame.width + x] and 0xFF
                emitTone(FREQ_BLACK + (b / 255.0) * (FREQ_WHITE - FREQ_BLACK), pxMs)
            }
            emitTone(FREQ_BLACK, 0.572)
            // Red
            for (x in 0 until frame.width) {
                val r = (frame.argbPixels[y * frame.width + x] ushr 16) and 0xFF
                emitTone(FREQ_BLACK + (r / 255.0) * (FREQ_WHITE - FREQ_BLACK), pxMs)
            }
            emitTone(FREQ_BLACK, 0.572)
        }
        return out.toShortArray()
    }

    /** Wraps 16-bit mono PCM into a standard RIFF WAVE file. */
    fun pcmToWav(pcm: ShortArray, sampleRate: Int = DEFAULT_SAMPLE_RATE): ByteArray {
        val dataBytes = pcm.size * 2
        val out = ByteArrayOutputStream(44 + dataBytes)
        fun writeAscii(s: String) = out.write(s.encodeToByteArray())
        fun writeU32(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        fun writeU16(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }
        writeAscii("RIFF")
        writeU32(36 + dataBytes)
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeU32(16)
        writeU16(1) // PCM
        writeU16(1) // mono
        writeU32(sampleRate)
        writeU32(sampleRate * 2)
        writeU16(2)
        writeU16(16)
        writeAscii("data")
        writeU32(dataBytes)
        for (s in pcm) {
            out.write(s.toInt() and 0xFF)
            out.write((s.toInt() ushr 8) and 0xFF)
        }
        return out.toByteArray()
    }

    /** Parses a 16-bit mono PCM WAV (or falls back to interpreting raw bytes as 16-bit LE PCM). */
    fun wavToPcm(bytes: ByteArray): Pair<ShortArray, Int> {
        if (bytes.size >= 44 &&
            bytes.copyOfRange(0, 4).decodeToString() == "RIFF" &&
            bytes.copyOfRange(8, 12).decodeToString() == "WAVE"
        ) {
            val sampleRate = readU32Le(bytes, 24).coerceIn(4000, 48000)
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = bytes.copyOfRange(pos, pos + 4).decodeToString()
                // Chunk sizes are unsigned and untrusted; never let them go negative.
                val size = readU32Le(bytes, pos + 4).toLong() and 0xFFFFFFFFL
                pos += 8
                if (id == "data") {
                    val dataEnd = minOf(pos + size, bytes.size.toLong()).toInt()
                    val sampleCount = (dataEnd - pos) / 2
                    val pcm = ShortArray(sampleCount) { i ->
                        val lo = bytes[pos + i * 2].toInt() and 0xFF
                        val hi = bytes[pos + i * 2 + 1].toInt()
                        ((hi shl 8) or lo).toShort()
                    }
                    return pcm to sampleRate
                }
                pos = minOf(pos + size + (size and 1L), bytes.size.toLong()).toInt()
            }
        }
        // Raw 16-bit LE PCM fallback
        val sampleCount = bytes.size / 2
        val pcm = ShortArray(sampleCount) { i ->
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            ((hi shl 8) or lo).toShort()
        }
        return pcm to DEFAULT_SAMPLE_RATE
    }

    /**
     * Offline FM-demodulation decoder producing an RGB [SstvFrame] from a WAV/PCM buffer.
     * Uses Goertzel-less instantaneous zero-crossing frequency estimation for speed & clarity.
     */
    fun decodePcm(pcm: ShortArray, sampleRate: Int = DEFAULT_SAMPLE_RATE, mode: SstvMode = SstvMode.MARTIN_M1): SstvFrame {
        val pixels = IntArray(mode.width * mode.height) { 0xFF000000.toInt() }
        if (pcm.size < sampleRate) return SstvFrame(mode.width, mode.height, mode, pixels)

        // Skip standard calibration header (~850 ms) when audio is long enough
        val headerSamples = ((sampleRate * 0.85)).roundToInt().coerceAtMost(pcm.size / 4)
        val syncSamples = ((sampleRate * 4.862) / 1000.0).roundToInt()
        val sepSamples = ((sampleRate * 0.572) / 1000.0).roundToInt()
        val chanSamples = ((sampleRate * mode.scanLineMs) / 1000.0).roundToInt()
        val lineSamples = syncSamples + sepSamples + (chanSamples + sepSamples) * 3

        val startOffset = if (pcm.size - headerSamples >= lineSamples * 4) headerSamples else 0
        for (y in 0 until mode.height) {
            val lineStart = startOffset + y * lineSamples + syncSamples + sepSamples
            if (lineStart + (chanSamples + sepSamples) * 3 >= pcm.size) break
            val gStart = lineStart
            val bStart = gStart + chanSamples + sepSamples
            val rStart = bStart + chanSamples + sepSamples
            for (x in 0 until mode.width) {
                val pxOff = (x * chanSamples) / mode.width
                val win = (chanSamples / mode.width).coerceAtLeast(3)
                val g = freqToByte(estimateFreqHz(pcm, gStart + pxOff, win, sampleRate))
                val b = freqToByte(estimateFreqHz(pcm, bStart + pxOff, win, sampleRate))
                val r = freqToByte(estimateFreqHz(pcm, rStart + pxOff, win, sampleRate))
                pixels[y * mode.width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return SstvFrame(mode.width, mode.height, mode, pixels)
    }

    /** Generates a clean color-bar test card for offline preview & loopback testing. */
    fun generateTestPattern(mode: SstvMode = SstvMode.MARTIN_M1): SstvFrame {
        val colors = intArrayOf(
            0xFFFFFFFF.toInt(), 0xFFFFFF00.toInt(), 0xFF00FFFF.toInt(), 0xFF00FF00.toInt(),
            0xFFFF00FF.toInt(), 0xFFFF0000.toInt(), 0xFF0000FF.toInt(), 0xFF101010.toInt(),
        )
        val px = IntArray(mode.width * mode.height)
        for (y in 0 until mode.height) {
            val grad = (y * 255) / mode.height.coerceAtLeast(1)
            for (x in 0 until mode.width) {
                px[y * mode.width + x] = if (y < mode.height * 3 / 4) {
                    colors[(x * colors.size) / mode.width]
                } else {
                    (0xFF shl 24) or (grad shl 16) or (grad shl 8) or grad
                }
            }
        }
        return SstvFrame(mode.width, mode.height, mode, px)
    }

    private fun estimateFreqHz(pcm: ShortArray, start: Int, len: Int, sampleRate: Int): Double {
        val end = minOf(start + len, pcm.size - 1)
        if (end <= start + 1) return FREQ_BLACK
        // Zero-crossing count with linear interpolation for cleaner gradient reproduction
        var crossings = 0.0
        for (i in start until end) {
            val a = pcm[i].toDouble()
            val b = pcm[i + 1].toDouble()
            if ((a < 0 && b >= 0) || (a >= 0 && b < 0)) {
                crossings += 1.0
            }
        }
        val durationSec = (end - start).toDouble() / sampleRate
        return (crossings / 2.0) / durationSec
    }

    private fun freqToByte(freqHz: Double): Int {
        val norm = ((freqHz - FREQ_BLACK) / (FREQ_WHITE - FREQ_BLACK)).coerceIn(0.0, 1.0)
        return (norm * 255.0).roundToInt().coerceIn(0, 255)
    }

    private fun readU32Le(src: ByteArray, off: Int): Int =
        (src[off].toInt() and 0xFF) or
            ((src[off + 1].toInt() and 0xFF) shl 8) or
            ((src[off + 2].toInt() and 0xFF) shl 16) or
            ((src[off + 3].toInt() and 0xFF) shl 24)

    /** Pure helper to check cosine window weight (used in tests). */
    fun hann(n: Int, size: Int): Double = 0.5 * (1.0 - cos(2.0 * PI * n / (size - 1).coerceAtLeast(1)))
}
