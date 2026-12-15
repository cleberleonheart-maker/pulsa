package com.pulsa.player.media

import com.pulsa.player.core.CrashLogger
import com.pulsa.player.core.Pool

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContentUris
import android.content.ContentValues
import android.media.MediaScannerConnection
import android.os.Build
import android.provider.MediaStore
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pulsa.player.MainActivity
import com.pulsa.player.R
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.model.Song
import com.pulsa.player.model.SongMeta
import com.pulsa.player.playback.Playback

object MusicEditor {

    private data class Tags(
        val title: String,
        val artist: String,
        val album: String,
        val year: Int,
        val track: Int,
        val genre: String,
        val composer: String
    )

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

    private val pendingLock = Any()

    fun edit(context: Context, song: Song, onChanged: (() -> Unit)?) {
        Pool.post {
            val tags = load(context, song)
            Pool.onUi {
                val activity = context as? Activity
                if (activity != null && (activity.isFinishing || activity.isDestroyed)) return@onUi
                showDialog(context, song, tags, onChanged)
            }
        }
    }

    private fun showDialog(context: Context, song: Song, tags: Tags, onChanged: (() -> Unit)?) {
        val input = LayoutInflater.from(context).inflate(R.layout.dialog_edit_song, null, false)
        val titleInput = input.findViewById<EditText>(R.id.edit_title_input)
        val artistInput = input.findViewById<EditText>(R.id.edit_artist_input)
        val albumInput = input.findViewById<EditText>(R.id.edit_album_input)
        val trackInput = input.findViewById<EditText>(R.id.edit_track_input)
        val yearInput = input.findViewById<EditText>(R.id.edit_year_input)
        val genreInput = input.findViewById<EditText>(R.id.edit_genre_input)
        val composerInput = input.findViewById<EditText>(R.id.edit_composer_input)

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

    private fun load(context: Context, song: Song): Tags {
        val base = readMediaStore(context, song) ?: Tags(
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

    /**
     * O que o usuário via como "atual" antes da edição: override (se houver) prevalece sobre o
     * MediaStore, que prevalece sobre os campos brutos da `Song`. Usado para o snapshot de
     * desfazer — sem consultar o MediaStore duas vezes.
     */
    private fun effectiveTags(
        metaBefore: SongMeta?,
        storeBefore: Tags?,
        song: Song
    ): Tags {
        val base = storeBefore ?: Tags(
            title = song.title,
            artist = song.artist,
            album = song.album,
            year = song.year.coerceAtLeast(0),
            track = 0,
            genre = "",
            composer = ""
        )
        val meta = metaBefore ?: return base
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

    private fun readMediaStore(context: Context, song: Song): Tags? {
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
            Tags(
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
            // Snapshot de 1 nível: o que estava antes de tocar em qualquer coisa.
            val metaBefore = PlaylistDb.get(context).songMeta(song.id)
            val storeBefore = readMediaStore(context, song)
            val effective = effectiveTags(metaBefore, storeBefore, song)
            PlaylistDb.get(context).saveTagRollbackSnapshot(
                song.id,
                effective.title, effective.artist, effective.album,
                effective.year, effective.track, effective.genre, effective.composer,
                metaBefore != null
            )
            CrashLogger.writeLog(activity, "EDIT: snapshot salvo para desfazer song=" + song.title)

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
        if (!commitTags(
                p.activity, p.song, p.title, p.artist, p.album,
                p.track, p.year, p.genre, p.composer
            )) {
            CrashLogger.writeLog(p.activity, "EDIT: update retornou ok=false songId=" + p.song.id)
            return false
        }
        PlaylistDb.get(p.activity).clearMetaOverride(p.song.id)
        if (!p.song.path.isNullOrEmpty()) {
            runCatching {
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

    /**
     * Gravam os 7 campos no MediaStore e espelham title/artist/album nas favoritas/playlists.
     * Retorna true se o MediaStore aceitou (ainda que o espelho Room falhe, o arquivo ficou
     * certo). Sem UI: cabe ao chamador decidir toast/onChanged.
     */
    private fun commitTags(
        activity: MainActivity,
        song: Song,
        title: String,
        artist: String,
        album: String,
        track: Int,
        year: Int,
        genre: String,
        composer: String
    ): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, artist)
            put(MediaStore.Audio.Media.ALBUM, album)
            if (track > 0) put(MediaStore.Audio.Media.TRACK, track)
            else putNull(MediaStore.Audio.Media.TRACK)
            if (year > 0) put(MediaStore.Audio.Media.YEAR, year)
            else putNull(MediaStore.Audio.Media.YEAR)
            if (genre.isNotBlank()) put(MediaStore.Audio.Media.GENRE, genre)
            else putNull(MediaStore.Audio.Media.GENRE)
            if (composer.isNotBlank()) put(MediaStore.Audio.Media.COMPOSER, composer)
            else putNull(MediaStore.Audio.Media.COMPOSER)
        }
        return try {
            val ok = activity.contentResolver.update(uri(song.id), values, null, null) > 0
            if (ok) {
                PlaylistDb.get(activity).updateSongMeta(song.id, title, artist, album)
                PlaylistDb.get(activity).clearMetaOverride(song.id)
            }
            ok
        } catch (t: Throwable) {
            CrashLogger.writeLog(activity, "EDIT: commitTags excecao songId=" + song.id + " err=" + t)
            false
        }
    }

    /**
     * Item 30x — desfaz a última edição de tags de [song], restaurando o snapshot pré-edição.
     * Retorna true se havia snapshot para desfazer.
     */
    fun rollback(context: Context, song: Song, onChanged: (() -> Unit)?): Boolean {
        val snapshot = PlaylistDb.get(context).readTagRollbackSnapshot(song.id) ?: return false
        val activity = (context as? Activity) as? MainActivity
        if (activity == null) {
            // Sem activity: grava só no Room (mesmo fallback do editor).
            PlaylistDb.get(context).saveMetaOverride(
                song.id, snapshot.title ?: "", snapshot.artist ?: "", snapshot.album ?: "",
                snapshot.year, snapshot.track, snapshot.genre, snapshot.composer
            )
            PlaylistDb.get(context).clearTagRollbackSnapshot(song.id)
            Pool.onUi { onChanged?.invoke() }
            return true
        }
        Pool.post {
            val ok = commitTags(
                activity, song,
                snapshot.title ?: "", snapshot.artist ?: "", snapshot.album ?: "",
                snapshot.track ?: 0, snapshot.year ?: 0, snapshot.genre ?: "", snapshot.composer ?: ""
            )
            if (!ok) {
                PlaylistDb.get(activity).saveMetaOverride(
                    song.id, snapshot.title ?: "", snapshot.artist ?: "", snapshot.album ?: "",
                    snapshot.year, snapshot.track, snapshot.genre, snapshot.composer
                )
            }
            PlaylistDb.get(activity).clearTagRollbackSnapshot(song.id)
            Pool.onUi {
                if (ok) {
                    Toast.makeText(activity, R.string.edit_undo_done, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, R.string.edit_undo_db_only, Toast.LENGTH_SHORT).show()
                }
                onChanged?.invoke()
            }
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

    private fun uri(songId: Long): android.net.Uri {
        return ContentUris.withAppendedId(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            songId
        )
    }
}
