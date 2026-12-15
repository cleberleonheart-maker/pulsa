package com.pulsa.player.playback

import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.pulsa.player.model.Song

/**
 * F1/E2 — a ponte entre a fachada [Playback] e o motor de música.
 *
 * É o "PlayerHolder" do plano: uma superfície só, com o que a fachada precisa, para que
 * **trocar a conexão não seja trocar o motor**. A implementação atual é o `ExoPlayer`
 * dentro de [PlaybackService] (E3a); nem a fachada nem os 29 consumidores de [Playback]
 * mudam.
 *
 * Regra do passo: a fachada fala com o motor **por aqui**, e nunca mais com o `Service`
 * diretamente. Quem cuida de `EQ`, 8D, crossfade, A/B e do `audioSessionId` continua sendo o
 * motor — o E2 não mexe em nenhum desses efeitos.
 */
interface PlayerLink {
    val currentSong: Song?
    val isPlaying: Boolean

    /** F2b — `false` quando o motor está pausado por decisão de quem está usando. */
    val pausedDeliberately: Boolean
    val index: Int
    val shuffle: Boolean
    val repeatAll: Boolean
    val repeatOne: Boolean
    val abActive: Boolean
    val markerA: Long
    val markerB: Long
    val position: Long
    val queue: List<Song>
    val audioSessionId: Int
    val player: Player?

    fun currentArt(): Bitmap?
    fun refreshFx()

    /** Item 291 — reaplica o teto de resolução de vídeo (mudou o ajuste ou a rede). */
    fun refreshDataSaver()

    /** Item 30x — habilita/desabilita a trilha de vídeo do item atual sem trocar mídia nem perder posição. */
    fun setVideoTrackEnabled(enabled: Boolean)

    /** Item 278 — reavalia o salto de propaganda falada ao ligar/desligar a opção. */
    fun refreshAdSkip()
    fun reapplyDanceParams()
    fun refreshCurrentMeta()
    fun start(songs: List<Song>, startIndex: Int)
    fun enqueue(songs: List<Song>): Int
    fun playNext(songs: List<Song>): Int
    fun applyKidsFilter(): Int


    /** Fila universal: move o item pedido pro fim da fila e devolve o que moveu (ou `null`). */
    fun moveToEnd(kind: String?): Song?

    /** Reordena um item da fila para outra posição (arrastar para reordenar). */
    fun moveQueueItem(from: Int, to: Int): Boolean

    /** Remove um item da fila por swipe; nunca remove a faixa que está tocando. */
    fun removeQueueItem(at: Int): Boolean

    /** Pula para um item da fila pelo índice (toque na lista da fila). */
    fun jumpTo(index: Int): Boolean


    fun play()
    fun toggle()
    fun pause()
    fun stop()
    fun next()
    fun prev()
    fun seekTo(ms: Long)

    /** F2: velocidade escolhida pelo usuário para vídeo (o serviço soma o modo dance). */
    fun setVideoSpeed(value: Float)

    /** F5: velocidade escolhida pelo usuário para episódio de podcast. */
    fun setPodcastSpeed(value: Float)
    fun setShuffle(value: Boolean)
    fun setRepeatAll(value: Boolean)
    fun setRepeatOne(value: Boolean)
    val sleepMix: Boolean
    fun setSleepMix(on: Boolean)
    fun setMarkerA()
    fun setMarkerB()
    fun clearAbLoop()
    fun setMicListening(on: Boolean)
    fun cycleRepeat()

    /** Item 170 — sobe o volume aos poucos (despertador progressivo). */
    fun rampVolumeUp(ms: Int)
}

