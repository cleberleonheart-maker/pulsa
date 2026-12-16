package com.pulsa.player.media

import com.pulsa.player.podcast.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Os capítulos do **track de texto `tx3g`** de um MP4.
 *
 * Este é o formato que o HandBrake grava quando o arquivo tem capítulos: em vez do
 * `chpl` (`moov/udta/chpl`), que o FFmpeg e o QuickTime usam, o capítulo vira uma amostra
 * de texto por capítulo, num track cujo handler se chama `ChapterHandler`.
 *
 * Os bytes aqui são **reconstruídos no código** com a mesma estrutura de um MP4 real — e a
 * estrutura foi conferida contra um arquivo de verdade gerado com `ffmpeg` e lido com
 * `ffprobe`, que reconheceu os três capítulos e o track `tx3g` (`codec_tag_string=tx3g`,
 * `handler_name=ChapterHandler`, `nb_frames=3`).
 */
class Mp4ChapterTrackTest {

    @Test
    fun leCapitulosDoTrackTx3g() {
        val bytes = mp4ComTrackTx3g(
            listOf(
                Chapter(0L, "Abertura"),
                Chapter(5_000L, "Parte 1 - Aconstrução"),
                Chapter(12_000L, "Final - Créditos")
            )
        )
        val chapters = EmbeddedChapters.fromBytes(bytes)
        assertEquals(3, chapters.size)
        assertEquals(0L, chapters[0].startMs)
        assertEquals("Abertura", chapters[0].title)
        assertEquals(5_000L, chapters[1].startMs)
        assertEquals("Parte 1 - Aconstrução", chapters[1].title)
        assertEquals(12_000L, chapters[2].startMs)
        assertEquals("Final - Créditos", chapters[2].title)
    }

    @Test
    fun oChplTemPrioridadeSobreOTrackTx3g() {
        // Arquivo com os dois: o `chpl` é o índice oficial e manda.
        val bytes = mp4ComTrackTx3g(
            listOf(Chapter(0L, "Do tx3g"), Chapter(5_000L, "Do tx3g 2")),
            comChpl = listOf(Chapter(0L, "Do chpl"), Chapter(7_000L, "Do chpl 2"))
        )
        val chapters = EmbeddedChapters.fromBytes(bytes)
        assertEquals(2, chapters.size)
        assertEquals("Do chpl", chapters[0].title)
        assertEquals(7_000L, chapters[1].startMs)
    }

    @Test
    fun trackDeTextoQueNaoEDeCapituloNaoViraCapitulo() {
        // Um track de legenda de verdade (handler "SubtitleHandler") não é índice de
        // capítulos: tratá-lo como tal mostraria um botão de capítulo mentindo.
        val bytes = mp4ComTrackTx3g(
            listOf(Chapter(0L, "Legenda"), Chapter(5_000L, "Outra legenda")),
            handlerName = "SubtitleHandler"
        )
        assertTrue(EmbeddedChapters.fromBytes(bytes).isEmpty())
    }

    @Test
    fun mp4SemTrackDeCapituloDevolveVazio() {
        val bytes = mp4ComTrackTx3g(emptyList())
        assertTrue(EmbeddedChapters.fromBytes(bytes).isEmpty())
    }

    @Test
    fun leCapitulosDeArquivoComTrackTx3g() {
        val file = File.createTempFile("pulsa-tx3g", ".mp4")
        try {
            file.writeBytes(mp4ComTrackTx3g(listOf(Chapter(0L, "A"), Chapter(3_000L, "B"))))
            val chapters = ChapterFiles.read(file)
            assertEquals(2, chapters.size)
            assertEquals(3_000L, chapters[1].startMs)
            assertEquals("B", chapters[1].title)
        } finally {
            file.delete()
        }
    }

    // ---------- construtor de bytes ----------

