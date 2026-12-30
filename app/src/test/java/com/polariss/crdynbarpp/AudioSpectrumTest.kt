package com.polariss.crdynbarpp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSpectrumTest {
    @Test fun eachToneDrivesOnlyItsBand() {
        val fft = ByteArray(1024)
        for ((band, bin) in listOf(3, 12, 47, 141).withIndex()) {
            fft.fill(0)
            fft[bin * 2] = -60
            fft[bin * 2 + 1] = 80
            val levels = spectrumLevels(fft, 48000, FloatArray(4))
            assertTrue(levels[band] > 0.65f)
            assertEquals(1, levels.count { it > 0f })
        }
    }

    @Test fun silenceDecaysAndIgnoresDcAndNyquist() {
        val fft = ByteArray(1024)
        fft[0] = 127
        fft[1] = 127
        val levels = spectrumLevels(fft, 48000, FloatArray(4) { 1f })
        levels.forEach { assertEquals(0.68f, it, 0.001f) }
    }
}
