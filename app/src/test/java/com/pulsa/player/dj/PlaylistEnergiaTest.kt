package com.pulsa.player.dj

import com.pulsa.player.model.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistEnergiaTest {

    private fun song(id: Long, title: String): Song =
        Song(id = id, title = title, artist = "Artista", album = "Album",
            albumId = 0L, durationMs = 200_000L, path = "/musica/$title.mp3", year = 2026)

    @Test
    fun curvaTemOrdemWarmUpPicoCoolDown() {
        // BPMs que caem em um grupo cada (sem sobreposição):
        // 75 -> warm-up (70-105), não em cool-down (85-130)
        // 150 -> pico (120-185), não em cool-down (85-130)
        // 110 -> cool-down (85-130), não em warm-up (70-105)
        val pool = listOf(
            song(1, "forte"),    // 150 -> pico
            song(2, "calma"),    // 75  -> warm-up
            song(3, "medio"),    // 110 -> cool-down
        )
        val bpms = mapOf(1L to 150f, 2L to 75f, 3L to 110f)
        val resultado = PlaylistEnergia.sequencia(pool, bpms)

        assertEquals(3, resultado.size)
        // warm-up primeiro
        assertEquals("calma", resultado[0].title)
        // pico depois
        assertEquals("forte", resultado[1].title)
        // cool-down por último
        assertEquals("medio", resultado[2].title)
    }

    @Test
    fun faixasSemBpmVaoParaFinal() {
        val pool = listOf(
            song(1, "comBpm"),
            song(2, "semBpm")
        )
        val bpms = mapOf(1L to 100f)  // 100 está em warm-up (70-105)
        val resultado = PlaylistEnergia.sequencia(pool, bpms)

        assertEquals(2, resultado.size)
        assertEquals("comBpm", resultado[0].title)
        assertEquals("semBpm", resultado[1].title)
    }

    @Test
    fun poolVazioDevolveVazio() {
        assertEquals(0, PlaylistEnergia.sequencia(emptyList(), emptyMap()).size)
    }

    @Test
    fun classificacaoMantemGrupos() {
        val pool = listOf(
            song(1, "a"), song(2, "b"), song(3, "c")
        )
        val bpms = mapOf(1L to 80f, 2L to 150f, 3L to 110f)
        val classificacao = PlaylistEnergia.classificar(pool, bpms)

        // 80: warm-up (70-105), não em cool-down (85-130)
        // 150: pico (120-185), não em cool-down (85-130)
        // 110: cool-down (85-130), não em warm-up (70-105)
        assertEquals(PlaylistEnergia.GrupoEnergia.WARM_UP, classificacao[0].grupo)
        assertEquals(PlaylistEnergia.GrupoEnergia.PICO, classificacao[1].grupo)
        assertEquals(PlaylistEnergia.GrupoEnergia.COOL_DOWN, classificacao[2].grupo)
    }

    @Test
    fun bpmZeroOuNaoEncontradoVaiParaSemEnergia() {
        val pool = listOf(
            song(1, "semRegistro"),  // não está no map
            song(2, "bpmZero")       // BPM = 0
        )
        val bpms = mapOf(2L to 0f)
        val resultado = PlaylistEnergia.classificar(pool, bpms)

        // Ambas vão para o final (COOL_DOWN como placeholder sem energia)
        assertEquals(2, resultado.size)
        assertEquals(0f, resultado[0].bpm)
        assertEquals(0f, resultado[1].bpm)
    }
}
