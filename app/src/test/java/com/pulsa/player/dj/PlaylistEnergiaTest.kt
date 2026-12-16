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
        val pool = listOf(
            song(1, "calma"),   // 80 BPM -> warm-up
            song(2, "forte"),   // 150 BPM -> pico
            song(3, "medio"),   // 100 BPM -> cool-down (85-130) - overlaps warm-up but 100 is in warm-up too
            song(4, "rapido"),  // 170 BPM -> pico
            song(5, "devagar")  // 90 BPM -> warm-up
        )
        val bpms = mapOf(
            1L to 80f, 2L to 150f, 3L to 100f, 4L to 170f, 5L to 90f
        )
        val resultado = PlaylistEnergia.sequencia(pool, bpms)

        // warm-up primeiro: 90, 80, 100
        assertEquals("devagar", resultado[0].title)  // 90
        assertEquals("calma", resultado[1].title)    // 80
        assertEquals("medio", resultado[2].title)    // 100
        // pico: 150, 170
        assertEquals("forte", resultado[3].title)    // 150
        assertEquals("rapido", resultado[4].title)   // 170
    }

    @Test
    fun faixasSemBpmVaoParaFinal() {
        val pool = listOf(
            song(1, "comBpm"),
            song(2, "semBpm")
        )
        val bpms = mapOf(1L to 100f)  // só a 1 tem BPM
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
        val bpms = mapOf(1L to 80f, 2L to 150f, 3L to 100f)
        val classificacao = PlaylistEnergia.classificar(pool, bpms)

        // warm-up: a (80), c (100)
        assertEquals(PlaylistEnergia.GrupoEnergia.WARM_UP, classificacao[0].grupo)
        assertEquals(PlaylistEnergia.GrupoEnergia.WARM_UP, classificacao[1].grupo)
        // pico: b (150)
        assertEquals(PlaylistEnergia.GrupoEnergia.PICO, classificacao[2].grupo)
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
