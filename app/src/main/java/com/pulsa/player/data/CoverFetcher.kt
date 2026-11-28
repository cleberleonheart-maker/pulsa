package com.pulsa.player.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer

/**
 * F5 · Baixar capas das músicas.
 *
 * O app nunca buscou capa de música na internet: o [ArtLoader] só olha o que já existe no
 * aparelho (albumart do MediaStore ou a imagem embutida no arquivo). Muita biblioteca vem sem
 * nada disso — arquivo baixado, CD ripado sem tag — e aí a capa fica a nota musical para
 * sempre. Aqui busca-se a arte pelo **iTunes Search**, que é o mesmo host que o
 * [com.pulsa.player.podcast.PodcastNet] já usa para achar podcasts, e que **não pede chave**.
 *
 * **Por que a resposta é lida à mão na capa de álbum.** [pickArtwork] continua por regex:
 * é o caminho antigo e puro, e a URL da arte é o único campo que interessa. Para faixa e
 * artista, onde o primeiro resultado costuma ser outro disco, [pickArtworkFor] usa o
 * `org.json` (já dependência de teste) para casar o nome e não gravar a capa errada.
 *
 * A URL que o iTunes devolve é pequena (100×100); o padrão do próprio serviço é trocar o
 * tamanho no nome do arquivo por um maior, então [upscale] pede 600×600 em vez de baixar a
 * miniatura e ampliar pixelado.
 */
object CoverFetcher {

    private const val HOST = "itunes.apple.com"
    private const val UA = "Pulsa/1.0 (Android)"

    private val ART_100 = Regex("\"artworkUrl100\"\\s*:\\s*\"([^\"]+)\"")
    private val ART_60 = Regex("\"artworkUrl60\"\\s*:\\s*\"([^\"]+)\"")
    private val SIZE = Regex("\\d+x\\d+bb")

    /** A consulta por álbum (artista + nome). Pura, para o teste conferir a montagem.
     *
     * O `country` importa: sem ele o iTunes responde pela loja dos EUA, onde muito álbum
     * brasileiro (gospel, forró, MPB) simplesmente não existe — era o que fazia metade do
     * acervo não achar capa. Quem decide o país é [countryFor], a partir do idioma do app.
     */
    fun searchUrl(artist: String, album: String, country: String): String {
        val term = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" ")
        return "https://$HOST/search?media=music&entity=album&limit=5&country=$country&term=" +
            URLEncoder.encode(term, "UTF-8")
    }

    fun searchTrackUrl(artist: String, track: String, country: String): String {
        val term = listOf(artist, track).filter { it.isNotBlank() }.joinToString(" ")
        return "https://$HOST/search?media=music&entity=song&limit=5&country=$country&term=" +
            URLEncoder.encode(term, "UTF-8")
    }

    fun searchArtistUrl(name: String, country: String): String =
        "https://$HOST/search?media=music&entity=musicArtist&limit=5&country=$country&term=" +
            URLEncoder.encode(name, "UTF-8")

    /** Loja do iTunes conforme o idioma do app (pt→Brasil, es→Espanha, resto→EUA). Pura. */
    fun countryFor(language: String): String = when (language.lowercase()) {
        "pt" -> "BR"
        "es" -> "ES"
        else -> "US"
    }

    /**
     * Tira a URL da capa da resposta do iTunes. Pura.
     *
     * Prefere o `artworkUrl100` ao `artworkUrl60` porque o primeiro costuma vir em todos os
     * resultados; se nenhum dos dois existir devolve `null` (resultado sem arte — o chamador
     * simplesmente segue para o próximo álbum, em vez de gravar lixo).
     */
    fun pickArtwork(json: String): String? {
        val raw = ART_100.find(json)?.groupValues?.get(1)
            ?: ART_60.find(json)?.groupValues?.get(1)
            ?: return null
        return upscale(raw)
    }

    fun pickArtworkFor(json: String, expected: String): String? {
        val results = runCatching { JSONObject(json).optJSONArray("results") }.getOrNull() ?: return null
        val wanted = normalized(expected)
        var first: String? = null
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val artwork = pickArtwork(item.toString()) ?: continue
            if (first == null) first = artwork
            if (wanted.isEmpty()) return artwork
            val matches = listOf("trackName", "collectionName", "artistName").any { field ->
                normalized(item.optString(field)).contains(wanted)
            }
            if (matches) return artwork
        }
        return first
    }

    private fun normalized(value: String): String =
        Normalizer.normalize(value.trim().lowercase(), Normalizer.Form.NFKD)
            .replace(Regex("\\p{M}"), "")
            .trim()

    /** Troca o tamanho no nome do arquivo por 600×600 (o iTunes serve o mesmo id em vários). */
    fun upscale(url: String): String = url.replace(SIZE, "600x600bb")

    /**
     * Busca a capa e devolve o bitmap já decodificado, ou `null`.
     *
     * Tenta primeiro `artista + álbum` e, se não vier arte, repete **só com o álbum** — o
     * artista polui a consulta quando o nome do arquivo traz "feat.", vírgulas ou o artista
     * errado (compilação), e cair para o disco do álbum acha o que a busca combinada perdeu.
     *
     * **Bloqueia** (rede): quem chama é o job de capas, numa thread de IO.
     */
    fun fetch(artist: String, album: String, country: String): Bitmap? {
        val withArtist = runCatching { getText(searchUrl(artist, album, country)) }.getOrNull()
        var artwork = withArtist?.let { pickArtwork(it) }
        if (artwork == null && artist.isNotBlank()) {
            // Só vale a segunda ida se a primeira realmente incluía o artista.
            val albumOnly = runCatching { getText(searchUrl("", album, country)) }.getOrNull()
            artwork = albumOnly?.let { pickArtwork(it) }
        }
        val url = artwork ?: return null
        val bytes = getBytes(url) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    fun fetchTrack(artist: String, track: String, country: String): Bitmap? {
        val json = runCatching { getText(searchTrackUrl(artist, track, country)) }.getOrNull()
        var artwork = json?.let { pickArtworkFor(it, track) }
        if (artwork == null && artist.isNotBlank()) {
            val trackOnly = runCatching { getText(searchTrackUrl("", track, country)) }.getOrNull()
            artwork = trackOnly?.let { pickArtworkFor(it, track) }
        }
        val bytes = artwork?.let { getBytes(it) } ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    fun fetchArtist(name: String, country: String): Bitmap? {
        if (name.isBlank()) return null
        val json = runCatching { getText(searchArtistUrl(name, country)) }.getOrNull() ?: return null
        val artwork = pickArtworkFor(json, name) ?: return null
        val bytes = getBytes(artwork) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun getText(url: String): String? = runCatching {
        val conn = open(url)
        try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun getBytes(url: String): ByteArray? = runCatching {
        val conn = open(url)
        try {
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun open(url: String): HttpURLConnection {
        // Só https: o iTunes e as capas são https, e aceitar http abriria um caminho que o
        // resto do app já evita (cleartext bloqueado no manifest).
        require(url.startsWith("https://")) { "http nao permitido" }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
        }
    }
}
