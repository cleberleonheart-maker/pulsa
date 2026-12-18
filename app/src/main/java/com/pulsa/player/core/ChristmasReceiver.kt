package com.pulsa.player.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ChristmasReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ChristmasLauncher.sync(context)
    }
}
