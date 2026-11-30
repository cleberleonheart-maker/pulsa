package com.pulsa.player.util

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * Detecção de hardware para o modo "TV": o mesmo APK roda em celular, Android TV, Leanback e
 * Android Automotive. O `UiModeManager` sozinho não basta — no carro e em alguns devices
 * Leanback o modo reportado continua `NORMAL`, mas não há toque e o D-pad é a entrada real.
 */
object UiMode {

    fun isTv(context: Context): Boolean {
        val manager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (manager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val features = context.packageManager
        return features.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            features.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)
    }
}
