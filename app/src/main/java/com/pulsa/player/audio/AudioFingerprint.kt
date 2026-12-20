package com.pulsa.player.audio

import com.pulsa.player.dj.HotwordWordMatcher
import kotlin.math.abs

/**
 * Fingerprint de áudio para detecção de duplicatas de música.
 *
 * **Por que puro:** gerar e comparar fingerprints de áudio é decidir semelhança de forma
 * de onda, sem Android, sem MediaStore, sem aparelho. O matcher recebe PCM 16-bit já
 * decodificado e devolve se duas faixas soam iguais.
 *
 * O fingerprint é simples: divide o áudio em janelas de 50 ms, calcula o RMS de cada
 * janela (mesmo envelope do [HotwordWordMatcher]), normaliza e amostra em 128 pontos fixos
 * ao longo da faixa. Duas músicas com o mesmo conteúdo (mesmo áudio, tags diferentes,
 * codec diferente, volume diferente) terão envelopes similares.
 *
 * A comparação exige durações parecidas (tolerância de 2 s, mesma regra de [SongKey]) e
 * correlação acima do limiar. Isso evita falsos positivos entre versões diferentes da
 * mesma música (rádio edit vs. álbum ao vivo, por exemplo).
 */
object AudioFingerprint {

    /** Limiar de correlação acima do qual duas faixas são consideradas a mesma música. */
    const val SIMILARITY_THRESHOLD = 0.85f

    /** Quantos pontos amostram o envelope ao longo da faixa (independente da duração). */
    private const val SAMPLE_POINTS = 128

    /** Tolerância de duração para considerar duas faixas como a mesma música (ms). */
    private const val DURATION_TOLERANCE_MS = 2000L

    /** Resultado do fingerprint: amostras do envelope + duração original. */
    data class Fingerprint(
        val samples: FloatArray,
        val durationMs: Long
    )

    /**
     * Gera o fingerprint de um buffer PCM 16-bit.
     *
     * Calcula o envelope de energia (mesmo cálculo do [HotwordWordMatcher.envelope]) e
     * amostra em [SAMPLE_POINTS] pontos fixos ao longo da faixa, para que faixas de
     * durações diferentes ainda possam ser comparadas ponto a ponto.
     */
    fun fingerprint(pcm: ShortArray, sampleRate: Int, durationMs: Long): Fingerprint {
        if (pcm.isEmpty()) return Fingerprint(FloatArray(0), durationMs)
        val envelope = HotwordWordMatcher.envelope(pcm, sampleRate)
        if (envelope.isEmpty()) return Fingerprint(FloatArray(0), durationMs)
        return Fingerprint(sampleEnvelope(envelope, SAMPLE_POINTS), durationMs)
    }

    /**
     * Amostra o envelope em [n] pontos fixos ao longo da faixa.
     *
     * Cada ponto é o valor médio do envelope num segmento igual, então duas faixas com o
     * mesmo ritmo de energia (mesmo refrão nos mesmos momentos relativos) terão amostras
     * similares, independentemente da duração absoluta.
     */
    private fun sampleEnvelope(envelope: FloatArray, n: Int): FloatArray {
        if (envelope.size <= n) return envelope.copyOf()
        val out = FloatArray(n)
        val step = envelope.size.toFloat() / n
        for (i in 0 until n) {
            val start = (i * step).toInt().coerceAtLeast(0).coerceAtMost(envelope.size - 1)
            val end = ((i + 1) * step).toInt().coerceAtLeast(start + 1).coerceAtMost(envelope.size)
            var sum = 0f
            for (j in start until end) sum += envelope[j]
            out[i] = sum / (end - start)
        }
        return out
    }

    /**
     * Compara dois fingerprints e devolve a similaridade (0..1).
     *
     * Retorna 0 quando as durações diferem mais que [DURATION_TOLERANCE_MS] (evita casar
     * uma rádio edit de 3 min com a versão ao vivo de 8 min da mesma música) ou quando um
     * dos fingerprints está vazio.
     */
    fun similarity(a: Fingerprint, b: Fingerprint): Float {
        if (a.samples.isEmpty() || b.samples.isEmpty()) return 0f
        val durDiff = abs(a.durationMs - b.durationMs)
        if (durDiff > DURATION_TOLERANCE_MS) return 0f
        return HotwordWordMatcher.similarity(a.samples, b.samples)
    }

    /** `true` quando dois fingerprints indicam a mesma música. */
    fun isSame(a: Fingerprint, b: Fingerprint): Boolean =
        similarity(a, b) >= SIMILARITY_THRESHOLD
}
