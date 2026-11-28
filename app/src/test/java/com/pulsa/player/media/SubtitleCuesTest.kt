package com.pulsa.player.media

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleCuesTest {

    @Test
    fun parse_srt_em_linhas_temporizadas() {
        val srt = """
            1
            00:00:01,000 --> 00:00:03,000
            Primeira fala

            2
            00:00:05,500 --> 00:00:07,000
            Segunda fala
        """.trimIndent().toByteArray()
        val lines = SubtitleCues.parse(srt, MimeTypes.APPLICATION_SUBRIP)
        assertEquals(2, lines.size)
        assertEquals(1_000L, lines[0].timeMs)
        assertEquals("Primeira fala", lines[0].text)
        assertEquals(5_500L, lines[1].timeMs)
        assertEquals("Segunda fala", lines[1].text)
    }

    @Test
    fun parse_vtt_e_ignora_arquivo_grande() {
        val vtt = "WEBVTT\n\n00:01.000 --> 00:03.000\nOi\n".toByteArray()
        assertEquals(1, SubtitleCues.parse(vtt, MimeTypes.TEXT_VTT).size)
        assertTrue(SubtitleCues.parse(ByteArray(SubtitleCues.MAX_BYTES + 1), MimeTypes.TEXT_VTT).isEmpty())
    }

    @Test
    fun nearest_acha_a_fala_mais_proxima() {
        val lines = listOf(
            SubtitleCues.Line(1_000L, "a"),
            SubtitleCues.Line(5_500L, "b"),
            SubtitleCues.Line(9_000L, "c")
        )
        assertEquals("b", SubtitleCues.nearest(lines, 5_200L)?.text)
        assertEquals("a", SubtitleCues.nearest(lines, 100L)?.text)
        assertEquals(null, SubtitleCues.nearest(emptyList(), 5_000L))
    }
}
