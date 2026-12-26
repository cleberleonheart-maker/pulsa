package com.pulsa.player.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBatchRulesTest {

    private fun base() = TagSnapshot(
        title = "Canção",
        artist = "Artista",
        album = "Álbum",
        year = 2001,
        track = 3,
        genre = "Rock",
        composer = "Autor"
    )

    @Test
    fun vazioTratadoComoNaoMexer() {
        val c = MusicBatchRules.changes("  Novo  ", "", "   ", null)
        assertEquals("Novo", c.artist)
        assertNull(c.album)
        assertNull(c.genre)
        assertNull(c.year)
        // Ainda tem artista: o lote NÃO está vazio — `isEmpty` só é verdadeiro com os
        // quatro campos sem conteúdo.
        assertFalse(MusicBatchRules.isEmpty(c))
    }

    @Test
    fun tudoVazioNaoMexeEmNada() {
        val c = MusicBatchRules.changes("", "   ", "", null)
        assertTrue(MusicBatchRules.isEmpty(c))
    }

    @Test
    fun anoPreenchidoTiraOBatchDeVazio() {
        val c = MusicBatchRules.changes("", "", "", 2020)
        assertEquals(2020, c.year)
        assertFalse(MusicBatchRules.isEmpty(c))
    }

    @Test
    fun mergeTrocaSomenteOsCamposPreenchidos() {
        val m = MusicBatchRules.merge(base(), MusicBatchRules.changes("Novo Artista", "", "", 2020))
        assertEquals("Novo Artista", m.artist)
        assertEquals("Álbum", m.album)
        assertEquals(2020, m.year)
        assertEquals("Rock", m.genre)
    }

    @Test
    fun mergeNuncaMexaEmTituloFaixaCompositor() {
        val m = MusicBatchRules.merge(base(), MusicBatchRules.changes("A", "B", "C", 1))
        assertEquals("Canção", m.title)
        assertEquals(3, m.track)
        assertEquals("Autor", m.composer)
    }

    @Test
    fun mergeVazioDevolveBase() {
        val b = base()
        assertEquals(b, MusicBatchRules.merge(b, MusicBatchRules.changes("", "", "", null)))
    }
}
