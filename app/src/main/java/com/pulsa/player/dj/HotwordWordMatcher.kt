package com.pulsa.player.dj

/**
 * Matcher de palavra de ativação (wake word) personalizada.
 *
 * **Por que puro:** comparar um padrão de áudio gravado com áudio ao vivo é decidir
 * semelhança de forma de onda, sem Android, sem microfone, sem aparelho. O matcher recebe
 * dois envelopes de energia (PCM 16-bit já processado) e devolve se batem.
 *
 * O fingerprint é simples: divide o áudio em janelas de 50 ms, calcula o RMS de cada
 * janela, normaliza para 0..1, e compara a correlação entre os dois envelopes. Uma
 * correspondência acima de 0.75 dispara a wake word.
 *
 * O uso real grava a palavra do usuário uma vez (amostra de referência) e, em tempo real,
 * compara o envelope do microfone contra essa referência. Se bater, a Virgínia acorda.
 */
object HotwordWordMatcher {

    /** Limiar de similaridade acima do qual a palavra é reconhecida. */
    const val SIMILARITY_THRESHOLD = 0.75f

    /** Tamanho da janela de análise em milissegundos. */
    private const val WINDOW_MS = 50L

    /**
     * Gera o envelope de energia normalizado (0..1) de um buffer PCM 16-bit.
     *
     * Divide o áudio em janelas de [WINDOW_MS] ms e calcula o RMS de cada uma. O resultado
     * é normalizado dividindo pelo valor máximo, para que gravações com ganhos diferentes
     * ainda possam ser comparadas.
     */
    fun envelope(pcm: ShortArray, sampleRate: Int): FloatArray {
        if (pcm.isEmpty()) return FloatArray(0)
        val samplesPerWindow = (sampleRate.toLong() * WINDOW_MS / 1000).coerceAtLeast(1).toInt()
        val windowCount = (pcm.size / samplesPerWindow).coerceAtLeast(1)
        val envelope = FloatArray(windowCount)
        var max = 0f
        for (i in 0 until windowCount) {
            var sumSq = 0.0
            val start = i * samplesPerWindow
            val end = (start + samplesPerWindow).coerceAtLeast(start + 1).coerceAtMost(pcm.size)
            for (j in start until end) {
                val s = pcm[j].toDouble()
                sumSq += s * s
            }
            val divisor = (end - start).toDouble()
            val rms = Math.sqrt(sumSq / divisor).toFloat()
            envelope[i] = rms
            if (rms > max) max = rms
        }
        if (max > 0f) {
            for (i in envelope.indices) envelope[i] /= max
        }
        return envelope
    }

    /**
     * Compara dois envelopes de energia e devolve a similaridade (0..1).
     *
     * Usa correlação de Pearson simplificada: se os picos e vales de energia ocorrem nos
     * mesmos lugares (mesmo ritmo de fala), a similaridade é alta.
     */
    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        val n = minOf(a.size, b.size)
        if (n == 0) return 0f

        var meanA = 0f
        var meanB = 0f
        for (i in 0 until n) {
            meanA += a[i]
            meanB += b[i]
        }
        meanA /= n
        meanB /= n

        var cov = 0f
        var varA = 0f
        var varB = 0f
        for (i in 0 until n) {
            val da = a[i] - meanA
            val db = b[i] - meanB
            cov += da * db
            varA += da * da
            varB += db * db
        }

        val denom = Math.sqrt(varA.toDouble() * varB.toDouble()).toFloat()
        return if (denom > 0f) cov / denom else 0f
    }

    /**
     * Verifica se o áudio ao vivo corresponde à palavra de referência.
     *
     * Desliza uma janela do tamanho da referência sobre o áudio ao vivo e verifica se
     * alguma posição tem similaridade acima do limiar.
     */
    fun matches(reference: FloatArray, live: FloatArray): Boolean {
        if (reference.isEmpty() || live.isEmpty() || live.size < reference.size) return false
        for (i in 0 until live.size - reference.size) {
            val window = live.copyOfRange(i, i + reference.size)
            if (similarity(reference, window) >= SIMILARITY_THRESHOLD) return true
        }
        return false
    }
}
