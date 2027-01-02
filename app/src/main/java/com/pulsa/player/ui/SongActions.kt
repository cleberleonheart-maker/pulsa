package com.pulsa.player.ui

import android.app.AlertDialog
import android.content.ContentUris
import android.content.Context
import android.media.RingtoneManager
import android.provider.MediaStore
import android.view.LayoutInflater
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pulsa.player.ConverterActivity
import com.pulsa.player.R
import com.pulsa.player.data.ArtLoader
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.data.VideoLibrary
import com.pulsa.player.model.Song
import com.pulsa.player.playback.Playback
import com.pulsa.player.media.FileNamer
import com.pulsa.player.media.MusicDeleter
import com.pulsa.player.media.MusicEditor
import com.pulsa.player.audio.RingtoneSetter
import com.pulsa.player.core.Pool
import java.io.File

object SongActions {

    /**
 * Menu de uma música.
 *
 * **Por que o diálogo abre depois de [Pool.post].** O rótulo do item de favorito depende
 * do banco ("Favoritar" ou "Remover dos favoritos"), e essa leitura estava na main thread —
 * o Room lança exceção ali. Como o mesmo padrão já era usado no [PlaylistDialog.showAdd], o
 * diálogo abre alguns milissegundos depois do toque, com o rótulo certo. A alternativa (abrir
 * na hora e corrigir o texto depois) mostra "Favoritar" numa música que já é favorita, que é
 * pior do que um piscar de delay.
 */
fun show(
        context: Context,
        song: Song,
        extra: Pair<Int, () -> Unit>? = null,
        onDeleted: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        Pool.post {
            val favorite = runCatching { PlaylistDb.get(appCtx).isFavorite(song.id) }.getOrDefault(false)
            Pool.onUi { showDialog(context, appCtx, song, favorite, extra, onDeleted) }
        }
    }

