package com.pulsa.player.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** Alterna o ícone sazonal e reavalia a virada mesmo quando o processo está fechado. */
object SeasonLauncher {
    const val ACTION_REFRESH = "com.pulsa.player.action.REFRESH_SEASON"

    private const val NORMAL_ALIAS = ".Launcher"
    private const val CHRISTMAS_ALIAS = ".ChristmasLauncher"
    private const val NEW_YEAR_ALIAS = ".NewYearLauncher"
    private const val REQUEST_CODE = 2512

    fun sync(context: Context) {
        val app = context.applicationContext
        applyIcon(app, SeasonPeriod.season())
        scheduleNextTransition(app)
    }

    private fun applyIcon(context: Context, season: Season) {
        // Primeiro habilita o novo alias; assim nunca há um instante sem entrada no launcher.
        val active = when (season) {
            Season.CHRISTMAS -> CHRISTMAS_ALIAS
            Season.NEW_YEAR -> NEW_YEAR_ALIAS
            Season.NONE -> NORMAL_ALIAS
        }
        setEnabled(context, active, true)
        setEnabled(context, NORMAL_ALIAS, active == NORMAL_ALIAS)
        setEnabled(context, CHRISTMAS_ALIAS, active == CHRISTMAS_ALIAS)
        setEnabled(context, NEW_YEAR_ALIAS, active == NEW_YEAR_ALIAS)
    }

    private fun setEnabled(context: Context, alias: String, enabled: Boolean) {
        val component = ComponentName(context, context.packageName + alias)
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        if (context.packageManager.getComponentEnabledSetting(component) == state) return
        context.packageManager.setComponentEnabledSetting(
            component,
            state,
            PackageManager.DONT_KILL_APP
        )
    }

    private fun scheduleNextTransition(context: Context) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val operation = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, SeasonReceiver::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = SeasonPeriod.nextTransition().toInstant().toEpochMilli()
        alarm.cancel(operation)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
        } else {
            // Sem a permissão especial, o sistema pode atrasar um pouco; o próximo arranque
            // ou uma mudança de data/fuso sincroniza novamente, sem impedir a decoração.
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
        }
    }
}
