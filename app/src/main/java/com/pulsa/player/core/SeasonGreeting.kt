package com.pulsa.player.core

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pulsa.player.R
import java.time.LocalDate

/** Saudação da estação, com título e texto prontos para o diálogo. */
data class Greeting(val title: String, val message: String)

object SeasonGreeting {

    private const val PREF = "pulsa_season_greeting"
    private const val KEY = "last_greeting_day"

    /**
     * "Feliz Natal" até o fim de 25 de dezembro e "Feliz Ano Novo" na semana seguinte;
     * fora das janelas, não há saudação nenhuma.
     */
    fun greeting(context: Context): Greeting? {
        val titleRes: Int
        val messageRes: Int
        when (SeasonPeriod.greeting()) {
            Season.CHRISTMAS -> {
                titleRes = R.string.season_greeting_christmas_title
                messageRes = R.string.season_greeting_christmas_message
            }
            Season.NEW_YEAR -> {
                titleRes = R.string.season_greeting_new_year_title
                messageRes = R.string.season_greeting_new_year_message
            }
            Season.NONE -> return null
        }
        return Greeting(context.getString(titleRes), context.getString(messageRes))
    }

    /**
     * Mostra a saudação uma vez por dia na entrada do app. [skip] evita um segundo
     * diálogo em cima do changelog, que já carrega a saudação.
     */
    fun showOncePerDay(context: Context, skip: Boolean) {
        if (skip) return
        val greeting = greeting(context) ?: return
        try {
            val prefs = DataStorePreferences.preferences(context, PREF)
            val today = LocalDate.now().toEpochDay()
            if (prefs.getLong(KEY, Long.MIN_VALUE) == today) return
            prefs.edit().putLong(KEY, today).apply()
            MaterialAlertDialogBuilder(context)
                .setTitle(greeting.title)
                .setMessage(greeting.message)
                .setPositiveButton(R.string.close, null)
                .show()
        } catch (t: Throwable) {
        }
    }
}
