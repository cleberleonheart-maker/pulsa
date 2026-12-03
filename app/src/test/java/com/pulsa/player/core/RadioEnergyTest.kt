package com.pulsa.player.core

import com.pulsa.player.dj.DjEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioEnergyTest {

    private fun station(name: String, genre: String) = UserStation(name, genre, "http://$name")

    @Test
    fun rockEDanceSaoWild() {
        assertEquals(DjEngine.Intensity.WILD, RadioEnergy.intensity(station("Rock", "rock classico")))
        assertEquals(DjEngine.Intensity.WILD, RadioEnergy.intensity(station("Dance", "electronic dance")))
    }

    @Test
    fun jazzENoticiasSaoCalm() {
        assertEquals(DjEngine.Intensity.CALM, RadioEnergy.intensity(station("Jazz", "jazz smooth")))
        assertEquals(DjEngine.Intensity.CALM, RadioEnergy.intensity(station("News", "noticias")))
    }

    @Test
    fun filtroPorEnergiaPriorizaAlvo() {
        val stations = listOf(
            station("Rock", "rock"),
            station("Jazz", "jazz"),
            station("Pop", "pop"),
            station("Metal", "metal"),
            station("Lounge", "lounge"),
        )
        val wild = RadioEnergy.filterByEnergy(stations, DjEngine.Intensity.WILD, minSize = 2)
        assertTrue(wild.first().name == "Rock" || wild.first().name == "Metal")
        assertTrue(wild.any { it.name == "Rock" })
    }

    @Test
    fun filtroCompletaQuandoPoucasCasam() {
        val stations = listOf(station("Rock", "rock"), station("Pop", "pop"))
        val calm = RadioEnergy.filterByEnergy(stations, DjEngine.Intensity.CALM, minSize = 2)
        assertEquals(2, calm.size)
    }
}
