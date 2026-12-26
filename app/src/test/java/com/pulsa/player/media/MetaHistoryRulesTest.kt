package com.pulsa.player.media

import org.junit.Assert.assertEquals
import org.junit.Test

class MetaHistoryRulesTest {

    @Test
    fun dentroDoTetoPorFaixaNaoTiraNada() {
        assertEquals(emptyList<Long>(), MetaHistoryRules.idsOverPerSongCap(emptyList()))
        assertEquals(emptyList<Long>(), MetaHistoryRules.idsOverPerSongCap(listOf(9L, 8L)))
        // Exatamente no teto: nada sai.
        val cinco = listOf(5L, 4L, 3L, 2L, 1L)
        assertEquals(emptyList<Long>(), MetaHistoryRules.idsOverPerSongCap(cinco))
    }

    @Test
    fun acimaDoTetoPorFaixaSaiOsMaisAntigos() {
        // Ids mais recentes primeiro: o que passa da 5ª posição é o mais antigo.
        val ids = listOf(9L, 8L, 7L, 6L, 5L, 4L, 3L, 2L)
        assertEquals(listOf(4L, 3L, 2L), MetaHistoryRules.idsOverPerSongCap(ids))
    }

    @Test
    fun tetoGlobalNuncaFicaNegativo() {
        assertEquals(0, MetaHistoryRules.globalCapDeletes(0))
        assertEquals(0, MetaHistoryRules.globalCapDeletes(150))
        assertEquals(0, MetaHistoryRules.globalCapDeletes(200))
    }

    @Test
    fun tetoGlobalCasaASobraExata() {
        assertEquals(1, MetaHistoryRules.globalCapDeletes(201))
        assertEquals(57, MetaHistoryRules.globalCapDeletes(257))
    }

    @Test
    fun constantesSaoAsQueOsDocsPrometem() {
        assertEquals(5, MetaHistoryRules.PER_SONG)
        assertEquals(200, MetaHistoryRules.GLOBAL_CAP)
    }
}
