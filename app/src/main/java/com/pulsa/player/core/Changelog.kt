package com.pulsa.player.core

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pulsa.player.BuildConfig
import com.pulsa.player.R

object Changelog {

    private const val PREF = "pulsa_last_changelog"
    private const val KEY = "last_shown_code"
    private const val PREF_INSTALL = "pulsa_last_installed"
    private const val KEY_INSTALL = "last_installed_code"

    /** Abre o changelog quando a versão mudou; devolve true se o diálogo apareceu. */
    fun check(context: Context): Boolean {
        try {
            val prefs = DataStorePreferences.preferences(context, PREF)
            val last = prefs.getLong(KEY, 0L)
            if (last >= BuildConfig.VERSION_CODE.toLong()) return false
            prefs.edit().putLong(KEY, BuildConfig.VERSION_CODE.toLong()).apply()
            show(context)
            return true
        } catch (t: Throwable) {
        }
        return false
    }

    /** Avisa que o app foi atualizado; devolve true se o diálogo apareceu. */
    fun checkUpdated(context: Context): Boolean {
        try {
            val prefs = DataStorePreferences.preferences(context, PREF_INSTALL)
            val last = prefs.getLong(KEY_INSTALL, 0L)
            val current = BuildConfig.VERSION_CODE.toLong()
            if (last == 0L) {
                prefs.edit().putLong(KEY_INSTALL, current).apply()
                return false
            }
            if (current > last) {
                prefs.edit().putLong(KEY_INSTALL, current).apply()
                showUpdated(context)
                return true
            }
        } catch (t: Throwable) {
        }
        return false
    }

    fun showUpdated(context: Context) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.update_installed)
            .setMessage(context.getString(
                R.string.update_installed_message,
                try {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                } catch (t: Throwable) {
                    ""
                }
            ))
            .setPositiveButton(R.string.close, null)
            .show()
    }

    fun show(context: Context) {
        val greeting = SeasonGreeting.greeting(context)
        val changes = context.getString(R.string.changelog)
        val builder = MaterialAlertDialogBuilder(context)
        if (greeting == null) {
            builder.setTitle(R.string.changelog_title)
            builder.setMessage(changes)
        } else {
            // Na temporada, o changelog abre com a saudação e as novidades logo abaixo.
            builder.setTitle(greeting.title)
            builder.setMessage(greeting.message + "\n\n" + changes)
        }
        builder
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
