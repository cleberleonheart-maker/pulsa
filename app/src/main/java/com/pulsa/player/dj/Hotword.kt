package com.pulsa.player.dj

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.pulsa.player.core.Settings
import com.pulsa.player.playback.Playback

/**
 * Controla o listener de mãos-livres: mantém o HotwordService rodando
 * enquanto a música toca e o toggle estiver ligado, e garante coexistência
 * com o microfone da Virgínia em primeiro plano (nunca dois listeners juntos).
 */
object Hotword {

    @Volatile
    var running = false

    /**
     * O que o mãos-livres trata como "tem o que ouvir": tocando, **ou parado num
     * vídeo/stream**.
     *
     * Vídeo pausado conta. Pausar o filme é justamente o estado em que se diz "continua o
     * filme", e era o lugar onde o microfone morria.
     *
     * Esta regra já esteve escrita em três lugares — `PlaybackService.publishState`,
     * `Hotword.startIfNeeded` e `HotwordService.staying` — e cada vez que um era corrigido
     * os outros dois continuaram cobrando `Playback.isPlaying`, que é a única definição que
     * não vale para vídeo. Um lugar só agora.
     */
    fun somethingToListen(): Boolean {
        if (Playback.isPlaying) return true
        val song = Playback.currentSong
        return song?.isVideo == true || song?.isStream == true
    }

    /**
     * A wake word personalizada está armada: interruptor ligado **e** palavra gravada.
     *
     * As duas condições porque o interruptor sozinho não tem o que ouvir, e a amostra
     * sozinha não é escolha de ninguém — quem decide acordar a Virgínia sem apertar
     * nada é quem liga o interruptor depois de gravar. Uma definição só, lida pelo
     * `startIfNeeded` e pelo `staying()` do serviço, pelas mesmas razões do
     * [somethingToListen]: regra repetida em três lugares diverge na primeira correção.
     */
    fun wordArmed(context: Context): Boolean =
        Settings.hotwordWordOn(context) && Settings.hotwordSample(context).isNotBlank()

    fun startIfNeeded(context: Context) {
        val ctx = context.applicationContext
        if (running) return
        if (!Settings.hotword(ctx) && !wordArmed(ctx)) return
        if (!somethingToListen()) return
        val micOk = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!micOk) return
        // Virgínia com microfone ativo já escuta; não duplicar o reconhecedor.
        if (HotwordBridge.virginActive()) return
        runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, HotwordService::class.java))
        }
    }

    fun stopIfRunning(context: Context) {
        if (!running) return
        val ctx = context.applicationContext
        runCatching { ctx.stopService(Intent(ctx, HotwordService::class.java)) }
        running = false
    }
}