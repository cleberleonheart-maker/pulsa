package com.pulsa.player.media

import com.pulsa.player.core.CrashLogger
import com.pulsa.player.core.Pool

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pulsa.player.MainActivity
import com.pulsa.player.R
import com.pulsa.player.data.ArtLoader
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.data.db.SongMetaHistoryEntity
import com.pulsa.player.model.Song
import com.pulsa.player.playback.Playback
import java.io.File

object MusicEditor {

    private data class Pending(
        val activity: MainActivity,
        val song: Song,
        val title: String,
        val artist: String,
        val album: String,
        val year: Int,
        val track: Int,
        val genre: String,
        val composer: String,
        val onChanged: (() -> Unit)?
    )

    @Volatile
    private var pending: Pending? = null

    @Volatile
    private var pendingBatch: BatchPending? = null

    @Volatile
    private var pendingUndo: UndoPending? = null

    @Volatile
    private var pendingCover: CoverPending? = null

    @Volatile
    private var pendingRename: RenamePending? = null

    private val pendingLock = Any()

    /**
     * Quantos itens por pedido de consentimento do sistema. Mesma razão do [MusicDeleter]:
     * cada item vira uma linha na tela de confirmação, e acima disso a tela fica ilegível.
     */
    private const val BATCH_CHUNK = 150

    fun edit(context: Context, song: Song, onChanged: (() -> Unit)?) {
        Pool.post {
            val tags = load(context, song)
            // A capa acompanha as tags na mesma passada de fundo: `decodeForSong` já
            // ordena manual > faixa > álbum > embutida, então o preview mostra a mesma
            // arte que as telas mostram.
            val cover = runCatching { ArtLoader.decodeForSong(context, song) }.getOrNull()
            val hasManual = runCatching { ArtLoader.hasManualArt(context, song.id) }.getOrDefault(false)
            Pool.onUi {
                val activity = context as? Activity
                if (activity != null && (activity.isFinishing || activity.isDestroyed)) return@onUi
                showDialog(context, song, tags, cover, hasManual, onChanged)
            }
        }
    }

    private fun showDialog(
        context: Context,
        song: Song,
        tags: TagSnapshot,
        cover: Bitmap?,
        hasManual: Boolean,
        onChanged: (() -> Unit)?
    ) {
        val input = LayoutInflater.from(context).inflate(R.layout.dialog_edit_song, null, false)
        val titleInput = input.findViewById<EditText>(R.id.edit_title_input)
        val artistInput = input.findViewById<EditText>(R.id.edit_artist_input)
        val albumInput = input.findViewById<EditText>(R.id.edit_album_input)
        val trackInput = input.findViewById<EditText>(R.id.edit_track_input)
        val yearInput = input.findViewById<EditText>(R.id.edit_year_input)
        val genreInput = input.findViewById<EditText>(R.id.edit_genre_input)
        val composerInput = input.findViewById<EditText>(R.id.edit_composer_input)
        val coverPreview = input.findViewById<ImageView>(R.id.edit_cover_preview)
        val coverChange = input.findViewById<Button>(R.id.edit_cover_change)
        val coverRemove = input.findViewById<Button>(R.id.edit_cover_remove)
        if (cover != null) coverPreview.setImageBitmap(cover)
        else coverPreview.setImageResource(R.drawable.ic_music_note)
        coverRemove.visibility = if (hasManual) View.VISIBLE else View.GONE

        coverChange.setOnClickListener {
            // O seletor é um launcher do `MainActivity` (o registro de resultado só pode
            // existir antes do STARTED, e quem o registra é a Activity hospedeira) — o
            // cast é o mesmo do `save()`, não um `Activity` genérico.
            val activity = (context as? Activity) as? MainActivity
            if (activity == null || activity.isFinishing || activity.isDestroyed) {
                return@setOnClickListener
            }
            synchronized(pendingLock) {
                pendingCover = CoverPending(
                    context.applicationContext, song, coverPreview, coverRemove, onChanged
                )
            }
            activity.launchCoverPick()
        }
        coverRemove.setOnClickListener {
            val app = context.applicationContext
            Pool.post {
                ArtLoader.clearManualArt(app, song.id)
                val next = runCatching { ArtLoader.decodeForSong(app, song) }.getOrNull()
                Pool.onUi {
                    coverRemove.visibility = View.GONE
                    if (next != null) coverPreview.setImageBitmap(next)
                    else coverPreview.setImageResource(R.drawable.ic_music_note)
                    Toast.makeText(app, R.string.edit_cover_removed, Toast.LENGTH_SHORT).show()
                    onChanged?.invoke()
                }
            }
        }

        titleInput.setText(tags.title)
        artistInput.setText(tags.artist)
        albumInput.setText(tags.album)
        trackInput.setText(if (tags.track > 0) tags.track.toString() else "")
        yearInput.setText(if (tags.year > 0) tags.year.toString() else "")
        genreInput.setText(tags.genre)
        composerInput.setText(tags.composer)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.edit_song_title)
            .setView(input)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = MusicTagRules.text(titleInput.text.toString())
                if (title.isEmpty()) {
                    titleInput.error = context.getString(R.string.edit_title_required)
                    return@setOnClickListener
                }
                val track = MusicTagRules.optionalNumber(trackInput.text.toString())
                if (!track.valid) {
                    trackInput.error = context.getString(R.string.edit_invalid_number)
                    return@setOnClickListener
                }
                val year = MusicTagRules.optionalNumber(yearInput.text.toString())
                if (!year.valid) {
                    yearInput.error = context.getString(R.string.edit_invalid_number)
                    return@setOnClickListener
                }
                val artist = MusicTagRules.text(artistInput.text.toString())
                val album = MusicTagRules.text(albumInput.text.toString())
                val genre = MusicTagRules.text(genreInput.text.toString())
                val composer = MusicTagRules.text(composerInput.text.toString())
                save(
                    context, song, title, artist, album,
                    track.value ?: 0, year.value ?: 0, genre, composer, onChanged
                )
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun load(context: Context, song: Song): TagSnapshot {
        val base = readMediaStore(context, song) ?: TagSnapshot(
            title = song.title,
            artist = song.artist,
            album = song.album,
            year = song.year.coerceAtLeast(0),
            track = 0,
            genre = "",
            composer = ""
        )
        val meta = runCatching { PlaylistDb.get(context).songMeta(song.id) }.getOrNull()
            ?: return base
        return base.copy(
            title = if (meta.title.isBlank()) base.title else meta.title,
            artist = if (meta.artist.isBlank()) base.artist else meta.artist,
            album = if (meta.album.isBlank()) base.album else meta.album,
            year = meta.year ?: base.year,
            track = meta.track ?: base.track,
            genre = meta.genre ?: base.genre,
            composer = meta.composer ?: base.composer
        )
    }

