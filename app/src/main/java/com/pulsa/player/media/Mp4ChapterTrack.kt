package com.pulsa.player.media

import com.pulsa.player.podcast.Chapter

/**
 * Os capítulos do **track de texto `tx3g`** de um MP4 — o formato que o HandBrake grava
 * quando o arquivo tem capítulos.
 *
 * **Por que isso existe.** O `chpl` (`moov/udta/chpl`) é o índice de capítulos que o
 * FFmpeg e o QuickTime gravam, e o app já o lê ([Mp4Chapters]). Mas há um segundo jeito de
 * guardar capítulos em MP4: um **track de texto** cujo `hdlr` se chama `ChapterHandler`, com
 * uma amostra de texto por capítulo. É o que o HandBrake escreve, e é o formato que o
 * `ffprobe` reconhece como capítulo:
 *
 * ```
 * moov
 *   trak
 *     tkhd
 *     mdia
 *       mdhd   → timescale do track (o instante da amostra é nessa unidade)
 *       hdlr   → handler type "text" + nome "ChapterHandler"
 *       minf
 *         stbl
 *           stsd → a entrada "tx3g" (o formato do texto)
 *           stts → duração de cada amostra (o instante de cada capítulo)
 *           stsc → quantas amostras por chunk
 *           stsz → tamanho de cada amostra
 *           stco/co64 → onde cada chunk começa no arquivo
 * ```
 *
 * A amostra `tx3g` é: `2 bytes` de tamanho do texto, o texto em UTF-8, `2 bytes` de tamanho
 * dos estilos e os estilos. Só o texto interessa aqui — o estilo é a cor da legenda, que
 * não muda o que é o capítulo.
 *
 * **Tudo aqui é puro**, como o resto de [EmbeddedChapters]: quem abre o arquivo é
 * [ChapterFiles], e o parser só lê bytes e devolve capítulos.
 */
object Mp4ChapterTrack {

    /** Limite do `moov` lido na memória (64 MB): cabe o índice, não o vídeo. */
    private const val MAX_MOOV_BYTES = 64 * 1024 * 1024

    /** Limite de capítulos aceitos de um track (o índice de um vídeo é pequeno). */
    private const val MAX_CHAPTERS = 10_000

    /**
     * Os capítulos do track de texto `tx3g`, se o arquivo tiver um.
     *
     * Devolve lista vazia quando não há track de capítulos — e **não** quando há track mas
     * ele não pôde ser lido: nesse caso também volta vazio, porque capítulo pela metade é
     * pior do que nenhum (a pessoa pularia para o lugar errado achando que o índice era
     * esse).
     */
    fun parse(source: ChapterBytes): List<Chapter> {
        val moov = findMoov(source) ?: return emptyList()
        val tracks = findTracks(moov)
        for (trak in tracks) {
            val chapters = parseTrack(source, moov, trak) ?: continue
            if (chapters.isNotEmpty()) return chapters.sortedBy { it.startMs }
        }
        return emptyList()
    }

    // ---------- o moov e seus tracks ----------

    /** O `moov` inteiro em memória (o índice cabe; o `mdat` do vídeo não). */
    private fun findMoov(source: ChapterBytes): ByteArray? {
        var pos = 0L
        while (pos < source.size) {
            val head = source.read(pos, 16)
            if (head.size < 8) return null
            val size = readUInt32(head, 0)
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            var header = 8
            var length = size
            if (size == 1L) {
                if (head.size < 16) return null
                length = readUInt64(head, 8)
                header = 16
            } else if (size == 0L) {
                length = source.size - pos
            }
            if (length < header) return null
            val payload = pos + header
            if (type == "moov") {
                if (length - header > MAX_MOOV_BYTES) return null
                val bytes = source.read(payload, (length - header).toInt())
                return if (bytes.size.toLong() == length - header) bytes else null
            }
            if (payload + (length - header) > source.size) return null
            pos = payload + (length - header)
        }
        return null
    }

