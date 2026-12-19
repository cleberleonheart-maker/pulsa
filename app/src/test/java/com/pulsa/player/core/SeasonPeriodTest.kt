package com.pulsa.player.core

import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeasonPeriodTest {
    private val zone: ZoneId = ZoneId.of("America/Sao_Paulo")

    private fun at(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0) =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)

    @Test
    fun decoracaoDeNatalValeSomenteDePrimeiroAteVinteEQuatro() {
        assertFalse(SeasonPeriod.isChristmas(at(2026, 11, 30, 23, 59)))
        assertTrue(SeasonPeriod.isChristmas(at(2026, 12, 1)))
        assertTrue(SeasonPeriod.isChristmas(at(2026, 12, 24, 23, 59)))
        assertFalse(SeasonPeriod.isChristmas(at(2026, 12, 25)))
        assertFalse(SeasonPeriod.isChristmas(at(2027, 1, 1)))
        assertTrue(SeasonPeriod.isChristmas(at(2027, 12, 1)))
    }

    @Test
    fun semanaDeAnoNovoCobreDoDiaVinteECincoAteFimDePrimeiroDeJaneiro() {
        assertFalse(SeasonPeriod.isNewYear(at(2026, 12, 24, 23, 59)))
        assertTrue(SeasonPeriod.isNewYear(at(2026, 12, 25)))
        assertTrue(SeasonPeriod.isNewYear(at(2026, 12, 31, 23, 59)))
        assertTrue(SeasonPeriod.isNewYear(at(2027, 1, 1, 23, 59)))
        assertFalse(SeasonPeriod.isNewYear(at(2027, 1, 2)))
        assertFalse(SeasonPeriod.isNewYear(at(2027, 6, 10)))
    }

    @Test
    fun estacaoTrocaDeNatalParaAnoNovoNaViradaDoDiaVinteECinco() {
        assertEquals(Season.CHRISTMAS, SeasonPeriod.season(at(2026, 12, 24, 23, 59)))
        assertEquals(Season.NEW_YEAR, SeasonPeriod.season(at(2026, 12, 25)))
        assertEquals(Season.NONE, SeasonPeriod.season(at(2027, 1, 2)))
    }

    @Test
    fun saudacaoDeNatalAtravessaODiaVinteECinco() {
        assertEquals(Season.CHRISTMAS, SeasonPeriod.greeting(at(2026, 12, 24, 23, 59)))
        assertEquals(Season.CHRISTMAS, SeasonPeriod.greeting(at(2026, 12, 25, 23, 59)))
        assertEquals(Season.NEW_YEAR, SeasonPeriod.greeting(at(2026, 12, 26)))
        assertEquals(Season.NEW_YEAR, SeasonPeriod.greeting(at(2027, 1, 1, 23, 59)))
        assertEquals(Season.NONE, SeasonPeriod.greeting(at(2027, 1, 2)))
    }

    @Test
    fun viradaUsaOFusoDoAparelho() {
        val instant = ZonedDateTime.of(2026, 12, 25, 2, 0, 0, 0, ZoneOffset.UTC)
        assertTrue(SeasonPeriod.isChristmas(instant.withZoneSameInstant(zone)))
        assertFalse(SeasonPeriod.isChristmas(instant))
    }

    @Test
    fun proximaTransicaoLigaEDesligaNosLimites() {
        assertEquals(at(2026, 12, 1), SeasonPeriod.nextTransition(at(2026, 11, 30)))
        assertEquals(at(2026, 12, 25), SeasonPeriod.nextTransition(at(2026, 12, 17)))
        assertEquals(at(2027, 1, 2), SeasonPeriod.nextTransition(at(2026, 12, 25)))
        assertEquals(at(2027, 1, 2), SeasonPeriod.nextTransition(at(2027, 1, 1, 23, 59)))
        assertEquals(at(2027, 12, 1), SeasonPeriod.nextTransition(at(2027, 6, 10)))
    }
}
