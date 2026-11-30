package com.pulsa.player.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.pulsa.player.R
import com.pulsa.player.core.KidsFilter
import com.pulsa.player.core.Permissions
import com.pulsa.player.core.RadioStations
import com.pulsa.player.core.Settings
import com.pulsa.player.data.Library
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.data.VideoLibrary
import com.pulsa.player.model.Song
import com.pulsa.player.model.toSong
import com.pulsa.player.podcast.Episode
import com.pulsa.player.podcast.PodcastCache
import com.pulsa.player.podcast.PodcastDb
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * E6 — a árvore que o Auto/Wear/Assistant enxergam.
 *
 * Fica dentro do [PlaybackService] (virou `MediaLibraryService`) em vez de virar um serviço
 * separado, que era o plano original. A razão: um segundo `MediaLibraryService` teria o seu
 * próprio `ExoPlayer` e a sua própria fila, e foi exatamente juntar áudio, vídeo e rádio em
 * um player só (E3b–E5) que a F1 resolveu. Um serviço de biblioteca separado desfaria isso.
 * Com um só, tocar pela busca do sistema cai na MESMA sessão e a MESMA fila do app.
 *
 * Os `mediaId` carregam o tipo e o id local (`musica:<id>`, `video:<id>`, `radio:<url>`), o que
 * deixa a resolução em [PlaybackService] um `startsWith` — sem serializar a `Song` inteira
 * dentro do id, que passaria por Binder e estouraria o limite de transação.
 */
internal class PulsaLibraryTree(private val context: Context) {

    private val db by lazy { PlaylistDb.get(context) }
    private val podcastDb by lazy { PodcastDb.get(context) }