    private fun showDialog(
        context: Context,
        appCtx: Context,
        song: Song,
        favorite: Boolean,
        extra: Pair<Int, () -> Unit>?,
        onDeleted: (() -> Unit)?
    ) {
        if (context is android.app.Activity && (context.isFinishing || context.isDestroyed)) return
        val favoriteLabel = if (favorite) {
            context.getString(R.string.favorite_remove)
        } else {
            context.getString(R.string.favorite_add)
        }
        val items = mutableListOf(
            context.getString(R.string.song_action_play_now),
            context.getString(R.string.play_next),
            // F2b: "Tocar agora" substitui a fila; estas juntam sem trocar o que toca.
            context.getString(R.string.add_to_queue),
            context.getString(R.string.add_to_playlist),
            favoriteLabel,
            context.getString(R.string.share_music),
            context.getString(R.string.converter_clip),
            context.getString(R.string.ringtone_phone),
            context.getString(R.string.ringtone_notification),
            context.getString(R.string.ringtone_alarm),
            context.getString(R.string.edit_song),
            context.getString(R.string.edit_rename),
            // O rollback aparece sempre que o menu aparece: o item esconder-se por uma
            // checagem que envelhece é pior do que um toque que diz "não há edição para
            // desfazer". Quem lê o histórico de verdade é o `confirmUndo`, já na pool.
            context.getString(R.string.edit_undo),
            context.getString(R.string.delete_song)
        )
        if (extra != null) items += context.getString(extra.first)
        MaterialAlertDialogBuilder(context)
            .setTitle(song.title)
            .setItems(items.toTypedArray()) { dialog, which ->
                when (which) {
                    0 -> Playback.start(listOf(song), 0)
                    1 -> playNext(context, listOf(song))
                    2 -> enqueue(context, listOf(song))
                    3 -> PlaylistDialog.showAdd(context, song)
                    4 -> toggleFavorite(appCtx, context, song, favorite, onDeleted)
                    5 -> share(context, song)
                    6 -> ConverterActivity.startClip(
                        context,
                        ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            song.id
                        ).toString(),
                        song.title
                    )
                    7 -> RingtoneSetter.setAs(context, song, RingtoneManager.TYPE_RINGTONE)
                    8 -> RingtoneSetter.setAs(context, song, RingtoneManager.TYPE_NOTIFICATION)
                    9 -> RingtoneSetter.setAs(context, song, RingtoneManager.TYPE_ALARM)
                    10 -> MusicEditor.edit(context, song, onDeleted)
                    11 -> confirmRename(context, song, onDeleted)
                    12 -> confirmUndo(context, song, onDeleted)
                    13 -> confirmDelete(context, song, onDeleted)
                    else -> extra?.second?.invoke()
                }
                dialog.dismiss()
            }
            .show()
    }

    /**
     * Inverte o favorito e só então avisa.
     *
     * O `Toast` sai depois da escrita, e não antes: confirmar "adicionado" quando o insert
     * falhou é a forma mais rápida de fazer o usuário confiar num estado que não existe. O
     * `!favorite` vem do rótulo já exibido, que é a mesma leitura — inverter de novo aqui
     * partiria de um valor possivelmente velho.
     */
    private fun toggleFavorite(
        appCtx: Context,
        context: Context,
        song: Song,
        favorite: Boolean,
        onDeleted: (() -> Unit)?
    ) {
        Pool.post {
            runCatching { PlaylistDb.get(appCtx).setFavorite(song, !favorite) }
            Pool.onUi {
                android.widget.Toast.makeText(
                    context,
                    if (!favorite) R.string.favorite_added else R.string.favorite_removed,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                onDeleted?.invoke()
            }
        }
    }

    /**
     * F2b — junta no fim da fila e avisa com o número que o motor aceitou.
     *
     * Zero não é "não deu": é a música já estar na fila ([Playback.enqueue] não duplica),
     * e a mensagem diz isso em vez de mentir que entrou. Serve para o item do menu e para a
     * seleção em lote, então fica aqui uma vez.
     */
    fun enqueue(context: Context, songs: List<Song>) {
        if (songs.isEmpty()) return
        val added = Playback.enqueue(songs)
        val msg = if (added > 0) {
            context.getString(R.string.songs_added_to_queue, added)
        } else {
            context.getString(R.string.already_in_queue)
        }
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    /** Coloca itens logo após a faixa atual e avisa o resultado. */
    fun playNext(context: Context, songs: List<Song>) {
        if (songs.isEmpty()) return
        val added = Playback.playNext(songs)
        val msg = if (added > 0) {
            context.getString(R.string.songs_play_next, added)
        } else {
            context.getString(R.string.already_in_queue)
        }
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun share(context: Context, song: Song) {
        // F5 · cartão unificado: música e vídeo saem com a mesma cara (capa + título). O usuário
        // escolhe entre o cartão e o arquivo original — música ainda pode querer mandar o áudio.
        val video = song.isVideo
        val fileUri = if (video) {
            song.videoId?.let { VideoLibrary.contentUri(it) }
        } else {
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
        }
        ShareCard.choose(
            context,
            song.title,
            song.artist.ifBlank { song.album },
            {
                if (video) {
                    song.videoId?.let { ArtLoader.videoFrame(context, it) }
                } else {
                    ArtLoader.decodeForSong(context, song)
                }
            },
            fileUri,
            if (video) "video/*" else "audio/*",
            context.getString(if (video) R.string.share_video_file else R.string.share_audio_file)
        )
    }

    /**
     * "Renomear arquivo": sugere `Artista - Título.ext` a partir das tags efetivas,
     * num diálogo editável. Só arquivo local tem renome no aparelho — stream, rádio
     * e podcast dizem isso em vez de falhar calado (`FileNamer.isLocalFilePath`).
     */
    private fun confirmRename(context: Context, song: Song, onDeleted: (() -> Unit)?) {
        val app = context.applicationContext
        Pool.post {
            if (!FileNamer.isLocalFilePath(song.path)) {
                Pool.onUi { toast(context, R.string.edit_rename_not_local) }
                return@post
            }
            // A linha do MediaStore pode apontar para um arquivo que não existe: o provider
            // aceitou um renome e não moveu o arquivo (medido em 02/01/2027 no Redmi 14C — o
            // ctime mudou e o nome ficou). Comparar o nome digitado com um fantasma devolve
            // "já tem esse nome" para sempre. Só é fantasma mesmo quando a pasta se lista e o
            // arquivo não está nela: em `Android/media/<outro app>` o caminho pode não ser
            // legível de fora, e aí não há o que afirmar.
            val arquivo = File(song.path.orEmpty())
            if (arquivo.parentFile?.listFiles()?.none { it.absolutePath == arquivo.absolutePath } == true) {
                toast(context, R.string.edit_rename_ghost)
                MusicEditor.reindexarPasta(app, arquivo.parentFile) { onDeleted?.invoke() }
                return@post
            }
            val tags = runCatching { MusicEditor.loadTags(app, song) }.getOrNull()
            val ext = FileNamer.extensionOf(song.path)
            val proposed = FileNamer.proposedName(
                tags?.title ?: song.title, tags?.artist ?: song.artist, ext
            )
            // Sugestão igual ao nome atual não é sugestão: pré-preencher isso leva a pessoa a
            // salvar sem editar e receber "o arquivo já tem esse nome" (medido em 02/01/2027
            // com um MP3 sem tag, cuja sugestão era o próprio nome). Campo vazio — a hint do
            // layout já diz "Renomear arquivo" — diz a mesma coisa sem enganar.
            val atual = song.path.orEmpty().substringAfterLast('/')
            val prefill = if (proposed != null && proposed != atual) proposed else ""
            Pool.onUi {
                val input = LayoutInflater.from(context)
                    .inflate(R.layout.dialog_rename_song, null, false)
                val nameInput = input.findViewById<EditText>(R.id.rename_input)
                nameInput.setText(prefill)
                // Propriedade sintética, não função: `getText()` vira `text` no Kotlin,
                // e `text()` compila como "invocar Editable como função".
                nameInput.setSelection(nameInput.text?.length ?: 0)
                val dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.edit_rename)
                    .setView(input)
                    .setPositiveButton(R.string.save, null)
                    .setNegativeButton(R.string.cancel, null)
                    .create()
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val newName = FileNamer.finalName(nameInput.text.toString(), ext)
                        if (newName == null) {
                            nameInput.error = context.getString(R.string.edit_rename_empty)
                            return@setOnClickListener
                        }
                        if (FileNamer.isSameName(song.path.orEmpty(), newName)) {
                            // Sem tag de artista a sugestão é o nome que o arquivo já tem.
                            // Passar isso pelo provider devolve "renomeado" para um arquivo
                            // que não mudou — medido em 01/01/2027 com um MP3 do WhatsApp.
                            dialog.dismiss()
                            toast(context, R.string.edit_rename_same)
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        MusicEditor.applyRename(context, song, newName) { ok ->
                            toast(
                                context,
                                if (ok) R.string.edit_rename_done else R.string.edit_rename_denied
                            )
                            if (ok) onDeleted?.invoke()
                        }
                    }
                }
                dialog.show()
            }
        }
    }

    private fun toast(context: Context, res: Int) {
        android.widget.Toast.makeText(context, res, android.widget.Toast.LENGTH_SHORT).show()
    }

    /**
     * "Desfazer última edição": mostra para o que a faixa volta e só então pergunta.
     *
     * A linha é lida na pool (Room na main thread derruba o app), e se ela já tiver
     * sumido quando o diálogo fosse abrir, o aviso diz isso em vez de reverter nada.
     */
    private fun confirmUndo(context: Context, song: Song, onDeleted: (() -> Unit)?) {
        val app = context.applicationContext
        Pool.post {
            val row = runCatching { PlaylistDb.get(app).latestMetaHistory(song.id) }.getOrNull()
            Pool.onUi {
                if (row == null) {
                    android.widget.Toast.makeText(
                        context, R.string.edit_undo_none, android.widget.Toast.LENGTH_SHORT
                    ).show()
                    return@onUi
                }
                val target = listOf(row.oldTitle, row.oldArtist, row.oldAlbum)
                    .filter { it.isNotBlank() }
                    .joinToString(" — ")
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.edit_undo)
                    .setMessage(context.getString(R.string.edit_undo_confirm_msg, target))
                    .setPositiveButton(R.string.edit_undo_revert) { d, _ ->
                        d.dismiss()
                        MusicEditor.undoLastEdit(context, song) { outcome ->
                            val res = when (outcome) {
                                MusicEditor.UndoOutcome.RESTORED -> R.string.edit_undo_done
                                MusicEditor.UndoOutcome.RESTORED_DB_ONLY -> R.string.edit_undo_db_only
                                MusicEditor.UndoOutcome.NONE -> R.string.edit_undo_none
                            }
                            android.widget.Toast.makeText(
                                context, res, android.widget.Toast.LENGTH_SHORT
                            ).show()
                            // Só recarrega quando houve desfazer — o NONE não mudou nada.
                            if (outcome != MusicEditor.UndoOutcome.NONE) onDeleted?.invoke()
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun confirmDelete(context: Context, song: Song, onDeleted: (() -> Unit)?) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.delete_song)
            .setMessage(context.getString(R.string.delete_song_confirm, song.title))
            .setPositiveButton(R.string.delete) { d, _ ->
                d.dismiss()
                MusicDeleter.delete(context, song) { outcome ->
                    report(context, outcome, 1)
                    if (outcome is MusicDeleter.Outcome.Deleted) onDeleted?.invoke()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * Confirma e apaga várias músicas de uma vez, vinda da seleção múltipla da lista.
     *
     * O `MediaStore` aceita todas as URIs num pedido só, então o diálogo do sistema aparece
     * **uma vez** para o lote inteiro — senão 30 músicas seriam 30 confirmações.
     */
    fun confirmDeleteMany(context: Context, songs: List<Song>, onDeleted: (() -> Unit)?) {
        if (songs.isEmpty()) return
        if (songs.size == 1) {
            confirmDelete(context, songs[0], onDeleted)
            return
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.delete_songs)
            .setMessage(context.getString(R.string.delete_songs_confirm, songs.size))
            .setPositiveButton(R.string.delete) { d, _ ->
                d.dismiss()
                MusicDeleter.delete(context, songs) { outcome ->
                    report(context, outcome, songs.size)
                    if (outcome is MusicDeleter.Outcome.Deleted) onDeleted?.invoke()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Avisa o resultado, em uma linha só para o singular e para o lote. */
    private fun report(context: Context, outcome: MusicDeleter.Outcome, count: Int) {
        val res = when (outcome) {
            is MusicDeleter.Outcome.Deleted ->
                if (count == 1) R.string.song_deleted else R.string.songs_deleted
            // Cancelar não é erro. Dizer "permissão negada" aqui foi o que fez parecer que
            // o app estava quebrado quando o usuário só disse não.
            is MusicDeleter.Outcome.Cancelled -> R.string.delete_cancelled
            is MusicDeleter.Outcome.Failed -> R.string.delete_failed
        }
        android.widget.Toast.makeText(context, res, android.widget.Toast.LENGTH_SHORT).show()
    }
}
