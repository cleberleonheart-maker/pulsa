package com.pulsa.player.dj

/**
 * Diagnóstico de 1 toque da palavra de ativação.
 *
 * A confusão mais comum com a wake word é "não acordou": ou a amostra foi gravada em
 * silêncio/duro demais, ou o ambiente está alto e o microfone do aparelho não separa a voz
 * da música (não há cancelamento de eco). Tudo isso dá para medir sem áudio sair do
 * aparelho — só RMS e formato do envelope.
 */
object WakeWordDiag {

    enum class Level { SILENT, QUIET, GOOD, LOUD }

    const val SILENT_RMS = 400f
    const val QUIET_RMS = 2500f
    const val LOUD_RMS = 12000f

    /** Códigos de dica (a UI traduz para o idioma do app). */
    const val HINT_OFF = "off"
    const val HINT_MISSING = "missing"
    const val HINT_SHORT = "short"
    const val HINT_FLAT = "flat"
    const val HINT_INVALID = "invalid"
    const val HINT_MUSIC = "music"
    const val HINT_QUIET = "quiet"

    data class Verdict(val level: Level, val rms: Float, val hint: String?)

    fun rms(pcm: ShortArray): Float {
        if (pcm.isEmpty()) return 0f
        var sum = 0.0
        for (s in pcm) {
            val v = s.toDouble()
            sum += v * v
        }
        return Math.sqrt(sum / pcm.size).toFloat()
    }

    fun level(rms: Float): Level = when {
        rms < SILENT_RMS -> Level.SILENT
        rms < QUIET_RMS -> Level.QUIET
        rms < LOUD_RMS -> Level.GOOD
        else -> Level.LOUD
    }

    /** `null` quando a amostra é utilizável; senão um código de dica. */
    fun sampleProblem(raw: String?): String? {
        if (raw.isNullOrBlank()) return HINT_MISSING
        val sample = HotwordSample.decode(raw) ?: return HINT_INVALID
        val env = sample.envelope
        if (env.size < 12) return HINT_SHORT
        var min = 1f
        var max = 0f
        for (v in env) {
            if (v < min) min = v
            if (v > max) max = v
        }
        return if (max - min < 0.12f || max < 0.5f) HINT_FLAT else null
    }

    fun verdict(ambientRms: Float, rawSample: String?, wordOn: Boolean): Verdict {
        val lv = level(ambientRms)
        val hint = when {
            !wordOn -> HINT_OFF
            sampleProblem(rawSample) != null -> sampleProblem(rawSample)
            lv == Level.LOUD -> HINT_MUSIC
            lv == Level.SILENT || lv == Level.QUIET -> HINT_QUIET
            else -> null
        }
        return Verdict(lv, ambientRms, hint)
    }
}