    /**
     * Um MP4 com um track de texto `tx3g` (e, opcionalmente, um `chpl`).
     *
     * O `mdat` vem **antes** do `moov`, como na maioria dos arquivos de verdade: é o que
     * obriga o parser a ler por deslocamento em vez de carregar o arquivo inteiro.
     */
    private fun mp4ComTrackTx3g(
        chapters: List<Chapter>,
        handlerName: String = "ChapterHandler",
        comChpl: List<Chapter>? = null
    ): ByteArray {
        val timescale = 1000L
        val durationMs = if (chapters.isEmpty()) 20_000L else chapters.last().startMs + 8_000L

        // As amostras de texto: 2 bytes de tamanho + texto UTF-8 + 2 bytes de estilo vazio.
        val samples = chapters.fold(ByteArray(0)) { acc, chapter ->
            val text = chapter.title.toByteArray(Charsets.UTF_8)
            acc + be16(text.size.toLong()) + text + be16(0L)
        }
        val sizes = chapters.map {
            val text = it.title.toByteArray(Charsets.UTF_8)
            (text.size + 4).toLong()
        }

        val ftyp = atom("ftyp", "isom".toByteArray(Charsets.ISO_8859_1) + be32(512L) +
            "isomiso2mp41".toByteArray(Charsets.ISO_8859_1))
        val mdatOffset = ftyp.size + 8L
        val mdat = atom("mdat", samples)

        // --- track de texto ---
        val stsd = atom("stsd", be32(0L) + be32(1L) +
            atom("tx3g", be32(0L) + be32(0L) + be32(0L) + be32(0L) + be16(0L) + be16(0L) +
                ByteArray(6) + ByteArray(12) + ByteArray(8) + ByteArray(4) + ByteArray(8)))
        // Um stts por capítulo: a duração vira o intervalo até o próximo.
        // O índice vem do `foldIndexed` (e não de `indexOf`): dois capítulos com o mesmo
        // rótulo e o mesmo instante são iguais para o `data class`, e o `indexOf` acharia
        // o primeiro dos dois — a duração sairia errada sem nenhuma pista.
        val sttsEntries = chapters.foldIndexed(ByteArray(0)) { index, acc, chapter ->
            val next = chapters.getOrNull(index + 1)
            val delta = (next?.startMs ?: durationMs) - chapter.startMs
            acc + be32(1L) + be32(delta)
        }
        val stts = atom("stts", be32(0L) + be32(chapters.size.toLong()) + sttsEntries)
        val stsc = atom("stsc", be32(0L) + be32(1L) + be32(1L) + be32(chapters.size.toLong()) + be32(1L))
        val stsz = atom(
            "stsz",
            be32(0L) + be32(0L) + be32(chapters.size.toLong()) +
                sizes.fold(ByteArray(0)) { acc, size -> acc + be32(size) }
        )
        // O `stco` aponta para o **começo do payload** do `mdat`, que é onde a primeira
        // amostra mora. `mdatOffset` já é esse valor (o `ftyp` + o cabecalho de 8 bytes do
        // `mdat`): somar mais 8 apontava 8 bytes depois do texto e o parser lia lixo.
        val stco = atom("stco", be32(0L) + be32(1L) + be32(mdatOffset))
        val stbl = atom("stbl", stsd + stts + stsc + stsz + stco)

        val dref = atom("dref", be32(0L) + be32(1L) + atom("url ", be32(1L)))
        val minf = atom("minf", atom("nmhd", ByteArray(4)) + atom("dinf", dref) + stbl)
        val hdlr = atom(
            "hdlr",
            be32(0L) + ByteArray(4) + "text".toByteArray(Charsets.ISO_8859_1) + ByteArray(12) +
                handlerName.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        )
        val mdhd = atom(
            "mdhd",
            ByteArray(4) + be32(0L) + be32(0L) + be32(timescale) + be32(durationMs) +
                be16(0x55C4L) + be16(0L)
        )
        val mdia = atom("mdia", mdhd + hdlr + minf)
        val tkhd = atom(
            "tkhd",
            ByteArray(4) + be32(0L) + be32(0L) + be32(1L) + be32(0L) + be32(durationMs) +
                ByteArray(8) + ByteArray(4) + ByteArray(4) + ByteArray(36) + be32(0L) + be32(0L)
        )
        val trak = atom("trak", tkhd + mdia)

        val mvhd = atom(
            "mvhd",
            ByteArray(4) + be32(0L) + be32(0L) + be32(timescale) + be32(durationMs) +
                be32(0x00010000L) + be16(0x0100L) + be16(0L) + ByteArray(8) +
                ByteArray(36) + ByteArray(24) + be32(3L)
        )

        var moovPayload = mvhd + trak
        if (comChpl != null) {
            val entries = comChpl.fold(ByteArray(0)) { acc, chapter ->
                val text = chapter.title.toByteArray(Charsets.UTF_8)
                acc + be64(chapter.startMs * 10_000L) + byteArrayOf(text.size.toByte()) + text
            }
            val chpl = atom(
                "chpl",
                byteArrayOf(1, 0, 0, 0, 0) + be32(comChpl.size.toLong()) + entries
            )
            moovPayload += atom("udta", chpl)
        }
        val moov = atom("moov", moovPayload)

        return ftyp + mdat + moov
    }

    private fun be16(value: Long): ByteArray = uint(value, 2)

    private fun be32(value: Long): ByteArray = uint(value, 4)

    private fun be64(value: Long): ByteArray = uint(value, 8)

    private fun uint(value: Long, bytes: Int): ByteArray {
        val out = ByteArray(bytes)
        for (i in 0 until bytes) out[bytes - 1 - i] = ((value shr (8 * i)) and 0xFF).toByte()
        return out
    }

    private fun atom(type: String, payload: ByteArray): ByteArray =
        be32((payload.size + 8).toLong()) + type.toByteArray(Charsets.ISO_8859_1) + payload
}
