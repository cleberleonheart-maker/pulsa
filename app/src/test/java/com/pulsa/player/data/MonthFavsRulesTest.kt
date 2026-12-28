package com.pulsa.player.data

import com.pulsa.player.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A janela rolante de "Favoritas do mês" é a parte pura do sync da playlist — não toca em
 * Context nem banco, então roda na JVM. É onde está o que quebra em silêncio: a consulta que
 * falha e apagaria a playlist, a faixa que sai da janela e continua lá para sempre, e a
 * descurtida que não sai.
 */
class MonthFavsRulesTest {

    private var nextId = 1L

    private fun song(title: String = "Faixa") = Song(
        id = nextId++, title = title, artist = "Artista", album = "Álbum",
        albumId = 0L, durationMs = 0L, path = "", year = 0
    )

    @Test
    fun janelaETrintaDiasRolantes() {
        val now = 1_000_000L
        assertEquals(now - 30L * 24 * 60 * 60 * 1000, MonthFavsRules.sinceMs(now))
        // A mesma janela do mix falado `month_favs`: os dois lados têm de concordar.
        assertEquals(30L * 24 * 60 * 60 * 1000, MonthFavsRules.WINDOW_MS)
    }

    @Test
    fun consultaQueFalhaNaoTocaEmNada() {
        val member = song()
        val plan = MonthFavsRules.plan(listOf(member), null)
        assertTrue(plan.add.isEmpty())
        assertTrue(plan.removeIds.isEmpty())
    }

    @Test
    fun favoritaNovaEntraEFaixaVelhaSai() {
        val nova = song("Novinha")
        val velha = song("Velha")
        val plan = MonthFavsRules.plan(listOf(velha), listOf(nova))
        assertEquals(listOf(nova.id), plan.add.map { it.id })
        assertEquals(listOf(velha.id), plan.removeIds)
    }

    @Test
    fun descurtidaSaiDaPlaylist() {
        // A favorita saiu da lista de manter (a pessoa descurtiu): a poda tira da playlist.
        val a = song()
        val b = song()
        val plan = MonthFavsRules.plan(listOf(a, b), listOf(a))
        assertTrue(plan.add.isEmpty())
        assertEquals(listOf(b.id), plan.removeIds)
    }

    @Test
    fun quemJaEstaFicaNoLugar() {
        val a = song()
        val b = song()
        val plan = MonthFavsRules.plan(listOf(a, b), listOf(b, a))
        assertTrue(plan.add.isEmpty())
        assertTrue(plan.removeIds.isEmpty())
    }

    @Test
    fun mesSemFavoritaEsvaziaAPlaylist() {
        // Janela rolante de verdade: sem curtida nenhuma nos últimos 30 dias, tudo que está
        // na playlist sai — o contrário viraria acúmulo permanente (cópia da aba Favoritas).
        val a = song()
        val b = song()
        val plan = MonthFavsRules.plan(listOf(a, b), emptyList())
        assertTrue(plan.add.isEmpty())
        assertEquals(listOf(a.id, b.id), plan.removeIds)
    }

    @Test
    fun playlistVaziaENadaAAdicionarNaoGeneraEscrita() {
        // O primeiro arranque do app: a playlist nasce vazia e ainda não há curtidas.
        val plan = MonthFavsRules.plan(emptyList(), emptyList())
        assertTrue(plan.add.isEmpty())
        assertTrue(plan.removeIds.isEmpty())
    }
}