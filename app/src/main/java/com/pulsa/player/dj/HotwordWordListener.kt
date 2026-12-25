package com.pulsa.player.dj

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.pulsa.player.core.CrashLogger

/**
 * Compara o microfone ao vivo com a palavra gravada, em tempo real.
 *
 * É a peça que faltava para ligar o [HotwordWordMatcher]: ele sabe decidir se dois
 * envelopes batem, mas precisava de alguém para segurar o microfone, montar o envelope
 * ao vivo e deslizar a referência por cima. Essa é a parte Android — uma thread única
 * que lê o `AudioRecord` em blocos, mantém um buffer rolante dos últimos segundos e
 * dispara [onMatch] quando a palavra aparece (com espera, para a mesma palavra não
 * acordar a Virgínia duas vezes).
 *
 * **O microfone fica aberto enquanto a escuta roda** — é o preço de uma wake word, e o
 * sistema mostra o indicador. Por isso o recurso é opt-in (gravou a palavra, ligou o
 * interruptor) e vive dentro do `HotwordService`, que só existe com música tocando,
 * permissão dada e o toggle de mãos-livres ou da palavra ligado. Quando a janela de
 * comando abre (o `SpeechRecognizer` precisa do microfone), o serviço chama [pause];
 * ao fechar, [resume] — e o buffer é limpo, senão a palavra que acordou a janela
 * acordaria de novo no mesmo instante.
 *
 * A música tocando compete com a palavra no mesmo microfone: o envelope correlaciona o
 * **ritmo** da energia, e fala tem recorte diferente da música constante — é o que dá
 * chance de casar sem cancelamento de eco. Onde isso basta (carro, casa silenciosa) ou
 * não basta (shows) só o aparelho responde; o código faz a parte que pode fazer.
 */
class HotwordWordListener(
    private val context: Context,
    private val sample: HotwordSample.Sample,
    private val onMatch: () -> Unit
) {

    @Volatile private var running = false
    @Volatile private var paused = false

    /**
     * Pedir limpeza do buffer na próxima volta do laço. Precisa ser pedido, não feito na
     * mão: o buffer é da thread da escuta, e mexer nele de fora seria corrida.
     */
    @Volatile private var clearRequested = false

    private var thread: Thread? = null

    fun start() {
        if (thread?.isAlive == true) return
        running = true
        paused = false
        clearRequested = false
        thread = Thread({ loop() }, "pulsa-word").apply { start() }
    }

    /** Segura a escuta enquanto o microfone está com o reconhecedor de comando. */
    fun pause() {
        paused = true
    }

    /**
     * Retoma a escuta descartando o áudio velho. A palavra que disparou a janela ainda
     * está no buffer; mantê-lo faria a mesma palavra disparar de novo quando a janela
     * fechasse (o cooldown sozinho não bastaria: ele conta a partir do disparo, e a
     * janela pode durar menos que ele).
     */
    fun resume() {
        clearRequested = true
        paused = false
    }

    /**
     * Para a escuta. O laço sai sozinho no próximo bloco lido (a leitura bloqueia no
     * máximo um bloco) e solta o `AudioRecord` no `finally` — não há `stop()` cruzado
     * entre threads, que é onde o `AudioRecord` mais dá exceção.
     */
    fun stop() {
        running = false
    }

    fun isAlive(): Boolean = thread?.isAlive == true

    private fun loop() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            CrashLogger.writeLog(context, "WORD: sem permissao de microfone, escuta nao ligou")
            return
        }
        val rate = sample.sampleRate
        val minBuf = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            CrashLogger.writeLog(context, "WORD: buffer minimo invalido $minBuf")
            return
        }
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (t: Throwable) {
            CrashLogger.writeLog(context, "WORD: AudioRecord falhou $t")
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            CrashLogger.writeLog(context, "WORD: AudioRecord nao inicializou")
            return
        }

        val chunk = ShortArray(minBuf / 2)
        val capacity = rate * BUFFER_SECONDS
        val buffer = ShortArray(capacity)
        var count = 0
        var lastMatchMs = 0L - COOLDOWN_MS
        try {
            record.startRecording()
            while (running) {
                if (paused) {
                    Thread.sleep(PAUSE_POLL_MS)
                    continue
                }
                if (clearRequested) {
                    count = 0
                    clearRequested = false
                }
                val n = record.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                if (n <= 0) continue
                if (count + n > capacity) {
                    // Descarta a metade mais velha: a referência tem ~3 s e o buffer 5,
                    // então a palavra mais recente fica inteira sem copiar a cada bloco.
                    val keep = capacity / 2
                    System.arraycopy(buffer, capacity - keep, buffer, 0, keep)
                    count = keep
                }
                chunk.copyInto(buffer, count, 0, n)
                count += n
                if (count < rate) continue
                val now = SystemClock.elapsedRealtime()
                if (now - lastMatchMs < COOLDOWN_MS) continue
                val live = HotwordWordMatcher.envelope(buffer.copyOf(count), rate)
                if (HotwordWordMatcher.matches(sample.envelope, live)) {
                    lastMatchMs = now
                    // A palavra foi consumida: sem limpar, os mesmos segundos continuariam
                    // no buffer e disparariam de novo quando a espera acabasse.
                    count = 0
                    onMatch()
                }
            }
        } catch (t: Throwable) {
            CrashLogger.writeLog(context, "WORD: escuta falhou $t")
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
        }
    }

    companion object {
        /** Quantos segundos de áudio ao vivo ficam no buffer rolante. */
        private const val BUFFER_SECONDS = 5

        /**
         * Espera depois de um disparo. Cobre a janela de comando (6 s) e os follow-ups:
         * sem ela, a cauda da palavra — ou a resposta da Virgínia pelo próprio microfone —
         * disparariam outra janela.
         */
        private const val COOLDOWN_MS = 6000L

        /** Quanto a thread dorme enquanto está pausada (janela de comando aberta). */
        private const val PAUSE_POLL_MS = 150L
    }
}