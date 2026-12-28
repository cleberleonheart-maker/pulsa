package com.pulsa.player.data

import android.content.Context
import com.pulsa.player.data.db.AutoRuleEntity
import com.pulsa.player.data.db.FavoriteEntity
import com.pulsa.player.data.db.PlaylistEntity
import com.pulsa.player.data.db.PlaylistSongEntity
import com.pulsa.player.data.db.PulsaDatabase
import com.pulsa.player.data.db.SongMetaEntity
import com.pulsa.player.data.db.SongMetaHistoryEntity
import com.pulsa.player.data.db.SongRow
import com.pulsa.player.dj.DjCommander
import com.pulsa.player.model.Playlist
import com.pulsa.player.model.Song
import com.pulsa.player.model.SongMeta

/**
 * Uma playlist como vai para o arquivo de backup: nome + caminho de cada faixa.
 *
 * Sem o id de propósito, e sem o `Song` inteiro. O id é do MediaStore e muda de aparelho; o
 * `Song` carrega `year`/`dateAdded` que o restore não consegue honourar de qualquer jeito. O
 * caminho é a única informação que resolve de volta numa biblioteca diferente.
 */
data class BackupPlaylist(val name: String, val paths: List<String>)

/**
 * Uma favorita como vai para o backup: caminho + quando foi curtida.
 *
 * [key] e [durationMs] são a identidade **portátil** da faixa (`SongKey`): o caminho resolve
 * no mesmo aparelho, e a chave resolve no outro. Sem elas, uma favorita só voltava por
 * sorte — o caminho do celular de origem não existe no celular novo.
 */
data class BackupFavorite(
    val path: String,
    val likedAt: Long,
    val key: String = "",
    val durationMs: Long = 0L
)

/**
 * Correção manual de metadados como vai para o backup: caminho + os campos corrigidos.
 *
 * Chaveada por caminho, como as outras duas. O `song_meta` no banco é chaveado por `songId`
 * porque é o que o `Library.applyOverrides` consegue casar sem custo, mas no arquivo isso
 * seria um id de outra máquina — ver [PlaylistBackup].
 */
data class BackupMeta(
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val key: String = "",
    val durationMs: Long = 0L,
    val year: Int? = null,
    val track: Int? = null,
    val genre: String? = null,
    val composer: String? = null
)

/**
 * Playlists, favoritas e correção de metadados, agora sobre Room.
 *
 * A **API pública não mudou** — os mesmos métodos, as mesmas assinaturas — porque 19 arquivos
 * chamam isto e o ganho do Room é justamente não obrigar todos a se preocuparem com a troca. O que
 * mudou é o motor: as quatro tabelas e o esquema são idênticos aos do `SQLiteOpenHelper`
 * (version 6), então quem tinha playlist e favorita continua com elas.
 *
 * Os DAOs chamam `playlistDao`/`songDao`/etc. e não `playlists`/`songs` de propósito: existem
 * métodos públicos com esses mesmos nomes, e o sombreamento só apareceria quando alguém
 * plessar o nome errado num lugar longe daqui.
 *
 * As transações usam `runInTransaction`, e não o `withTransaction` do room-ktx: aquele é
 * `suspend`, e esta API é síncrona por decisão própria (19 arquivos, incluindo o `onCreate` de
 * activities, chamam na thread principal). Virar `suspend` seria reescrever todos eles.
 */
class PlaylistDb private constructor(context: Context) {

    private val appContext = context.applicationContext

    private val db: PulsaDatabase by lazy { PulsaDatabase.get(appContext) }

    private val playlistDao get() = db.playlistDao()
    private val songDao get() = db.playlistSongDao()
    private val favoriteDao get() = db.favoriteDao()
    private val metaDao get() = db.songMetaDao()
    private val metaHistoryDao get() = db.songMetaHistoryDao()
    private val ruleDao get() = db.autoRuleDao()

