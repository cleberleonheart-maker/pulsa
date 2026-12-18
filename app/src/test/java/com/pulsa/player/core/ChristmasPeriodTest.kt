package com.pulsa.player.core

import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChristmasPeriodTest {
    private val zone: ZoneId = ZoneId.of("America/Sao_Paulo")

    private fun at(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0) =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)

    @Test
    fun decoracaoValeSomenteDePrimeiroAteVinteEQuatro() {
        assertFalse(ChristmasPeriod.isActive(at(2026, 11, 30, 23, 59)))
        assertTrue(ChristmasPeriod.isActive(at(2026, 12, 1)))
        assertTrue(ChristmasPeriod.isActive(at(2026, 12, 24, 23, 59)))
        assertFalse(ChristmasPeriod.isActive(at(2026, 12, 25)))
        assertFalse(ChristmasPeriod.isActive(at(2026, 12, 26)))
        assertFalse(ChristmasPeriod.isActive(at(2027, 1, 1)))
        assertTrue(ChristmasPeriod.isActive(at(2027, 12, 1)))
    }

    @Test
    fun viradaUsaOFusoDoAparelho() {
        val instant = ZonedDateTime.of(2026, 12, 25, 2, 0, 0, 0, ZoneOffset.UTC)
        assertTrue(ChristmasPeriod.isActive(instant.withZoneSameInstant(zone)))
        assertFalse(ChristmasPeriod.isActive(instant))
    }

    @Test
    fun proximaTransicaoLigaEDesligaNosLimites() {
        assertEquals(at(2026, 12, 1), ChristmasPeriod.nextTransition(at(2026, 11, 30)))
        assertEquals(at(2026, 12, 25), ChristmasPeriod.nextTransition(at(2026, 12, 17)))
        assertEquals(at(2027, 12, 1), ChristmasPeriod.nextTransition(at(2026, 12, 25)))
        assertEquals(at(2027, 12, 1), ChristmasPeriod.nextTransition(at(2027, 6, 10)))
    }
}
