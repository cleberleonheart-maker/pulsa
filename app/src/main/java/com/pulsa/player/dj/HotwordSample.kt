package com.pulsa.player.dj

import java.util.Locale

/**
 * A palavra de ativação gravada pelo usuário, como amostra guardável.
 *
 * **Por que puro:** serializar/deserializar o envelope é decidir formato e validação,
 * sem Android, sem microfone, sem aparelho — a mesma separação do
 * [HotwordWordMatcher], que é o que permite testar sem emulador.
 *
 * O que se guarda é **só o desenho de energia** (o envelope de 50 ms do matcher), nunca
 * o áudio: a amostra não dá para reproduzir como voz, e é isso que torna o recurso
 * defensável em privacidade. O formato é texto (`pw1|16000|0.123,0.456,...`) e não
 * binário porque mora nas prefs DataStore junto do resto das configurações, e texto se
 * lê e se depura (um backup antigo, um log, um `adb`).
 *
 * A decodificação é desconfiada de propósito: prefs podem vir de backup de outro
 * aparelho, de versão antiga ou de mão. Qualquer coisa fora do formato esperado vira
 * `null` — e quem decodifica trata `null` como "sem palavra gravada", nunca como crash.
 */
object HotwordSample {

    /** Teto de janelas: 200 × 50 ms = 10 s. Uma palavra tem 1–3 s; o teto é generoso. */
    const val MAX_WINDOWS = 200

    private const val VERSION = "pw1"
    private const val MIN_RATE = 8000
    private const val MAX_RATE = 48000

    /** A amostra gravada: a taxa de amostragem e o envelope normalizado (0..1). */
    data class Sample(val sampleRate: Int, val envelope: FloatArray)

    /**
     * Grava a amostra como texto.
     *
     * `Locale.ROOT` é obrigatório, não detalhe: no locale padrão do pt-BR o `%.3f`
     * escreveria vírgula decimal, e a vírgula é o separador da lista — a amostra voltaria
     * corrompida (e o parser rejeitaria tudo, ou pior, aceitaria números errados).
     */
    fun encode(sampleRate: Int, envelope: FloatArray): String {
        val sb = StringBuilder(VERSION.length + 16 + envelope.size * 8)
        sb.append(VERSION).append('|').append(sampleRate).append('|')
        for (i in envelope.indices) {
            if (i > 0) sb.append(',')
            sb.append(String.format(Locale.ROOT, "%.3f", envelope[i]))
        }
        return sb.toString()
    }

    /**
     * Lê a amostra de volta; `null` quando o texto não é uma amostra válida.
     *
     * Vale para envelope vazio, versão desconhecida, taxa fora do que o
     * [HotwordWordMatcher] sabe analisar, mais janelas que [MAX_WINDOWS] e qualquer valor
     * que não seja um float finito entre 0 e 1 (o envelope é normalizado pelo pico).
     */
    fun decode(text: String): Sample? {
        if (text.isEmpty()) return null
        val parts = text.split('|')
        if (parts.size != 3 || parts[0] != VERSION) return null
        val rate = parts[1].toIntOrNull() ?: return null
        if (rate < MIN_RATE || rate > MAX_RATE) return null
        if (parts[2].isEmpty()) return null
        val values = parts[2].split(',')
        if (values.size > MAX_WINDOWS) return null
        val envelope = FloatArray(values.size)
        for (i in values.indices) {
            val v = values[i].toFloatOrNull() ?: return null
            if (v.isNaN() || v.isInfinite() || v < 0f || v > 1f) return null
            envelope[i] = v
        }
        if (envelope.isEmpty()) return null
        return Sample(rate, envelope)
    }
}