    private fun readMediaStore(context: Context, song: Song): TagSnapshot? {
        val projection = arrayOf(
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.GENRE,
            MediaStore.Audio.Media.COMPOSER
        )
        val cursor = runCatching {
            context.contentResolver.query(uri(song.id), projection, null, null, null)
        }.getOrNull() ?: return null
        return cursor.use {
            if (!it.moveToFirst()) return null
            TagSnapshot(
                title = it.getString(it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE))
                    ?.takeIf { value -> value.isNotBlank() } ?: song.title,
                artist = it.getString(it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST))
                    ?.takeIf { value -> value.isNotBlank() } ?: song.artist,
                album = it.getString(it.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM))
                    ?.takeIf { value -> value.isNotBlank() } ?: song.album,
                year = it.getInt(it.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR))
                    .coerceAtLeast(0),
                track = it.getInt(it.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK))
                    .coerceAtLeast(0),
                genre = it.getString(it.getColumnIndexOrThrow(MediaStore.Audio.Media.GENRE))
                    ?: "",
                composer = it.getString(it.getColumnIndexOrThrow(MediaStore.Audio.Media.COMPOSER))
                    ?: ""
            )
        }
    }

    fun onWriteRequestResult(granted: Boolean) {
        // O lote e a edição individual compartilham o mesmo launcher do MainActivity
        // (dois `registerForActivityResult` para o mesmo contrato receberiam o resultado
        // um no lugar do outro), então o roteamento é por qual pendência está armada.
        val pb = synchronized(pendingLock) {
            val cur = pendingBatch
            pendingBatch = null
            cur
        }
        if (pb != null) {
            onBatchWriteResult(pb, granted)
            return
        }
        val pu = synchronized(pendingLock) {
            val cur = pendingUndo
            pendingUndo = null
            cur
        }
        if (pu != null) {
            onUndoWriteResult(pu, granted)
            return
        }
        val pr = synchronized(pendingLock) {
            val cur = pendingRename
            pendingRename = null
            cur
        }
        if (pr != null) {
            onRenameWriteResult(pr, granted)
            return
        }
        val p = synchronized(pendingLock) {
            val cur = pending
            pending = null
            cur
        } ?: return
        CrashLogger.writeLog(p.activity, "EDIT: onWriteRequestResult granted=$granted song=" + p.song.title)
        if (!granted) {
            CrashLogger.writeLog(p.activity, "EDIT: usuario negou permissao, salvando so na Pulsa")
            fallback(p)
            return
        }
        Pool.post {
            if (apply(p)) {
                CrashLogger.writeLog(p.activity, "EDIT: update OK apos permissao")
            } else {
                CrashLogger.writeLog(p.activity, "EDIT: update FALHOU mesmo apos permissao")
                fallback(p)
            }
        }
    }

    fun renameDetected(
        context: Context,
        song: Song,
        title: String,
        artist: String,
        album: String?,
        onDone: (Boolean) -> Unit
    ) {
        Pool.post {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.TITLE, title)
                if (artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, artist)
                if (!album.isNullOrBlank()) put(MediaStore.Audio.Media.ALBUM, album)
            }
            val updated = runCatching {
                context.contentResolver.update(
                    ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id),
                    values, null, null
                ) > 0
            }.getOrDefault(false)
            val dbSaved = runCatching {
                PlaylistDb.get(context).updateSongMeta(song.id, title, artist, album ?: song.album)
                true
            }.getOrDefault(false)
            if (song.path.isNotBlank()) {
                runCatching {
                    MediaScannerConnection.scanFile(
                        context.applicationContext, arrayOf(song.path), arrayOf("audio/*"), null
                    )
                }
            }
            // `refreshCurrentMeta` lê o override no Room e aplica na main por conta própria;
            // pode ser chamado de qualquer thread (antes, mutava `queue`/player daqui, o que
            // dava "wrong thread" no ExoPlayer e corrida com a fila).
            if (updated || dbSaved) Playback.refreshCurrentMeta()
            Pool.onUi { onDone(updated || dbSaved) }
        }
    }

    private fun save(
        context: Context,
        song: Song,
        title: String,
        artist: String,
        album: String,
        track: Int,
        year: Int,
        genre: String,
        composer: String,
        onChanged: (() -> Unit)?
    ) {
        val activity = (context as? Activity) as? MainActivity
        val p = Pending(activity ?: return, song, title, artist, album, year, track, genre, composer, onChanged)
        CrashLogger.writeLog(activity, "EDIT: save iniciado song=" + song.title + " -> " + title + " sdk=" + Build.VERSION.SDK_INT)
        Pool.post {
            // O rollback grava o estado da faixa antes desta edição — e se a gravação
            // falhar a edição segue: desfazer é reforço, não portaria.
            runCatching { recordHistoryRow(p.activity, p.song, load(p.activity, p.song)) }
            if (apply(p)) {
                CrashLogger.writeLog(activity, "EDIT: update OK direto (sem pedir permissao)")
                return@post
            }
            CrashLogger.writeLog(activity, "EDIT: update inicial FALHOU, tentando createWriteRequest")
            if (activity == null) {
                CrashLogger.writeLog(activity, "EDIT: activity null, caindo no fallback")
                fallback(p)
                return@post
            }
            val request = runCatching {
                MediaStore.createWriteRequest(activity.contentResolver, listOf(uri(song.id)))
            }.getOrNull()
            if (request == null) {
                CrashLogger.writeLog(activity, "EDIT: createWriteRequest retornou null/erro, fallback")
                fallback(p)
                return@post
            }
            synchronized(pendingLock) { pending = p }
            CrashLogger.writeLog(activity, "EDIT: lancando createWriteRequest dialog")
            runCatching {
                Pool.onUi { activity.launchWriteRequest(request.intentSender) }
            }.onFailure {
                CrashLogger.writeLog(activity, "EDIT: erro ao lancar dialog: $it")
                synchronized(pendingLock) { pending = null }
                fallback(p)
            }
        }
    }

    private fun apply(p: Pending): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.TITLE, p.title)
            put(MediaStore.Audio.Media.ARTIST, p.artist)
            put(MediaStore.Audio.Media.ALBUM, p.album)
            if (p.track > 0) put(MediaStore.Audio.Media.TRACK, p.track)
            else putNull(MediaStore.Audio.Media.TRACK)
            if (p.year > 0) put(MediaStore.Audio.Media.YEAR, p.year)
            else putNull(MediaStore.Audio.Media.YEAR)
            if (p.genre.isNotBlank()) put(MediaStore.Audio.Media.GENRE, p.genre)
            else putNull(MediaStore.Audio.Media.GENRE)
            if (p.composer.isNotBlank()) put(MediaStore.Audio.Media.COMPOSER, p.composer)
            else putNull(MediaStore.Audio.Media.COMPOSER)
        }
        var ok = false
        var err: String? = null
        try {
            ok = p.activity.contentResolver.update(uri(p.song.id), values, null, null) > 0
        } catch (t: Throwable) {
            err = t.toString()
        }
        if (!ok) {
            CrashLogger.writeLog(p.activity, "EDIT: update retornou ok=false err=$err songId=" + p.song.id)
            diagnosticoFalhaEdicao(p.activity, p.song.id, err)
            return false
        }
        runCatching {
            PlaylistDb.get(p.activity).updateSongMeta(p.song.id, p.title, p.artist, p.album)
            PlaylistDb.get(p.activity).clearMetaOverride(p.song.id)
            if (!p.song.path.isNullOrEmpty()) {
                MediaScannerConnection.scanFile(
                    p.activity.applicationContext,
                    arrayOf(p.song.path),
                    arrayOf("audio/*"),
                    null
                )
            }
        }
        Pool.onUi {
            Toast.makeText(p.activity, R.string.song_edited, Toast.LENGTH_SHORT).show()
            p.onChanged?.invoke()
        }
        return true
    }

    private fun fallback(p: Pending) {
        val dbSaved = runCatching {
            PlaylistDb.get(p.activity).updateSongMetaFull(
                p.song.id, p.title, p.artist, p.album,
                p.year, p.track, p.genre, p.composer
            )
            true
        }.getOrDefault(false)
        CrashLogger.writeLog(p.activity, "EDIT: fallback dbSaved=$dbSaved")
        Pool.onUi {
            Toast.makeText(p.activity, if (dbSaved) R.string.edit_db_only else R.string.edit_failed, Toast.LENGTH_SHORT).show()
            if (dbSaved) p.onChanged?.invoke()
        }
    }

    // ---- Edição em lote (artista/álbum/gênero/ano para várias músicas) ----------------
    //
    // A escada é a mesma da edição individual, para uma lista: tenta o `update` direto
    // (resolve no que o app é dono e no Android antigo), o que falhar pede UM consentimento
    // de sistema para o resto (em pedaços de [BATCH_CHUNK]), e o que ainda falhar é salvo
    // só na Pulsa. O relatório no fim distingue os três resultados em vez de mentir que
    // "tudo deu certo" quando parte ficou só no banco.

    private class BatchPending(
        val app: Context,
        val activity: MainActivity?,
        val queue: ArrayDeque<List<Song>>,
        var current: List<Song>,
        val changes: BatchChanges,
        var updated: Int,
        val failed: MutableList<Song>,
        val onChanged: (() -> Unit)?
    )

    fun editBatch(context: Context, songs: List<Song>, onChanged: (() -> Unit)?) {
        val distinct = songs.distinctBy { it.id }
        if (distinct.isEmpty()) return
        val activity = context as? Activity
        if (activity != null && (activity.isFinishing || activity.isDestroyed)) return
        showBatchDialog(context, distinct, onChanged)
    }

    private fun showBatchDialog(context: Context, songs: List<Song>, onChanged: (() -> Unit)?) {
        val input = LayoutInflater.from(context).inflate(R.layout.dialog_edit_batch, null, false)
        val artistInput = input.findViewById<EditText>(R.id.batch_artist_input)
        val albumInput = input.findViewById<EditText>(R.id.batch_album_input)
        val genreInput = input.findViewById<EditText>(R.id.batch_genre_input)
        val yearInput = input.findViewById<EditText>(R.id.batch_year_input)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.edit_batch_title, songs.size))
            .setView(input)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val year = MusicTagRules.optionalNumber(yearInput.text.toString())
                if (!year.valid) {
                    yearInput.error = context.getString(R.string.edit_invalid_number)
                    return@setOnClickListener
                }
                val changes = MusicBatchRules.changes(
                    artistInput.text.toString(),
                    albumInput.text.toString(),
                    genreInput.text.toString(),
                    year.value
                )
                if (MusicBatchRules.isEmpty(changes)) {
                    Toast.makeText(context, R.string.edit_batch_nothing, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                saveBatch(context, songs, changes, onChanged)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun saveBatch(
        context: Context,
        songs: List<Song>,
        changes: BatchChanges,
        onChanged: (() -> Unit)?
    ) {
        val app = context.applicationContext
        val activity = (context as? Activity) as? MainActivity
        CrashLogger.writeLog(app, "EDIT-BATCH: iniciado n=${songs.size} sdk=${Build.VERSION.SDK_INT}")
        Pool.post {
            var updated = 0
            val failed = ArrayList<Song>(songs.size)
            applyBatch(app, songs, changes, recordHistory = true) { song, ok ->
                if (ok) updated++ else failed += song
            }
            CrashLogger.writeLog(app, "EDIT-BATCH: direto updated=$updated failed=${failed.size}")
            val p = BatchPending(app, activity, ArrayDeque(), emptyList(), changes, updated, ArrayList(), onChanged)
            if (failed.isEmpty()) {
                finishBatch(p)
                return@post
            }
            if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                // Sem Activity (ou Android antigo): não há consentimento de sistema —
                // o que falhou no arquivo é salvo só na Pulsa, com aviso honesto.
                p.failed.addAll(failed)
                finishBatch(p)
                return@post
            }
            p.queue.addAll(failed.chunked(BATCH_CHUNK))
            nextBatchConsent(p)
        }
    }

    /**
     * Tenta o `update` do MediaStore para cada música. Uma falha não derruba o resto do
     * lote: a pessoa marcou 50 músicas e não pode perder 49 por causa de uma.
     *
     * [recordHistory] é `true` só na primeira passada do lote: o histórico guarda o
     * estado ANTES desta edição, e a segunda passada (depois do consentimento) mexeria
     * de novo no que já foi gravado.
     */
    private fun applyBatch(
        app: Context,
        songs: List<Song>,
        changes: BatchChanges,
        recordHistory: Boolean,
        onEach: (Song, Boolean) -> Unit
    ) {
        val values = batchValues(changes)
        for (s in songs) {
            if (recordHistory) {
                val old = runCatching { load(app, s) }.getOrNull()
                // O `runCatching` que o próprio `recordHistoryRow` promete: sem ele, uma
                // falha do histórico derruba o lote inteiro pela exceção — as músicas já
                // passadas ficam atualizadas, as que vem nem são tentadas, e o `finishBatch`
                // (com o relatório honesto) nunca roda. Medido em 02/01/2027 no Redmi 14C:
                // o artista mudou na lista e o toast do lote nunca apareceu.
                if (old != null) runCatching { recordHistoryRow(app, s, old) }
            }
            val res = runCatching { app.contentResolver.update(uri(s.id), values, null, null) }
            val ok = res.getOrDefault(0) > 0
            if (ok) syncRoomAfterFile(app, s)
            else diagnosticoFalhaEdicao(app, s.id, res.exceptionOrNull()?.toString())
            onEach(s, ok)
        }
    }

    /**
     * Grava o estado atual da faixa no histórico e poda o que passou do teto
     * ([MetaHistoryRules]): as últimas [MetaHistoryRules.PER_SONG] edições dela e o
     * teto global da tabela. Roda em background (quem chama já está no `Pool`) e o
     * `runCatching` de quem chama faz a gravação ser best-effort: histórico é
     * reforço do desfazer, não portaria da edição.
     */
    private fun recordHistoryRow(app: Context, song: Song, old: TagSnapshot) {
        val db = PlaylistDb.get(app)
        db.insertMetaHistory(
            SongMetaHistoryEntity(
                songId = song.id,
                editedAt = System.currentTimeMillis(),
                oldTitle = old.title,
                oldArtist = old.artist,
                oldAlbum = old.album,
                oldYear = old.year,
                oldTrack = old.track,
                oldGenre = old.genre,
                oldComposer = old.composer,
                hadOverride = db.songMeta(song.id) != null
            )
        )
        MetaHistoryRules.idsOverPerSongCap(db.metaHistoryIdsForSong(song.id))
            .let { if (it.isNotEmpty()) db.deleteMetaHistoryIds(it) }
        val over = MetaHistoryRules.globalCapDeletes(db.metaHistoryCount())
        if (over > 0) db.deleteMetaHistoryIds(db.metaHistoryOldestIds(over))
    }

    /**
     * Mantém playlist/favorita coerentes depois que o arquivo foi atualizado — o mesmo
     * movimento que o `apply()` da edição individual faz. A cópia do nome mora no Room,
     * e sem isso o lote valeria em metade da biblioteca. Falhar aqui não desfaz o arquivo.
     */
    private fun syncRoomAfterFile(app: Context, song: Song) {
        runCatching {
            val db = PlaylistDb.get(app)
            val t = load(app, song)
            db.updateSongMeta(song.id, t.title, t.artist, t.album)
            db.clearMetaOverride(song.id)
        }
    }

    /**
     * Por que o update do metadado não passou. Sem isto o log só diz `ok=false` e a próxima
     * rodada volta a ser suposição: medido em 02/01/2027 no Redmi 14C (sdk 36), metadado
     * devolve **0 linhas** mesmo depois do consentimento que o sistema deu, enquanto o
     * `DISPLAY_NAME` do renomear passa — e a diferença entre "a linha não existe mais",
     * "existe e recusou a coluna" e "lançou exceção" é o que separa remendo de achismo.
     */
    private fun diagnosticoFalhaEdicao(app: Context, songId: Long, err: String?) {
        val estado = runCatching {
            app.contentResolver.query(
                uri(songId),
                arrayOf(MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.TITLE),
                null,
                null,
                null
            )?.use { c ->
                if (!c.moveToFirst()) "linha ausente"
                else "display=${c.getString(0)} title=${c.getString(1)}"
            } ?: "linha ausente"
        }.getOrDefault("consulta falhou")
        CrashLogger.writeLog(app, "EDIT-DIAG: song=$songId err=$err | $estado")
    }

    /**
     * No lote, campo vazio = não mexe: só o que foi digitado entra no ContentValues.
     * O `GENRE` cai no `InlinedApi` do lint: é constante string, embutida em tempo de
     * compilação, sem referência em runtime nos Android antigos. O baseline cobre as
     * outras ocorrências deste arquivo pela linha de código; esta é nova, e a
     * supressão mora aqui — como já faz o `Ambient`/`PulsaImeService` — em vez de
     * crescer o baseline à mão.
     */
    @SuppressLint("InlinedApi")
    private fun batchValues(c: BatchChanges): ContentValues = ContentValues().apply {
        c.artist?.let { put(MediaStore.Audio.Media.ARTIST, it) }
        c.album?.let { put(MediaStore.Audio.Media.ALBUM, it) }
        c.genre?.let { put(MediaStore.Audio.Media.GENRE, it) }
        c.year?.let { put(MediaStore.Audio.Media.YEAR, it) }
    }

    private fun nextBatchConsent(p: BatchPending) {
        val chunk = p.queue.removeFirstOrNull()
        if (chunk == null) {
            finishBatch(p)
            return
        }
        // A confirmação do sistema só existe do Android 11 pra cá. A checagem mora AQUI,
        // no método da chamada, porque o lint não reconhece a guarda do `saveBatch`
        // atravessando funções — e o baseline cobre a chamada antiga pela linha de código,
        // não esta. Sem guard, `NewApi` barra o CI (min is 23).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            p.failed += chunk
            nextBatchConsent(p)
            return
        }
        p.current = chunk
        val uris = chunk.map { uri(it.id) }
        val consent = runCatching {
            MediaStore.createWriteRequest(p.app.contentResolver, uris)
        }.onFailure {
            CrashLogger.writeLog(p.app, "EDIT-BATCH: createWriteRequest falhou para ${uris.size} itens; salvando só na Pulsa")
        }.getOrNull()
        if (consent == null) {
            p.failed += chunk
            nextBatchConsent(p)
            return
        }
        synchronized(pendingLock) { pendingBatch = p }
        runCatching {
            Pool.onUi { p.activity?.launchWriteRequest(consent.intentSender) }
        }.onFailure {
            synchronized(pendingLock) { pendingBatch = null }
            p.failed += chunk
            CrashLogger.writeLog(p.app, "EDIT-BATCH: erro ao lancar dialog: $it")
            nextBatchConsent(p)
        }
    }

    /** Resultado do consentimento do sistema para um pedaço do lote. */
    private fun onBatchWriteResult(p: BatchPending, granted: Boolean) {
        CrashLogger.writeLog(p.app, "EDIT-BATCH: consent granted=$granted current=${p.current.size}")
        Pool.post {
            if (granted) {
                var okCount = 0
                val still = ArrayList<Song>()
                // `recordHistory = false`: a primeira passada já gravou o estado antigo
                // de cada uma; gravar de novo aqui capturaria o meio do caminho.
                applyBatch(p.app, p.current, p.changes, recordHistory = false) { song, ok ->
                    if (ok) okCount++ else still += song
                }
                p.updated += okCount
                p.failed += still
            } else {
                // Recusa não pergunta de novo: o resto da fila (e o pedaço atual) segue
                // para o salvamento só-na-Pulsa, como já faz a edição individual.
                p.failed += p.current
                p.queue.clear()
            }
            p.current = emptyList()
            if (p.queue.isEmpty()) finishBatch(p) else nextBatchConsent(p)
        }
    }

    /** Salva o que não chegou ao arquivo só na Pulsa (override no Room). Devolve quantos. */
    private fun dbFallback(app: Context, songs: List<Song>, changes: BatchChanges): Int {
        var dbOnly = 0
        for (s in songs) {
            val ok = runCatching {
                val m = MusicBatchRules.merge(load(app, s), changes)
                PlaylistDb.get(app).updateSongMetaFull(
                    s.id, m.title, m.artist, m.album,
                    m.year.takeIf { it > 0 }, m.track.takeIf { it > 0 }, m.genre, m.composer
                )
                true
            }.getOrDefault(false)
            if (ok) dbOnly++
        }
        return dbOnly
    }

    private fun finishBatch(p: BatchPending) {
        val dbOnly = dbFallback(p.app, p.failed, p.changes)
        val lost = p.failed.size - dbOnly
        val total = p.updated + p.failed.size
        CrashLogger.writeLog(p.app, "EDIT-BATCH: fim updated=${p.updated} dbOnly=$dbOnly lost=$lost total=$total")
        Pool.onUi {
            val res = when {
                lost == 0 && dbOnly == 0 ->
                    p.app.getString(R.string.edit_batch_done, p.updated, total)
                lost == 0 ->
                    p.app.getString(R.string.edit_batch_partial, p.updated, dbOnly)
                else ->
                    p.app.getString(R.string.edit_batch_failed, lost, total)
            }
            Toast.makeText(p.app, res, Toast.LENGTH_SHORT).show()
            if (p.updated + dbOnly > 0) p.onChanged?.invoke()
        }
    }

    // ---- Desfazer última edição (rollback de tags) ------------------------------------
    //
    // A escada é a mesma da edição, ao contrário: o valor a escrever é o que o histórico
    // guardou. E o `had_override` decide o que acontece com o override depois — não dá
    // para limpar no impulso: se a faixa já tinha correção local antes da edição, o
    // estado efetivo de antes depende dela, e limpá-la trocaria o retorno.

    /** Como terminou o "desfazer última edição" — honesto, como o salvamento. */
    enum class UndoOutcome { RESTORED, RESTORED_DB_ONLY, NONE }

    private class UndoPending(
        val app: Context,
        val song: Song,
        val row: SongMetaHistoryEntity,
        val onDone: (UndoOutcome) -> Unit
    )

    fun undoLastEdit(context: Context, song: Song, onDone: (UndoOutcome) -> Unit) {
        val app = context.applicationContext
        val activity = (context as? Activity) as? MainActivity
        Pool.post {
            val row = runCatching { PlaylistDb.get(app).latestMetaHistory(song.id) }.getOrNull()
            if (row == null) {
                Pool.onUi { onDone(UndoOutcome.NONE) }
                return@post
            }
            CrashLogger.writeLog(app, "EDIT-UNDO: song=${song.id} volta para '${row.oldTitle}'")
            val res = runCatching { app.contentResolver.update(uri(song.id), undoValues(row), null, null) }
            val ok = res.getOrDefault(0) > 0
            if (!ok) diagnosticoFalhaEdicao(app, song.id, res.exceptionOrNull()?.toString())
            if (ok) {
                restoreRoomAfterUndo(app, song, row, fileRestored = true)
                // A edição está desfeita em todo lugar: a linha não significa mais nada.
                runCatching { PlaylistDb.get(app).deleteMetaHistory(row.id) }
                Pool.onUi { onDone(UndoOutcome.RESTORED) }
                return@post
            }
            // A checagem de SDK mora AQUI, no método da chamada: o lint não a propaga
            // entre funções (a mesma lição do lote). Sem Android 11 não há consentimento
            // de sistema — o desfazer vira só-na-Pulsa, com a linha preservada.
            if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                restoreRoomAfterUndo(app, song, row, fileRestored = false)
                Pool.onUi { onDone(UndoOutcome.RESTORED_DB_ONLY) }
                return@post
            }
            val consent = runCatching {
                MediaStore.createWriteRequest(app.contentResolver, listOf(uri(song.id)))
            }.getOrNull()
            if (consent == null) {
                restoreRoomAfterUndo(app, song, row, fileRestored = false)
                Pool.onUi { onDone(UndoOutcome.RESTORED_DB_ONLY) }
                return@post
            }
            synchronized(pendingLock) { pendingUndo = UndoPending(app, song, row, onDone) }
            runCatching {
                Pool.onUi { activity.launchWriteRequest(consent.intentSender) }
            }.onFailure {
                synchronized(pendingLock) { pendingUndo = null }
                restoreRoomAfterUndo(app, song, row, fileRestored = false)
                Pool.onUi { onDone(UndoOutcome.RESTORED_DB_ONLY) }
            }
        }
    }

    /** O resultado do consentimento do sistema para o desfazer. */
    private fun onUndoWriteResult(p: UndoPending, granted: Boolean) {
        CrashLogger.writeLog(p.app, "EDIT-UNDO: consent granted=$granted song=${p.song.id}")
        Pool.post {
            if (granted) {
                val res = runCatching {
                    p.app.contentResolver.update(uri(p.song.id), undoValues(p.row), null, null)
                }
                val ok = res.getOrDefault(0) > 0
                if (!ok) diagnosticoFalhaEdicao(p.app, p.song.id, res.exceptionOrNull()?.toString())
                if (ok) {
                    restoreRoomAfterUndo(p.app, p.song, p.row, fileRestored = true)
                    runCatching { PlaylistDb.get(p.app).deleteMetaHistory(p.row.id) }
                    Pool.onUi { p.onDone(UndoOutcome.RESTORED) }
                    return@post
                }
            }
            // Recusa ou update que ainda não passa: desfazer só na Pulsa. A linha fica —
            // é o que permite tentar de novo quando houver permissão para o arquivo.
            restoreRoomAfterUndo(p.app, p.song, p.row, fileRestored = false)
            Pool.onUi { p.onDone(UndoOutcome.RESTORED_DB_ONLY) }
        }
    }

    /**
     * Os valores antigos de volta ao MediaStore — os sete campos, com a mesma regra do
     * `apply()` da edição: 0/vazio vira NULL, porque "não existe" não é o mesmo que
     * "zero". O `GENRE` cai no `InlinedApi` (constante string embutida em compilação);
     * a supressão segue a do `batchValues`.
     */
    @SuppressLint("InlinedApi")
    private fun undoValues(row: SongMetaHistoryEntity): ContentValues = ContentValues().apply {
        put(MediaStore.Audio.Media.TITLE, row.oldTitle)
        put(MediaStore.Audio.Media.ARTIST, row.oldArtist)
        put(MediaStore.Audio.Media.ALBUM, row.oldAlbum)
        if (row.oldYear > 0) put(MediaStore.Audio.Media.YEAR, row.oldYear)
        else putNull(MediaStore.Audio.Media.YEAR)
        if (row.oldTrack > 0) put(MediaStore.Audio.Media.TRACK, row.oldTrack)
        else putNull(MediaStore.Audio.Media.TRACK)
        if (row.oldGenre.isNotBlank()) put(MediaStore.Audio.Media.GENRE, row.oldGenre)
        else putNull(MediaStore.Audio.Media.GENRE)
        if (row.oldComposer.isNotBlank()) put(MediaStore.Audio.Media.COMPOSER, row.oldComposer)
        else putNull(MediaStore.Audio.Media.COMPOSER)
    }

    /**
     * Playlist/favorita (e o override) voltam aos valores antigos — o mesmo movimento
     * `updateSongMetaFull` + `clearMetaOverride` fazem numa edição. O override só sai
     * quando o arquivo voltou E a faixa não tinha correção local antes: senão é ele (ou
     * o arquivo) que carrega o estado antigo para as listas.
     */
    private fun restoreRoomAfterUndo(
        app: Context,
        song: Song,
        row: SongMetaHistoryEntity,
        fileRestored: Boolean
    ) {
        runCatching {
            val db = PlaylistDb.get(app)
            db.updateSongMetaFull(
                song.id, row.oldTitle, row.oldArtist, row.oldAlbum,
                row.oldYear.takeIf { it > 0 }, row.oldTrack.takeIf { it > 0 },
                row.oldGenre, row.oldComposer
            )
            if (fileRestored && !row.hadOverride) db.clearMetaOverride(song.id)
        }
        // A faixa que está tocando também precisa ver o nome antigo: `refreshCurrentMeta`
        // lê o Room e aplica na main por conta própria — pode vir de qualquer thread.
        Playback.refreshCurrentMeta()
    }

    // ---- Renomear arquivo (fase 4) ------------------------------------------------------
    //
    // Renomear é o `DISPLAY_NAME` do MediaStore: com a permissão, o provider renomeia
    // o arquivo e atualiza o próprio índice. A escada é a mesma da edição (update
    // direto → consentimento → recusa honesta), mas o desfecho negativo aqui não tem
    // meio-termo: ou o arquivo mudou de nome, ou a resposta é "o sistema não permitiu".
    // O spike no aparelho (01/01/2027, Redmi 14C/HyperOS) respondeu as duas coisas: o
    // `update` direto renomeou um arquivo de `Music/Downloads` sem diálogo, e **devolveu
    // sucesso num MP3 do WhatsApp que não mudou de nome** — daí o `tryRename` reler a linha
    // antes de afirmar, e a tela recusar o nome que o arquivo já tem.
    //
    // A segunda rodada (5.13.1 no mesmo aparelho) mostrou que reler a linha não basta: o
    // provider **aceitou a linha do MP3 do WhatsApp e deixou o arquivo parado**, e num
    // arquivo que renomeou de verdade a lista continuou com o nome velho, porque o `TITLE`
    // da linha só é rederivado do nome novo num rescan. As duas correções: o update direto
    // só vale no que o app é dono (`owner_package_name`), e o renomear termina num rescan do
    // caminho novo antes de dizer que deu certo.
    //
    // A terceira rodada (5.13.2) mostrou que o rescan sozinho não basta: o arquivo renomeou
    // de verdade (`It's Raining Tacos.mp3`, ctime novo) e a lista ficou com o nome velho — o
    // scanner pode recusar a pasada de um arquivo de outro aplicativo em silêncio. Quem
    // escreve o título agora é o app, e só quando o título **era** o nome do arquivo
    // (`FileNamer.tituloDerivaDoNome`); título de tag fica, porque é da música.

    private class RenamePending(
        val app: Context,
        val song: Song,
        val newName: String,
        val onDone: (Boolean) -> Unit
    )

    /** As tags efetivas da faixa — o diálogo de renomear sugere a partir delas. */
    fun loadTags(context: Context, song: Song): TagSnapshot = load(context, song)

    fun applyRename(context: Context, song: Song, newName: String, onDone: (Boolean) -> Unit) {
        val app = context.applicationContext
        val activity = (context as? Activity) as? MainActivity
        CrashLogger.writeLog(app, "EDIT-RENAME: song=${song.id} -> $newName")
        Pool.post {
            // O update direto só vale no que o app é dono: no MP3 do WhatsApp (5.13.1) o
            // provider aceitou a linha e o arquivo ficou no lugar, e a linha relida não
            // conta essa história. Dono de outro é caso de consentimento, não de update.
            // Abaixo do Q não existe `owner_package_name` e o app tem `WRITE_EXTERNAL_STORAGE`
            // (maxSdk 28): aí o update direto vale como sempre valeu.
            val dono = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || ehDonoDoApp(app, song.id)
            val direto = if (dono) tryRename(app, song, newName) else null
            if (direto != null) {
                CrashLogger.writeLog(app, "EDIT-RENAME: OK direto -> $direto")
                reindexarEConfirmar(app, song, direto, onDone)
                return@post
            }
            CrashLogger.writeLog(app, "EDIT-RENAME: sem update direto (dono=$dono); Indo ao consentimento")
            // A checagem de SDK mora AQUI, no método da chamada — a lição do lote.
            if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                CrashLogger.writeLog(app, "EDIT-RENAME: sem caminho de consentimento; negado")
                Pool.onUi { onDone(false) }
                return@post
            }
            val consent = runCatching {
                MediaStore.createWriteRequest(app.contentResolver, listOf(uri(song.id)))
            }.getOrNull()
            if (consent == null) {
                CrashLogger.writeLog(app, "EDIT-RENAME: createWriteRequest null; negado")
                Pool.onUi { onDone(false) }
                return@post
            }
            synchronized(pendingLock) { pendingRename = RenamePending(app, song, newName, onDone) }
            runCatching {
                Pool.onUi { activity.launchWriteRequest(consent.intentSender) }
            }.onFailure {
                synchronized(pendingLock) { pendingRename = null }
                CrashLogger.writeLog(app, "EDIT-RENAME: erro ao lancar dialog; negado")
                Pool.onUi { onDone(false) }
            }
        }
    }

    /**
     * O rename e o nome que a linha **ficou carregando** — `null` quando nada mudou. Devolver o
     * nome em vez de `true` é o que a confirmação precisa: o provider ajusta o nome quando ele
     * conflita com outro arquivo (medido em 01/01/2027 no Redmi 14C: dois "It's Raining Tacos"
     * viraram `It's Raining Tacos.mp3` e `It's Raining Tacos (1).mp3`), e exigir o nome pedido
     * à letra transformava um renome que **aconteceu** em "o sistema não permitiu".
     */
    private fun tryRename(app: Context, song: Song, newName: String): String? {
        val velho = song.path.orEmpty().substringAfterLast('/')
        val updated = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, newName)
            }
            app.contentResolver.update(uri(song.id), values, null, null) > 0
        }.getOrDefault(false)
        // Contar linha afetada não é rename: medido em 01/01/2027 no Redmi 14C (HyperOS), o
        // `update` de um arquivo do WhatsApp devolveu "afetado" e o arquivo ficou com o nome
        // velho. Reler a linha é o que separa "renamei" de "prometi renomear" — e é o que
        // deixa a escada descer ao consentimento em vez de parar num sucesso inventado.
        if (!updated) return null
        val atual = displayName(app, song.id) ?: return null
        if (atual == velho) return null
        // E o arquivo? Só se o caminho se via antes: em `Android/media/<outro app>` o caminho
        // não é legível de fora (scoped storage) e aí a linha é o que há para conferir. Nos
        // compartilhados (`Music/`, `Download/`) a conferência no disco pega o provider que
        // mexeu no índice e deixou o arquivo parado — e o que se procura é o nome que a linha
        // ficou carregando, não o que foi pedido.
        val antes = File(song.path.orEmpty())
        if (antes.exists()) {
            val depois = File(antes.parent, atual)
            if (!depois.exists()) {
                // O provider aceitou a linha e não moveu o arquivo (medido em 02/01/2027 no
                // Redmi 14C: um MP3 de `Music/Downloads` cujo ctime mudou e o nome ficou).
                // Devolver a linha ao nome que o arquivo tem: se ela ficar, a biblioteca
                // passa a apontar para um caminho que não existe, e o renomear seguinte
                // compara com um fantasma e devolve "já tem esse nome" para sempre.
                reverterNome(app, song.id, velho)
                return null
            }
        }
        return atual
    }

    /** A linha volta ao nome que o arquivo tem — o índice não pode apontar para um fantasma. */
    private fun reverterNome(app: Context, id: Long, nome: String) {
        runCatching {
            app.contentResolver.update(
                uri(id),
                ContentValues().apply { put(MediaStore.Audio.Media.DISPLAY_NAME, nome) },
                null,
                null
            )
        }
    }

    /**
     * Remarcar a pasta onde o arquivo deveria estar: é o que faz o MediaStore reencontrar o
     * arquivo de verdade e consertar a linha. Só a pasta — o que está errado é aquele
     * caminho, e varrer a biblioteca inteira por causa de um fantasma é desperdício.
     */
    fun reindexarPasta(app: Context, dir: File?, onDone: () -> Unit) {
        val filhos = runCatching { dir?.listFiles() }.getOrNull()
        if (filhos == null) {
            onDone()
            return
        }
        val alvos = filhos.filter { it.isFile && GalleryScanner.ehMidia(it.name) }
            .map { it.absolutePath }
        if (alvos.isEmpty()) {
            onDone()
            return
        }
        CrashLogger.writeLog(app, "EDIT-RENAME: remontando ${alvos.size} arquivo(s) de ${dir?.path}")
        val lancou = runCatching {
            MediaScannerConnection.scanFile(app, alvos.toTypedArray(), null) { _, _ -> onDone() }
        }.isSuccess
        if (!lancou) onDone()
    }

    /**
     * O MediaStore guarda quem é o dono do arquivo (`owner_package_name`). Só o dono renomeia
     * de verdade: fora disso o provider chega a aceitar a linha e deixar o arquivo parado
     * (medido em 01/01/2027 com um MP3 do WhatsApp), então o update direto só vale quando a
     * resposta é "este app" — dono desconhecido desce ao consentimento, que é para isso que
     * a escada existe.
     */
    @SuppressLint("InlinedApi")
    private fun ehDonoDoApp(app: Context, id: Long): Boolean =
        runCatching {
            app.contentResolver.query(
                uri(id),
                arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME),
                null,
                null,
                null
            )?.use { c -> c.moveToFirst() && c.getString(0) == app.packageName } == true
        }.getOrDefault(false)

    /**
     * O rename troca o `DISPLAY_NAME`, mas o `TITLE` da linha só é rederivado do nome novo num
     * rescan — sem ele a lista continua mostrando o nome velho depois de "renomeado" (medido
     * em 01/01/2027: o arquivo virou `It's Raining Tacos.mp3` e a lista ficou com o nome
     * antigo). O rescan sozinho não bastou: o arquivo é de outro aplicativo e o scanner pode
     * recusar a pasada em silêncio. Então o app escreve o título ele mesmo quando ele **era**
     * o nome do arquivo, e o rescan segue como reforço — a confirmação não espera por ele,
     * senão um scan recusado segura o aviso para sempre.
     */
    private fun reindexarEConfirmar(
        app: Context,
        song: Song,
        novo: String,
        onDone: (Boolean) -> Unit
    ) {
        alinharTitulo(app, song, novo)
        val caminho = FileNamer.pathAfterRename(song.path.orEmpty(), novo)
        val lancou = runCatching {
            MediaScannerConnection.scanFile(app, arrayOf(caminho), arrayOf("audio/*"), null)
        }.isSuccess
        CrashLogger.writeLog(app, "EDIT-RENAME: reindexando $caminho lancou=$lancou")
        Pool.onUi { onDone(true) }
    }

    /**
     * Título que é o nome do arquivo vira o nome novo; título que veio de tag fica, porque
     * essa informação é da música e não do renomear. Sem tag o MediaStore guarda o nome sem
     * extensão, e é exatamente esse caso que a lista mostrava velho.
     */
    private fun alinharTitulo(app: Context, song: Song, novo: String) {
        val velho = FileNamer.stemOf(song.path.orEmpty())
        if (!FileNamer.tituloDerivaDoNome(song.title, velho)) return
        val titulo = FileNamer.stemOf(novo)
        val atualizado = runCatching {
            app.contentResolver.update(
                uri(song.id),
                ContentValues().apply { put(MediaStore.Audio.Media.TITLE, titulo) },
                null,
                null
            ) > 0
        }.getOrDefault(false)
        CrashLogger.writeLog(app, "EDIT-RENAME: titulo $velho -> $titulo atualizado=$atualizado")
    }

    /** O `DISPLAY_NAME` que a linha carrega agora — `null` quando a leitura falha. Sem leitura não há afirmação. */
    private fun displayName(app: Context, id: Long): String? =
        runCatching {
            app.contentResolver.query(
                uri(id),
                arrayOf(MediaStore.Audio.Media.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()

    /** O resultado do consentimento do sistema para o renomear. */
    private fun onRenameWriteResult(p: RenamePending, granted: Boolean) {
        CrashLogger.writeLog(p.app, "EDIT-RENAME: consent granted=$granted song=${p.song.id}")
        Pool.post {
            // Recusa não pergunta de novo: a resposta é a negativa honesta.
            val novo = if (granted) tryRename(p.app, p.song, p.newName) else null
            if (novo != null) reindexarEConfirmar(p.app, p.song, novo, p.onDone)
            else Pool.onUi { p.onDone(false) }
        }
    }

    // ---- Capa manual (editor) ---------------------------------------------------------

    private class CoverPending(
        val app: Context,
        val song: Song,
        val preview: ImageView,
        val removeButton: Button,
        val onChanged: (() -> Unit)?
    )

    /**
     * Resultado do seletor de imagem do sistema para a capa manual. `null` é cancelamento
     * — não aconteceu nada e não há toast: cancelar o seletor não é erro (a mesma lição
     * do `MusicDeleter`, em que "permissão negada" era mentira para quem só disse não).
     */
    fun onCoverPickResult(uri: Uri?) {
        val p = synchronized(pendingLock) {
            val cur = pendingCover
            pendingCover = null
            cur
        } ?: return
        if (uri == null) return
        Pool.post {
            // Decode em duas passagens (o mesmo do avatar no `PerfilActivity`): foto de
            // 12 MP sem amostragem comeriam ~50 MB para virar capa de 512 px.
            val bmp = decodeSampled(p.app, uri, 512, 512)
            val ok = bmp != null && ArtLoader.putManualArt(p.app, p.song.id, bmp)
            val shown = if (ok) {
                runCatching { ArtLoader.decodeForSong(p.app, p.song) }.getOrNull()
            } else null
            Pool.onUi {
                if (!ok) {
                    Toast.makeText(p.app, R.string.edit_cover_failed, Toast.LENGTH_SHORT).show()
                    return@onUi
                }
                p.preview.setImageBitmap(shown ?: bmp)
                p.removeButton.visibility = View.VISIBLE
                Toast.makeText(p.app, R.string.edit_cover_set, Toast.LENGTH_SHORT).show()
                p.onChanged?.invoke()
            }
        }
    }

    private fun decodeSampled(app: Context, uri: Uri, maxW: Int, maxH: Int): Bitmap? =
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            app.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > maxW * 2 || bounds.outHeight / sample > maxH * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            app.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull()

    private fun uri(songId: Long): android.net.Uri {
        return ContentUris.withAppendedId(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            songId
        )
    }
}
