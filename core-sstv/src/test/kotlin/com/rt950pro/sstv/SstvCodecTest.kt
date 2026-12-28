package com.rt950pro.sstv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SstvCodecTest {
    @Test
    fun `WAV round trip preserves sample rate and PCM header`() {
        val frame = SstvAudioCodec.generateTestPattern(SstvMode.MARTIN_M1)
        val tiny = frame.copy(width = 16, height = 8, argbPixels = IntArray(16 * 8) { 0xFFFFFFFF.toInt() })
        val pcm = SstvAudioCodec.encodePcm(tiny, sampleRate = 8000)
        val wav = SstvAudioCodec.pcmToWav(pcm, sampleRate = 8000)
        assertEquals("RIFF", wav.copyOfRange(0, 4).decodeToString())
        assertEquals("WAVE", wav.copyOfRange(8, 12).decodeToString())

        val (decodedPcm, sr) = SstvAudioCodec.wavToPcm(wav)
        assertEquals(8000, sr)
        assertEquals(pcm.size, decodedPcm.size)
        assertEquals(pcm[100], decodedPcm[100])
    }

    @Test
    fun `decodePcm produces valid ARGB frame dimensions`() {
        val tiny = SstvFrame(32, 16, SstvMode.MARTIN_M1, IntArray(32 * 16) { 0xFF00FF00.toInt() })
        val pcm = SstvAudioCodec.encodePcm(tiny, sampleRate = 8000)
        val out = SstvAudioCodec.decodePcm(pcm, sampleRate = 8000, mode = SstvMode.MARTIN_M1)
        assertEquals(SstvMode.MARTIN_M1.width, out.width)
        assertEquals(SstvMode.MARTIN_M1.height, out.height)
        assertTrue(out.argbPixels.all { (it ushr 24) == 0xFF })
    }
}
