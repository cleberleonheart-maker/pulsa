package com.pulsa.player.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTagRulesTest {

    @Test
    fun numeroVazioEhOpcionalEValido() {
        val r = MusicTagRules.optionalNumber("   ")
        assertTrue(r.valid)
        assertEquals(null, r.value)
    }

    @Test
    fun numeroNoIntervaloEhAceito() {
        assertEquals(0, MusicTagRules.optionalNumber("0").value)
        assertEquals(9999, MusicTagRules.optionalNumber("9999").value)
        assertEquals(12, MusicTagRules.optionalNumber(" 12 ").value)
    }

    @Test
    fun numeroInvalidoNaoPassa() {
        assertFalse(MusicTagRules.optionalNumber("abc").valid)
        assertFalse(MusicTagRules.optionalNumber("-1").valid)
        assertFalse(MusicTagRules.optionalNumber("10000").valid)
    }

    @Test
    fun textoOpcionalDistingueVazioDeConteudo() {
        assertEquals(null, MusicTagRules.optionalText("  "))
        assertEquals("Rock", MusicTagRules.optionalText(" Rock "))
    }
}
