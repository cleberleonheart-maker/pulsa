package com.pulsa.player.media

/**
 * Regras puras de poda do `song_meta_history`.
 *
 * Histórico é desfazer, não arquivo morto: [PER_SONG] linhas por faixa (dá para voltar
 * várias edições) e um teto global de [GLOBAL_CAP] (a tabela não cresce para sempre em
 * biblioteca grande). A decisão mora aqui — testável na JVM — e o `MusicEditor` só
 * aplica: consulta os ids, chama as regras, apaga o que voltou.
 *
 * Fora do backup de propósito: é undo local, chaveado por id de MediaStore do aparelho;
 * em outro celular o histórico não significaria nada.
 */
object MetaHistoryRules {

    /** Quantas edições manter por faixa (ids mais recentes primeiro). */
    const val PER_SONG = 5

    /** Teto global da tabela inteira. */
    const val GLOBAL_CAP = 200

    /**
     * Quais ids saem quando [ids] (mais recentes primeiro) passa de [cap]: tudo o que
     * estiver além dele — os mais antigos. Dentro do teto, nada sai.
     */
    fun idsOverPerSongCap(ids: List<Long>, cap: Int = PER_SONG): List<Long> =
        if (ids.size <= cap) emptyList() else ids.drop(cap)

    /**
     * Quantas linhas mais antigas saem quando a tabela tem [total] linhas e o teto é
     * [cap]: nunca negativo — abaixo do teto a poda é zero, não um `DELETE` vazando.
     */
    fun globalCapDeletes(total: Int, cap: Int = GLOBAL_CAP): Int =
        (total - cap).coerceAtLeast(0)
}
