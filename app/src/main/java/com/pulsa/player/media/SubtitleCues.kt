package com.pulsa.player.media

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.ssa.SsaParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import kotlin.math.abs

@UnstableApi
object SubtitleCues {
    const val MAX_BYTES = 8 * 1024 * 1024

    data class Line(val timeMs: Long, val text: String)

    fun parse(bytes: ByteArray, mimeType: String): List<Line> {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return emptyList()
        val parser = when (mimeType) {
            MimeTypes.APPLICATION_SUBRIP, "application/x-subrip" -> SubripParser()
            MimeTypes.TEXT_VTT -> WebvttParser()
            MimeTypes.TEXT_SSA -> SsaParser()
            else -> return emptyList()
        }
        val out = ArrayList<Line>()
        runCatching {
            parser.parse(bytes, SubtitleParser.OutputOptions.allCues()) { group ->
                val startUs = group.startTimeUs
                if (startUs != C.TIME_UNSET) {
                    group.cues.forEach { cue ->
                        val text = cue.text?.toString()?.trim().orEmpty()
                        if (text.isNotEmpty()) out += Line(startUs / 1000L, text)
                    }
                }
            }
        }
        return out.distinctBy { it.timeMs to it.text }.sortedBy { it.timeMs }
    }

    fun nearest(lines: List<Line>, targetMs: Long): Line? =
        lines.minByOrNull { abs(it.timeMs - targetMs) }
}