    /** Os `trak` do `moov`, cada um como o intervalo dos seus bytes. */
    private fun findTracks(moov: ByteArray): List<IntRange> {
        val out = ArrayList<IntRange>()
        var pos = 0
        while (pos + 8 <= moov.size) {
            val size = readUInt32(moov, pos)
            val type = String(moov, pos + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            var length = size
            if (size == 1L) {
                if (pos + 16 > moov.size) break
                length = readUInt64(moov, pos + 8)
                header = 16
            } else if (size == 0L) {
                length = (moov.size - pos).toLong()
            }
            if (length < header) break
            val payload = pos + header
            val end = payload + (length - header).toInt()
            if (end > moov.size || end < payload) break
            if (type == "trak") out.add(payload until end)
            pos = end
        }
        return out
    }

    // ---------- um track ----------

    /** Os capítulos de um `trak`, ou `null` se este track não for de capítulos. */
    private fun parseTrack(source: ChapterBytes, moov: ByteArray, trak: IntRange): List<Chapter>? {
        val mdia = findChild(moov, trak, "mdia") ?: return null
        val hdlr = findChild(moov, mdia, "hdlr") ?: return null
        if (!isChapterHandler(moov, hdlr)) return null
        if (findSampleEntry(moov, mdia, "tx3g") == null) return null

        val mdhd = findChild(moov, mdia, "mdhd") ?: return null
        val timescale = readTimescale(moov, mdhd) ?: return null
        if (timescale <= 0L) return null

        val stbl = findStbl(moov, mdia) ?: return null
        val durations = readStts(moov, stbl) ?: return null
        val sizes = readStsz(moov, stbl) ?: return null
        val chunks = readChunkOffsets(moov, stbl) ?: return null
        val samplesPerChunk = readStsc(moov, stbl) ?: return null

        val count = minOf(durations.size, sizes.size)
        if (count == 0 || count > MAX_CHAPTERS) return null

        // O instante de cada amostra: soma das durações anteriores, na unidade do track.
        val starts = LongArray(count)
        var time = 0L
        for (i in 0 until count) {
            starts[i] = time
            time += durations[i]
        }

        val out = ArrayList<Chapter>()
        var sampleIndex = 0
        var chunkIndex = 0
        var offsetInChunk = 0L
        for (chunk in chunks) {
            if (sampleIndex >= count) break
            val perChunk = samplesInChunk(samplesPerChunk, chunkIndex)
            for (k in 0 until perChunk) {
                if (sampleIndex >= count) break
                val size = sizes[sampleIndex]
                if (size <= 0L || size > MAX_SAMPLE_BYTES) {
                    sampleIndex++
                    continue
                }
                val at = chunk + offsetInChunk
                val text = readTx3gText(source, at, size)
                if (!text.isNullOrBlank()) {
                    val ms = starts[sampleIndex] * 1000L / timescale
                    out.add(Chapter(ms, text.trim()))
                }
                offsetInChunk += size
                sampleIndex++
            }
            chunkIndex++
            offsetInChunk = 0L
        }
        return out
    }

    /** Uma amostra de texto não passa de 1 MB. */
    private const val MAX_SAMPLE_BYTES = 1024L * 1024L

    /**
     * O `hdlr` é de capítulo?
     *
     * Dois sinais, porque nenhum sozinho basta: o **tipo** do handler precisa ser texto
     * (`text` ou `sbtl`) — senão seria o áudio ou o vídeo — e o **nome** precisa falar de
     * capítulo (`ChapterHandler`, `Capítulos`, `chapter track`).
     *
     * O nome é a parte que decide: um arquivo com legenda de verdade tem um track de texto
     * com nome `SubtitleHandler` ou similar, e transformá-lo em índice de capítulos seria
     * inventar um índice que não existe.
     */
    private fun isChapterHandler(moov: ByteArray, hdlr: IntRange): Boolean {
        // hdlr: version+flags (4), pre_defined (4), handler_type (4), reserved (12), name.
        if (hdlr.count() < 24) return false
        val type = String(moov, hdlr.first + 8, 4, Charsets.ISO_8859_1).lowercase()
        if (type != "text" && type != "sbtl") return false
        val nameBytes = moov.copyOfRange(hdlr.first + 24, hdlr.last + 1)
        val name = String(nameBytes, Charsets.UTF_8).lowercase()
        return name.contains("chapter") || name.contains("capit")
    }

    /** O `mdhd` dá a escala de tempo do track (o instante de cada amostra). */
    private fun readTimescale(moov: ByteArray, mdhd: IntRange): Long? {
        if (mdhd.count() < 20) return null
        val version = moov[mdhd.first].toInt() and 0xFF
        // version 0: version+flags(4), created(4), modified(4), timescale(4)
        // version 1: version+flags(4), created(8), modified(8), timescale(4)
        val offset = if (version == 1) mdhd.first + 20 else mdhd.first + 12
        if (offset + 4 > moov.size) return null
        return readUInt32(moov, offset)
    }

    /** O `stbl` do `minf` do track. */
    private fun findStbl(moov: ByteArray, mdia: IntRange): IntRange? {
        val minf = findChild(moov, mdia, "minf") ?: return null
        return findChild(moov, minf, "stbl")
    }

    /**
     * A entrada de sample `tx3g` dentro do `stsd`.
     *
     * O `stsd` tem: version+flags (4), contagem (4) e, para cada entrada, o tamanho (4),
     * o formato (4) e os campos do tipo. O `tx3g` é o que interessa: ele diz que as
     * amostras deste track são texto.
     */
    private fun findSampleEntry(moov: ByteArray, mdia: IntRange, format: String): IntRange? {
        val stbl = findStbl(moov, mdia) ?: return null
        val stsd = findChild(moov, stbl, "stsd") ?: return null
        // O payload do `stsd` (que é o que [findChild] devolve) é: version+flags (4 bytes),
        // contagem de entradas (4 bytes) e então as entradas — cada uma com tamanho (4),
        // formato (4) e os campos do tipo. A contagem fica em `first + 4` e as entradas
        // começam em `first + 8`.
        //
        // **Conferido nos bytes de um arquivo real** (MP4 com track de capítulos gerado
        // com `ffmpeg`): o payload do `stsd` era `00 00 00 00 | 00 00 00 01 | 00 00 00 42
        // | 74 78 33 67` — version+flags, contagem = 1, tamanho da entrada = 66, formato
        // = `tx3g`. Ler a contagem em `first + 8` pegava o **tamanho da entrada** (66
        // entradas!) em vez da contagem, e o parser nunca achava o `tx3g`.
        if (stsd.count() < 16) return null
        var pos = stsd.first + 8
        if (pos + 8 > stsd.last + 1) return null
        val count = readUInt32(moov, stsd.first + 4)
        if (count > 1024L) return null
        for (i in 0 until count.toInt()) {
            if (pos + 8 > stsd.last + 1) return null
            val size = readUInt32(moov, pos)
            val type = String(moov, pos + 4, 4, Charsets.ISO_8859_1)
            val end = pos + size.toInt()
            if (size < 8L || end > stsd.last + 1 || end < pos) return null
            if (type == format) return pos until end
            pos = end
        }
        return null
    }

    /** As durações das amostras (`stts`), já expandidas para uma por amostra. */
    private fun readStts(moov: ByteArray, stbl: IntRange): LongArray? {
        val stts = findChild(moov, stbl, "stts") ?: return null
        // Mesmo formato de full box: contagem em `first + 4`, entradas em `first + 8`.
        if (stts.count() < 12) return null
        val count = readUInt32(moov, stts.first + 4)
        if (count > MAX_CHAPTERS.toLong()) return null
        val out = ArrayList<Long>(count.toInt())
        var pos = stts.first + 8
        for (i in 0 until count.toInt()) {
            if (pos + 8 > stts.last + 1) return null
            val sampleCount = readUInt32(moov, pos)
            val delta = readUInt32(moov, pos + 4)
            if (sampleCount > MAX_CHAPTERS.toLong()) return null
            repeat(sampleCount.toInt()) { out.add(delta) }
            pos += 8
        }
        return out.toLongArray()
    }

    /** Os tamanhos das amostras (`stsz`), um por amostra. */
    private fun readStsz(moov: ByteArray, stbl: IntRange): LongArray? {
        val stsz = findChild(moov, stbl, "stsz") ?: return null
        // O `stsz` é: version+flags (4), sample_size (4, 0 = variável), sample_count (4) e
        // então um tamanho por amostra. Medido no arquivo real: `00 00 00 00 | 00 00 00 00
        // | 00 00 00 03 | 00 00 00 0c | ...` — ou seja, uniforme em `first + 4`, contagem
        // em `first + 8`, tamanhos a partir de `first + 12`.
        if (stsz.count() < 12) return null
        val uniform = readUInt32(moov, stsz.first + 4)
        val count = readUInt32(moov, stsz.first + 8)
        if (count > MAX_CHAPTERS.toLong()) return null
        val out = LongArray(count.toInt())
        if (uniform > 0L) {
            java.util.Arrays.fill(out, uniform)
            return out
        }
        var pos = stsz.first + 12
        for (i in out.indices) {
            if (pos + 4 > stsz.last + 1) return null
            out[i] = readUInt32(moov, pos)
            pos += 4
        }
        return out
    }

    /** Onde cada chunk começa no arquivo (`stco` de 4 bytes ou `co64` de 8 bytes). */
    private fun readChunkOffsets(moov: ByteArray, stbl: IntRange): LongArray? {
        val stco = findChild(moov, stbl, "stco")
        val co64 = findChild(moov, stbl, "co64")
        val box = stco ?: co64
        if (box == null) return null
        // Contagem em `first + 4`, offsets em `first + 8` (medido no arquivo real:
        // `00 00 00 00 | 00 00 00 01 | 00 00 00 2c` — 1 chunk no offset 44).
        if (box.count() < 12) return null
        val count = readUInt32(moov, box.first + 4)
        if (count > MAX_CHAPTERS.toLong()) return null
        val out = LongArray(count.toInt())
        var pos = box.first + 8
        for (i in out.indices) {
            if (co64 != null) {
                if (pos + 8 > box.last + 1) return null
                out[i] = readUInt64(moov, pos)
                pos += 8
            } else {
                if (pos + 4 > box.last + 1) return null
                out[i] = readUInt32(moov, pos)
                pos += 4
            }
        }
        return out
    }

    /**
     * O `stsc`: quantas amostras cada chunk tem.
     *
     * O formato é uma lista de pares `(primeiro_chunk, amostras_por_chunk)`, e vale o
     * último par até o próximo. O app só precisa do valor vigente por chunk.
     */
    private fun readStsc(moov: ByteArray, stbl: IntRange): Stsc? {
        val stsc = findChild(moov, stbl, "stsc") ?: return null
        // Contagem em `first + 4`, pares em `first + 8` (medido no arquivo real:
        // `00 00 00 00 | 00 00 00 01 | 00 00 00 01 | 00 00 00 03 | 00 00 00 01`).
        if (stsc.count() < 12) return null
        val count = readUInt32(moov, stsc.first + 4)
        if (count > 1024L) return null
        val firstChunk = IntArray(count.toInt())
        val samplesPer = IntArray(count.toInt())
        var pos = stsc.first + 8
        for (i in 0 until count.toInt()) {
            if (pos + 12 > stsc.last + 1) return null
            firstChunk[i] = readUInt32(moov, pos).toInt()
            samplesPer[i] = readUInt32(moov, pos + 4).toInt()
            pos += 12
        }
        if (firstChunk.isEmpty()) return null
        return Stsc(firstChunk, samplesPer)
    }

    /** A tabela `stsc`: o primeiro chunk de cada par e as amostras por chunk. */
    private class Stsc(val firstChunk: IntArray, val samplesPerChunk: IntArray)

    /** Quantas amostras o chunk [chunkIndex] tem, segundo o `stsc`. */
    private fun samplesInChunk(stsc: Stsc, chunkIndex: Int): Int {
        val chunk = chunkIndex + 1 // o stsc conta chunks a partir de 1
        var value = stsc.samplesPerChunk[0]
        for (i in stsc.firstChunk.indices) {
            if (stsc.firstChunk[i] <= chunk) value = stsc.samplesPerChunk[i] else break
        }
        return if (value > 0) value else 1
    }

    /**
     * O texto de uma amostra `tx3g`.
     *
     * A amostra é: `2 bytes` de tamanho do texto, o texto em UTF-8, `2 bytes` de tamanho
     * dos estilos e os estilos. O app quer só o texto — e o texto de um capítulo é a
     * primeira linha (o `tx3g` pode ter `\r`/`\n` no fim).
     */
    private fun readTx3gText(source: ChapterBytes, offset: Long, size: Long): String? {
        if (offset < 0L || size < 2L) return null
        val head = source.read(offset, 2)
        if (head.size < 2) return null
        val textLength = ((head[0].toInt() and 0xFF) shl 8) or (head[1].toInt() and 0xFF)
        if (textLength <= 0) return null
        if (textLength + 2L > size) return null
        val textBytes = source.read(offset + 2, textLength)
        if (textBytes.size < textLength) return null
        return String(textBytes, Charsets.UTF_8)
    }

    // ---------- átomos ----------

    /** O primeiro filho direto do intervalo com o tipo dado. */
    private fun findChild(bytes: ByteArray, parent: IntRange, type: String): IntRange? {
        var pos = parent.first
        while (pos + 8 <= parent.last + 1) {
            val size = readUInt32(bytes, pos)
            val childType = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            var length = size
            if (size == 1L) {
                if (pos + 16 > parent.last + 1) return null
                length = readUInt64(bytes, pos + 8)
                header = 16
            } else if (size == 0L) {
                length = (parent.last + 1L - pos)
            }
            if (length < header) return null
            val payload = pos + header
            val end = payload + (length - header).toInt()
            if (end > parent.last + 1 || end < payload) return null
            if (childType == type) return payload until end
            pos = end
        }
        return null
    }

    private fun readUInt32(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 4) value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return value
    }

    private fun readUInt64(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return value
    }
}
