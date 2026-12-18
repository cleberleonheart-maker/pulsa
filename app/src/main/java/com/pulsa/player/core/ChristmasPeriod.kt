package com.pulsa.player.core

import java.time.LocalDate
import java.time.ZonedDateTime

/** Janela anual da decoração: de 1º de dezembro até 25/12 às 00:00, no fuso local. */
object ChristmasPeriod {

    fun isActive(now: ZonedDateTime = ZonedDateTime.now()): Boolean =
        now.monthValue == 12 && now.dayOfMonth < 25

    /** Próxima entrada ou saída da janela, usada para atualizar também com o app fechado. */
    fun nextTransition(now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime {
        val start = atMidnight(now.year, 1, now)
        val end = atMidnight(now.year, 25, now)
        return when {
            now.isBefore(start) -> start
            now.isBefore(end) -> end
            else -> atMidnight(now.year + 1, 1, now)
        }
    }

    private fun atMidnight(year: Int, day: Int, reference: ZonedDateTime): ZonedDateTime =
        LocalDate.of(year, 12, day).atStartOfDay(reference.zone)
}
