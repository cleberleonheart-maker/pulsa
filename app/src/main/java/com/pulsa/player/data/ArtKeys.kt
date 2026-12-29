package com.pulsa.player.data

/**
 * Os namespaces dos arquivos de capa no `cacheDir/art/` — regras puras, sem Android.
 *
 * São cinco namespaces que dividem o mesmo espaço de ids do MediaStore: álbuns
 * (número puro), vídeos (`v`), capas de faixa (`t`), capas de artista (`a<hash>`) e,
 * desde a fase 3 do plano de metadados, as capas manuais (`m`) que o usuário escolhe
 * no editor. Um id de vídeo pode ser igual ao de um álbum — é por isso que o `v`
 * existe (o bug da miniatura que invadia a capa do álbum). O `m` não colide com
 * nenhum dos outros, e a precedência na leitura (`manual > faixa > álbum > embutida`)
 * mora no `ArtLoader`, não aqui: este arquivo só dá os nomes.
 */
object ArtKeys {

    /** Capa de álbum: o id puro (`<albumId>.jpg`). Id positivo — vídeo usa `v`. */
    fun albumFile(albumId: Long): String = albumId.toString()

    /** Miniatura de vídeo: `v<id>`. */
    fun video(videoId: Long): String = "v$videoId"

    /** Capa de faixa (download/iTunes do `CoverFetcher`): `t<id>`. */
    fun track(songId: Long): String = "t$songId"

    /** Capa de artista: `a<hash>` do nome normalizado (trim + minúsculas). */
    fun artist(name: String): String = "a" + name.trim().lowercase().hashCode()

    /** Capa manual (escolhida pelo usuário no editor): `m<id>` — vence as demais. */
    fun manual(songId: Long): String = "m$songId"
}
