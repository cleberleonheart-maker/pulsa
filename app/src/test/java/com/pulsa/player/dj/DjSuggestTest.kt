package com.pulsa.player.dj

import com.pulsa.player.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DjSuggestTest {

    @Test
    fun le_o_formato_pedido_com_pipe() {
        val s = DjSuggest.parse("Evidências | Charlie Brown Jr. | Combina com a sua noite")
        assertNotNull(s)
        assertEquals("Evidências", s!!.title)
        assertEquals("Charlie Brown Jr.", s.artist)
        assertTrue(s.reason.contains("noite"))
    }

    @Test
    fun ignora_preambulo_e_acha_a_linha_da_resposta() {
        val raw = """
            Certo, vou escolher algo da sua biblioteca.
            O melhor agora é:
            Evidências | Charlie Brown Jr. | Combina com a sua noite
        """.trimIndent()
        val s = DjSuggest.parse(raw)
        assertNotNull(s)
        assertEquals("Evidências", s!!.title)
    }

    @Test
    fun limpa_markdown_aspas_e_mantem_o_ponto_do_artista() {
        val s = DjSuggest.parse("**Evidências** | *Charlie Brown Jr.* | *Combina.*")
        assertNotNull(s)
        assertEquals("Evidências", s!!.title)
        // O ponto do "Jr." e o do fim do motivo ficam: cortar pontuacao final
        // quebrava abreviacao de artista e nao casava mais com a biblioteca.
        assertEquals("Charlie Brown Jr.", s.artist)
        assertEquals("Combina.", s.reason)
    }

    @Test
    fun travessao_separa_titulo_artista_e_motivo() {
        val s = DjSuggest.parse("Evidências - Charlie Brown Jr. - Combina com a sua noite")
        assertNotNull(s)
        assertEquals("Evidências", s!!.title)
        assertEquals("Charlie Brown Jr.", s.artist)
        assertTrue(s.reason.contains("noite"))
    }

    @Test
    fun resposta_so_com_titulo_nao_e_descartada() {
        val s = DjSuggest.parse("Evidências |")
        assertNotNull(s)
        assertEquals("Evidências", s!!.title)
        assertEquals("", s.artist)
    }

    @Test
    fun texto_sem_separador_nao_vira_sugestao() {
        assertNull(DjSuggest.parse("Nao consigo decidir nada hoje, desculpe"))
        assertNull(DjSuggest.parse(""))
        assertNull(DjSuggest.parse("   \n  "))
    }

    @Test
    fun fala_sem_artista_nao_diz_de_ponto() {
        val fala = DjSuggest.toSpeech(DjSuggest.Suggestion("Evidências", "", "Combina"))
        assertTrue(fala.startsWith("Evidências"))
        assertTrue(!fala.contains("de ."))
        assertTrue(fala.contains("Evidências"))
    }

    @Test
    fun fala_com_artista_mantem_o_montado() {
        val fala = DjSuggest.toSpeech(DjSuggest.Suggestion("Evidências", "Charlie Brown Jr.", "Combina"))
        assertEquals("Evidências, de Charlie Brown Jr.. Combina", fala)
    }

    @Test
    fun descarta_o_raciocinio_e_fica_com_a_resposta() {
        val parts = listOf(
            DjSuggest.Part("Vou pensar: a melhor e uma musica de 2003", thought = true),
            DjSuggest.Part("Evidências | Charlie Brown Jr. | Combina", thought = false)
        )
        val answer = DjSuggest.answerFrom(parts)
        assertNotNull(answer)
        assertEquals("Evidências | Charlie Brown Jr. | Combina", answer)
        assertEquals("Evidências", DjSuggest.parse(answer!!)!!.title)
    }

    @Test
    fun junta_varias_partes_de_resposta() {
        val parts = listOf(
            DjSuggest.Part("Evidências | Charlie Brown Jr.", thought = false),
            DjSuggest.Part("| Combina com a sua noite", thought = false)
        )
        val answer = DjSuggest.answerFrom(parts)
        assertNotNull(answer)
        assertEquals("Charlie Brown Jr.", DjSuggest.parse(answer!!)!!.artist)
    }

    @Test
    fun so_raciocinio_sem_resposta_devolve_nada() {
        val parts = listOf(DjSuggest.Part("Estou analisando a biblioteca...", thought = true))
        assertNull(DjSuggest.answerFrom(parts))
    }

    @Test
    fun resposta_vazia_devolve_nada() {
        assertNull(DjSuggest.answerFrom(emptyList()))
        assertNull(DjSuggest.answerFrom(listOf(DjSuggest.Part("   ", thought = false))))
    }

    // -- F5 · Sumário falado de episódio ------------------------------------------------

    @Test
    fun limpa_tags_e_entidades_da_descricao_do_feed() {
        val raw = "<p>Bom dia &amp; boa sorte!</p> <a href=\"x\">link</a> &#39;Veja&#39;"
        val clean = DjSuggest.cleanDescription(raw)
        assertEquals("Bom dia & boa sorte! link 'Veja'", clean)
    }

    @Test
    fun resumo_offline_pega_as_tres_primeiras_frases_sem_html() {
        val desc = "<p>Primeira coisa importante aconteceu ontem.</p>" +
            "<p>Depois falamos sobre cafe e sobre a chuva que caiu.</p>" +
            "<p>Terceira ideia veio do ouvinte e rendeu debate.</p>" +
            "<p>Uma quarta frase que nao deve aparecer no resumo.</p>"
        val out = DjSuggest.offlineSummary(desc)
        assertNotNull(out)
        assertTrue(!out!!.contains("<"))
        assertTrue(out.contains("Primeira coisa importante"))
        assertTrue(out.contains("Terceira ideia"))
        assertTrue(!out.contains("quarta frase"))
    }

    @Test
    fun resumo_offline_sem_descricao_devolve_nada() {
        assertNull(DjSuggest.offlineSummary(""))
        assertNull(DjSuggest.offlineSummary("   \n  "))
        assertNull(DjSuggest.offlineSummary("<p></p>"))
    }

    @Test
    fun prompt_do_resumo_leva_titulo_e_descricao_e_pede_tres_frases() {
        val prompt = DjSuggest.summaryPrompt("Episodio 12", "<p>Falamos de tudo um pouco.</p>")
        assertTrue(prompt.contains("Episodio 12"))
        assertTrue(prompt.contains("Falamos de tudo um pouco."))
        assertTrue(!prompt.contains("<p>"))
        assertTrue(prompt.contains("três frases"))
    }

    private fun song(id: Long) = Song(id, "t$id", "a", "al", 0L, 1000L, "/x/$id.mp3", 2020)

    private fun namedSong(id: Long, title: String, artist: String) =
        Song(id, title, artist, "al", 0L, 1000L, "/x/$id.mp3", 2020)

    @Test
    fun findSong_prefers_exact_title_over_loose_substring() {
        val songs = listOf(
            namedSong(1, "Lover", "Taylor Swift"),
            namedSong(2, "Love", "Taylor Swift")
        )
        val sug = DjSuggest.Suggestion("Love", "Taylor Swift", "Combina")
        assertEquals(2L, DjSuggest.findSong(songs, sug)!!.id)
    }

    @Test
    fun findSong_nao_devolve_qualquer_musica_com_titulo_vazio() {
        val songs = listOf(namedSong(1, "Qualquer", "Ninguém"))
        assertNull(DjSuggest.findSong(songs, DjSuggest.Suggestion("", "", "x")))
        assertNull(DjSuggest.findSong(songs, DjSuggest.Suggestion("   ", "", "x")))
    }

    @Test
    fun findSong_fallback_por_artista_quando_o_titulo_nao_bate() {
        val songs = listOf(namedSong(1, "Outra", "Charlie Brown Jr."))
        val sug = DjSuggest.Suggestion("Evidências", "Charlie Brown Jr.", "Combina")
        assertEquals(1L, DjSuggest.findSong(songs, sug)!!.id)
    }

    @Test
    fun rankForMoment_prefers_time_affinity_then_favorite_then_plays() {
        val a = song(1) // só plays alto
        val b = song(2) // afinidade de momento
        val c = song(3) // favorita
        val ranked = DjSuggest.rankForMoment(
            candidates = listOf(a, b, c),
            affinity = mapOf(2L to 5),
            favIds = setOf(3L),
            plays = mapOf(1L to 100, 2L to 1, 3L to 1)
        )
        assertEquals(listOf(2L, 3L, 1L), ranked.map { it.id })
    }

    @Test
    fun rankForMoment_without_affinity_keeps_favorite_first() {
        val a = song(1)
        val c = song(3)
        val ranked = DjSuggest.rankForMoment(
            candidates = listOf(a, c),
            affinity = emptyMap(),
            favIds = setOf(3L),
            plays = mapOf(1L to 100, 3L to 1)
        )
        assertEquals(listOf(3L, 1L), ranked.map { it.id })
    }

    @Test
    fun momentLabel_includes_weekday_and_hour() {
        val cal = java.util.Calendar.getInstance()
        cal.set(2026, java.util.Calendar.OCTOBER, 17, 22, 0, 0) // sábado
        assertEquals("sábado, 22h", DjSuggest.momentLabel(cal.timeInMillis))
    }

    @Test
    fun limitMessage_distingue_limite_diario_do_por_minuto() {
        val diario = DjSuggest.limitMessage("Quota exceeded: GenerateContentRequestsPerDay")
        assertTrue(diario.contains("diário", ignoreCase = true))

        val porMinuto = DjSuggest.limitMessage(
            "\"retryDelay\":\"27s\", \"quotaMetric\":\"GenerateContentRequestsPerMinute\""
        )
        assertTrue(porMinuto.contains("minuto", ignoreCase = true))
        assertTrue(porMinuto.contains("27s"))
    }

    @Test
    fun retryDelaySeconds_le_segundos_inteiros_e_decimais() {
        assertEquals(27, DjSuggest.retryDelaySeconds("\"retryDelay\": \"27s\""))
        assertEquals(13, DjSuggest.retryDelaySeconds("\"retryDelay\": \"12.4s\""))
    }

    @Test
    fun retryDelaySeconds_sem_campo_devolve_null() {
        assertNull(DjSuggest.retryDelaySeconds("{\"error\":{\"code\":429}}"))
    }
}
