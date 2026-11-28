package com.pulsa.player.media

import androidx.media3.common.MimeTypes
import kotlin.math.abs

object SubtitleCues {
    const val MAX_BYTES = 8 * 1024 * 1024

    data class Line(val timeMs: Long, val text: String)

    private const val TIME_PATTERN = """(?:\d+:)?\d{1,2}:\d{2}(?:[.,]\d{1,3})?"""
    private val TIMING = Regex("""^\s*($TIME_PATTERN)\s*-->\s*($TIME_PATTERN)""")
    private val SSA_TIME = Regex("""^\s*(\d+):(\d{2}):(\d{2})[.,](\d{1,2})\s*$""")
    private val HTML_TAG = Regex("""<[^>]+>""")
    private val ASS_TAG = Regex("""\{\\[^}]*\}""")

    fun parse(bytes: ByteArray, mimeType: String): List<Line> {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return emptyList()
        val text = bytes.toString(Charsets.UTF_8)
            .replace("\uFEFF", "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val parsed = when (mimeType) {
            MimeTypes.APPLICATION_SUBRIP, "application/x-subrip", MimeTypes.TEXT_VTT ->
                parseTimedText(text)
            MimeTypes.TEXT_SSA -> parseSsa(text)
            else -> emptyList()
        }
        return parsed.distinctBy { it.timeMs to it.text }.sortedBy { it.timeMs }
    }

    fun nearest(lines: List<Line>, targetMs: Long): Line? =
        lines.minByOrNull { abs(it.timeMs - targetMs) }

    private fun parseTimedText(text: String): List<Line> {
        val out = ArrayList<Line>()
        for (block in text.split(Regex("""\n\s*\n"""))) {
            val rows = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (rows.isEmpty()) continue
            val first = rows.first()
            if (first.startsWith("WEBVTT", ignoreCase = true) ||
                first.equals("NOTE", ignoreCase = true) ||
                first.startsWith("NOTE ", ignoreCase = true) ||
                first.equals("STYLE", ignoreCase = true) ||
                first.startsWith("STYLE ", ignoreCase = true) ||
                first.startsWith("REGION", ignoreCase = true)
            ) continue
            val timingIndex = rows.indexOfFirst { TIMING.containsMatchIn(it) }
            if (timingIndex < 0) continue
            val match = TIMING.find(rows[timingIndex]) ?: continue
            val startMs = parseClock(match.groupValues[1])
            val body = rows.drop(timingIndex + 1)
                .map { cleanText(it) }
                .filter { it.isNotEmpty() }
            if (body.isEmpty()) continue
            out += Line(startMs, body.joinToString("\n"))
        }
        return out
    }

    private fun parseClock(value: String): Long {
        var milliseconds = 0.0
        for (part in value.replace(',', '.').split(':')) {
            milliseconds = milliseconds * 60 + part.toDouble()
        }
        return (milliseconds * 1000).toLong()
    }

    private fun parseSsa(text: String): List<Line> {
        val out = ArrayList<Line>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
            val fields = line.substringAfter(':').split(',', limit = 10)
            if (fields.size < 10) continue
            val startMs = parseSsaTime(fields[1]) ?: continue
            val body = cleanText(fields[9])
            if (body.isEmpty()) continue
            out += Line(startMs, body)
        }
        return out
    }

    private fun parseSsaTime(value: String): Long? {
        val match = SSA_TIME.matchEntire(value) ?: return null
        val hours = match.groupValues[1].toLong()
        val minutes = match.groupValues[2].toLong()
        val seconds = match.groupValues[3].toLong()
        val centiseconds = match.groupValues[4].padEnd(2, '0').toLong()
        return ((hours * 3600 + minutes * 60 + seconds) * 1000) + centiseconds * 10
    }

    private fun cleanText(value: String): String = value
        .replace(HTML_TAG, "")
        .replace(ASS_TAG, "")
        .replace("\\N", "\n")
        .replace("\\n", "\n")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()
}
