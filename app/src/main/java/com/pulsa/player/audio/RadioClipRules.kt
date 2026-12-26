package com.pulsa.player.audio

import java.util.Locale

/**
 * Regras para "Pegar esse momento" da rádio.
 *
 * O áudio já está chegando em bytes comprimidos pelo player; guardar os últimos segundos
 * num anel em memória e gravá-los só quando o usuário toca evita regravar a estação,
 * não usa microfone e não envia nada. O teto de tamanho impede que um stream longo coma
 * a memória do aparelho.
 */
object RadioClipRules {

    const val WINDOW_MS = 30_000L
    const val RING_BYTES = 640 * 1024
    const val MAX_CLIPS = 10
    const val MAX_TOTAL_BYTES = 24L * 1024 * 1024

    /** Anel de bytes: sobrescreve o mais antigo quando enche, sem realocar a cada chunk. */
    class ClipRing(private val capacity: Int = RING_BYTES) {
        private val data = ByteArray(capacity)
        private var start = 0
        private var size = 0

        val byteSize: Int get() = size

        fun write(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset) {
            if (length <= 0) return
            val srcStart = if (length > capacity) offset + length - capacity else offset
            val tail = length.coerceAtMost(capacity)
            val room = capacity - size
            val first = tail.coerceAtMost(room)
            System.arraycopy(chunk, srcStart, data, (start + size) % capacity, first)
            val rest = tail - first
            if (rest > 0) {
                System.arraycopy(chunk, srcStart + first, data, 0, rest)
                start = rest % capacity
            }
            size = (size + tail).coerceAtMost(capacity)
        }

        /** Devolve os bytes em ordem cronológica (mais antigo primeiro). */
        fun snapshot(): ByteArray {
            val out = ByteArray(size)
            if (size == 0) return out
            val first = minOf(size, capacity - start)
            System.arraycopy(data, start, out, 0, first)
            if (size > first) System.arraycopy(data, 0, out, first, size - first)
            return out
        }

        fun clear() {
            start = 0
            size = 0
        }
    }

    data class ClipEntry(val name: String, val sizeBytes: Long, val createdMs: Long)

    /** Nomes do clipes a apagar para respeitar contagem e teto de disco, mais antigos primeiro. */
    fun prune(files: List<ClipEntry>): List<String> {
        if (files.isEmpty()) return emptyList()
        val ordered = files.sortedBy { it.createdMs }
        val toDelete = ArrayList<String>()
        var kept = 0
        var bytes = 0L
        for (f in ordered.asReversed()) {
            if (kept >= MAX_CLIPS || bytes + f.sizeBytes > MAX_TOTAL_BYTES) {
                toDelete += f.name
            } else {
                kept++
                bytes += f.sizeBytes
            }
        }
        return toDelete.asReversed()
    }

    /** Nome estável e seguro: slug da estação + data/hora, extensão do stream informada. */
    fun fileName(stationName: String, atMs: Long, ext: String = "mp3"): String {
        val slug = java.text.Normalizer.normalize(stationName.lowercase(Locale.ROOT),
            java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(32)
            .ifEmpty { "radio" }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(java.util.Date(atMs))
        val suffix = ext.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "").take(5)
            .ifEmpty { "mp3" }
        return "$slug-$stamp.$suffix"
    }
}
