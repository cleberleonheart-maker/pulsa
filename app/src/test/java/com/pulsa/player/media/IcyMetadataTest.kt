package com.pulsa.player.media

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.icy.IcyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IcyMetadataTest {

    private fun block(text: String): ByteArray {
        val bytes = text.toByteArray(Charsets.ISO_8859_1)
        val size = ((bytes.size + 15) / 16) * 16
        return bytes.copyOf(size)
    }

    @Test
    fun `tamanho do bloco icy usa multiplos de 16 bytes`() {
        assertEquals(48, IcyMetadata.blockLength(3))
        assertEquals(4080, IcyMetadata.blockLength(255))
    }

    @Test
    fun `le titulo entre aspas simples`() {
        assertEquals(
            "Artista - Música",
            IcyMetadata.title(block("StreamTitle='Artista - Música';StreamUrl='x';"))
        )
    }

    @Test
    fun `le titulo entre aspas duplas`() {
        assertEquals("Jovem Pan", IcyMetadata.title(block("streamtitle=\"Jovem Pan\";")))
    }

    @Test
    fun `le titulo utf8 com acento`() {
        val utf8 = "StreamTitle='Música Brazilian';".toByteArray(Charsets.UTF_8)
        val padded = utf8.copyOf(((utf8.size + 15) / 16) * 16)
        assertEquals("Música Brazilian", IcyMetadata.title(padded))
    }

    @Test
    fun `sem titulo devolve nulo`() {
        assertNull(IcyMetadata.title(block("StreamUrl='http://x';")))
        assertNull(IcyMetadata.title(ByteArray(0)))
    }

    @Test
    fun `extra titulo do metadata nativo do media3`() {
        val metadata = Metadata(IcyInfo(byteArrayOf(), "Jovem Pan", null))
        assertEquals("Jovem Pan", IcyMetadata.title(metadata))
    }

    @Test
    fun `usa titulo bruto quando o media3 nao interpretou o bloco`() {
        val raw = block("StreamTitle='Artista - Música';")
        val metadata = Metadata(IcyInfo(raw, null, null))
        assertEquals("Artista - Música", IcyMetadata.title(metadata))
    }
}
