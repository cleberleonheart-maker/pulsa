package com.pulsa.player.media

/**
 * Regras puras da edição em lote de metadados (artista/álbum/gênero/ano para várias
 * músicas de uma vez).
 *
 * A decisão mora aqui, e não no [MusicEditor], porque é testável na JVM sem aparelho:
 * o que campo vazio significa (não mexe no campo — ao contrário da edição individual,
 * onde vazio limpa), como o merge sobre o estado atual de cada música se comporta e
 * o que o lote nunca toca (título, número de faixa e compositor são por música).
 */

/** O que o lote vai mudar. `null` = campo vazio = não mexe nesse campo. */
data class BatchChanges(
    val artist: String? = null,
    val album: String? = null,
    val genre: String? = null,
    val year: Int? = null
)

/**
 * Os sete campos de metadados de uma música, com 0/"" querendo dizer "não existe".
 * É o tipo que o editor carrega, faz merge e devolve — substitui o antigo `Tags`
 * privado do `MusicEditor` para que o merge puro enxergue o mesmo tipo.
 */
data class TagSnapshot(
    val title: String,
    val artist: String,
    val album: String,
    val year: Int,
    val track: Int,
    val genre: String,
    val composer: String
)

object MusicBatchRules {

    /** Corta espaços e trata vazio como "não mexe"; o ano já vem validado da UI. */
    fun changes(artist: String, album: String, genre: String, year: Int?): BatchChanges =
        BatchChanges(
            artist = MusicTagRules.optionalText(artist),
            album = MusicTagRules.optionalText(album),
            genre = MusicTagRules.optionalText(genre),
            year = year
        )

    fun isEmpty(c: BatchChanges): Boolean =
        c.artist == null && c.album == null && c.genre == null && c.year == null

    /**
     * Aplica as mudanças sobre o estado atual da música. Só campo não-nulo substitui;
     * título, faixa e compositor nunca saem do valor de base.
     */
    fun merge(base: TagSnapshot, c: BatchChanges): TagSnapshot = base.copy(
        artist = c.artist ?: base.artist,
        album = c.album ?: base.album,
        genre = c.genre ?: base.genre,
        year = c.year ?: base.year
    )
}