    /** Item que o sistema entende como pasta: os filhos vêm em [onGetChildren]. */
    private fun folder(mediaId: String, title: String, type: Int): MediaItem =
        MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(type)
                    .build()
            )
            .build()

    /** Item tocável. O [uri] é o mesmo que o `PlaybackService` monta para a fila. */
    private fun playable(song: Song): MediaItem? {
        val uri = song.videoId?.let { VideoLibrary.contentUri(it) }
            ?: song.radioUrl?.let(Uri::parse)
            ?: Uri.fromFile(File(song.path))
        val type = when {
            song.isVideo -> MediaMetadata.MEDIA_TYPE_VIDEO
            song.isRadio -> MediaMetadata.MEDIA_TYPE_RADIO_STATION
            else -> MediaMetadata.MEDIA_TYPE_MUSIC
        }
        val mediaId = mediaIdFor(song) ?: return null
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(type)
                    .build()
            )
            .build()
    }

    private fun playable(station: com.pulsa.player.core.UserStation): MediaItem =
        MediaItem.Builder()
            .setMediaId("radio:${station.url}")
            .setUri(Uri.parse(station.url))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(station.name)
                    .setSubtitle(station.genre)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                    .build()
            )
            .build()

    private fun playable(video: com.pulsa.player.model.Video): MediaItem =
        MediaItem.Builder()
            .setMediaId("video:${video.id}")
            .setUri(VideoLibrary.contentUri(video.id))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(video.title)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
                    .build()
            )
            .build()

    /**
     * Episódio de podcast como item tocável do Auto/Wear.
     *
     * A URI vem do [PodcastCache] e não do [Episode.audioUrl] direto: o cache já prefere o
     * arquivo baixado quando existe (é o que faz o episódio offline tocar no carro sem sinal),
     * e devolve `null` honesto para episódio cujo feed sumiu — o `?: return null` descarta o
     * item em vez de enfiar uma string quebrada na fila do browser.
     */
    private fun playableEpisode(podcastTitle: String, ep: Episode): MediaItem? {
        val url = PodcastCache.audioUrl(ep.id) ?: return null
        return MediaItem.Builder()
            .setMediaId("e:${ep.id}")
            .setUri(Uri.parse(url))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(ep.title)
                    .setArtist(podcastTitle)
                    .setAlbumTitle(podcastTitle)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                    .build()
            )
            .build()
    }

    /**
     * `null` quando o `path` é de vídeo ou rádio mas não traz um id utilizável (ex.:
     * `video:abc`). Sem esta guarda o id viraria a string `"video:null"`, que não resolve de
     * volta para nenhuma faixa — o item entraria na fila e o `songFor` devolveria `null`,
     * jogando a chamada fora.
     */
    fun mediaIdFor(song: Song): String? = when {
        song.isVideo -> song.videoId?.let { "video:$it" }
        song.isRadio -> song.radioUrl?.let { "radio:$it" }
        song.isPodcast -> song.podcastId?.let { "e:$it" }
        else -> "musica:${song.id}"
    }

    /**
     * Raiz só com a pasta "Pulsa": o Auto pede a raiz antes de pedir os filhos, e uma pasta
     * única mantém a assinatura de browser estável (o controller se inscreve nela).
     */
    fun root(): List<MediaItem> = ImmutableList.of(
        folder("pulsa", str(R.string.app_name), MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
    )

    /**
     * Os rótulos das pastas vão por `getString`: com texto fixo em português, a árvore mostrada
     * pelo Auto e pelo Wear sairia em português mesmo com o app em inglês.
     */
    private fun str(id: Int) = context.getString(id)

    private fun kidsMode(): Boolean = Settings.kidsMode(context)

    private fun List<Song>.visibleForKids(): List<Song> = KidsFilter.filter(this, kidsMode())

    private fun Song.allowedForKids(): Boolean = KidsFilter.allow(this, kidsMode())

    fun childrenOf(parentId: String): ImmutableList<MediaItem> = when (parentId) {
        "pulsa" -> {
            val folders = ArrayList<MediaItem>()
            folders.add(folder("musicas", str(R.string.tab_songs), MediaMetadata.MEDIA_TYPE_FOLDER_MIXED))
            folders.add(folder("favoritas", str(R.string.tab_favorites), MediaMetadata.MEDIA_TYPE_FOLDER_MIXED))
            if (!kidsMode()) {
                folders.add(folder("podcasts", str(R.string.podcasts), MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS))
                folders.add(folder("radio", str(R.string.radio), MediaMetadata.MEDIA_TYPE_FOLDER_MIXED))
                folders.add(folder("videos", str(R.string.tab_videos), MediaMetadata.MEDIA_TYPE_FOLDER_MIXED))
            }
            folders.add(folder("playlists", str(R.string.tab_playlists), MediaMetadata.MEDIA_TYPE_FOLDER_MIXED))
            folders.add(folder("recentes", str(R.string.home_recent_title), MediaMetadata.MEDIA_TYPE_FOLDER_MIXED))
            ImmutableList.copyOf(folders)
        }
        "musicas", "favoritas", "recentes", "videos" -> ImmutableList.copyOf(itemsOf(parentId))
        "podcasts" -> if (kidsMode()) {
            ImmutableList.of()
        } else {
            ImmutableList.copyOf(
                podcastDb.feeds().map {
                    folder("podcast:${it.id}", it.title.orEmpty(), MediaMetadata.MEDIA_TYPE_PODCAST)
                }
            )
        }
        "radio" -> if (kidsMode()) {
            ImmutableList.of()
        } else {
            ImmutableList.copyOf(RadioStations.all(context).map { playable(it) })
        }
        "playlists" -> ImmutableList.copyOf(
            db.playlists().map {
                folder("playlist:${it.id}", it.name, MediaMetadata.MEDIA_TYPE_PLAYLIST)
            }
        )
        else -> when {
            parentId.startsWith("playlist:") -> {
                val id = parentId.removePrefix("playlist:").toLongOrNull()
                if (id == null) ImmutableList.of()
                else ImmutableList.copyOf(db.songs(id).visibleForKids().mapNotNull { playable(it) })
            }
            parentId.startsWith("podcast:") -> {
                val id = parentId.removePrefix("podcast:").toLongOrNull()
                if (id == null || kidsMode()) ImmutableList.of()
                else {
                    // `episodes()` popula o PodcastCache no mesmo acesso, então os itens
                    // montados aqui já têm a URL certa para o browser tocar.
                    val eps = podcastDb.episodes(id)
                    val title = podcastDb.feeds().firstOrNull { it.id == id }?.title.orEmpty()
                    ImmutableList.copyOf(eps.mapNotNull { playableEpisode(title, it) })
                }
            }
            else -> ImmutableList.of()
        }
    }

    private fun itemsOf(id: String): List<MediaItem> = when (id) {
        "musicas" -> if (Permissions.hasAccess(context)) {
            Library.allSongs(context).visibleForKids().mapNotNull { playable(it) }
        } else {
            emptyList()
        }
        "favoritas" -> if (Permissions.hasAccess(context)) {
            db.favorites().visibleForKids().mapNotNull { playable(it) }
        } else {
            emptyList()
        }
        "recentes" -> if (Permissions.hasAccess(context)) {
            Library.recentSongs(context).visibleForKids().mapNotNull { playable(it) }
        } else {
            emptyList()
        }
        "videos" -> if (!kidsMode() && Permissions.hasVideo(context)) {
            VideoLibrary.all(context).map { playable(it) }
        } else {
            emptyList()
        }
        else -> emptyList()
    }

    /**
     * Busca do sistema ("tocar <algo>" do Assistant). Varre as mesmas fontes da árvore e
     * devolve faixas — devolve também a pasta de rádio quando o texto casa com uma estação,
     * porque o usuário costuma pedir rádio por nome de estación.
     */
    fun search(query: String, limit: Int = 25): ImmutableList<MediaItem> {
        val q = query.trim()
        if (q.isEmpty()) return ImmutableList.of()
        val needle = q.lowercase()
        val kids = kidsMode()
        val out = LinkedHashMap<String, MediaItem>()
        fun add(items: List<MediaItem>) {
            for (item in items) {
                if (out.size >= limit) return
                out.putIfAbsent(item.mediaId, item)
            }
        }
        val songs = if (Permissions.hasAccess(context)) {
            // `mapNotNull` já descarta o que não vira item, então o `take` pode ser aplicado
            // sobre os `Song` ANTES de montar o `MediaItem`: antes ele vinha depois, o que
            // convertia a biblioteca inteira em MediaItem para depois descartar quase tudo.
            Library.allSongs(context).filter { it.matches(needle) }
                .visibleForKids().take(limit).mapNotNull { playable(it) }
        } else {
            emptyList()
        }
        add(songs)
        if (out.size < limit && Permissions.hasAccess(context)) {
            add(db.favorites().filter { it.matches(needle) }.visibleForKids().mapNotNull { playable(it) })
        }
        if (!kids && out.size < limit) {
            add(RadioStations.all(context).filter { it.matches(needle) }.map { playable(it) })
        }
        if (!kids && out.size < limit && Permissions.hasVideo(context)) {
            add(VideoLibrary.all(context).filter { it.title.lowercase().contains(needle) }
                .mapNotNull { playable(it) })
        }
        if (!kids && out.size < limit) {
            val feeds = podcastDb.feeds().associateBy({ it.id }, { it.title.orEmpty() })
            add(podcastDb.allEpisodes().filter {
                it.title.lowercase().contains(needle) ||
                    (feeds[it.podcastId].orEmpty()).lowercase().contains(needle)
            }.take(limit).mapNotNull { ep ->
                playableEpisode(feeds[ep.podcastId].orEmpty(), ep)
            })
        }
        return ImmutableList.copyOf(out.values)
    }

    /**
     * `null` = o browser não pode ver o item (arquivo sumiu do MediaStore). O Media3 usa isso
     * para remover do cache do browser em vez de devolver um item quebrado.
     */
    fun itemById(mediaId: String): MediaItem? {
        if (mediaId.startsWith("musica:")) {
            if (!Permissions.hasAccess(context)) return null
            val id = mediaId.removePrefix("musica:").toLongOrNull() ?: return null
            return Library.songsById(context, id).firstOrNull()
                ?.takeIf { it.allowedForKids() }?.let { playable(it) }
        }
        if (mediaId.startsWith("video:")) {
            if (kidsMode() || !Permissions.hasVideo(context)) return null
            val id = mediaId.removePrefix("video:").toLongOrNull() ?: return null
            return VideoLibrary.all(context).firstOrNull { it.id == id }?.let { playable(it) }
        }
        if (mediaId.startsWith("radio:")) {
            if (kidsMode()) return null
            val url = mediaId.removePrefix("radio:")
            return RadioStations.all(context).firstOrNull {
                RadioStations.normUrl(it.url) == RadioStations.normUrl(url)
            }?.let { playable(it) }
        }
        if (mediaId.startsWith("podcast:")) {
            if (kidsMode()) return null
            val id = mediaId.removePrefix("podcast:").toLongOrNull() ?: return null
            val row = podcastDb.feeds().firstOrNull { it.id == id } ?: return null
            return folder("podcast:$id", row.title.orEmpty(), MediaMetadata.MEDIA_TYPE_PODCAST)
        }
        if (mediaId.startsWith("e:")) {
            if (kidsMode()) return null
            val id = mediaId.removePrefix("e:").toLongOrNull() ?: return null
            val ep = podcastDb.episode(id) ?: return null
            val title = podcastDb.feeds().firstOrNull { it.id == ep.podcastId }?.title.orEmpty()
            return playableEpisode(title, ep)
        }
        return null
    }

    /**
     * Volta do `mediaId` para o modelo do app. É o inverso de [mediaIdFor] e existe porque a
     * fila do serviço é `List<Song>`, não `List<MediaItem>`: um `setMediaItems` de browser
     * externo precisa virar `Song` antes de entrar, senão notificação, widget e next/prev
     * descreveriam a faixa errada.
     *
     * Devolve `null` quando o id é de uma pasta (não dá para tocar) ou não existe mais.
     */
    fun songFor(mediaId: String?): Song? {
        if (mediaId == null) return null
        return when {
            mediaId.startsWith("musica:") -> {
                // mesma guarda de `itemById`: um browser não pode usar o `mediaId` para ler a
                // biblioteca com a permissão negada
                if (!Permissions.hasAccess(context)) return null
                val id = mediaId.removePrefix("musica:").toLongOrNull() ?: return null
                Library.songsById(context, id).firstOrNull()?.takeIf { it.allowedForKids() }
            }
            mediaId.startsWith("video:") -> {
                if (kidsMode() || !Permissions.hasVideo(context)) return null
                val id = mediaId.removePrefix("video:").toLongOrNull() ?: return null
                val video = VideoLibrary.all(context).firstOrNull { it.id == id } ?: return null
                // Mesmo `album` que o resto do app usa ao enfileirar um vídeo (F2b):
                // a conversão mora em `Video.toSong` para não divergir entre si.
                video.toSong(str(R.string.tab_videos))
            }
            mediaId.startsWith("radio:") -> {
                if (kidsMode()) return null
                val url = mediaId.removePrefix("radio:")
                val station = RadioStations.all(context).firstOrNull {
                    RadioStations.normUrl(it.url) == RadioStations.normUrl(url)
                } ?: return null
                Song(
                    // mesmo id sintético do `PlaybackService.restoreRadioResume`, para o item
                    // entrar na fila com a mesma identidade de quando o rádio é retomado
                    id = (url.hashCode() and 0x7fffffff).toLong(),
                    title = station.name,
                    artist = station.genre,
                    album = station.genre,
                    albumId = 0L,
                    durationMs = 0L,
                    path = Song.RADIO_PREFIX + url,
                    year = 0
                )
            }
            mediaId.startsWith("e:") -> {
                if (kidsMode()) return null
                val id = mediaId.removePrefix("e:").toLongOrNull() ?: return null
                val ep = podcastDb.episode(id) ?: return null
                val title = podcastDb.feeds().firstOrNull { it.id == ep.podcastId }?.title.orEmpty()
                podcastDb.toSong(title, ep)
            }
            else -> null
        }
    }

    // --- Future helpers: a API do MediaLibraryService é toda ListenableFuture. As operações
    // que tocam Room (playlists, favoritas, podcasts) ou MediaStore rodam num executor de 2
    // threads daemon: os callbacks do Media3 chegam na main thread, e uma query síncrona ali
    // é `IllegalStateException` do Room no exato instante de o browser pedir uma pasta — o
    // crash é latente porque só aparece quando o Auto/Wear navega. rootFuture e voidFuture
    // ficam imediatos: não há I/O nos dois.

    private val executor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "pulsa-library-tree").apply { isDaemon = true }
    }

    fun rootFuture(params: LibraryParams?):
        ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(LibraryResult.ofItem(root()[0], params))

    fun itemFuture(mediaId: String, params: LibraryParams?):
        ListenableFuture<LibraryResult<MediaItem>> =
        Futures.submit(Callable {
            val item = itemById(mediaId)
                ?: return@Callable LibraryResult.ofError<MediaItem>(
                    LibraryResult.RESULT_ERROR_BAD_VALUE, params
                )
            LibraryResult.ofItem(item, params)
        }, executor)

    fun childrenFuture(
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        Futures.submit(Callable {
            val all = childrenOf(parentId)
            val from = (page * pageSize).coerceIn(0, all.size)
            val to = (from + pageSize).coerceIn(from, all.size)
            LibraryResult.ofItemList(all.subList(from, to), params)
        }, executor)

    /**
     * A busca recomeça do zero a cada página, então o limite é o fim da página pedida e não o
     * tamanho dela: com `pageSize * (page + 1)` o browser receberia resultados que já tinha e
     * a varredura da biblioteca inteira rodaria uma vez por página.
     */
    fun searchFuture(
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        Futures.submit(Callable {
            val end = pageSize * (page + 1)
            val all = search(query, end)
            val from = (page * pageSize).coerceIn(0, all.size)
            val to = (from + pageSize).coerceIn(from, all.size)
            LibraryResult.ofItemList(all.subList(from, to), params)
        }, executor)

    fun voidFuture(params: LibraryParams?):
        ListenableFuture<LibraryResult<Void>> =
        Futures.immediateFuture(LibraryResult.ofVoid(params))

    private fun Song.matches(needle: String) =
        title.lowercase().contains(needle) ||
            artist.lowercase().contains(needle) ||
            album.lowercase().contains(needle)

    private fun com.pulsa.player.core.UserStation.matches(needle: String) =
        name.lowercase().contains(needle) || genre.lowercase().contains(needle)
}