    fun ensureSpecialPlaylists(context: Context) {
        db.runInTransaction {
            if (playlistDao.countSystem() == 0) {
                val names = arrayOf(
                    context.getString(com.pulsa.player.R.string.gospel_playlist),
                    context.getString(com.pulsa.player.R.string.variadas_playlist),
                    context.getString(com.pulsa.player.R.string.smart_new_playlist),
                    context.getString(com.pulsa.player.R.string.smart_classics_playlist)
                )
                val created = System.currentTimeMillis()
                names.forEach { name ->
                    playlistDao.insert(
                        PlaylistEntity(
                            name = name,
                            created = created,
                            autoAdd = true,
                            system = true
                        )
                    )
                }
            } else {
                // As playlists de sistema nasceram com `auto_add = 0` na v4 e só passaram a
                // preencher sozinhas depois disso. O conserto é por linha e não um UPDATE geral
                // porque uma playlist que o usuário criou não é do sistema.
                playlistDao.systemWithoutAutoAdd().forEach { playlistDao.setAutoAddFor(it) }
            }
            // A quinta de sistema ("Favoritas do mês") nasceu depois das outras quatro, então
            // o aparelho já instalado passa aqui com `countSystem() == 4`: a criação é por
            // nome, e não pela contagem, senão ela nunca nasceria num aparelho antigo. Se já
            // existe alguma playlist com o nome — de sistema ou criada pela pessoa — fica como
            // está: uma playlist alheia não é herdada.
            val monthFavsName = context.getString(com.pulsa.player.R.string.month_favs_playlist)
            if (playlistDao.idByName(monthFavsName) == null) {
                playlistDao.insert(
                    PlaylistEntity(
                        name = monthFavsName,
                        created = System.currentTimeMillis(),
                        autoAdd = true,
                        system = true
                    )
                )
            }
        }
    }

    fun syncAutoSongs(context: Context, songs: List<Song>) {
        val targets = playlistDao.autoAddRows()
        if (targets.isNotEmpty()) {
            val gospelName = context.getString(com.pulsa.player.R.string.gospel_playlist)
            val variadasName = context.getString(com.pulsa.player.R.string.variadas_playlist)
            val smartNewName = context.getString(com.pulsa.player.R.string.smart_new_playlist)
            val smartClassicsName = context.getString(com.pulsa.player.R.string.smart_classics_playlist)
            val monthFavsName = context.getString(com.pulsa.player.R.string.month_favs_playlist)
            val isGospel = Library.isGospel(context, songs)
            targets.forEach { row ->
                // "Favoritas do mês" sai do `when` de propósito: as outras quatro filtram a
                // biblioteca passada e só adicionam; ela tem a fonte própria (as curtidas
                // recentes) e poda a janela rolante — é add + remove, ver [syncMonthFavs].
                if (row.name == monthFavsName) {
                    syncMonthFavs(row.id)
                    return@forEach
                }
                val filtered = when (row.name) {
                    gospelName -> songs.filterIndexed { i, _ -> isGospel[i] }
                    variadasName -> songs.filterIndexed { i, _ -> !isGospel[i] }
                    smartNewName -> songs.filter { it.year >= 2020 }
                    smartClassicsName -> songs.filter { it.year > 0 && it.year < 2000 }
                    else -> songs
                }
                addAllMissingSongs(row.id, filtered)
            }
        }
        // As regras do usuário (ex.: "animes") são independentes do `auto_add` e das quatro de
        // sistema: quem criou a regra pediu para a playlist se preencher sozinha, e esse sync
        // roda a cada abertura do app (MainActivity.seedAutoPlaylists) — é aí que uma faixa
        // nova baixada hoje entra na playlist sem ninguém mexer.
        syncCustomRules(context, songs)
    }

    /**
     * "Favoritas do mês": as curtidas dos últimos 30 dias, como janela rolante.
     *
     * A fonte são as favoritas (`favoritesLikedSince`), e não a biblioteca passada ao sync —
     * por isso consulta o banco direto. A poda é o que mantém o nome honesto: quem descurtiu,
     * ou cuja curtida saiu da janela, sai da playlist na passada seguinte; sem ela a lista
     * acumularia tudo e viraria uma cópia lenta da aba Favoritas.
     *
     * Se a consulta das favoritas falhar, [MonthFavsRules.plan] devolve plano vazio e a
     * playlist fica intocada — uma leitura quebrada não pode apagar a lista de ninguém.
     */
    private fun syncMonthFavs(playlistId: Long) {
        val favorites = runCatching {
            favoritesLikedSince(MonthFavsRules.sinceMs(System.currentTimeMillis()))
        }.getOrNull()
        val plan = MonthFavsRules.plan(songs(playlistId), favorites)
        db.runInTransaction {
            if (plan.add.isNotEmpty()) addAllMissingSongs(playlistId, plan.add)
            if (plan.removeIds.isNotEmpty()) songDao.deleteByIds(playlistId, plan.removeIds)
        }
    }

