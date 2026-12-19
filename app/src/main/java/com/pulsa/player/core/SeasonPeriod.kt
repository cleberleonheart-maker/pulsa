package com.pulsa.player.core

import java.time.LocalDate
import java.time.ZonedDateTime

/** Estação do ano que o app decora: Natal, Ano Novo ou nada. */
enum class Season { CHRISTMAS, NEW_YEAR, NONE }

/**
 * Duas janelas anuais, sempre no fuso local do aparelho:
 *
 * - Natal: de 1º de dezembro até 00:00 do dia 25. A decoração natalina some na virada,
 *   como combinado; o dia 25 inteiro ainda é de Natal na voz do app.
 * - Ano Novo: da virada do dia 25 até o fim de 1º de janeiro, com fogos e confetes.
 */
object SeasonPeriod {

    fun season(now: ZonedDateTime = ZonedDateTime.now()): Season = when {
        isChristmas(now) -> Season.CHRISTMAS
        isNewYear(now) -> Season.NEW_YEAR
        else -> Season.NONE
    }

    /** Decoração de Natal: some às 00:00 de 25 de dezembro. */
    fun isChristmas(now: ZonedDateTime = ZonedDateTime.now()): Boolean =
        now.monthValue == 12 && now.dayOfMonth < 25

    /** Semana de Ano Novo: da virada do dia 25 até o fim de 1º de janeiro. */
    fun isNewYear(now: ZonedDateTime = ZonedDateTime.now()): Boolean =
        (now.monthValue == 12 && now.dayOfMonth >= 25) || (now.monthValue == 1 && now.dayOfMonth == 1)

    /**
     * Estação que a saudação usa, que não é a mesma da decoração: a saudação de Natal
     * atravessa o dia 25 inteiro, e a de Ano Novo começa no dia seguinte.
     */
    fun greeting(now: ZonedDateTime = ZonedDateTime.now()): Season = when {
        now.monthValue == 12 && now.dayOfMonth <= 25 -> Season.CHRISTMAS
        now.monthValue == 12 && now.dayOfMonth >= 26 -> Season.NEW_YEAR
        now.monthValue == 1 && now.dayOfMonth == 1 -> Season.NEW_YEAR
        else -> Season.NONE
    }

    /** Próxima virada de decoração, usada para atualizar também com o app fechado. */
    fun nextTransition(now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime {
        val boundaries = mutableListOf<ZonedDateTime>()
        for (year in now.year - 1..now.year + 1) {
            boundaries += atMidnight(year, 12, 1, now)
            boundaries += atMidnight(year, 12, 25, now)
            boundaries += LocalDate.of(year + 1, 1, 2).atStartOfDay(now.zone)
        }
        return boundaries.filter { it.isAfter(now) }.minOrNull()
            ?: atMidnight(now.year + 1, 12, 1, now)
    }

    private fun atMidnight(year: Int, month: Int, day: Int, reference: ZonedDateTime): ZonedDateTime =
        LocalDate.of(year, month, day).atStartOfDay(reference.zone)
}
