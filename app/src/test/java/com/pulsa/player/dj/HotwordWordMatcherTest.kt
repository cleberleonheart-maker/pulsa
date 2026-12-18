package com.pulsa.player.dj

import org.junit.Assert.assertTrue
import org.junit.Test

class HotwordWordMatcherTest {

    @Test
    fun envelopesIguaisTemSimilaridadeAlta() {
        val ref = floatArrayOf(0.1f, 0.5f, 0.9f, 0.5f, 0.1f)
        val live = floatArrayOf(0.1f, 0.5f, 0.9f, 0.5f, 0.1f)
        assertTrue(HotwordWordMatcher.similarity(ref, live) > 0.9f)
    }

    @Test
    fun envelopesDiferentesTemSimilaridadeBaixa() {
        val ref = floatArrayOf(0.1f, 0.5f, 0.9f, 0.5f, 0.1f)
        val live = floatArrayOf(0.9f, 0.5f, 0.1f, 0.5f, 0.9f)
        // Invertido: correlação negativa, similaridade baixa
        assertTrue(HotwordWordMatcher.similarity(ref, live) < 0f)
    }

    @Test
    fun envelopeVazioDevolveZero() {
        assertTrue(HotwordWordMatcher.similarity(floatArrayOf(), floatArrayOf(0.1f, 0.2f)) == 0f)
        assertTrue(HotwordWordMatcher.similarity(floatArrayOf(0.1f, 0.2f), floatArrayOf()) == 0f)
    }

    @Test
    fun palavraCorrespondenteDetectada() {
        val pattern = shortArrayOf(100, 100, 100, 100, 100, 1000, 1000, 1000, 1000, 1000)
        val ref = HotwordWordMatcher.envelope(pattern, 100)
        val live = HotwordWordMatcher.envelope(
            shortArrayOf(0, 0, 0, 0, 0, 100, 100, 100, 100, 100, 1000, 1000, 1000, 1000, 1000, 0, 0, 0, 0, 0),
            100
        )
        assertTrue(HotwordWordMatcher.matches(ref, live))
    }

    @Test
    fun palavraNaoCorrespondenteNaoDetectada() {
        val ref = HotwordWordMatcher.envelope(
            shortArrayOf(100, 1000, 5000, 1000, 100, 100, 1000, 5000, 1000, 100), 100
        )
        val live = HotwordWordMatcher.envelope(
            shortArrayOf(10, 10, 10, 10, 10, 5000, 5000, 5000, 5000, 5000, 10, 10, 10, 10, 10), 100
        )
        assertTrue(!HotwordWordMatcher.matches(ref, live))
    }

    @Test
    fun liveMuitoCurtoNaoBate() {
        val ref = HotwordWordMatcher.envelope(
            shortArrayOf(100, 1000, 5000, 1000, 100, 100, 1000, 5000, 1000, 100), 100
        )
        val live = HotwordWordMatcher.envelope(shortArrayOf(100, 1000, 5000), 100)
        assertTrue(!HotwordWordMatcher.matches(ref, live))
    }
}
