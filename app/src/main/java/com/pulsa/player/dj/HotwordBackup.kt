package com.pulsa.player.dj

import org.json.JSONObject

/**
 * Transporte da palavra de ativação no backup portátil.
 *
 * Só entra no arquivo o envelope revalidado por [HotwordSample.decode] e reemitido em
 * formato canônico: um texto de backup pode ser editado à mão ou vir de versão antiga, e
 * nunca deve virar crash nem amostra corrompida no aparelho novo. Áudio nunca é incluído.
 */
object HotwordBackup {

    const val KEY_SAMPLE = "hotword_sample"
    const val KEY_ENABLED = "hotword_enabled"

    data class Restored(val sample: String, val enabled: Boolean)

    fun attach(backup: JSONObject, rawSample: String, enabled: Boolean) {
        val valid = HotwordSample.decode(rawSample) ?: return
        backup.put(KEY_SAMPLE, HotwordSample.encode(valid.sampleRate, valid.envelope))
        backup.put(KEY_ENABLED, enabled)
    }

    fun read(backup: JSONObject?): Restored? {
        if (backup == null) return null
        val raw = (backup.opt(KEY_SAMPLE) as? String) ?: return null
        val valid = HotwordSample.decode(raw) ?: return null
        return Restored(
            HotwordSample.encode(valid.sampleRate, valid.envelope),
            backup.optBoolean(KEY_ENABLED, true)
        )
    }
}
