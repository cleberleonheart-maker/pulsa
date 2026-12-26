package com.pulsa.player.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeWordDiagTest {

    @Test
    fun rmsAndLevelClassifyAmbientNoise() {
        val quiet = ShortArray(1600) { ((it % 7 - 3) * 300).toShort() }
        val loud = ShortArray(1600) { if (it % 2 == 0) 16000 else -16000 }
        assertEquals(WakeWordDiag.Level.QUIET, WakeWordDiag.level(WakeWordDiag.rms(quiet)))
        assertEquals(WakeWordDiag.Level.LOUD, WakeWordDiag.level(WakeWordDiag.rms(loud)))
        assertEquals(WakeWordDiag.Level.SILENT, WakeWordDiag.level(0f))
        assertEquals(WakeWordDiag.Level.GOOD, WakeWordDiag.level(4000f))
    }

    @Test
    fun sampleProblemCoversMissingShortFlatAndCorrupt() {
        val good = HotwordSample.encode(16000, FloatArray(30) { if (it % 4 == 0) 1f else 0.05f })
        assertNull(WakeWordDiag.sampleProblem(good))
        assertEquals(WakeWordDiag.HINT_MISSING, WakeWordDiag.sampleProblem(""))
        assertEquals(WakeWordDiag.HINT_INVALID, WakeWordDiag.sampleProblem("pw1|16000|x"))
        assertEquals(WakeWordDiag.HINT_SHORT, WakeWordDiag.sampleProblem(HotwordSample.encode(16000, floatArrayOf(0.2f, 0.9f))))
        assertEquals(
            WakeWordDiag.HINT_FLAT,
            WakeWordDiag.sampleProblem(HotwordSample.encode(16000, FloatArray(30) { 0.8f }))
        )
    }

    @Test
    fun verdictPrioritizesConfigurationThenSampleThenNoise() {
        val good = HotwordSample.encode(16000, FloatArray(30) { if (it % 4 == 0) 1f else 0.05f })
        assertEquals(WakeWordDiag.HINT_OFF, WakeWordDiag.verdict(20000f, null, false).hint)
        assertEquals(WakeWordDiag.HINT_MISSING, WakeWordDiag.verdict(20000f, null, true).hint)
        assertEquals(WakeWordDiag.HINT_MUSIC, WakeWordDiag.verdict(20000f, good, true).hint)
        assertEquals(WakeWordDiag.HINT_QUIET, WakeWordDiag.verdict(1000f, good, true).hint)
        assertNull(WakeWordDiag.verdict(4000f, good, true).hint)
    }
}
