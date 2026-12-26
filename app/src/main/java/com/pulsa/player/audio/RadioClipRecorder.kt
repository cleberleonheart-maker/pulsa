package com.pulsa.player.audio

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Anel dos últimos segundos do stream de rádio, ligado ao datasource HTTP do player.
 *
 * Os bytes já comprimidos entram direto do `HttpDataSource` — não há regravação, nem
 * microfone, nem envio. Só quando a pessoa toca "Pegar esse momento" o anel é gravado em
 * `filesDir/radio_clips`, e o teto de arquivos impede que a memória ou o disco estourem.
 */
object RadioClipRecorder {

    @Volatile
    private var activeUrl: String? = null
    private val lock = Any()
    private val ring = RadioClipRules.ClipRing()

    fun setActive(url: String?) {
        synchronized(lock) {
            if (activeUrl == url) return
            activeUrl = url
            ring.clear()
        }
    }

    fun feed(uri: String, buffer: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        synchronized(lock) {
            val active = activeUrl ?: return
            if (!sameSource(uri, active)) return
            ring.write(buffer, offset, length)
        }
    }

    fun capture(context: Context, stationName: String): File? {
        val bytes = synchronized(lock) { ring.snapshot() }
        if (bytes.size < 4096) return null
        val active = synchronized(lock) { activeUrl }.orEmpty()
        val dir = File(context.filesDir, "radio_clips")
        if (!dir.exists() && !dir.mkdirs()) return null
        val out = File(dir, RadioClipRules.fileName(stationName, System.currentTimeMillis(), extOf(active)))
        if (runCatching { out.writeBytes(bytes) }.isFailure) return null
        val entries = dir.listFiles().orEmpty().map {
            RadioClipRules.ClipEntry(it.name, it.length(), it.lastModified())
        }
        RadioClipRules.prune(entries).forEach { runCatching { File(dir, it).delete() } }
        return out
    }

    private fun sameSource(uri: String, active: String): Boolean {
        if (uri == active) return true
        val a = active.substringBefore('?').trimEnd('/')
        if (a.isNotEmpty() && uri.startsWith(a)) return true
        if (!active.contains(".m3u8", ignoreCase = true)) return false
        val host = runCatching { Uri.parse(active).host }.getOrNull() ?: return false
        return Uri.parse(uri).host == host
    }

    private fun extOf(url: String): String {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase()
        return if (ext in setOf("mp3", "aac", "ogg", "opus", "m4a", "mp4")) ext else "mp3"
    }
}