    /** Aplica as regras de preenchimento automático que o usuário criou (tabela `playlist_auto_rules`). */
    private fun syncCustomRules(context: Context, songs: List<Song>) {
        val grouped = runCatching { ruleDao.allRules() }.getOrDefault(emptyList())
            .groupBy { it.playlistId }
        if (grouped.isEmpty()) return
        grouped.forEach { (playlistId, rows) ->
            val rules = rows.map { AutoRule(it.id, it.playlistId, it.field, it.value) }
            val matched = AutoRules.filter(rules, songs) { songId ->
                Library.genreOf(context, songId)
            }
            addAllMissingSongs(playlistId, matched)
        }
    }

    fun syncAutoPlaylist(context: Context, playlistId: Long, songs: List<Song>) {
        val row = playlistDao.rowById(playlistId)
        if (row != null && row.autoAdd == 1) {
            // Mesmo desvio do "Favoritas do mês" do `syncAutoSongs`: abrir a playlist é o
            // momento em que a pessoa espera ver as curtidas novas já dentro (e as velhas
            // fora da janela já fora).
            if (row.name == context.getString(com.pulsa.player.R.string.month_favs_playlist)) {
                syncMonthFavs(playlistId)
            } else {
                val gospelName = context.getString(com.pulsa.player.R.string.gospel_playlist)
                val variadasName = context.getString(com.pulsa.player.R.string.variadas_playlist)
                val isGospel = Library.isGospel(context, songs)
                val filtered = when (row.name) {
                    gospelName -> songs.filterIndexed { i, _ -> isGospel[i] }
                    variadasName -> songs.filterIndexed { i, _ -> !isGospel[i] }
                    else -> songs
                }
                addAllMissingSongs(playlistId, filtered)
            }
        }
        // Igual ao `syncAutoSongs`: a regra do usuário não depende do `auto_add`. Um `return`
        // no bloco acima não pode sumir com isto — abrir a playlist é o momento em que a
        // pessoa vê se as músicas novas já entraram.
        val rules = runCatching { autoRules(playlistId) }.getOrDefault(emptyList())
        if (rules.isNotEmpty()) {
            val matched = AutoRules.filter(rules, songs) { songId ->
                Library.genreOf(context, songId)
            }
            addAllMissingSongs(playlistId, matched)
        }
    }

    /** Regras de preenchimento automático de uma playlist, na ordem em que foram criadas. */
    fun autoRules(playlistId: Long): List<AutoRule> =
        runCatching { ruleDao.rulesOf(playlistId) }.getOrDefault(emptyList())
            .map { AutoRule(it.id, it.playlistId, it.field, it.value) }

    fun hasRules(playlistId: Long): Boolean =
        runCatching { ruleDao.countOf(playlistId) > 0 }.getOrDefault(false)

