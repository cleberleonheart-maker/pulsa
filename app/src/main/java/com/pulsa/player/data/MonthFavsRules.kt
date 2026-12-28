package com.pulsa.player.data

import com.pulsa.player.model.Song

/**
 * A janela da playlist de sistema "Favoritas do mês".
 *
 * É a mesma regra que o mix falado `month_favs` usa (os 30 dias de `MainVirgin`/`DjSession`),
 * mas mora aqui para a playlist e a voz não poderem divergir de tamanho: quem muda a janela
 * muda um número só, e os dois lados seguem juntos.
 *
 * Puro de propósito — sem `Context`, banco ou MediaStore — pelos mesmos motivos de
 * [AutoRules]: a decisão do que entra e do que sai é testável na JVM, e o que toca o banco
 * (`PlaylistDb.syncMonthFavs`) fica só aplicando o plano.
 */
object MonthFavsRules {

    /** 30 dias rolantes, a mesma janela do mix `month_favs` da Virgin. */
    const val WINDOW_MS = 30L * 24 * 60 * 60 * 1000

    /** O instante a partir do qual a curtida ainda conta como "do mês". */
    fun sinceMs(nowMs: Long): Long = nowMs - WINDOW_MS

    /**
     * O que fazer na playlist para ela voltar a ser "as favoritas dos últimos 30 dias".
     *
     * [favorites] é `null` quando a consulta às favoritas **falhou** (o chamador usa
     * `runCatching` e devolve `null` no erro). Nesse caso o plano é vazio de propósito: uma
     * leitura quebrada não pode esvaziar a playlist — o pior resultado seria a pessoa abrir a
     * aba e encontrar a lista apagada por um `SQLException` transitório.
     *
     * Janela rolante de verdade: o que sai é o que saiu da janela (curtida há mais de 30 dias,
     * ou favorita descurtida desde a última passada). Por isso a playlist não acumula — sem a
     * poda ela viraria uma cópia lenta da aba Favoritas, e o nome "do mês" seria mentira.
     */
    data class Plan(val add: List<Song>, val removeIds: List<Long>)

    fun plan(members: List<Song>, favorites: List<Song>?): Plan {
        if (favorites == null) return Plan(emptyList(), emptyList())
        val memberIds = members.mapTo(HashSet()) { it.id }
        val keepIds = favorites.mapTo(HashSet()) { it.id }
        return Plan(
            add = favorites.filter { it.id !in memberIds },
            removeIds = members.filter { it.id !in keepIds }.map { it.id }
        )
    }
}