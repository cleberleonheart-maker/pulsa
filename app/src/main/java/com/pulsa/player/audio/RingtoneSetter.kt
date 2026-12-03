package com.pulsa.player.audio

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import com.pulsa.player.R
import com.pulsa.player.core.Helper
import com.pulsa.player.core.ThreadPool
import com.pulsa.player.model.Song
import java.io.File

object RingtoneSetter {

    private data class Tone(
        val sourceUri: Uri,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val extension: String,
        val mime: String
    )

    fun canWrite(context: Context): Boolean =
        Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(context)

    /**
     * Confirma a permissão especial e, quando falta, abre a tela do sistema.
     *
     * Devolve `false` nos dois casos em que o toque ainda não pode ser definido — sem
     * permissão ou com a tela recém-aberta — para quem chama não anunciar "definido"
     * antes de o usuário voltar.
     */
    fun ensureCanWrite(context: Context): Boolean {
        if (canWrite(context)) return true
        android.widget.Toast.makeText(
            context,
            context.getString(R.string.ringtone_need_write_settings),
            android.widget.Toast.LENGTH_LONG
        ).show()
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
            if (context !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
        return false
    }

    fun setAs(context: Context, song: Song, type: Int) {
        if (!ensureCanWrite(context)) return
        val ext = song.path.substringAfterLast('.', "mp3").ifEmpty { "mp3" }
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "audio/mpeg"
        setTone(
            context,
            Tone(
                sourceUri = sourceUri(song),
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.durationMs,
                extension = ext,
                mime = mime
            ),
            type
        )
    }

    /** Define um arquivo já gerado (clipe do conversor) como toque, alarme ou notificação. */
    fun setAs(
        context: Context,
        sourceUri: Uri,
        title: String,
        type: Int,
        mime: String,
        extension: String,
        durationMs: Long = 0L,
        artist: String = "",
        album: String = ""
    ) {
        if (!ensureCanWrite(context)) return
        val ext = extension.ifBlank {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "m4a"
        }
        setTone(
            context,
            Tone(
                sourceUri = sourceUri,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                extension = ext,
                mime = mime.ifBlank { "audio/mp4" }
            ),
            type
        )
    }

    private fun setTone(context: Context, tone: Tone, type: Int) {
        ThreadPool.post {
            val ok = try {
                val uri = addToMediaStore(context, tone, type)
                if (uri != null) {
                    RingtoneManager.setActualDefaultRingtoneUri(context, type, uri)
                }
                uri != null
            } catch (t: Throwable) {
                false
            }
            ThreadPool.onUi { notifyResult(context, ok, type) }
        }
    }

    private fun addToMediaStore(context: Context, tone: Tone, type: Int): Uri? {
        val displayName = Helper.sanitizeFileName(tone.title.ifBlank { "toque" }) +
            ".${tone.extension}"
        return if (Build.VERSION.SDK_INT >= 29) {
            insertModern(context, tone, type, displayName)
        } else {
            insertLegacy(context, tone, type, displayName)
        }
    }

    private fun insertModern(context: Context, tone: Tone, type: Int, displayName: String): Uri? {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        resolver.delete(collection, "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(displayName))
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, tone.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath(type))
            put(MediaStore.Audio.Media.TITLE, tone.title)
            put(MediaStore.Audio.Media.ARTIST, tone.artist)
            put(MediaStore.Audio.Media.ALBUM, tone.album)
            put(MediaStore.Audio.Media.DURATION, tone.durationMs)
            put(flag(type), 1)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                resolver.openInputStream(tone.sourceUri)?.use { input ->
                    input.copyTo(out)
                } ?: throw IllegalStateException("source not readable")
            } ?: throw IllegalStateException("cannot open output")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun insertLegacy(context: Context, tone: Tone, type: Int, displayName: String): Uri? {
        val resolver = context.contentResolver
        val dir = Environment.getExternalStoragePublicDirectory(subdir(type))
        if (!dir.exists() && !dir.mkdirs()) return null
        val target = File(dir, displayName)
        return try {
            resolver.openInputStream(tone.sourceUri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, target.absolutePath)
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, tone.mime)
                put(MediaStore.MediaColumns.SIZE, target.length())
                put(MediaStore.Audio.Media.TITLE, tone.title)
                put(MediaStore.Audio.Media.ARTIST, tone.artist)
                put(flag(type), 1)
            }
            resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        } catch (t: Throwable) {
            runCatching { target.delete() }
            null
        }
    }

    private fun sourceUri(song: Song): Uri =
        ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)

    private fun subdir(type: Int): String = when (type) {
        RingtoneManager.TYPE_NOTIFICATION -> Environment.DIRECTORY_NOTIFICATIONS
        RingtoneManager.TYPE_ALARM -> Environment.DIRECTORY_ALARMS
        else -> Environment.DIRECTORY_RINGTONES
    }

    private fun relativePath(type: Int): String = "${subdir(type)}/"

    private fun flag(type: Int): String = when (type) {
        RingtoneManager.TYPE_NOTIFICATION -> MediaStore.Audio.Media.IS_NOTIFICATION
        RingtoneManager.TYPE_ALARM -> MediaStore.Audio.Media.IS_ALARM
        else -> MediaStore.Audio.Media.IS_RINGTONE
    }

    private fun label(type: Int): Int = when (type) {
        RingtoneManager.TYPE_NOTIFICATION -> R.string.ringtone_notification
        RingtoneManager.TYPE_ALARM -> R.string.ringtone_alarm
        else -> R.string.ringtone_phone
    }

    private fun notifyResult(context: Context, ok: Boolean, type: Int) {
        val msg = if (ok) {
            context.getString(R.string.ringtone_set, context.getString(label(type)))
        } else {
            context.getString(R.string.ringtone_failed)
        }
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