    /** Cria uma regra; devolve `false` quando não há o que casar (valor em branco). */
    fun addAutoRule(playlistId: Long, field: String, value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            ruleDao.insert(AutoRuleEntity(playlistId = playlistId, field = field, value = trimmed)) > 0
        }.getOrDefault(false)
    }

    fun removeAutoRule(id: Long) {
        runCatching { ruleDao.delete(id) }
    }

    fun playlists(): List<Playlist> = playlistDao.playlistsWithCount().map {
        Playlist(
            id = it.id,
            name = it.name ?: "",
            count = it.songCount ?: 0,
            autoAdd = it.autoAdd == 1,
            system = it.system == 1
        )
    }

    fun isAutoAdd(playlistId: Long): Boolean = playlistDao.autoAddFlag(playlistId) == 1

    fun setAutoAdd(playlistId: Long, value: Boolean) {
        playlistDao.setAutoAdd(playlistId, value)
    }

    fun addAllMissingSongs(playlistId: Long, songs: List<Song>) {
        db.runInTransaction {
            songs.forEach { addSong(playlistId, it) }
        }
    }

    fun isFavorite(songId: Long): Boolean = favoriteDao.countOf(songId) > 0

    fun setFavorite(song: Song, value: Boolean) {
        if (value) {
            favoriteDao.put(
                FavoriteEntity(
                    songId = song.id,
                    path = song.path,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    albumId = song.albumId,
                    duration = song.durationMs,
                    likedAt = System.currentTimeMillis()
                )
            )
        } else {
            favoriteDao.delete(song.id)
        }
    }

    fun favoritesLikedSince(sinceMs: Long): List<Song> = favoriteDao.likedSince(sinceMs).map(::toSong)

    fun favorites(): List<Song> = favoriteDao.all().map(::toSong)

    fun removeFavorite(songId: Long) {
        favoriteDao.delete(songId)
    }

    fun createPlaylist(name: String): Long = playlistDao.insert(
        PlaylistEntity(name = name.trim(), created = System.currentTimeMillis())
    )

    fun renamePlaylist(id: Long, name: String) {
        playlistDao.rename(id, name.trim())
    }

    fun deletePlaylist(id: Long) {
        db.runInTransaction {
            songDao.deletePlaylistSongs(id)
            playlistDao.deletePlaylist(id)
        }
    }

    fun addSong(playlistId: Long, song: Song): Boolean {
        if (songDao.countOf(playlistId, song.id) > 0) return false
        songDao.insert(
            PlaylistSongEntity(
                playlistId = playlistId,
                songId = song.id,
                path = song.path,
                title = song.title,
                artist = song.artist,
                album = song.album,
                albumId = song.albumId,
                duration = song.durationMs
            )
        )
        return true
    }

    fun removeSong(playlistId: Long, songId: Long) {
        songDao.remove(playlistId, songId)
    }

    fun removeSongFromAll(songId: Long) {
        songDao.removeFromAll(songId)
    }

    fun updateSongMeta(songId: Long, title: String, artist: String, album: String) {
        val old = songMeta(songId)
        updateSongMetaFull(
            songId, title, artist, album,
            old?.year, old?.track, old?.genre, old?.composer
        )
    }

    fun updateSongMetaFull(
        songId: Long,
        title: String,
        artist: String,
        album: String,
        year: Int?,
        track: Int?,
        genre: String?,
        composer: String?
    ) {
        // Os lugares andam juntos de propósito: o nome corrigido precisa aparecer na
        // playlist, na favorita e no override, senão a correção vale em metade da biblioteca.
        db.runInTransaction {
            favoriteDao.updateMeta(songId, title, artist, album)
            songDao.updateMetaEverywhere(songId, title, artist, album)
            metaDao.put(
                SongMetaEntity(
                    songId = songId,
                    title = title,
                    artist = artist,
                    album = album,
                    year = year,
                    track = track,
                    genre = genre,
                    composer = composer
                )
            )
        }
    }

    fun saveMetaOverride(
        songId: Long,
        title: String,
        artist: String,
        album: String,
        year: Int? = null,
        track: Int? = null,
        genre: String? = null,
        composer: String? = null
    ) {
        metaDao.put(
            SongMetaEntity(
                songId = songId,
                title = title,
                artist = artist,
                album = album,
                year = year,
                track = track,
                genre = genre,
                composer = composer
            )
        )
    }

    fun clearMetaOverride(songId: Long) {
        metaDao.delete(songId)
    }

    fun metaOverrides(): Map<Long, SongMeta> {
        val out = HashMap<Long, SongMeta>()
        metaDao.all().forEach {
            out[it.songId] = SongMeta(
                songId = it.songId,
                title = it.title ?: "",
                artist = it.artist ?: "",
                album = it.album ?: "",
                year = it.year,
                track = it.track,
                genre = it.genre,
                composer = it.composer
            )
        }
        return out
    }

    fun songMeta(songId: Long): SongMeta? = metaOverrides()[songId]

    // ---- histórico de edições de metadados (rollback) -----------------------------------
    //
    // Camada fina de propósito: a decisão do que manter e do que podar é de
    // `MetaHistoryRules` (media), e quem grava/consome é o `MusicEditor`. Esta classe
    // continua sendo só a porta do banco para os outros arquivos.

    fun insertMetaHistory(entity: SongMetaHistoryEntity) {
        metaHistoryDao.insert(entity)
    }

    fun latestMetaHistory(songId: Long): SongMetaHistoryEntity? = metaHistoryDao.latest(songId)

    fun metaHistoryCount(): Int = metaHistoryDao.count()

    fun metaHistoryIdsForSong(songId: Long): List<Long> = metaHistoryDao.idsForSong(songId)

    fun metaHistoryOldestIds(n: Int): List<Long> = metaHistoryDao.oldestIds(n)

    fun deleteMetaHistoryIds(ids: List<Long>) {
        if (ids.isNotEmpty()) metaHistoryDao.deleteIds(ids)
    }

    fun deleteMetaHistory(id: Long) {
        metaHistoryDao.delete(id)
    }

    // ---- backup -----------------------------------------------------------------------
    //
    // Estas quatro não são a API de usuário: existem para o `PlaylistBackup` e ficam aqui
    // porque morar no DAO significaria alcançar o `favoriteDao`/`playlistDao` private de fora.
    // O backup é a única coisa que precisa ler caminho + data de curtida, e precisa das duas
    // coisas de uma vez só.

    /** Playlists do usuário, com os caminhos das faixas na ordem em que ele as adicionou. */
    fun backupPlaylists(): List<BackupPlaylist> {
        val out = mutableListOf<BackupPlaylist>()
        db.runInTransaction {
            playlistDao.userPlaylistIds().forEach { id ->
                val row = playlistDao.rowById(id) ?: return@forEach
                out += BackupPlaylist(
                    name = row.name ?: "",
                    paths = songDao.pathsOf(id)
                )
            }
        }
        return out
    }

    /** Favoritas com a data real da curtida, para a "favorita do mês" não virar "de hoje". */
    fun backupFavorites(): List<BackupFavorite> =
        favoriteDao.allWithLikedAt().map { row ->
            BackupFavorite(path = row.path ?: "", likedAt = row.likedAt)
        }

    /**
     * Reaproveita a linha da favorita quando o usuário já tinha curtido, para preservar a data
     * original em vez de carimbar "agora" — senão restaurar um backup de meses atrás faria
     * `favoritesLikedSince` devolver as faixas antigas como se fossem novas e a "favorita do
     * mês" ficaria errada até o fim do mês.
     */
    fun restoreFavorite(song: Song, likedAt: Long) {
        val existing = favoriteDao.allWithLikedAt().firstOrNull { it.songId == song.id }
        favoriteDao.put(
            FavoriteEntity(
                songId = song.id,
                path = song.path,
                title = song.title,
                artist = song.artist,
                album = song.album,
                albumId = song.albumId,
                duration = song.durationMs,
                likedAt = existing?.likedAt ?: likedAt
            )
        )
    }

    /**
     * Acha a playlist pelo nome, ignorando caixa e acento, ou cria uma nova.
     *
     * Casa por nome em vez de criar sempre: restaurar o mesmo arquivo duas vezes não pode
     * duplicar "Batidinhas" umas vinte vezes — backup é a coisa que a pessoa reinstala e restaura
     * mais de uma vez, e duplicar tudo silenciosamente é pior do que não fazer nada.
     */
    fun playlistIdForRestore(name: String): Long {
        val clean = name.trim()
        playlistDao.idByName(clean)?.let { return it }
        val norm = DjCommander.norm(clean)
        playlists().firstOrNull { !it.system && DjCommander.norm(it.name) == norm }
            ?.let { return it.id }
        return createPlaylist(clean)
    }

    fun songs(playlistId: Long): List<Song> = songDao.songsOf(playlistId).map(::toSong)

    /**
     * As colunas nullable viram `Long?`, e o `Cursor.getLong` de antes devolvia `0` no lugar de
     * `NULL` — sem o `?: 0L` aqui as faixas sem álbum sumiriam da lista (id 0 não casa com
     * nada), em vez de aparecerem como desconhecidas.
     */
    private fun toSong(row: SongRow) = Song(
        id = row.songId,
        title = row.title ?: "",
        artist = row.artist ?: "Artista desconhecido",
        album = row.album ?: "Desconhecido",
        albumId = row.albumId ?: 0L,
        durationMs = row.duration ?: 0L,
        path = row.path ?: "",
        year = 0
    )

    companion object {
        @Volatile
        private var instance: PlaylistDb? = null

        fun get(context: Context): PlaylistDb {
            return instance ?: synchronized(this) {
                instance ?: PlaylistDb(context.applicationContext).also { instance = it }
            }
        }
    }
}
