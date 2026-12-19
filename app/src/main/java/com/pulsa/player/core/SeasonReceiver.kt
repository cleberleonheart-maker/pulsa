package com.pulsa.player.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class SeasonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SeasonLauncher.sync(context)
    }
}
