package com.pulsa.player.audio

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Planejamento da transição entre duas faixas usando o BPM já conhecido.
 *
 * Um crossfade de duração arbitrária corta a batida no meio: a faixa nova entra fora do
 * compasso e o ouvido percebe um "solavanco" mesmo sem silêncio. Aqui escolhemos um tempo
 * que seja inteiro de batidas **das duas** faixas (dentro do limite de tempo restante), e
 * só começamos o fade na próxima batida da faixa que sai. Sem BPM, cai no tempo base —
 * nunca piora o comportamento atual.
 */
object MixPlanner {

    const val MIN_BPM = 60f
    const val MAX_BPM = 200f
    private const val MAX_BEATS = 24

    data class Plan(val delayMs: Long, val fadeMs: Long, val aligned: Boolean)

    fun plan(
        outBpm: Float,
        inBpm: Float,
        baseFadeMs: Long,
        restMs: Long,
        beatDelayMs: Long? = null,
        minFadeMs: Long = 1000L,
        maxFadeMs: Long = 12000L,
        minBeatDelayMs: Long = 80L
    ): Plan {
        if (restMs <= 0L) return Plan(0L, 0L, false)
        val upper = minOf(maxFadeMs, restMs)
        if (upper < minFadeMs) return Plan(0L, restMs, false)
        if (!valid(outBpm) || !valid(inBpm)) {
            return Plan(0L, baseFadeMs.coerceIn(minFadeMs, upper), false)
        }
        val delay = if (beatDelayMs != null && beatDelayMs >= minBeatDelayMs &&
            restMs - beatDelayMs >= minFadeMs
        ) beatDelayMs else 0L
        val avail = minOf(upper, restMs - delay)
        if (avail < minFadeMs) return Plan(0L, restMs.coerceAtMost(baseFadeMs), false)

        val outBeat = 60000.0 / outBpm
        val inBeat = 60000.0 / inBpm
        var bestMs = 0L
        var bestMismatch = Double.MAX_VALUE
        var bestTarget = Double.MAX_VALUE
        for (k in 1..MAX_BEATS) {
            val a = k * outBeat
            if (a < minFadeMs - 1 || a > avail + 1) continue
            for (m in 1..MAX_BEATS) {
                val b = m * inBeat
                val avg = (a + b) / 2.0
                if (avg < minFadeMs || avg > avail) continue
                val mismatch = abs(a - b)
                val targetDist = abs(avg - baseFadeMs)
                if (mismatch < bestMismatch - 0.5 ||
                    (abs(mismatch - bestMismatch) <= 0.5 && targetDist < bestTarget)
                ) {
                    bestMismatch = mismatch
                    bestTarget = targetDist
                    bestMs = avg.roundToLong()
                }
            }
        }
        if (bestMs == 0L) return Plan(delay, baseFadeMs.coerceIn(minFadeMs, avail), false)
        return Plan(delay, bestMs.coerceIn(minFadeMs, avail), true)
    }

    private fun valid(bpm: Float): Boolean = bpm.isFinite() && bpm in MIN_BPM..MAX_BPM
}
