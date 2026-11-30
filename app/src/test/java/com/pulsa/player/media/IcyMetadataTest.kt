package com.pulsa.player.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IcyMetadataTest {

    private fun block(text: String): ByteArray {
        val bytes = text.toByteArray(Charsets.ISO_8859_1)
        val size = ((bytes.size + 159) / 160) * 160
        return bytes.copyOf(size)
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
        val padded = utf8.copyOf(((utf8.size + 159) / 160) * 160)
        assertEquals("Música Brazilian", IcyMetadata.title(padded))
    }

    @Test
    fun `sem titulo devolve nulo`() {
        assertNull(IcyMetadata.title(block("StreamUrl='http://x';")))
        assertNull(IcyMetadata.title(ByteArray(0)))
    }
}
