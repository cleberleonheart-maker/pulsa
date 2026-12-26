package com.pulsa.player.dj

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat

/**
 * Grava a palavra de ativação do usuário e devolve a amostra de energia.
 *
 * A parte do Android: microfone, permissão e liberação. O que se decide com o áudio
 * gravado (envelope, formato guardado, comparação) é do [HotwordWordMatcher] e do
 * [HotwordSample], que são puros — aqui só entra o `AudioRecord`, no mesmo padrão do
 * `captureWav` do `DjRecognizer` (checagem de permissão antes, `STATE_INITIALIZED`,
 * leitura em bloco e `release` em todo caminho).
 *
 * 16 kHz é de propósito: é a taxa padrão de voz, custa menos CPU que 44,1 kHz e o
 * envelope do matcher (janelas de 50 ms) não ganha nada com taxa maior — a palavra é
 * ritmo de energia, não timbre.
 */
object HotwordRecorder {

    const val SAMPLE_RATE = 16000

    /** Janela de gravação: uma palavra cabe folgado, e mais que isso só atrai ruído. */
    const val RECORD_MS = 3000L

    /**
     * Pico mínimo (de 32767) para aceitar a gravação. Abaixo disso é sala vazia: uma
     * amostra de ruído correlaciona com o próprio ruído ao vivo e a palavra acordaria
     * sozinha. É heurística — a validação honesta é no aparelho, com música tocando.
     */
    private const val MIN_PEAK = 1200

    /**
     * Grava [RECORD_MS] e devolve a amostra, ou `null` quando o microfone falhou, a
     * permissão não foi dada, ou ninguém falou (silêncio/ruído baixo).
     *
     * Nunca lança: chamador (o diálogo nas Configurações) só traduz `null` em aviso.
     */
    fun record(context: Context): HotwordSample.Sample? {
        val pcm = capture(context, RECORD_MS) ?: return null
        var peak = 0
        for (s in pcm) {
            val a = Math.abs(s.toInt())
            if (a > peak) peak = a
        }
        if (peak < MIN_PEAK) return null

        val envelope = HotwordWordMatcher.envelope(pcm, SAMPLE_RATE)
        if (envelope.isEmpty()) return null
        return HotwordSample.Sample(SAMPLE_RATE, envelope)
    }

    /** Captura sem limiar de pico, para o diagnóstico medir ruído até em sala silenciosa. */
    fun probe(context: Context, durationMs: Long = 1000L): ShortArray? =
        capture(context, durationMs.coerceIn(200L, RECORD_MS))

    private fun capture(context: Context, durationMs: Long): ShortArray? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (t: Throwable) {
            return null
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            return null
        }
        val total = (SAMPLE_RATE.toLong() * durationMs / 1000).toInt()
        val pcm = ShortArray(total)
        val buf = ShortArray(minBuf / 2)
        try {
            record.startRecording()
            var read = 0
            while (read < total) {
                val n = record.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                if (n < 0) throw IllegalStateException("mic read failed ($n)")
                if (n == 0) continue
                buf.copyInto(pcm, read, 0, n.coerceAtMost(total - read))
                read += n
            }
        } catch (t: Throwable) {
            runCatching { record.stop() }
            runCatching { record.release() }
            return null
        }
        runCatching { record.stop() }
        runCatching { record.release() }
        return pcm
    }
}