/**
 * E3a+E3b — a ponte [Playback] ↔ [PlaybackService]. O motor é um `ExoPlayer` único dentro do
 * serviço (E3a) e a sessão de mídia é a do Media3 — `MediaSessionService` + `MediaSession`
 * (E3b): a `MediaSessionCompat`, o `MediaStyle` legado e o `PlaybackStateCompat` escritos à
 * mão sumiram, junto com o `ensureForeground` manual (quem sobe/desce o foreground é o
 * próprio `MediaSessionService` via nosso provider de notificação). O transporte continua o
 * mesmo `LocalBinder` do serviço, então nem a fachada nem os consumidores mudaram.
 *
 * Tudo aqui é repasse 1:1 dos membros públicos do serviço; nenhum `private set` é violado
 * porque só são lidos.
 *
 * **O `@OptIn` é do `stop()`.** O `PlaybackService` é anotado `@UnstableApi` (o Media3
 * inteiro é API instável), e os membros que **sobrescrevem** algo do Media3 (`start`,
 * `pause`, `next`…) perdem a marcação na sobrescrita — por isso o resto desta classe
 * compila sem opt-in. O `stop()` é um método **novo** do serviço (E5: interrompe a fila sem
 * derrubar o serviço), então ele não sobrescreve nada e continua marcado: chamar sem opt-in
 * é erro de lint (`UnsafeOptInUsageError`).
 */
@OptIn(UnstableApi::class)
class ServicePlayerLink(val service: PlaybackService) : PlayerLink {

    override val currentSong: Song? get() = service.currentSong
    override val isPlaying: Boolean get() = service.isPlaying
    override val pausedDeliberately: Boolean get() = service.pausedDeliberately
    override val index: Int get() = service.index
    override val shuffle: Boolean get() = service.shuffle
    override val repeatAll: Boolean get() = service.repeatAll
    override val repeatOne: Boolean get() = service.repeatOne
    override val abActive: Boolean get() = service.abActive
    override val markerA: Long get() = service.abA
    override val markerB: Long get() = service.abB
    override val position: Long get() = service.positionMs
    override val queue: List<Song> get() = service.queue
    override val audioSessionId: Int get() = service.audioSessionId
    override val player: Player? get() = service.playerView

    override fun currentArt(): Bitmap? = service.currentArt()
    override fun refreshFx() = service.refreshFx()
    override fun refreshDataSaver() = service.refreshDataSaver()
    override fun setVideoTrackEnabled(enabled: Boolean) = service.setVideoTrackEnabled(enabled)
    override fun refreshAdSkip() = service.refreshAdSkip()
    override fun reapplyDanceParams() = service.applyDanceParamsForRefresh()
    override fun setVideoSpeed(value: Float) = service.setVideoSpeed(value)
    override fun setPodcastSpeed(value: Float) = service.setPodcastSpeed(value)
    override fun refreshCurrentMeta() = service.refreshCurrentMeta()
    override fun start(songs: List<Song>, startIndex: Int) = service.start(songs, startIndex)
    override fun enqueue(songs: List<Song>): Int = service.enqueue(songs)
    override fun playNext(songs: List<Song>): Int = service.playNext(songs)
    override fun applyKidsFilter(): Int = service.applyKidsFilter()

    override fun moveToEnd(kind: String?): Song? = service.moveToEnd(kind)
    override fun moveQueueItem(from: Int, to: Int): Boolean = service.moveQueueItem(from, to)
    override fun removeQueueItem(at: Int): Boolean = service.removeQueueItem(at)
    override fun jumpTo(index: Int): Boolean = service.jumpTo(index)


    override fun play() = service.play()
    override fun toggle() = service.toggle()
    override fun pause() = service.pause()
    override fun next() = service.next()
    override fun prev() = service.prev()
    override fun seekTo(ms: Long) = service.seekTo(ms)
    override fun setShuffle(value: Boolean) = service.setShuffle(value)
    override fun setRepeatAll(value: Boolean) = service.setRepeatAll(value)
    override fun setRepeatOne(value: Boolean) = service.setRepeatOne(value)
    override val sleepMix: Boolean get() = service.isSleepMix
    override fun setSleepMix(on: Boolean) = service.setSleepMix(on)
    override fun setMarkerA() = service.setMarkerA()
    override fun setMarkerB() = service.setMarkerB()
    override fun clearAbLoop() = service.clearAbLoop()
    override fun setMicListening(on: Boolean) = service.setMicListening(on)
    override fun cycleRepeat() = service.cycleRepeat()
    override fun rampVolumeUp(ms: Int) = service.rampVolumeUp(ms)
    override fun stop() = service.stop()
}
