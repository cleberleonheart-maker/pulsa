package com.pulsa.player.media

import org.junit.Assert.assertEquals
import org.junit.Test

class FadeRulesTest {

    @Test
    fun semFadeOGanhoFicaInteiro() {
        assertEquals(1f, FadeRules.gainAt(0f, 30_000L, 0L), 0.0001f)
        assertEquals(1f, FadeRules.gainAt(15_000f, 30_000L, 0L), 0.0001f)
    }

    @Test
    fun fadeDeEntradaSobeAteUm() {
        assertEquals(0f, FadeRules.gainAt(0f, 30_000L, 2_500L), 0.0001f)
        assertEquals(0.5f, FadeRules.gainAt(1_250f, 30_000L, 2_500L), 0.0001f)
        assertEquals(1f, FadeRules.gainAt(2_500f, 30_000L, 2_500L), 0.0001f)
    }

    @Test
    fun fadeDeSaidaDesceAteZero() {
        assertEquals(1f, FadeRules.gainAt(27_500f, 30_000L, 2_500L), 0.0001f)
        assertEquals(0.5f, FadeRules.gainAt(28_750f, 30_000L, 2_500L), 0.0001f)
        assertEquals(0f, FadeRules.gainAt(30_000f, 30_000L, 2_500L), 0.0001f)
    }

    @Test
    fun clipeCurtoUsaOMenorDosDoisFades() {
        assertEquals(0.2f, FadeRules.gainAt(1_000f, 2_000L, 2_500L), 0.0001f)
        assertEquals(0.2f, FadeRules.gainAt(1_000f, 2_000L, 2_500L), 0.0001f)
    }

    @Test
    fun duracaoDesconhecidaAindaFazFadeDeEntrada() {
        assertEquals(0.5f, FadeRules.gainAt(1_250f, 0L, 2_500L), 0.0001f)
        assertEquals(1f, FadeRules.gainAt(5_000f, 0L, 2_500L), 0.0001f)
    }
}
