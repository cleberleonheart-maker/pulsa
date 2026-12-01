package com.pulsa.player.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.pulsa.player.R
import com.pulsa.player.core.Settings
import org.json.JSONObject

object SoundProfiles {

    enum class Output(val key: String) {
        SPEAKER("speaker"),
        WIRED("wired"),
        BLUETOOTH("bluetooth"),
        USB("usb"),
        OTHER("other");

        companion object {
            fun fromKey(key: String?): Output? = values().firstOrNull { it.key == key }
        }
    }

    data class Profile(
        val quality: String = Settings.QUALITY_DEFAULT,
        val equalizerOn: Boolean = false,
        val customEqOn: Boolean = false,
        val customEqBands: String = "0,0,0,0,0",
        val audio8d: Boolean = false,
        val spatial3d: Boolean = false,
        val spatial3dDepth: Int = 60,
        val surround: Boolean = false,
        val surroundIntensity: Int = 50,
        val crossfade: String = Settings.CROSSFADE_OFF
    ) {
        fun restore(context: Context) {
            Settings.setAudioQuality(context, quality)
            Settings.setEqualizerOn(context, equalizerOn)
            Settings.setCustomEqOn(context, customEqOn)
            Settings.setCustomEqBands(context, customEqBands)
            Settings.setAudio8d(context, audio8d)
            Settings.setSpatial3d(context, spatial3d)
            Settings.setSpatial3dDepth(context, spatial3dDepth)
            Settings.setSurround(context, surround)
            Settings.setSurroundIntensity(context, surroundIntensity)
            Settings.setCrossfade(context, crossfade)
        }

        internal fun toJson(): JSONObject = JSONObject().apply {
            put("quality", quality)
            put("equalizer_on", equalizerOn)
            put("custom_eq_on", customEqOn)
            put("custom_eq_bands", customEqBands)
            put("audio_8d", audio8d)
            put("spatial_3d", spatial3d)
            put("spatial_3d_depth", spatial3dDepth)
            put("surround", surround)
            put("surround_intensity", surroundIntensity)
            put("crossfade", crossfade)
        }

        companion object {
            internal fun fromJson(obj: JSONObject): Profile = Profile(
                quality = obj.optString("quality", "").takeIf { it.isNotBlank() }
                    ?: Settings.QUALITY_DEFAULT,
                equalizerOn = obj.optBoolean("equalizer_on", false),
                customEqOn = obj.optBoolean("custom_eq_on", false),
                customEqBands = obj.optString("custom_eq_bands", "").takeIf { it.isNotBlank() }
                    ?: "0,0,0,0,0",
                audio8d = obj.optBoolean("audio_8d", false),
                spatial3d = obj.optBoolean("spatial_3d", false),
                spatial3dDepth = obj.optInt("spatial_3d_depth", 60).coerceIn(0, 100),
                surround = obj.optBoolean("surround", false),
                surroundIntensity = obj.optInt("surround_intensity", 50).coerceIn(0, 100),
                crossfade = obj.optString("crossfade", "").takeIf { it.isNotBlank() }
                    ?: Settings.CROSSFADE_OFF
            )
        }
    }

    fun currentOutput(context: Context): Output {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return Output.SPEAKER
        val devices = runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: return Output.SPEAKER
        val outputs = devices.filter { it.isSink }
            .map { outputForDeviceType(it.type) }
            .toSet()
        return when {
            Output.USB in outputs -> Output.USB
            Output.BLUETOOTH in outputs -> Output.BLUETOOTH
            Output.WIRED in outputs -> Output.WIRED
            Output.SPEAKER in outputs -> Output.SPEAKER
            else -> outputs.firstOrNull() ?: Output.SPEAKER
        }
    }

    fun outputForDeviceType(type: Int): Output = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> Output.SPEAKER
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_AUX_LINE -> Output.WIRED
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> Output.BLUETOOTH
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> Output.USB
        else -> Output.OTHER
    }

    fun profiles(context: Context): Map<Output, Profile> =
        fromJson(Settings.soundProfilesJson(context))

    fun profile(context: Context, output: Output): Profile? = profiles(context)[output]

    fun save(context: Context, output: Output, profile: Profile) {
        val next = profiles(context).toMutableMap()
        next[output] = profile
        Settings.setSoundProfilesJson(context, toJson(next))
    }

    fun remove(context: Context, output: Output): Boolean {
        val current = profiles(context)
        if (output !in current) return false
        val next = current.toMutableMap()
        next.remove(output)
        Settings.setSoundProfilesJson(context, toJson(next))
        return true
    }

    fun capture(context: Context): Profile = Profile(
        quality = Settings.audioQuality(context),
        equalizerOn = Settings.equalizerOn(context),
        customEqOn = Settings.customEqOn(context),
        customEqBands = Settings.customEqBands(context),
        audio8d = Settings.audio8d(context),
        spatial3d = Settings.spatial3d(context),
        spatial3dDepth = Settings.spatial3dDepth(context),
        surround = Settings.surround(context),
        surroundIntensity = Settings.surroundIntensity(context),
        crossfade = Settings.crossfade(context)
    )

    fun applyForCurrentOutput(context: Context): Output? {
        if (!Settings.soundProfilesAuto(context)) return null
        val output = currentOutput(context)
        val saved = profile(context, output) ?: return null
        saved.restore(context)
        return output
    }

    fun labelRes(output: Output): Int = when (output) {
        Output.SPEAKER -> R.string.sound_output_speaker
        Output.WIRED -> R.string.sound_output_wired
        Output.BLUETOOTH -> R.string.sound_output_bluetooth
        Output.USB -> R.string.sound_output_usb
        Output.OTHER -> R.string.sound_output_other
    }

    fun toJson(profiles: Map<Output, Profile>): String = JSONObject().apply {
        for (output in Output.values()) {
            profiles[output]?.let { put(output.key, it.toJson()) }
        }
    }.toString()

    fun fromJson(raw: String?): Map<Output, Profile> {
        val root = runCatching { JSONObject(raw ?: "") }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<Output, Profile>()
        for (output in Output.values()) {
            val obj = root.optJSONObject(output.key) ?: continue
            out[output] = Profile.fromJson(obj)
        }
        return out
    }
}
