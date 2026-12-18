package com.pulsa.player.media

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.icy.IcyInfo
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

private const val ICY_METADATA_BLOCK_SIZE = 16
private const val ICY_MAX_BLOCK = 255 * ICY_METADATA_BLOCK_SIZE

object IcyMetadata {
    private const val MARKER = "StreamTitle="

    internal fun blockLength(sizeByte: Int): Int =
        (sizeByte and 0xff) * ICY_METADATA_BLOCK_SIZE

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

    fun title(metadata: Metadata): String? {
        for (i in 0 until metadata.length()) {
            val info = metadata.get(i) as? IcyInfo ?: continue
            val parsed = title(info.rawMetadata)
            if (!parsed.isNullOrBlank()) return parsed
            val direct = info.title?.trim()
            if (!direct.isNullOrBlank()) return direct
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
