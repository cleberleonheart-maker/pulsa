package com.pulsa.player.media
import com.pulsa.player.core.Pool

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import com.pulsa.player.data.Library
import com.pulsa.player.data.VideoLibrary
import java.io.File

object GalleryScanner {

    @Volatile
    private var scanning: Boolean = false

    private val exts = setOf(
        "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "wma", "3gp", "mid",
        "midi", "amr", "mp4", "webm", "mkv", "mov", "avi", "ts", "m3u8"
    )

    /**
     * [nome] é mídia que a varredura conhece? O renomear usa para remarcar uma pasta inteira
     * quando a linha do MediaStore aponta para um arquivo que não existe — a mesma lista de
     * extensões, para não haver dois critérios de "o que é música aqui".
     */
    fun ehMidia(nome: String): Boolean =
        exts.contains(nome.substringAfterLast('.', "").lowercase())

    fun scan(context: Context, onDone: (songs: Int, videos: Int) -> Unit) {
        if (scanning) return
        scanning = true
        Pool.post {
            // DIRECTORY_PODCASTS fica de fora de propósito: a pasta de podcasts do sistema
            // não é álbum de música. O PodcastDb é quem varre os feeds assinados; varrer
            // isso aqui fazia cada episódio baixado aparecer como "álbum" na biblioteca.
            val dirs = listOfNotNull(
                Environment.getExternalStorageDirectory(),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_RINGTONES)
            ).distinct()
            val files = mutableListOf<String>()
            val seen = hashSetOf<String>()
            fun walk(dir: File, depth: Int) {
                if (depth > 3 || files.size >= 4000) return
                val children = runCatching { dir.listFiles() }.getOrNull() ?: return
                for (f in children) {
                    if (files.size >= 4000) return
                    if (f.isDirectory) {
                        walk(f, depth + 1)
                    } else if (exts.contains(f.extension.lowercase())) {
                        if (seen.add(f.absolutePath)) files.add(f.absolutePath)
                    }
                }
            }
            for (d in dirs) walk(d, 0)
            scanChunks(context, files, 0) {
                scanning = false
                val songs = Library.allSongs(context).size
                val videos = VideoLibrary.all(context).size
                Pool.onUi { onDone(songs, videos) }
            }
        }
    }

    private fun scanChunks(context: Context, files: List<String>, index: Int, onDone: () -> Unit) {
        if (index >= files.size) {
            onDone()
            return
        }
        val chunk = files.subList(index, minOf(index + 500, files.size)).toTypedArray()
        MediaScannerConnection.scanFile(context.applicationContext, chunk, null) { _, _ ->
            Pool.onUi { scanChunks(context, files, index + chunk.size, onDone) }
        }
    }
}
