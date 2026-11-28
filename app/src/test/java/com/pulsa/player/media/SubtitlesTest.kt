package com.pulsa.player.media

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitlesTest {
    @Test
    fun language_from_filename() {
        assertEquals("pt", Subtitles.languageFrom("filme.pt.srt"))
        assertEquals("pt-BR", Subtitles.languageFrom("filme.pt-br.vtt"))
        assertEquals("en", Subtitles.languageFrom("filme.english.srt"))
        assertEquals("es", Subtitles.languageFrom("filme.es.ass"))
        assertEquals("pt", Subtitles.languageFrom("filme.srt"))
    }

    @Test
    fun language_ignores_query_string() {
        assertEquals("en", Subtitles.languageFrom("https://x.test/sub.en.vtt?token=pt"))
    }
}
