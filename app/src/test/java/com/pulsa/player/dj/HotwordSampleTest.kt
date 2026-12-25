package com.pulsa.player.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class HotwordSampleTest {

    @Test
    fun roundTripPreservaTaxaEEnvelope() {
        val env = floatArrayOf(0f, 0.123f, 0.5f, 0.999f, 1f)
        val text = HotwordSample.encode(16000, env)
        val decoded = HotwordSample.decode(text)
        assertNotNull(decoded)
        assertEquals(16000, decoded!!.sampleRate)
        assertEquals(env.size, decoded.envelope.size)
        for (i in env.indices) {
            // O encode grava com 3 casas: a volta precisa bater nessa precisão.
            assertEquals(env[i], decoded.envelope[i], 0.001f)
        }
    }

    @Test
    fun encodeNaoSegueOLocalePadrao() {
        // A vírgula decimal do pt-BR é a mesma vírgula que separa as janelas: sem
        // Locale.ROOT a amostra sairia corrompida (e o decode, cego, engoliria errado).
        val anterior = Locale.getDefault()
        try {
            Locale.setDefault(Locale("pt", "BR"))
            val text = HotwordSample.encode(16000, floatArrayOf(0.5f, 0.25f))
            assertTrue("encode saiu com vírgula decimal: $text", text.contains("0.500"))
            assertNotNull(HotwordSample.decode(text))
        } finally {
            Locale.setDefault(anterior)
        }
    }

    @Test
    fun textoInvalidoDevolveNull() {
        assertNull(HotwordSample.decode(""))
        assertNull(HotwordSample.decode("abc"))
        assertNull(HotwordSample.decode("pw1"))
        assertNull(HotwordSample.decode("pw1|16000"))
        assertNull(HotwordSample.decode("pw1|16000|0.5|extra"))
        assertNull(HotwordSample.decode("pw2|16000|0.5"))
    }

    @Test
    fun taxaForaDoIntervaloDevolveNull() {
        assertNull(HotwordSample.decode("pw1|4000|0.5"))
        assertNull(HotwordSample.decode("pw1|99000|0.5"))
        assertNull(HotwordSample.decode("pw1|abc|0.5"))
    }

    @Test
    fun envelopeInvalidoDevolveNull() {
        assertNull(HotwordSample.decode("pw1|16000|"))
        assertNull(HotwordSample.decode("pw1|16000|0.5,abc"))
        assertNull(HotwordSample.decode("pw1|16000|-0.2"))
        assertNull(HotwordSample.decode("pw1|16000|1.5"))
        assertNull(HotwordSample.decode("pw1|16000|NaN"))
        assertNull(HotwordSample.decode("pw1|16000|Infinity"))
    }

    @Test
    fun maisJanelasQueOTetoDevolveNull() {
        val many = List(HotwordSample.MAX_WINDOWS + 1) { "0.5" }.joinToString(",")
        assertNull(HotwordSample.decode("pw1|16000|$many"))
        val noTeto = List(HotwordSample.MAX_WINDOWS) { "0.5" }.joinToString(",")
        assertNotNull(HotwordSample.decode("pw1|16000|$noTeto"))
    }
}