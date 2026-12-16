package com.pulsa.player.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsTranslatorTest {

    @Test
    fun traduzAmorDePtParaEn() {
        assertEquals("love", LyricsTranslator.translateLine("amor", LyricsTranslator.Lang.PT, LyricsTranslator.Lang.EN))
    }

    @Test
    fun traduzAmorDePtParaEs() {
        assertEquals("amor", LyricsTranslator.translateLine("amor", LyricsTranslator.Lang.PT, LyricsTranslator.Lang.ES))
    }

    @Test
    fun traduzLoveDeEnParaPt() {
        assertEquals("amor", LyricsTranslator.translateLine("love", LyricsTranslator.Lang.EN, LyricsTranslator.Lang.PT))
    }

    @Test
    fun traduzCorazonDeEsParaPt() {
        assertEquals("coração", LyricsTranslator.translateLine("corazón", LyricsTranslator.Lang.ES, LyricsTranslator.Lang.PT))
    }

    @Test
    fun traduzFraseInteira() {
        assertEquals(
            "love life",
            LyricsTranslator.translateLine("amor vida", LyricsTranslator.Lang.PT, LyricsTranslator.Lang.EN)
        )
    }

    @Test
    fun palavraNaoEstadaNoDicionarioPermaneceOriginal() {
        assertEquals("xyz", LyricsTranslator.translateLine("xyz", LyricsTranslator.Lang.PT, LyricsTranslator.Lang.EN))
    }

    @Test
    fun linhaVaziaDevolveVazia() {
        assertEquals("", LyricsTranslator.translateLine("", LyricsTranslator.Lang.PT, LyricsTranslator.Lang.EN))
    }

    @Test
    fun maiusculaInicialEhPreservadaNaTraducao() {
        assertEquals("Love", LyricsTranslator.translateLine("Amor", LyricsTranslator.Lang.PT, LyricsTranslator.Lang.EN))
    }

    @Test
    fun pontuacaoEhPreservada() {
        assertEquals("love!",
            LyricsTranslator.translateLine("amor!", LyricsTranslator.Lang.PT, LyricsTranslator.Lang.EN))
    }

    @Test
    fun traduzirLinhasPreservaTimestamps() {
        val linhas = listOf(
            com.pulsa.player.sync.Lyrics.Line(0, "amor"),
            com.pulsa.player.sync.Lyrics.Line(5000, "vida")
        )
        val traduzidas = LyricsTranslator.translateLines(linhas, LyricsTranslator.Lang.PT, LyricsTranslator.Lang.EN)
        assertEquals(2, traduzidas.size)
        assertEquals(0, traduzidas[0].timeMs)
        assertEquals("love", traduzidas[0].translation)
        assertEquals(5000, traduzidas[1].timeMs)
        assertEquals("life", traduzidas[1].translation)
    }
}
