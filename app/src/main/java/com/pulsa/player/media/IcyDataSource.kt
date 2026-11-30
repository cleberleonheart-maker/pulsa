package com.pulsa.player.media

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Extrai o `StreamTitle` do metadata ICY (Shoutcast) sem deixar os bytes do metadata
 * chegarem ao extrator — se chegassem, o áudio estouraria a cada intervalo.
 *
 * O servidor avisa o intervalo no header `icy-metaint`: a cada N bytes de áudio vem 1 byte
 * com o tamanho do bloco (em multiplicos de 160) e depois o bloco em si. Quando o header não
 * existe, o wrapper é transparente e só repassa o delegate.
 */
private const val ICY_MAX_BLOCK = 255 * 160

object IcyMetadata {
    private const val MARKER = "StreamTitle="

    fun title(block: ByteArray): String? {
        if (block.isEmpty() || block.size > ICY_MAX_BLOCK) return null
        val text = decode(block)
        for (quote in charArrayOf('\'', '"')) {
            val marker = MARKER + quote
            val startMarker = text.indexOf(marker, ignoreCase = true)
            if (startMarker < 0) continue
            val start = startMarker + marker.length
            val end = text.indexOf("$quote;", start).let { if (it >= 0) it else text.indexOf(quote, start) }
            if (end < 0) continue
            val title = text.substring(start, end).trim()
            if (title.isNotEmpty()) return title
        }
        return null
    }

    private fun decode(block: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(block))
            .toString()
    } catch (_: CharacterCodingException) {
        String(block, Charsets.ISO_8859_1)
    }
}

@OptIn(UnstableApi::class)
class IcyDataSource(
    private val delegate: DataSource,
    private val onTitle: (String) -> Unit
) : DataSource {
    private var metaInt = 0
    private var untilMeta = 0

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val length = delegate.open(dataSpec)
        metaInt = delegate.getResponseHeaders().entries
            .firstOrNull { it.key.equals("icy-metaint", ignoreCase = true) }
            ?.value?.firstOrNull()?.trim()?.toIntOrNull()
            ?.takeIf { it > 0 && it <= 64 * 1024 } ?: 0
        untilMeta = metaInt
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (metaInt <= 0) return delegate.read(buffer, offset, length)
        var total = 0
        var eof = false
        while (total < length) {
            if (untilMeta > 0) {
                val n = delegate.read(buffer, offset + total, minOf(untilMeta, length - total))
                if (n < 0) {
                    eof = true
                    break
                }
                if (n == 0) break
                total += n
                untilMeta -= n
                continue
            }
            readMetaBlock()
            untilMeta = metaInt
        }
        return if (total > 0) total else if (eof) -1 else 0
    }

    private fun readMetaBlock() {
        val sizeByte = ByteArray(1)
        if (delegate.read(sizeByte, 0, 1) <= 0) return
        val size = (sizeByte[0].toInt() and 0xff) * 160
        if (size <= 0 || size > ICY_MAX_BLOCK) return
        val block = ByteArray(size)
        var got = 0
        while (got < size) {
            val n = delegate.read(block, got, size - got)
            if (n <= 0) break
            got += n
        }
        if (got > 0) IcyMetadata.title(block.copyOf(got))?.let(onTitle)
    }

    override fun getUri(): Uri? = delegate.getUri()

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.getResponseHeaders()

    override fun close() {
        delegate.close()
    }
}

@OptIn(UnstableApi::class)
class IcyDataSourceFactory(
    private val delegate: DataSource.Factory,
    private val onTitle: (String) -> Unit
) : DataSource.Factory {
    override fun createDataSource(): DataSource = IcyDataSource(delegate.createDataSource(), onTitle)

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }
}
