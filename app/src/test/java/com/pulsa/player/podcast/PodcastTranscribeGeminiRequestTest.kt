package com.pulsa.player.podcast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PodcastTranscribeGeminiRequestTest {

    @Test
    fun upload_do_file_api_manda_a_chave_no_header() {
        val request = geminiFileUploadRequest("secret-key")

        assertEquals("https://generativelanguage.googleapis.com/upload/v1beta/files", request.url)
        assertEquals("secret-key", request.headers["x-goog-api-key"])
        assertFalse(request.url.contains("secret-key"))
        assertFalse(request.url.contains("key="))
    }

    @Test
    fun consulta_do_file_api_manda_a_chave_no_header() {
        val request = geminiFileStatusRequest("files/abc123", "secret-key")

        assertEquals("https://generativelanguage.googleapis.com/v1beta/files/abc123", request.url)
        assertEquals("secret-key", request.headers["x-goog-api-key"])
        assertFalse(request.url.contains("secret-key"))
        assertFalse(request.url.contains("key="))
    }
}
