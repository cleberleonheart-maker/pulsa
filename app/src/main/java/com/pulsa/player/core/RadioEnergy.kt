package com.pulsa.player.core

import com.pulsa.player.dj.DjEngine

/**
 * Classifica estações de rádio por energia a partir do gênero/tags.
 *
 * Rádios não têm BPM analisável como música local, então a energia vem do gênero
 * declarado (radio-browser tags, gênero padrão, nome). Usado para montar filas de
 * rádio por energia ("rádios animadas", "rádio pra malhar") e ordenar estações.
 */
object RadioEnergy {

    private val WILD = listOf(
        "rock", "metal", "punk", "hardcore", "eletronica", "electronic", "dance", "edm",
        "house", "techno", "trance", "drum and bass", "dnb", "funk", "rap", "hip hop",
        "hip-hop", "trap", "reggaeton", "phonk", "workout", "fitness", "top 40", "hits",
        "pop rock", "sertanejo", "axe", "pagode", "forro", "piseiro"
    )

    private val CALM = listOf(
        "jazz", "bossa", "chill", "lofi", "lo-fi", "ambient", "classical", "classica",
        "instrumental", "acoustic", "acustico", "smooth", "lounge", "relax", "meditation",
        "sleep", "piano", "new age", "easy listening", "adult contemporary", "mpb",
        "samba", "folk", "blues", "soul", "gospel", "noticias", "news", "talk"
    )

    /** Intensidade inferida do gênero/nome da estação. */
    fun intensity(station: UserStation): DjEngine.Intensity {
        val hay = normalize("${station.genre} ${station.name}")
        val wildScore = WILD.count { hay.contains(normalize(it)) }
        val calmScore = CALM.count { hay.contains(normalize(it)) }
        return when {
            wildScore > calmScore -> DjEngine.Intensity.WILD
            calmScore > wildScore -> DjEngine.Intensity.CALM
            else -> DjEngine.Intensity.BALANCED
        }
    }

    /** Filtra estações pela energia pedida; se poucas casarem, completa com as demais. */
    fun filterByEnergy(
        stations: List<UserStation>,
        target: DjEngine.Intensity,
        minSize: Int = 4
    ): List<UserStation> {
        val matching = stations.filter { intensity(it) == target }
        if (matching.size >= minSize) return matching
        val rest = stations.filter { intensity(it) != target }
        return matching + rest
    }

    /** Ordena por proximidade da energia alvo (alvo primeiro, depois vizinhos, depois oposto). */
    fun orderByEnergy(stations: List<UserStation>, target: DjEngine.Intensity): List<UserStation> {
        val rank = { s: UserStation ->
            val i = intensity(s)
            when {
                i == target -> 0
                i == DjEngine.Intensity.BALANCED || target == DjEngine.Intensity.BALANCED -> 1
                else -> 2
            }
        }
        return stations.sortedBy(rank)
    }

    private fun normalize(s: String): String = s.lowercase()
        .replace('á', 'a').replace('à', 'a').replace('ã', 'a').replace('â', 'a')
        .replace('é', 'e').replace('ê', 'e')
        .replace('í', 'i')
        .replace('ó', 'o').replace('ô', 'o').replace('õ', 'o')
        .replace('ú', 'u').replace('ü', 'u')
        .replace('ç', 'c')
}
