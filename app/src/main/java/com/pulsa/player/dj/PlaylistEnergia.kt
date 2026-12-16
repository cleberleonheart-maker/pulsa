package com.pulsa.player.dj

import com.pulsa.player.model.Song

/**
 * Agrupamento de músicas por curva de energia (warm-up → pico → cool-down).
 *
 * **Por que puro:** montar a sequência de energia é decidir ordem por BPM, sem Android,
 * sem arquivo, sem banco. O BPM já vem medido por [SongBpm] e guardado em `dj_learn.db`
 * via [SceneBpm.analisarLote]. Esta classe só decide a ordem.
 *
 * A curva segue a lógica das cenas existentes:
 *  - **Warm-up** (70–105 BPM, cena "estudar"): começa calmo para entrar no clima.
 *  - **Pico** (120–185 BPM, cena "malhar"): o auge da energia.
 *  - **Cool-down** (85–130 BPM, cena "viajar"): desce suavemente.
 *
 * Faixas sem BPM conhecido ficam no final, sem atrapalhar a curva.
 */
object PlaylistEnergia {

    /** Uma música já classificada na curva de energia. */
    data class FaixaEnergia(
        val song: Song,
        val bpm: Float,
        val grupo: GrupoEnergia
    )

    /** Os três grupos da curva. */
    enum class GrupoEnergia { WARM_UP, PICO, COOL_DOWN }

    /** Janela de BPM de cada grupo. */
    private fun janela(g: GrupoEnergia): ClosedFloatingPointRange<Float> = when (g) {
        GrupoEnergia.WARM_UP -> 70f..105f
        GrupoEnergia.PICO -> 120f..185f
        GrupoEnergia.COOL_DOWN -> 85f..130f
    }

    /**
     * Classifica cada música do pool em um grupo de energia, ordenada por BPM dentro de
     * cada grupo. Faixas sem BPM vão para o final (grupo indefinido).
     *
     * A ordenação dentro de cada grupo é crescente de BPM: dentro do warm-up começa mais
     * calmo, sobe até o pico, e no cool-down desce novamente.
     */
    fun classificar(pool: List<Song>, bpms: Map<Long, Float>): List<FaixaEnergia> {
        val comBpm = pool.filter { s -> bpms[s.id] ?: 0f > 0f }
        val semBpm = pool.filter { s -> bpms[s.id] ?: 0f <= 0f }

        val classificados = mutableSetOf<Long>()
        val resultado = mutableListOf<FaixaEnergia>()

        // Cada música entra em exatamente um grupo (o primeiro onde encaixa),
        // pois as janelas de BPM se sobrepõem (ex.: 100 está em warm-up e cool-down).
        for (g in listOf(GrupoEnergia.WARM_UP, GrupoEnergia.PICO, GrupoEnergia.COOL_DOWN)) {
            val faixasGrupo = comBpm
                .filter { it -> it.id !in classificados && bpms[it.id]!! in janela(g) }
                .sortedBy { bpms[it.id]!! }
                .map { FaixaEnergia(it, bpms[it.id]!!, g) }
            faixasGrupo.forEach { classificados.add(it.song.id) }
            resultado.addAll(faixasGrupo)
        }

        // Faixas sem BPM: não entram na curva, vão para o final na ordem original.
        val semEnergia = semBpm.map { FaixaEnergia(it, 0f, GrupoEnergia.COOL_DOWN) }
        resultado.addAll(semEnergia)

        return resultado
    }

    /**
     * Devolve apenas as músicas na ordem da curva (warm-up → pico → cool-down), pronta
     * para enfileirar. Usar [classificar] quando precisar do BPM e do grupo de cada uma.
     */
    fun sequencia(pool: List<Song>, bpms: Map<Long, Float>): List<Song> =
        classificar(pool, bpms).map { it.song }
}
