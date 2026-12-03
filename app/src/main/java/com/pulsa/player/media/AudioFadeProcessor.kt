package com.pulsa.player.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Fade de entrada e saída no PCM do clipe exportado.
 *
 * O Media3 1.3.1 não tem efeito de fade no `Transformer`, então o processador entra na
 * lista de áudio do [androidx.media3.transformer.Effects]. Ele recebe só o trecho já
 * cortado pelo `ClippingConfiguration`, por isso o tempo começa em zero e a duração
 * conhecida do clipe basta para fechar o fade-out no fim certo.
 *
 * Só toca em PCM 16-bit/float; qualquer outro formato passa intacto. Isso é de propósito:
 * um formato inesperado não pode derrubar a exportação inteira, e um arquivo sem fade ainda
 * é melhor que um arquivo nenhum.
 */
@UnstableApi
class AudioFadeProcessor(
    private val durationMs: Long,
    private val fadeMs: Long = ConverterRules.FADE_MS
) : BaseAudioProcessor() {

    private var supported = false
    private var encoding = C.ENCODING_INVALID
    private var channels = 1
    private var sampleRate = 0
    private var frameIndex = 0L
    private var scratch = ByteBuffer.allocate(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        encoding = inputAudioFormat.encoding
        supported = encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        sampleRate = inputAudioFormat.sampleRate
        frameIndex = 0L
        return inputAudioFormat
    }

    override fun isActive(): Boolean = supported && fadeMs > 0L && sampleRate > 0

    override fun onFlush() {
        frameIndex = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        ensureScratch(size)
        scratch.clear()
        scratch.put(inputBuffer)
        scratch.flip()

        if (isActive()) applyFade(scratch)

        val output = replaceOutputBuffer(size)
        output.put(scratch)
        output.flip()
    }

    private fun applyFade(buffer: ByteBuffer) {
        buffer.order(ByteOrder.nativeOrder())
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = channels * bytesPerSample
        val frames = buffer.remaining() / frameBytes
        var position = 0
        for (frame in 0 until frames) {
            val timeMs = frameIndex * 1000f / sampleRate
            val gain = FadeRules.gainAt(timeMs, durationMs, fadeMs)
            for (channel in 0 until channels) {
                if (encoding == C.ENCODING_PCM_FLOAT) {
                    val sample = buffer.getFloat(position)
                    buffer.putFloat(position, sample * gain)
                } else {
                    val sample = buffer.getShort(position)
                    val faded = (sample * gain).toInt().coerceIn(-32768, 32767)
                    buffer.putShort(position, faded.toShort())
                }
                position += bytesPerSample
            }
            frameIndex++
        }
    }

    private fun ensureScratch(size: Int) {
        if (scratch.capacity() >= size) return
        scratch = ByteBuffer.allocate(size + 16)
        scratch.order(ByteOrder.nativeOrder())
    }

    override fun onReset() {
        supported = false
        encoding = C.ENCODING_INVALID
        channels = 1
        sampleRate = 0
        frameIndex = 0L
        scratch = ByteBuffer.allocate(0)
    }
}

/** A conta do fade, separada do processador para ser testada sem `AudioTrack`. */
object FadeRules {

    fun gainAt(positionMs: Float, durationMs: Long, fadeMs: Long): Float {
        if (fadeMs <= 0L) return 1f
        val fade = fadeMs.toFloat()
        val fadeIn = (positionMs / fade).coerceIn(0f, 1f)
        if (durationMs <= 0L) return fadeIn
        val remaining = durationMs - positionMs
        val fadeOut = (remaining / fade).coerceIn(0f, 1f)
        return minOf(fadeIn, fadeOut)
    }
}
