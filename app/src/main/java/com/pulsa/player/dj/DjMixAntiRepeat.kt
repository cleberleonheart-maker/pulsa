package com.pulsa.player.dj

/**
 * Política de anti-repetição entre sessões da Virgínia.
 *
 * [DjSessionMemory] já evita repetir dentro da sessão; isto completa com o histórico de
 * reprodução (`DjLearn.lastPlayedMap`), para a mesma faixa não voltar 30 minutos depois
 * num mix novo. Pedidos explícitos ("toca de novo") não passam por [DjEngine.build],
 * então continuam funcionando sem restrição.
 */
object DjMixAntiRepeat {

    const val GAP_MS = 30L * 60L * 1000L

    /** Só o que foi tocado dentro da janela; o resto pode voltar a entrar nos mixes. */
    fun recent(lastPlayed: Map<Long, Long>, nowMs: Long, gapMs: Long = GAP_MS): Map<Long, Long> =
        lastPlayed.filterValues { ts -> nowMs - ts < gapMs }
}
