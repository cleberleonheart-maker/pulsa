package com.pulsa.player.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioDeviceCallback
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.cast.CastPlayer
import com.google.android.gms.cast.framework.CastContext
import com.pulsa.player.audio.MixPlanner
import com.pulsa.player.audio.RadioClipRecorder
import com.pulsa.player.cast.CastBridge
import com.pulsa.player.cast.SwitchablePlayer
import com.pulsa.player.media.IcyMetadata
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.google.common.collect.ImmutableList
import com.pulsa.player.MainActivity
import com.pulsa.player.R
import com.pulsa.player.data.ArtLoader
import com.pulsa.player.data.Library
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.data.VideoLibrary
import com.pulsa.player.media.StreamKind
import com.pulsa.player.model.RemoteSongs
import com.pulsa.player.model.Song
import com.pulsa.player.model.SongMeta
import com.pulsa.player.model.Video
import com.pulsa.player.model.toSong
import com.pulsa.player.audio.AudioFx
import com.pulsa.player.audio.BpmTap
import com.pulsa.player.audio.SoundProfiles
import com.pulsa.player.audio.SilenceSkipper
import com.pulsa.player.audio.SpatialAudio
import com.pulsa.player.audio.SpatialRenderersFactory
import com.pulsa.player.dj.DjFacts
import com.pulsa.player.dj.DjSuggest
import com.pulsa.player.dj.DjVoice
import com.pulsa.player.sync.Handoff
import com.pulsa.player.sync.LastFm
import com.pulsa.player.sync.Lyrics
import com.pulsa.player.sync.Telemetry
import com.pulsa.player.widget.PulsaWidget
import com.pulsa.player.audio.MusicVisualizer
import com.pulsa.player.audio.SleepTimer

import com.pulsa.player.core.DataSaver
import com.pulsa.player.core.NetworkStatus
import com.pulsa.player.core.RadioStations
import com.pulsa.player.core.KidsFilter
import com.pulsa.player.core.Settings
import com.pulsa.player.core.Pool
import com.pulsa.player.core.CrashLogger
import com.pulsa.player.podcast.PodcastCache
import com.pulsa.player.podcast.AdSkip
import com.pulsa.player.podcast.PodcastDb
import com.pulsa.player.podcast.PodcastPrefetch
import com.pulsa.player.podcast.nextEpisodeToPlay
import com.pulsa.player.dj.DjLearn
import com.pulsa.player.dj.Kinds
import java.io.File
import kotlin.random.Random

// `UnstableApi` e um marcador de anotacao, nao um requisito de opt-in: o `@OptIn` aqui
// seria ignorado pelo compilador. Anotar a classe resolve de fato.
@UnstableApi
class PlaybackService : MediaLibraryService() {

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 10
        const val ACTION_TOGGLE = "com.pulsa.player.TOGGLE"
        const val ACTION_NEXT = "com.pulsa.player.NEXT"
        const val ACTION_PREV = "com.pulsa.player.PREV"
        const val FADE_STEPS = 10
        private const val PAN_STEP_MS = 150L
        private const val PAN_ANGLE_STEP = 0.105
        private const val USER_AGENT = "PulsaRadio/3.42 (Android)"

        /**
         * Quantas faixas seguidas podem falhar antes de desistir da fila. O limite era
         * `queue.size` (pula tudo), e com a fonte de dados errada TODAS as faixas falhavam: o
         * `advanceIndex` remontava fila + notificação no main thread uma vez por faixa e o app
         * deixava de responder. Três seguidas já é biblioteca quebrada, não faixa ruim — aí
         * para e pausa, que é o mesmo desfecho de sempre com uma música só.
         */
        private const val MAX_CONSECUTIVE_ERRORS = 3

        /**
         * Teto de espera pela voz do resumo de episódio antes de seguir a fila na marra. Um
         * resumo falado dura poucos segundos; 20 s só pode ser engine de TTS travada, e o
         * usuário não pode ficar preso no fim do episódio esperando uma fala que não vem.
         */
        private const val VOICE_WATCHDOG_MS = 20_000L
    }

    var queue: List<Song> = emptyList()
        private set
    var index: Int = -1
        private set

    /**
     * Faz o próximo `onPlayerReady` NÃO tocar.
     *
     * O `prepareCurrent` deixa `playWhenReady` desligado, mas isso não bastava: o
     * `onPlayerReady` chamava `play()` e `fadeIn()` sem olhar. Ou seja, restaurar a fila
     * ligava o som sozinho com fade — que era o oposto do combinado. Esta trava faz o
     * restore voltar de verdade pausado, e o `play()` do usuário passa a valer normal.
     */
    private var startPaused = false

    /**
     * Impede que o [start] chamado pelo próprio restore grave a fila de novo: nesse
     * momento o player ainda está na posição 0 e sobrescreveria a posição salva,
     * apagando exatamente o que o restore veio para recuperar.
     */
    private var suppressQueueSave = false
    var shuffle: Boolean = false
        private set
    var repeatAll: Boolean = true
        private set
    var repeatOne: Boolean = false
        private set

    var abA: Long = -1L
        private set
    var abB: Long = -1L
        private set
    val abActive: Boolean get() = abA >= 0L && abB > abA

    var positionMs: Long = 0L
        private set

    /**
     * E5 — o `Player` vivo do motor, para a tela de vídeo anexar o `SurfaceView` e ler estado
     * de buffer/erro. O transporte continua sendo por [Playback] (comandos da fachada).
     */
    val playerView: Player? get() = player

    /**
     * O player de transporte: o wrapper da sessão. Sem Cast ele delega ao [player] local,
     * então todo o resto do serviço continua funcionando igual; com Cast, os comandos
     * (play/pause/seek/fila) vão para o receptor.
     */
    private val transport: Player? get() = if (::sessionPlayer.isInitialized) sessionPlayer else player

    /**
     * O `ExoPlayer` local não é o único a mudar o estado quando o Cast está no ar. Este
     * listener só age durante o Cast (o listener local ignora eventos nesse período) para
     * manter índice, notificação e fila alinhados com o que o receptor está tocando.
     */
    private val castListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!::sessionPlayer.isInitialized || !sessionPlayer.isCasting) return
            when (playbackState) {
                Player.STATE_READY -> onPlayerReady()
                Player.STATE_ENDED -> onTrackEnded()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!::sessionPlayer.isInitialized || !sessionPlayer.isCasting) return
            syncExternalPlaybackState(isPlaying)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!::sessionPlayer.isInitialized || !sessionPlayer.isCasting) return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
            adoptPlayerIndex()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!::sessionPlayer.isInitialized || !sessionPlayer.isCasting) return
            // Arquivo baixado (content://) ou mídia que o receptor não alcança: retoma no
            // player local em vez de pular a faixa. O listener local assume daqui.
            CrashLogger.writeLog(applicationContext, "CAST: erro no receptor -> local ($error)")
            sessionPlayer.switchToLocal()
        }
    }

    /**
     * Tradução da fila para o Cast: o receptor não abre `content://`, então a mídia local
     * vira URL do [CastBridge]; na volta, o item é remontado com a URI local.
     *
     * A busca pelo [Song] usa o `mediaId` que [mediaItemFor] grava — o mesmo par
     * tipo:id da fila, para não confundir o vídeo 42 com a música 42.
     */
    private val castItemMapper = object : SwitchablePlayer.ItemMapper {
        override fun onCastStarted() {
            CastBridge.start(applicationContext, queue)
        }

        override fun onCastStopped() {
            CastBridge.stop()
        }

        override fun mapForCast(item: MediaItem): MediaItem {
            val song = songForItem(item) ?: return item
            return CastBridge.castItem(song, item)
        }

        override fun mapForLocal(item: MediaItem): MediaItem {
            val song = songForItem(item) ?: return item
            return mediaItemFor(song)
        }
    }

    private fun songForItem(item: MediaItem): Song? {
        val id = item.mediaId
        if (id.isNotEmpty()) {
            queue.firstOrNull { queueMediaId(it) == id }?.let { return it }
        }
        // Item sem mediaId (fila antiga ou montada por outra tela): cai na URI só quando
        // ela identifica exatamente o que está tocando, para não trocar a faixa errada.
        val uri = item.localConfiguration?.uri?.toString() ?: return null
        val current = currentSong ?: return null
        return current.takeIf { mediaItemFor(it).localConfiguration?.uri?.toString() == uri }
    }

    private var player: ExoPlayer? = null
    private var awaitingReady = false
    private var playerLink: ServicePlayerLink? = null

    // Item 130 — crossfade duplo. `player` é sempre o ativo; `playerNext` é a instância
    // reserva, criada sob demanda quando o crossfade começa e reaproveitada no swap. Os
    // listeners são guardados por instância para poderem ser removidos no `onDestroy`.
    private var playerNext: ExoPlayer? = null
    private var crossfadeRunning = false
    private var crossfadingTo = -1
    private var crossfadeRunnable: Runnable? = null
    private val playerListeners = java.util.IdentityHashMap<Player, Player.Listener>()
    private val CROSSFADE_STEP_MS = 50

    // Item 130 (fase 2) — alinhamento por batida. Quando o fim da faixa se aproxima, em vez de
    // começar o fade no tick atual, espera a **próxima batida** (medida pelo [BpmTap]) para a
    // faixa nova entrar no compasso. `crossfadeScheduled` evita reagendar a cada tick; o
    // runnable fica guardado para o `cancelCrossfade` poder desmarcá-lo.
    private var crossfadeScheduled = false
    private var crossfadeStartRunnable: Runnable? = null

    /** Abaixo disto não vale a pena esperar por uma batida: o fade começaria tarde demais. */
    private val CROSSFADE_MIN_BEAT_DELAY_MS = 80L

    /** Folga mínima de fade ao alinhar: não adianta começar a batida faltando som pra sobrepor. */
    private val CROSSFADE_MIN_FADE_MS = 250L
    private lateinit var session: MediaLibraryService.MediaLibrarySession
    private var castPlayer: CastPlayer? = null
    private lateinit var sessionPlayer: SwitchablePlayer
    private lateinit var notificationManager: NotificationManager
    private var notificationChangedCallback: MediaNotification.Provider.Callback? = null
    private var largeIcon: android.graphics.Bitmap? = null
    private var audioManager: AudioManager? = null

    /** Item 128 — letra da faixa atual na notificação. */
    private var lyricLines: List<Lyrics.Line> = emptyList()
    private var lyricKey: String? = null
    private var lastNotifLyric: String? = null
    private var lastNotifPct = -1

    /** Faixa que a emissora está tocando agora (metadata ICY), quando ela informa. */
    @Volatile
    private var radioNowPlaying: String? = null

    @Volatile
    private var ducked = false

    @Volatile
    private var pauseOnFocusLoss = false

    @Volatile
    private var micListening = false

    /**
     * `true` desde o último `pause()` até o próximo `play()`.
     *
     * Existe por causa de um bug achado no E7: o `pause()` grava o `radio_resume` e logo em
     * seguida o apaga (pausa deliberada não pode ressuscitar a estação), mas o `p.pause()`
     * dentro dele dispara `onIsPlayingChanged` -> `syncExternalPlaybackState(false)`, que
     * chamava `saveResumeState()` DE NOVO — e isso acontece DEPOIS, porque o Media3 enfileira
     * o evento e o entrega via Handler. Resultado: o rádio ficava gravado em disco e voltava
     * sozinho no próximo `restoreRadioResume()`, o que o usuário viu ao pausar tirando o fone,
     * fechar o app e reabrir.
     *
     * Uma flag tipo "ligada só durante o clear" não resolveria, justamente porque o evento
     * chega tarde. Por isso a flag fica ligada até o próximo play, e o sync só deixa de gravar.
     *
     * O bug é anterior ao E7 (a duplicação é do E3b), mas só apareceu agora porque a pausa
     * passou a vir de fora, por broadcast, em vez do botão.
     */
    @Volatile
    private var pauseWasDeliberate = false

    @Volatile
    private var micDucked = false

    /**
     * Item 30x — se a trilha de vídeo do item atual está habilitada. Desligar transforma o
     * vídeo em áudio na mesma sessão, sem perder posição nem recriar o MediaItem. Padrão:
     * ligado (qualquer item de áudio ignora a trilha de vídeo inócua).
     */
    @Volatile
    private var videoTrackEnabled = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private val fadeHandler = Handler(Looper.getMainLooper())
    private val sleepHandler = Handler(Looper.getMainLooper())
    private var fadeInRunnable: Runnable? = null
    private var sleepMix = false
    private var sleepFadeRunnable: Runnable? = null

    /** Item 170 — ramp do despertador: runnable ativo e duração pedida antes do player ficar pronto. */
    private var volumeRampRunnable: Runnable? = null
    private var pendingAlarmRampMs = 0
    private var consecutiveErrors = 0
    private var lastResumeSaveMs = 0L
    private val progressTick = object : Runnable {
        override fun run() {
            emitProgress()
            if (isPlaying) mainHandler.postDelayed(this, 500)
        }
    }

    /**
     * E7 — fone desconectado / cabo do carro puxado = pausa.
     *
     * O Android avisa por broadcast quando a saída de áudio deixa de ser o fone: é o mesmo
     * gatilho para Bluetooth e para o AUX do carro. Sem isto a música continuava no
     * alto-falante depois de arrancar o fone — e no carro isso significa o áudio saindo
     * pelos alto-falantes do carro para todo mundo ouvir.
     *
     * Registrado por código, e não no manifest, por dois motivos: `onDestroy` precisa
     * desregistrar (o manifest não tem como), e o `RECEIVER_NOT_EXPORTED` só existe via
     * `ContextCompat` — o `registerReceiver` cru em API 33+ exige a flag explícita.
     */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // Só interessa se está tocando de fato: o broadcast também sai quando o app
            // pede foco e o sistema decide que o áudio vai para o alto-falante.
            if (isPlaying) pause()
        }
    }

    private var noisyReceiverRegistered = false

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        val ok = runCatching {
            ContextCompat.registerReceiver(
                this,
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }.isSuccess
        noisyReceiverRegistered = ok
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        noisyReceiverRegistered = false
        runCatching { unregisterReceiver(noisyReceiver) }
    }

    /**
     * Item 289 (handoff · modo 3): conectar o Bluetooth do carro assume a sessão.
     *
     * O E7 acima trata a *desconexão* (fone arrancado = pausa). Isto aqui é o sentido
     * inverso: quando um áudio Bluetooth entra (o carro, o fone novo), se este aparelho
     * está num sessão "ouvir juntos" como convidado, ele assume o lugar de quem estava
     * tocando — é o "começa no fone, aparece no carro".
     *
     * A guarda importa: sem sessão ativa ou já sendo o dono, não faz nada. E o
     * [lastHandoffTrigger] evita disparar em rajada, porque o Android pode reportar o
     * mesmo dispositivo Bluetooth mais de uma vez na conexão (perfil A2DP + SCO).
     */
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var audioDeviceCallbackRegistered = false

    @Volatile
    private var lastHandoffTrigger = 0L

    private fun registerAudioDeviceCallback() {
        if (audioDeviceCallbackRegistered) return
        val am = audioManager ?: return
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (addedDevices.any { isBluetoothOutput(it) }) maybeHandoffToBluetooth()
                if (addedDevices.any { it.isSink }) applyOutputProfile()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.any { it.isSink }) applyOutputProfile()
            }
        }
        // Registrado na main (onCreate): o callback chega na mesma thread, então dá pra
        // chamar o Handoff direto — ele mesmo manda o trabalho de rede pro pool.
        runCatching { am.registerAudioDeviceCallback(cb, mainHandler) }
        audioDeviceCallback = cb
        audioDeviceCallbackRegistered = true
    }

    private fun unregisterAudioDeviceCallback() {
        if (!audioDeviceCallbackRegistered) return
        audioDeviceCallbackRegistered = false
        audioManager?.let { am -> audioDeviceCallback?.let { runCatching { am.unregisterAudioDeviceCallback(it) } } }
        audioDeviceCallback = null
    }

    private fun isBluetoothOutput(info: AudioDeviceInfo): Boolean {
        if (!info.isSink) return false
        return when (info.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> true
            else -> false
        }
    }

    private fun applyOutputProfile() {
        if (SoundProfiles.applyForCurrentOutput(applicationContext) == null) return
        refreshFx()
    }

    private fun maybeHandoffToBluetooth() {
        val now = System.currentTimeMillis()
        if (now - lastHandoffTrigger < 5_000L) return
        // Só com sessão ativa. O remoteCode é o "controle de sessão"; o mirrorCode é o
        // "ouvir juntos" — os dois significam que este aparelho está numa sessão alheia.
        val code = Settings.remoteCode(this).ifBlank { Settings.mirrorCode(this) }
        if (code.isBlank()) return
        lastHandoffTrigger = now
        Handoff.assume(this, code)
    }

    /**
     * Item 291 — reavalia a economia de dados quando a rede troca (Wi-Fi ↔ 4G).
     *
     * Sem isto o teto de resolução ficaria preso à rede que estava no ar quando o player
     * nasceu: sair do Wi-Fi no meio de um vídeo continuaria em 1080p e chegar em casa
     * continuaria em 480p até algo reabrir o player.
     */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            // O callback chega numa thread de binder; o `ExoPlayer` só pode ser tocado na
            // thread que o criou (a main). Sem este post, mudar a rede no meio de um vídeo
            // seria uma escrita cruzada de thread no player.
            mainHandler.post { refreshDataSaver() }
        }

        override fun onLost(network: Network) {
            mainHandler.post { refreshDataSaver() }
        }
    }

    private var networkCallbackRegistered = false

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkCallbackRegistered = runCatching {
            cm.registerDefaultNetworkCallback(networkCallback)
        }.isSuccess
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        networkCallbackRegistered = false
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(networkCallback) }
    }

    /**
     * Item 291 — aplica (ou solta) o teto de resolução de vídeo conforme o ajuste e a rede.
     *
     * Público porque a troca do ajuste em Configurações precisa valer **na hora**, e não só
     * na próxima troca de faixa ou de rede. O que sobra para o áudio é nulo: o
     * `setMaxVideoSize`/`setMaxVideoBitrate` só restringem a seleção da trilha de vídeo.
     */
    fun refreshDataSaver() {
        val p = player ?: return
        val enabled = Settings.dataSaver(this)
        val metered = NetworkStatus.isMetered(this)
        val (w, h) = DataSaver.maxSize(enabled, metered)
        runCatching {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(w, h)
                .setMaxVideoBitrate(DataSaver.maxBitrate(enabled, metered))
                .build()
        }
        // O teto de dados e o modo áudio-only mexem nas mesmas trackSelectionParameters:
        // aplicar os dois juntos, senão um sobrescreve o outro.
        applyVideoTrackSelection()
    }

    /**
     * Item 30x — habilita/desabilita a trilha de vídeo do item atual sem trocar mídia nem
     * perder posição. É inócuo para itens sem trilha de vídeo (música, rádio, podcast áudio).
     */
    fun setVideoTrackEnabled(enabled: Boolean) {
        videoTrackEnabled = enabled
        applyVideoTrackSelection()
    }

    private fun applyVideoTrackSelection() {
        val p = player ?: return
        runCatching {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !videoTrackEnabled)
                .build()
        }
    }

    private val focusListener = object : AudioManager.OnAudioFocusChangeListener {
        override fun onAudioFocusChange(change: Int) {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pauseOnFocusLoss = false
                    pause()
                    runCatching { audioManager?.abandonAudioFocus(this) }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (micListening) {
                        // Reconhecedor de voz da Virgin ativo: abaixa a musica em vez de pausar.
                        micDucked = true
                        runCatching { player?.setVolume(0.35f) }
                        mainHandler.removeCallbacks(panRunnable)
                    } else if (isPlaying) {
                        pauseOnFocusLoss = true
                        pause()
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    ducked = true
                    runCatching { player?.setVolume(0.25f) }
                    mainHandler.removeCallbacks(panRunnable)
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (micDucked || ducked) {
                        micDucked = false
                        ducked = false
                        restoreVolume()
                    }
                    if (pauseOnFocusLoss) {
                        pauseOnFocusLoss = false
                        play()
                    }
                }
            }
        }
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            am.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        runCatching { am.abandonAudioFocus(focusListener) }
    }

    private fun restoreVolume() {
        if (ducked) {
            runCatching { player?.setVolume(0.25f) }
            return
        }
        if (micListening) {
            runCatching { player?.setVolume(0.35f) }
            return
        }
        updateEightD()
        if (!Settings.audio8d(this) || !isPlaying) {
            runCatching { player?.setVolume(1f) }
        }
    }

    /** A Virgin esta ouvindo via microfone: baixa (nao pausa) a musica. */
    fun setMicListening(on: Boolean) {
        if (micListening == on) return
        micListening = on
        mainHandler.post {
            if (on) {
                if (isPlaying) {
                    micDucked = true
                    runCatching { player?.setVolume(0.35f) }
                    mainHandler.removeCallbacks(panRunnable)
                }
            } else if (micDucked) {
                micDucked = false
                restoreVolume()
            }
        }
    }

    private var panAngle = 0.0
    private val panRunnable = object : Runnable {
        override fun run() {
            if (fadeInRunnable != null || crossfadeRunning) {
                mainHandler.postDelayed(this, PAN_STEP_MS)
                return
            }
            val p = player ?: return
            if (!p.isPlaying) return
            panAngle = (panAngle + PAN_ANGLE_STEP) % (2.0 * Math.PI)
            val pan = (Math.sin(panAngle) + 1.0) / 2.0
            // E3: sem volume estéreo no ExoPlayer, o 8D vira um "fôlego" de volume
            // (mesma curva e período do pan LR), não a posição em 2 canais.
            val volume = (0.22f + 0.78f * pan.toFloat()).coerceIn(0f, 1f)
            runCatching { p.setVolume(volume) }
            mainHandler.postDelayed(this, PAN_STEP_MS)
        }
    }

    private fun crossfadeMs(): Int = Settings.crossfadeMs(Settings.crossfade(this))

    val currentSong: Song? get() = queue.getOrNull(index.coerceAtLeast(0))
    val isPlaying: Boolean get() = transport?.isPlaying == true

    /**
     * F2b — a pausa foi pedida por alguém, ou é só o motor entre uma faixa e outra?
     *
     * `isPlaying` vale `false` por dois motivos bem diferentes: a pessoa parou (e quer
     * continuar parado) ou o Media3 está no meio de uma troca de item, onde ele ainda não
     * voltou a tocar. Quem precisa distinguir é a tela de vídeo, que decide se toca ao
     * abrir: usar o `isPlaying` sozinho deixava o vídeo **pausado** quando ele tinha acabado
     * de virar o item atual por "next", que é justamente como a fila misturada funciona.
     *
     * A flag já existia para o resume do rádio; aqui é o mesmo sinal, com outro consumidor.
     */
    val pausedDeliberately: Boolean get() = pauseWasDeliberate

    /**
     * E4 — o foreground NÃO pode ler o `playbackState`.
     *
     * Esta condição já passou por duas versões. A primeira era `Player.isPlaying`, que cai
     * para `false` durante rebuffer — e stream de rádio re-bufera o tempo todo. A segunda,
     * a que está aqui, aceitava só `READY` e `BUFFERING`, o que consertou o rebuffer mas
     * criou o "a música continua e mãos livres aparecem, só a notificação some": **entre uma
     * faixa e outra** o motor passa por `STATE_ENDED` e `STATE_IDLE`, nenhum dos dois está
     * na lista, e o `onUpdateNotification` caía no `super` — que deixa o Media3 decidir que
     * "acabou" e chamar `stopForeground(true)`. Com vídeo e música dividindo a fila (F2b)
     * isso piorou, porque trocar de vídeo para música passa por estados que só o vídeo
     * produz.
     *
     * O que segura o foreground é a **intenção** de quem está usando, não o estado do
     * motor: `playWhenReady` continua `true` durante toda a transição. E o que faz a
     * notificação cair é o `pause()`, não o fim do estado: fila acabando é
     * `onTrackEnded` → `pause()`, e erro repetido é `onTrackError` → `pause()`, os dois
     * derrubando `playWhenReady`. Sem fila não há o que segurar.
     */
    val holdingForeground: Boolean
        get() = transport?.playWhenReady == true && queue.isNotEmpty()
    val audioSessionId: Int get() = player?.audioSessionId ?: 0

    /**
     * Gênero do preset automático, e só de **áudio**.
     *
     * O `genreOf` consulta `MediaStore.Audio` por id, e o id de um vídeo pode ser o mesmo
     * de uma música (cada coleção numera por conta própria): sem esta guarda o vídeo
     * receberia o gênero da música com aquele número e o EQ mudaria junto. É o mesmo
     * cuidado do [QueueKey] — tipo e id andam juntos.
     */
    private fun currentSongGenre(): String? {
        val song = currentSong ?: return null
        if (song.isVideo || song.isStream || song.isRadio || song.isPodcast) return null
        // Não bloqueia a main: `Library.genreOf` monta o mapa de gêneros com uma query por
        // gênero (varredura do MediaStore). Se o cache estiver frio, devolvemos o que houver e
        // rearmamos em background, reaplicando o efeito na main quando o mapa ficar pronto.
        if (Library.genresFresh()) return Library.genreOfCached(song.id)
        warmGenresAsync()
        return Library.genreOfCached(song.id)
    }

    /**
     * Carrega o mapa de gêneros em background e, ao terminar, reaplica os efeitos na main para
     * o preset do EQ entrar com o gênero correto — sem a varredura do MediaStore na main.
     */
    private fun warmGenresAsync() {
        Pool.post {
            val changed = runCatching { Library.prewarmGenres(applicationContext) }.getOrDefault(false)
            if (changed) mainHandler.post { attachEffects() }
        }
    }

    /**
     * O que está tocando é episódio de podcast? Decide o preset de voz do EQ.
     *
     * Vale tanto para o episódio em áudio quanto para o episódio em vídeo: em ambos a fonte é
     * fala, e o preset de voz é escolhido justamente pela fonte, não pela tela.
     */
    private fun isPodcastPlaying(): Boolean = currentSong?.isPodcast == true

    /**
     * Liga o corte de silêncio só enquanto um podcast toca (e se a opção estiver ligada).
     *
     * Chamado a cada troca de faixa: o [com.pulsa.player.audio.SilenceSkipper] lê a flag por
     * buffer, então basta atualizá-la aqui para o efeito entrar/sair na virada. Música desliga
     * sempre — pausa em faixa é intenção, não ruído a cortar.
     */
    /** Item 278 — a opção de pular propaganda mudou: reavalia sem esperar a próxima faixa. */
    fun refreshAdSkip() {
        syncSilenceSkip()
    }

    private fun syncSilenceSkip() {
        val isPod = isPodcastPlaying()
        SilenceSkipper.enabled = isPod && Settings.skipSilence(this)
        val epId = currentSong?.podcastId ?: 0L
        if (isPod && epId > 0L && Settings.adSkip(this)) {
            AdSkip.watch(this, epId)
            AdSkip.markAdsIfNeeded(this, epId)
        }
    }

    inner class LocalBinder : Binder() {
        val service: PlaybackService get() = this@PlaybackService
    }

    /**
     * E3b: o [MediaSessionService] só devolve binder de mídia quando o intent chega com as
     * actions de sessão (`SERVICE_INTERFACE`/`MediaBrowserService`); para qualquer outro — e o
     * `Playback.connect` liga sem action — ele devolve null, o que derruba o bind. Por isso o
     * override: sem action (o bind da fachada) sai o [LocalBinder] de sempre; as actions de
     * mídia passam para o base, que cuida da sessão do sistema e dos browsers legados.
     */
    override fun onBind(intent: Intent?): IBinder? {
        return if (intent?.action == null) LocalBinder() else super.onBind(intent)
    }

    override fun onGetSession(controller: MediaSession.ControllerInfo):
        MediaLibraryService.MediaLibrarySession = session

    /**
     * E3b — enquanto toca, nós seguramos o foreground (ver `ensureForeground`) e NÃO
     * deixamos o `MediaSessionService` decidir por conta própria: a decisão dele depende do
     * controller interno (playWhenReady + STATE_READY) e, com o app em background, ele oscila
     * e chama `stopForeground(true)`, o que remove a nossa notificação da bandeja (foi exatamente
     * o sintoma: "a música continua e mãos livres aparecem, só a notificação som"). Pausado,
     * o `super` cuida do resto.
     *
     * O critério é [holdingForeground], e não o estado do motor: deixar o `super` decidir
     * nos estados de transição (o que ele não distingue de "acabou") era o que sumia com a
     * notificação entre uma faixa e outra.
     */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val song = currentSong
        if (startInForegroundRequired) {
            if (holdingForeground && song != null) {
                ensureForeground(song)
            } else {
                super.onUpdateNotification(session, true)
            }
            return
        }
        if (holdingForeground && song != null) {
            ensureForeground(song)
        } else {
            super.onUpdateNotification(session, false)
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        registerNoisyReceiver()
        registerAudioDeviceCallback()
        registerNetworkCallback()
        createChannel()
        SpatialAudio.sync(this)
        player = buildPlayer()
        // O CastPlayer só é criado se o Cast estiver disponível no aparelho. Nenhuma falha
        // aqui pode impedir o player local: o wrapper usa o ExoPlayer quando não há Cast.
        try {
            val ctx = CastContext.getSharedInstance(this)
            castPlayer = CastPlayer(ctx).also { it.addListener(castListener) }
        } catch (t: Throwable) {
            CrashLogger.writeLog(applicationContext, "CAST: init falhou -> $t")
        }
        sessionPlayer = SwitchablePlayer(player!!, castPlayer)
        sessionPlayer.setItemMapper(castItemMapper)
        // Item 291 — já nasce com o teto certo: se o app subiu no 4G, o primeiro vídeo não
        // chega a baixar em 1080p antes do callback de rede corrigir.
        refreshDataSaver()
        // E6: o callback vai no CONSTRUTOR do `MediaLibrarySession.Builder` (é o único lugar
        // que aceita `MediaLibrarySession.Callback`), e é o mesmo objeto do E3b. Não chamar
        // `.setCallback()` aqui: o `MediaSession.Builder` base devolveria o `MediaSession`
        // simples e a parte de biblioteca deixaria de existir.
        session = MediaLibraryService.MediaLibrarySession.Builder(this, sessionPlayer, sessionCallback)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        setMediaNotificationProvider(pulsaNotificationProvider)
        // F1/E2: o serviço se anuncia na fachada pelo `PlayerLink`, em vez de expor
        // `Playback.service`. O widget e os broadcasts dependem disso para desenhar estado
        // sem connectar — por isso o registro mora aqui e não no `bindService`.
        playerLink = ServicePlayerLink(this)
        Playback.attach(playerLink!!)
        // F2: a fachada precisa do contexto para ler/gravar a velocidade escolhida, e só
        // o serviço tem um `Context` de verdade (a tela de vídeo tem a Activity, que morre).
        Playback.appContext = applicationContext
        applyOutputProfile()
        if (queue.isEmpty()) {
            // Processo renasceu com rádio no ar (ex.: encerrado no gesto): volta a tocar.
            runCatching { restoreRadioResume() }
        }
        if (queue.isEmpty()) {
            // Mesma coisa para a música: o processo foi morto (inclusive por instalação de
            // versão nova, caso em que o onDestroy nem chega a rodar) e a fila salva volta
            // PAUSADA na posição em que parou — o prepareCurrent já deixa playWhenReady
            // desligado, então basta montar a fila e posição sem chamar play().
            //
            // Assíncrono: a montagem varre MediaStore/Room, que não pode rodar na main. A
            // guarda de "fila vazia" é refeita no callback, porque até lá o usuário pode ter
            // tocado algo — nesse caso o que ele pediu ganha (mesma regra de antes).
            restoreQueueState()
        }
    }

    /**
     * Recarrega a fila salva e a deixa pronta, pausada, na posição salva.
     *
     * Só roda com a fila vazia — se o usuário já está tocando algo, o que está na tela
     * ganha. Devolve `true` se restaurou.
     */
    private fun restoreQueueState() {
        if (!Settings.resumeOn(this)) return
        val (keys, savedIndex, savedPos) = Settings.queueState(this) ?: return
        if (keys.isEmpty()) return
        // A montagem varre MediaStore (Library/VideoLibrary) e, para a fila de podcast, o
        // Room (PodcastDb) — nenhum dos dois pode rodar na main (Room lança; MediaStore
        // trava). Por isso a reconstrução vai para a thread de rede e só o `start()` volta
        // para a main, que é onde o player vive.
        val extras = parseQueueExtras()
        Pool.postNetwork {
            val songs = runCatching { resolveSavedQueue(keys, extras) }.getOrDefault(emptyList())
            if (songs.isEmpty()) {
                // Toda a fila sumiu do MediaStore (fotos apagadas, sdcard removido) ou da
                // base de podcast. Não tenta de novo em todo boot e não deixa lixo salvo.
                Pool.onUi { Settings.clearQueueState(this@PlaybackService) }
                return@postNetwork
            }
            val index = QueueKey.reanchor(keys, savedIndex, QueueKey.encodeAll(songs))
            Pool.onUi {
                if (index < 0) {
                    Settings.clearQueueState(this@PlaybackService)
                    return@onUi
                }
                // A fila pode ter sido preenchida pelo usuário enquanto o restore rodava em
                // background (abrir o app e tocar algo durante o boot): nesse caso o que o
                // usuário pediu ganha e o restore é descartado, como no caminho antigo.
                if (queue.isNotEmpty()) return@onUi
                suppressQueueSave = true
                startPaused = true
                try {
                    start(songs, index)
                    val pos = savedPos.coerceAtLeast(0L)
                    if (pos > 0L) {
                        runCatching { seekTo(pos) }
                    }
                } finally {
                    suppressQueueSave = false
                }
                pauseWasDeliberate = true
            }
        }
    }

    /**
     * Reconstrói a fila salva a partir das chaves, cada tipo na sua biblioteca.
     *
     * Roda em background. Sem chave tipada, um `songsByIds` único traria a **música** de id
     * 42 no lugar do **vídeo** 42 (o MediaStore numera cada coleção por conta própria), e o
     * episódio de podcast (`e:`) — que mora no Room, não no MediaStore — simplesmente sumia
     * (ou, pior, um vídeo de mesmo número entrava no lugar). Por isso cada prefixo vai para
     * o resolvedor certo: `a:`/legado → MediaStore de música, `v:` → vídeo, `e:` → PodcastDb,
     * `r:`/`s:` → montado da URL (com o texto do `queue_extras`).
     */
    private fun resolveSavedQueue(
        keys: List<String>,
        extras: Map<String, Pair<String, String>>?,
    ): List<Song> {
        val songIds = keys.filter { it.startsWith("${QueueKey.AUDIO_PREFIX}:") }
            .mapNotNull { it.substringAfter(':').toLongOrNull() }
        val videoIds = keys.filter { it.startsWith("${QueueKey.VIDEO_PREFIX}:") }
            .mapNotNull { it.substringAfter(':').toLongOrNull() }
        val episodeIds = keys.filter { QueueKey.isEpisode(it) }
            .mapNotNull { it.substringAfter(':').toLongOrNull() }

        val songsById = HashMap<String, Song>(keys.size)
        if (songIds.isNotEmpty()) {
            Library.songsByIds(this, songIds).forEach { songsById[QueueKey.encode(it)!!] = it }
        }
        val videosById = HashMap<Long, Video>(videoIds.size)
        if (videoIds.isNotEmpty()) {
            VideoLibrary.all(this).forEach { v -> if (videoIds.contains(v.id)) videosById[v.id] = v }
        }
        val episodesById = HashMap<Long, Song>(episodeIds.size)
        if (episodeIds.isNotEmpty()) {
            val db = runCatching { PodcastDb.get(this) }.getOrNull()
            val feedTitles = HashMap<Long, String>()
            episodeIds.forEach { epId ->
                val ep = db?.let { runCatching { it.episode(epId) }.getOrNull() } ?: return@forEach
                val title = feedTitles.getOrPut(ep.podcastId) {
                    runCatching { db.feed(ep.podcastId)?.title }.getOrNull().orEmpty()
                }
                episodesById[epId] = runCatching { db.toSong(title, ep) }.getOrNull() ?: return@forEach
            }
        }

        return keys.mapNotNull { key ->
            when {
                QueueKey.isRadio(key) || QueueKey.isStream(key) -> songForRemoteKey(key, extras)
                QueueKey.isEpisode(key) ->
                    key.substringAfter(':').toLongOrNull()?.let { episodesById[it] }
                key.startsWith("${QueueKey.VIDEO_PREFIX}:") ->
                    key.substringAfter(':').toLongOrNull()?.let { videosById[it] }?.let { videoSong(it) }
                else -> songsById[key]
            }
        }
    }

    /**
     * F2b — o item de fila de um vídeo do MediaStore.
     *
     * É a **mesma** forma que a [PulsaLibraryTree.songFor] e a `VideoPlayerActivity` montam,
     * e isso é deliberado: é o que permite a fila misturada tratar vídeo e música com o
     * mesmo código, e o que faz um vídeo vindo do Android Auto ser idêntico a um tocado
     * dentro do app.
     */
    private fun videoSong(video: Video) = video.toSong(getString(R.string.tab_videos))

    /**
     * Grava a fila atual para o próximo processo. Chamado de [saveResumeState], que por
     * sua vez roda no tick de posição — assim a fila e a posição andam juntas.
     *
     * **F2b: a fila é salva com chave tipada, e vídeo agora entra.** Antes ela gravava só
     * `song.id` e apagava o estado inteiro se a fila tivesse um único vídeo — daí o "não é
     * retomável". Com o [QueueKey] o vídeo é salvo como `v:<id>` e volta pelo
     * `VideoLibrary`, então a fila misturada sobrevive à morte do processo.
     *
     * **Fila universal: rádio e stream agora entram também.** Eles não têm item no
     * MediaStore, mas a identidade deles é a URL — a chave `r:<url>`/`s:<url>` é o suficiente
     * para o restore remontar o `Song`. O que a chave não carrega (título, artista) vai no
     * `queue_extras` (ver [Settings.setQueueExtras]), um `JSONObject` de `chave -> {t,a}`.
     * O rádio continua com mecanismo próprio ([setRadioResume]) para voltar **tocando**;
     * a fila universal traz ele de volta pausado, igual ao resto.
     */
    private fun saveQueueState() {
        if (suppressQueueSave) return
        if (queue.isEmpty()) {
            Settings.clearQueueState(this)
            return
        }
        val keys = QueueKey.encodeAll(queue)
        if (keys.isEmpty()) {
            // Fila em que nenhum item tem chave. Deixar a fila antiga salva seria pior que
            // não ter nada: o próximo boot restauraria uma playlist que o usuário já trocou.
            Settings.clearQueueState(this)
            return
        }
        val currentKey = QueueKey.encode(queue.getOrNull(index) ?: return)
        if (currentKey == null) {
            Settings.clearQueueState(this)
            return
        }
        val savedIndex = keys.indexOfFirst { QueueKey.sameType(it, currentKey) }
        if (savedIndex < 0) {
            Settings.clearQueueState(this)
            return
        }
        val pos = runCatching { transport?.currentPosition ?: 0L }.getOrDefault(0L)
        Settings.setQueueState(this, keys, savedIndex, pos)
        // O `queue_extras` é a sombra da fila, então grava no mesmo tick — sem a chave dele
        // na frente, um boot novo restauraria um rádio com o URL no lugar do nome.
        Settings.setQueueExtras(this, buildQueueExtras(queue))
    }

    /**
     * Fila universal — o texto que o `queue_extras` guarda para rádio e stream.
     *
     * Rádio e stream reconstroem o `Song` da URL (a chave), mas o nome da estação e o gênero
     * ninguém adivinha de novo — e são o que a notificação e a fila mostram. O objeto é
     * indexado pela própria chave para o restore ler no mesmo passo em que monta a fila.
     */
    private fun buildQueueExtras(queue: List<Song>): String {
        val obj = org.json.JSONObject()
        for (song in queue) {
            val key = QueueKey.encode(song) ?: continue
            if (!QueueKey.isRadio(key) && !QueueKey.isStream(key)) continue
            obj.put(key, org.json.JSONObject().put("t", song.title).put("a", song.artist))
        }
        return obj.toString()
    }

    /** Fila universal — o inverso de [buildQueueExtras]: `chave -> (título, artista)`. */
    private fun parseQueueExtras(): Map<String, Pair<String, String>>? {
        val raw = Settings.queueExtras(this)
        if (raw.isBlank()) return null
        return runCatching {
            val map = HashMap<String, Pair<String, String>>()
            val obj = org.json.JSONObject(raw)
            val it = obj.keys()
            while (it.hasNext()) {
                val key = it.next()
                val meta = obj.optJSONObject(key) ?: continue
                map[key] = meta.optString("t") to meta.optString("a")
            }
            map
        }.getOrNull()
    }

    /**
     * Fila universal — o `Song` que o restore monta para rádio e stream.
     *
     * A forma é a mesmíssima de quem cria os dois originalmente ([stationSong] no rádio,
     * `stream:<url>` na tela de vídeo): mudar aqui e lá em paralelo quebraria silenciosamente
     * a correspondência — dois `path` diferentes, uma chave que não acha o outro.
     */
    private fun songForRemoteKey(key: String, extras: Map<String, Pair<String, String>>?): Song? {
        val url = key.substringAfter(':')
        if (url.isBlank()) return null
        val title = extras?.get(key)?.first?.takeIf { it.isNotBlank() } ?: url
        val artist = extras?.get(key)?.second.orEmpty()
        return if (QueueKey.isRadio(key)) {
            RemoteSongs.radio(url, title, artist, getString(R.string.radio))
        } else {
            RemoteSongs.stream(url, title, getString(R.string.tab_videos), artist)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> toggle()
            ACTION_NEXT -> next()
            ACTION_PREV -> prev()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        unregisterNoisyReceiver()
        unregisterAudioDeviceCallback()
        unregisterNetworkCallback()
        // Última chance de gravar a fila. numa instalação de versão nova o Android pode
        // matar o processo sem chamar isto, e aí quem salva é o tick de 5s — por isso o
        // start já grava na hora e isto aqui é só a rede de segurança.
        runCatching { saveQueueState() }
        stopEightD()
        cancelCrossfade()
        removeSleepFade()
        fadeInRunnable?.let { fadeHandler.removeCallbacks(it) }
        // Sem isto o despertador progressivo (volumeRampRunnable) e o tick de progresso
        // continuavam agendados e rodavam contra o player logo abaixo já em `release()`, e a
        // conexão com o serviço de TTS (bgVoice) ficava aberta para sempre.
        volumeRampRunnable?.let { fadeHandler.removeCallbacks(it) }
        volumeRampRunnable = null
        crossfadeStartRunnable?.let { fadeHandler.removeCallbacks(it) }
        crossfadeRunnable?.let { fadeHandler.removeCallbacks(it) }
        mainHandler.removeCallbacks(progressTick)
        runCatching { bgVoice?.shutdown() }
        bgVoice = null
        playerLink?.let { Playback.detach(it) }
        if (::session.isInitialized) session.release()
        castPlayer?.removeListener(castListener)
        CastBridge.stop()
        if (::sessionPlayer.isInitialized) sessionPlayer.releaseCast()
        castPlayer = null
        // Item 130 — os dois players (principal + reserva do crossfade) são liberados e
        // perdem o listener próprio. Guardar o par em `playerListeners` evita esquecer a
        // instância que só existe enquanto um crossfade aconteceu.
        playerListeners.entries.forEach { (p, l) -> runCatching { p.removeListener(l) } }
        playerListeners.clear()
        player?.let {
            AudioFx.release()
            MusicVisualizer.detach()
            it.release()
        }
        playerNext?.let { runCatching { it.stop() }; runCatching { it.release() } }
        playerNext = null
        player = null
        super.onDestroy()
    }

    fun refreshFx() {
        // Os parâmetros do 3D/surround são lidos a cada buffer pelo processador, então basta
        // reler os ajustes: não precisa recriar o player nem a sessão de áudio.
        SpatialAudio.sync(applicationContext)
        player?.let {
            if (it.audioSessionId > 0) {
                AudioFx.apply(applicationContext, it.audioSessionId, currentSongGenre(), isPodcastPlaying())
            }
        }
        // O visualizador também é lido por voz ("virgi, desliga o visualizador"), e o `attach`
        // sozinho só valeria na música seguinte.
        MusicVisualizer.sync(applicationContext, player?.audioSessionId ?: 0)
        // Item 130 (fase 2) — religa/desliga o detector de batida conforme o crossfade mudou.
        BpmTap.enabled = crossfadeMs() > 0
        updateEightD()
    }

    private fun applyDanceParams() {
        transport?.let { p ->
            runCatching {
                val song = currentSong
                p.setPlaybackParameters(
                    PlaybackParameters(
                        effectiveSpeed(),
                        // O pitch do modo dance só faz sentido em áudio de música: aplicar 1.06
                        // em vídeo não muda o tom de nada e só gasta CPU, e em fala (podcast)
                        // distorce a voz.
                        if (song?.isVideo == true || song?.isStream == true || song?.isPodcast == true) 1f
                        else Settings.dancePitch(this)
                    )
                )
            }
        }
    }

    /**
     * F2 — a velocidade que vai para o motor.
     *
     * O modo dance (1,12x) e a velocidade do usuário **multiplicam**, e não competem:
     * escolher 2x no vídeo tem que dar 2x mesmo com o dance ligado. Para áudio é só o
     * dance, porque a velocidade é controle de vídeo — aplicá-la em música deixaria
     * toda faixa em 1,5x sem o usuário ter pedido isso para a música.
     */
    private fun effectiveSpeed(): Float {
        val dance = Settings.danceSpeed(this)
        val song = currentSong ?: return dance
        val userSpeed = when {
            // Vídeo/stream, e também o episódio em vídeo (que abre a tela de vídeo e tem o
            // mesmo botão): quem decide é a tela que mostra o rótulo.
            isVideoOrStream(song) || song.isPodcastVideo -> Settings.videoSpeed(this)
            song.isPodcast -> Settings.podcastSpeed(this)
            else -> return dance
        }
        return (dance * userSpeed).coerceIn(0.25f, 4.0f)
    }

    /** F2 — muda a velocidade do vídeo e persiste para a próxima faixa. */
    fun setVideoSpeed(value: Float) {
        val v = value.coerceIn(0.5f, 2.0f)
        Settings.setVideoSpeed(this, v)
        applyDanceParams()
        Playback.notifySpeedChanged(effectiveSpeed())
    }

    /** F5 — muda a velocidade de episódio e persiste para a próxima faixa. */
    fun setPodcastSpeed(value: Float) {
        val v = value.coerceIn(0.5f, 2.0f)
        Settings.setPodcastSpeed(this, v)
        applyDanceParams()
        Playback.notifySpeedChanged(effectiveSpeed())
    }

    fun applyDanceParamsForRefresh() {
        val playing = isPlaying
        transport?.pause()
        applyDanceParams()
        if (playing) transport?.play()
    }

    private fun updateEightD() {
        mainHandler.removeCallbacks(panRunnable)
        if (!Settings.audio8d(this) || !isPlaying) return
        runCatching { player?.setVolume(1f) }
        panAngle = 0.0
        mainHandler.post(panRunnable)
    }

    private fun startEightD() {
        if (::sessionPlayer.isInitialized && sessionPlayer.isCasting) return
        if (!Settings.audio8d(this)) return
        panAngle = 0.0
        mainHandler.removeCallbacks(panRunnable)
        mainHandler.post(panRunnable)
    }

    private fun stopEightD() {
        mainHandler.removeCallbacks(panRunnable)
        runCatching { player?.setVolume(1f) }
    }

    fun setShuffle(value: Boolean) {
        shuffle = value
    }

    fun setRepeatAll(value: Boolean) {
        repeatAll = value
        if (value) repeatOne = false
    }

    fun setRepeatOne(value: Boolean) {
        repeatOne = value
        if (value) repeatAll = false
    }

    /** O mix dormir está ligado? O avatar usa isso para o estado `.sleep`. */
    val isSleepMix: Boolean get() = sleepMix

    /** Liga/desliga o modo dormir (mix CALM): ao fechar o set, fade e pausa no lugar de repetir. */
    fun setSleepMix(on: Boolean) {
        if (sleepMix == on) return
        sleepMix = on
        if (!on) {
            removeSleepFade()
            runCatching { player?.setVolume(1f) }
        }
    }

    /** Marca o ponto A (início do loop) na posição atual da faixa. */
    fun setMarkerA() {
        val pos = currentPosMs()
        if (pos <= 0L) return
        abA = pos
        abB = -1L
    }

    /** Marca o ponto B (fim do loop) na posição atual, logo após o A. */
    fun setMarkerB() {
        if (abA < 0L) return
        val pos = currentPosMs()
        if (pos > abA) abB = pos.coerceAtMost(durationMs())
    }

    fun clearAbLoop() {
        abA = -1L
        abB = -1L
    }

    private fun resetAbLoop() {
        abA = -1L
        abB = -1L
    }

    private fun currentPosMs(): Long = transport?.currentPosition ?: 0L

    private fun durationMs(): Long = transport?.duration?.let { if (it > 0L) it else 0L } ?: 0L

    private fun removeSleepFade() {
        sleepFadeRunnable?.let { sleepHandler.removeCallbacks(it) }
        sleepFadeRunnable = null
    }

    /** Diminui o volume lentamente e pausa quando o mix dormir completa o set. */
    private fun startSleepFade() {
        removeSleepFade()
        val p = player ?: return
        if (p !== player) return
        val stepMs = 900L
        var step = 0
        val r = object : Runnable {
            override fun run() {
                step++
                val volume = 1f - step.toFloat() / FADE_STEPS
                runCatching { p.setVolume(volume.coerceAtLeast(0f)) }
                if (step >= FADE_STEPS) {
                    sleepFadeRunnable = null
                    if (p !== player) return
                    sleepMix = false
                    pause()
                    runCatching { p.setVolume(1f) }
                } else {
                    sleepHandler.postDelayed(this, stepMs)
                }
            }
        }
        sleepFadeRunnable = r
        sleepHandler.post(r)
    }

    fun cycleRepeat() {
        when {
            repeatOne -> repeatOne = false
            repeatAll -> {
                repeatOne = true
                repeatAll = false
            }
            else -> repeatAll = true
        }
    }

    fun start(songs: List<Song>, startIndex: Int) {
        if (songs.isEmpty()) return
        val current = songs.getOrNull(startIndex)
        val allowed = KidsFilter.filter(songs, Settings.kidsMode(this))
        if (allowed.isEmpty()) {
            stop()
            return
        }
        val idx = current?.let { cur ->
            allowed.indexOfFirst { it.id == cur.id && it.path == cur.path }
        }?.takeIf { it >= 0 } ?: startIndex.coerceIn(0, allowed.lastIndex)
        // Uma fila nova não herda um ramp de alarme pendente (o alarme chama `rampVolumeUp`
        // logo depois, e aí sim ele vale).
        pendingAlarmRampMs = 0
        queue = allowed.toList()
        index = idx.coerceIn(0, queue.size - 1)
        prepareCurrent()
        // Grava a fila nova na hora. Sem isso, uma instalação de versão nova nos primeiros
        // segundos depois de dar play perderia a fila: o tick que grava a posição só roda a
        // cada 5s de reprodução. No restore isso é suprimido (ver suppressQueueSave) para
        // não sobrescrever a posição salva com 0 logo antes de aplicá-la.
        saveQueueState()
    }

    fun applyKidsFilter(): Int {
        if (!Settings.kidsMode(this) || queue.isEmpty()) return -1
        val current = currentSong
        val kept = KidsFilter.filter(queue, true)
        if (kept.isEmpty()) {
            stop()
            return 0
        }
        val idx = current?.let { cur ->
            kept.indexOfFirst { it.id == cur.id && it.path == cur.path }
        }?.takeIf { it >= 0 } ?: 0
        queue = kept
        index = idx.coerceIn(0, kept.lastIndex)
        prepareCurrent()
        return queue.size
    }

    /**
     * Item 170 — despertador progressivo. Sobe o volume do player aos poucos (ex.: 45s) para
     * o alarme não estourar de uma vez. Chamado logo depois de [start]; se o player ainda não
     * está pronto, a duração fica pendente e o ramp começa no `onPlayerReady` — senão o fade
     * do crossfade sobrescreveria o começo do ramp.
     */
    fun rampVolumeUp(ms: Int) {
        val p = player
        if (p != null && !awaitingReady) {
            startVolumeRamp(p, ms)
        } else {
            pendingAlarmRampMs = ms
        }
    }

    private fun startVolumeRamp(p: ExoPlayer, ms: Int) {
        fadeInRunnable?.let { fadeHandler.removeCallbacks(it) }
        fadeInRunnable = null
        volumeRampRunnable?.let { fadeHandler.removeCallbacks(it) }
        val total = ms.coerceIn(2000, 5 * 60 * 1000)
        val steps = (total / 1000).coerceAtLeast(2)
        val stepMs = (total / steps).toLong()
        var step = 0
        runCatching { p.setVolume(0f) }
        val r = object : Runnable {
            override fun run() {
                step++
                val volume = (step.toFloat() / steps).coerceIn(0f, 1f)
                runCatching { p.setVolume(volume) }
                if (step < steps) fadeHandler.postDelayed(this, stepMs) else volumeRampRunnable = null
            }
        }
        volumeRampRunnable = r
        fadeHandler.post(r)
    }

    /**
     * F2b — junta itens ao **fim** da fila atual, sem trocar o que está tocando.
     *
     * A fila unificada só funciona se der para acrescentar um vídeo à fila da música sem
     * perder a música: [start] substitui tudo e recomeça do zero, que é o que a tela de
     * vídeo fazia. Aqui o que está tocando continua tocando e na mesma posição — o motor
     * só recebe os itens novos no fim da timeline.
     *
     * Devolve quantos entraram, para o chamador avisar quando não entrou nada (item já
     * presente) sem precisar comparar listas.
     */
    fun enqueue(songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        val allowed = KidsFilter.filter(songs, Settings.kidsMode(this))
        if (allowed.isEmpty()) return 0
        val p = transport ?: return 0
        val fresh = QueueKey.filterNew(queue, allowed)
        if (fresh.isEmpty()) return 0
        queue = queue + fresh
        runCatching {
            p.addMediaItems(fresh.map { mediaItemFor(it) })
        }.onFailure {
            // O motor recusou os itens: desfaz a fila para ela não descrever o que o
            // player não tem. Um índice além do fim faria `currentSong` estourar.
            queue = queue.take(queue.size - fresh.size)
            return 0
        }
        // Só grava com o que o player aceitou. `saveQueueState` também é o que faz a
        // posição do item atual não se perder: ela vem do tick, e o tick roda de 5 em 5s.
        saveQueueState()
        return fresh.size
    }

    /**
     * Coloca itens logo após a faixa atual, sem trocar o que está tocando.
     *
     * Igual ao [enqueue], mas o destino é "a seguir": a música atual continua e os itens
     * novos entram imediatamente depois dela, na ordem recebida. Itens já presentes na fila
     * não são duplicados. Se não houver fila ativa, cria uma fila nova tocando o primeiro.
     */
    fun playNext(songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        val allowed = KidsFilter.filter(songs, Settings.kidsMode(this))
        if (allowed.isEmpty()) return 0
        val p = transport
        if (p == null || queue.isEmpty()) {
            start(allowed, 0)
            return allowed.size
        }
        val fresh = QueueKey.filterNew(queue, allowed)
        if (fresh.isEmpty()) return 0
        val insertAt = (index.coerceIn(0, queue.size - 1) + 1).coerceAtMost(queue.size)
        val original = queue
        val mutable = original.toMutableList()
        mutable.addAll(insertAt, fresh)
        queue = mutable
        val ok = runCatching {
            p.addMediaItems(insertAt, fresh.map { mediaItemFor(it) })
            true
        }.getOrDefault(false)
        if (!ok) {
            queue = original
            return 0
        }
        saveQueueState()
        return fresh.size
    }

    /**
     *
     * Fila universal — reordenação por voz ("virgi, joga o vídeo pro fim").
     *
     * Move para o **fim** o item pedido: o atual quando a frase não cita tipo, ou o item do
     * tipo citado mais próximo — começando pelo que está tocando e depois pela **frente** da
     * fila. O caso comum da fila mista é a música tocando com um vídeo na sequência: é esse
     * vídeo que o usuário quer empurrar; o fundo da fila só entra quando não há nada adiante.
     *
     * O tipo é o do [com.pulsa.player.dj.Kinds] — `video`, `podcast`, `radio`, `stream` ou
     * `null` (qualquer item). Os tipos são os mesmos que o histórico por tipo usa, então a
     * mesma palavra vale nas duas coisas: "joga a rádio pro fim" e "o que já tocou de rádio"
     * falam do mesmo tipo.
     *
     * Devolve o `Song` movido (para a Virgin nomear a resposta) ou `null` quando não há nada
     * para mover (fila com menos de 2 itens, item já no fim, ou nenhum do tipo citado).
     *
     * O player recebe `moveMediaItem` nos dois casos — inclusive quando o item movido é o
     * **atual**, que continua tocando (sem recomeçar do zero). O índice atual é corrigido
     * quando o item movido estava **antes** do atual (ele desce uma casa).
     *
     * O player nunca recebe `setShuffleModeEnabled` (shuffle é gerido por aqui, ver
     * [setShuffle]), então a timeline do
     * ExoPlayer reflete a ordem de `queue` 1:1 e os índices de `moveMediaItem` batem com a
     * nossa lista.
     */
    fun moveToEnd(kind: String?): Song? {
        val p = transport ?: return null
        val size = queue.size
        if (size < 2) return null
        val curIdx = index.coerceIn(0, size - 1)
        // O tipo citado na voz. "vídeo" é o mais largo de propósito: o stream também é um
        // vídeo para quem pergunta ("joga o vídeo pro fim" move o PeerTube que está na
        // fila), e "stream" é o preciso, para quando a pessoa sabe que é stream.
        val matches: (Song) -> Boolean = when (kind) {
            Kinds.VIDEO -> { s -> s.needsVideoScreen }
            Kinds.PODCAST -> { s -> s.isPodcast }
            Kinds.RADIO -> { s -> s.isRadio }
            Kinds.STREAM -> { s -> s.isStream }
            else -> { _ -> true }
        }
        val from = if (matches(queue[curIdx])) curIdx else {
            val ahead = (curIdx + 1 until size).firstOrNull { matches(queue[it]) }
            ahead ?: (0 until curIdx).firstOrNull { matches(queue[it]) }
        }
        if (from == null || from == size - 1) return null
        val to = size - 1
        val original = queue
        val moved = queue[from]
        queue = original.toMutableList().apply { add(removeAt(from)) }
        // Mesma decisão do [moveQueueItem]: mover o item **atual** também passa pelo
        // `moveMediaItem`, que preserva a reprodução — o `prepareCurrent` reiniciava a
        // faixa do zero e, pior, deixava tocando o item seguinte (o índice apontava para
        // a casa do item que tinha deslizado).
        val ok = runCatching {
            p.moveMediaItem(from, to)
            true
        }.getOrDefault(false)
        if (!ok) {
            queue = original
            return null
        }
        index = when {
            from == curIdx -> to
            from < curIdx -> curIdx - 1
            else -> curIdx
        }
        Playback.notifySong(currentSong, index)
        saveQueueState()
        return moved
    }

    /**
     * Fila universal — reordena um item para uma posição (arrastar para reordenar na tela
     * de reprodução). É o `moveToEnd` genérico: em vez do fim fixo, aceita qualquer destino.
     *
     * Usa `moveMediaItem` do player para os dois casos — inclusive o item **atual**, que o
     * Media3 mantém tocando sem reiniciar. O índice atual é corrigido quando o movimento
     * cruza por ele.
     *
     * Devolve `true` quando a fila mudou.
     */
    fun moveQueueItem(from: Int, to: Int): Boolean {
        val p = transport ?: return false
        val size = queue.size
        if (size < 2) return false
        val f = from.coerceIn(0, size - 1)
        val t = to.coerceIn(0, size - 1)
        if (f == t) return true
        val curIdx = index.coerceIn(0, size - 1)
        val original = queue
        val mutable = original.toMutableList()
        val moved = mutable.removeAt(f)
        mutable.add(t, moved)
        queue = mutable
        // Mover o item **atual** também passa pelo `moveMediaItem`: o Media3 preserva a faixa
        // que está tocando (não reinicia nem interrompe) e só o índice muda. Antes esse caso
        // chamava `prepareCurrent()`, que zera a posição e remonta a fila — arrastar a música
        // no ar a reiniciava do começo, perdendo o ponto de reprodução.
        val ok = runCatching {
            p.moveMediaItem(f, t)
            true
        }.getOrDefault(false)
        if (!ok) {
            queue = original
            return false
        }
        index = when {
            f == curIdx -> t
            f < curIdx && t >= curIdx -> curIdx - 1
            f > curIdx && t <= curIdx -> curIdx + 1
            else -> curIdx
        }
        Playback.notifySong(currentSong, index)
        saveQueueState()
        return true
    }

    /**
     * Fila universal — remove um item por swipe na folha da fila.
     *
     * A faixa atual nunca sai: remover o item corrente faria o ExoPlayer avançar e interromperia
     * a reprodução por um gesto que era só de limpeza da fila. Para os outros itens usamos
     * `removeMediaItem` do Media3, que preserva a posição corrente — o mesmo caminho de
     * `moveQueueItem`, sem `prepareCurrent()` (que zeraria o ponto da música).
     */
    fun removeQueueItem(at: Int): Boolean {
        val p = transport ?: return false
        val size = queue.size
        if (size < 2) return false
        val curIdx = index.coerceIn(0, size - 1)
        if (at !in 0 until size || at == curIdx) return false
        val original = queue
        val mutable = original.toMutableList()
        mutable.removeAt(at)
        queue = mutable
        val ok = runCatching {
            p.removeMediaItem(at)
            true
        }.getOrDefault(false)
        if (!ok) {
            queue = original
            return false
        }
        if (at < curIdx) index = curIdx - 1
        Playback.notifySong(currentSong, index)
        saveQueueState()
        return true
    }

    /**
     * Fila universal — pula para um item da fila pelo índice (toque na lista da fila).
     *
     * Usa `seekTo(índice)` e deixa o [adoptPlayerIndex] reconciliar `queue`/`index` — é o
     * mesmo caminho de um "tocar isto" vindo do Android Auto/fone, então não há segunda
     * lógica de troca de faixa para manter. Dá play para o toque na fila valer com o motor
     * pausado, como um clique em qualquer lista de músicas.
     */
    fun jumpTo(target: Int): Boolean {
        val p = transport ?: return false
        if (queue.isEmpty()) return false
        val t = target.coerceIn(0, queue.size - 1)
        val ok = runCatching {
            p.seekTo(t, 0L)
            play()
            true
        }.getOrDefault(false)
        return ok
    }

    /**


     * Reaplica o título/artist/album que o usuário editou, vinda do [PlaylistDb].
     *
     * Só para **áudio**: os overrides são guardados por `songId` e não sabem de que tipo é
     * o item, então um vídeo com id 42 receberia o título que o usuário deu à **música** 42.
     * A mesma colisão do [currentSongGenre], agora do lado do texto.
     */
    fun refreshCurrentMeta() {
        val song = currentSong ?: return
        if (song.isVideo || song.isStream || song.isRadio) return
        val id = song.id
        // O caller (MusicEditor) roda numa thread de rede; aqui lemos o override no Room em
        // background e só aplicamos na main — mutar `queue` e mexer no player/notificação de
        // fora da main causava "wrong thread" no ExoPlayer e corrida com `enqueue`/`next`
        // (que escrevem `queue` na main) revertendo a fila.
        Pool.post {
            val meta = runCatching { PlaylistDb.get(this).songMeta(id) }.getOrNull() ?: return@post
            mainHandler.post { applyCurrentMeta(id, meta) }
        }
    }

    /** Aplica o override de metadados na faixa atual. Roda na main. */
    private fun applyCurrentMeta(songId: Long, meta: SongMeta) {
        val song = currentSong ?: return
        if (song.id != songId) return
        if (meta.title.isBlank()) return
        val i = index.coerceAtLeast(0)
        if (i >= queue.size) return
        val updated = song.copy(
            title = meta.title,
            artist = if (meta.artist.isBlank()) song.artist else meta.artist,
            album = if (meta.album.isBlank()) song.album else meta.album
        )
        val q = queue.toMutableList()
        q[i] = updated
        queue = q
        publishMetadata(updated)
        refreshNotification()
        Playback.notifySong(updated, i)
    }

    fun toggle() {
        if (isPlaying) pause() else play()
    }

    fun play() {
        val p = transport ?: return
        // Ao voltar a tocar, o `saveResumeState` precisa valer de novo (grava a posição para o
        // resume). A pausa anterior já cumpriu o seu papel de não deixar o rádio voltar sozinho.
        pauseWasDeliberate = false
        if (!p.isPlaying) p.play()
        requestAudioFocus()
        startEightD()
        scheduleTick()
        publishState()
        applyDanceParams()
    }

    fun pause() {
        val p = transport ?: return
        if (p.isPlaying) p.pause()
        saveResumeState()
        // Pausa deliberada (botão/fone/desconexão/erro fatal): não voltar com o rádio sozinho
        // se o processo renascer. O saveResumeState acima recém-gravou o rádio; limpo depois.
        // A flag também avisa o syncExternalPlaybackState para não regravar (ver o campo).
        pauseWasDeliberate = true
        Settings.clearRadioResume(this)
        if (!pauseOnFocusLoss) abandonAudioFocus()
        stopEightD()
        mainHandler.removeCallbacks(progressTick)
        publishState()
    }

    /**
     * E5 — interrompe a fila e zera o motor. É a "parada" que a fachada não tinha: sair da
     * tela de vídeo sem música anterior não pode deixar o último vídeo encalhado na fila
     * (a música que "invade" o nada). Não para o serviço: ele continua de pé ocioso.
     * Mantém o `resume` de música intacto — vídeo nunca chega a gravá-lo.
     */
    fun stop() {
        cancelCrossfade()
        removeSleepFade()
        val p = transport ?: return
        runCatching { p.stop() }
        runCatching { p.clearMediaItems() }
        runCatching { p.setPlayWhenReady(false) }
        // Com Cast no ar o `transport` é o receptor; o ExoPlayer local guarda uma cópia da
        // fila e precisa ser zerado também, senão ela reaparece ao desconectar.
        runCatching { player?.clearMediaItems() }
        queue = emptyList()
        index = -1
        positionMs = 0L
        consecutiveErrors = 0
        // Sem isto, parar e tocar a mesma música logo em seguida não contava nada: o
        // guarda de `notePlay` ainda lembrava do `id` anterior.
        learnedId = -1L
        Settings.clearRadioResume(this)
        // Parada deliberada: não faz sentido a fila salva reaparecer no próximo boot.
        Settings.clearQueueState(this)
        stopEightD()
        mainHandler.removeCallbacks(progressTick)
        Playback.notifySong(null, -1)
        Playback.notifyPlayState(false)
        refreshNotification()
    }

    fun seekTo(ms: Long) {
        try {
            transport?.seekTo(ms)
            emitProgress()
        } catch (e: Exception) {
            CrashLogger.writeLog(applicationContext, "PLAYBACK: seek falhou (id=${currentSong?.id}) -> $e")
        }
    }

    fun next() = advanceIndex(1)

    fun prev() {
        val p = transport
        val pos = p?.currentPosition ?: 0
        if (pos > 3000) {
            p?.seekTo(0)
            emitProgress()
            return
        }
        advanceIndex(-1)
    }

    private fun advanceIndex(delta: Int) {
        if (queue.isEmpty()) return
        // Rádio: a fila chega com UMA estação só (o RadioActivity chama
        // `start(listOf(songFor(station)))`), então `(0 + 1) % 1` devolvia a mesma estação e o
        // botão de avançar parecia morto. Aqui a fila é remontada com todas as estações do
        // usuário, na ordem da tela do rádio, e a que está tocando vira o ponto de partida —
        // aí o mesmo `((index + delta) % size)` da música passa a girar de verdade.
        //
        // Só quando a fila é **inteira** de rádio: numa fila misturada (música com uma rádio
        // no fim, que a "Adicionar à fila" da tela do rádio agora permite), o botão tem que
        // andar no que a pessoa montou — trocar a fila inteira pela lista de estações
        // perderia as músicas que estavam depois.
        if (currentSong?.isRadio == true && RemoteSongs.isRadioOnly(queue)) {
            advanceRadioStation(delta)
            return
        }
        index = if (shuffle && queue.size > 1) {
            var nextIndex = index
            while (nextIndex == index) nextIndex = Random.nextInt(queue.size)
            nextIndex
        } else {
            val size = queue.size
            (((index + delta) % size) + size) % size
        }
        prepareCurrent()
    }

    /**
     * Gira as estações do rádio. A ordem é a mesma da tela do rádio: as padrão primeiro, depois
     * as que o usuário salvou. A estação no ar vira a posição 0 da fila, então `delta` escolhe a
     * vizinha e a última faz volta na primeira.
     */
    private fun advanceRadioStation(delta: Int) {
        val current = currentSong ?: return
        val currentUrl = current.radioUrl ?: return
        // `all` e nao `list`: sem as padrão o botão não giraria quando o que está tocando é
        // uma das 19 que já vêm no app (elas vivem em RadioStations.defaults, com URL, mas não
        // estão salvas nas preferences).
        val stations = RadioStations.all(this)
        if (stations.size < 2) return
        // Compara pela URL normalizada, não byte a byte: `all()` agrupa por ela e devolve a
        // estação que o usuário salvou, que pode diferir em esquema/query da que está
        // tocando. Comparação exata fazia o botão de avançar não achar a estação atual.
        val currentKey = RadioStations.normUrl(currentUrl)
        val startIndex = stations.indexOfFirst { RadioStations.normUrl(it.url) == currentKey }
        // Estação que não está na lista do usuário (padrão) ou lista vazia: sem base para girar.
        if (startIndex < 0) return
        val size = stations.size
        val nextIndex = (((startIndex + delta) % size) + size) % size
        val target = stations[nextIndex]
        // A fila vai com TODAS as estações a partir da atual, para o next/prev continuarem
        // funcionando depois (avançar duas vezes tem que andar duas estações, não voltar).
        val ordered = (stations.drop(nextIndex) + stations.take(nextIndex))
            .map { stationSong(it) }
        start(ordered, 0)
    }

    private fun stationSong(station: com.pulsa.player.core.UserStation) = RemoteSongs.radio(
        station.url,
        station.name,
        station.genre,
        getString(R.string.radio)
    )

    private fun prepareCurrent() {
        val song = currentSong ?: return
        cancelCrossfade()
        positionMs = 0L
        radioNowPlaying = null
        Playback.notifyRadioMeta(null)
        resetAbLoop()
        try {
            if (song.path.isBlank()) throw IllegalStateException("sem arquivo")
            val p = transport ?: return
            awaitingReady = true
            p.setPlayWhenReady(false)
            p.setMediaItems(
                queue.map { mediaItemFor(it) },
                index.coerceIn(0, queue.lastIndex),
                0L
            )
            p.prepare()
            // F2: a velocidade é do **item**, não do player. `setMediaItems` recria a
            // timeline, então sem isto um vídeo que chegava pela fila da música entrava
            // em 1x mesmo com 1,5x escolhido — e `onPlayerReady` (que chama
            // `applyDanceParams`) só roda depois do `prepare` começar, tarde demais para
            // a primeira troca de faixa.
            applyDanceParams()
            Playback.notifySpeedChanged(effectiveSpeed())
            if (isScrobbleable(song)) LastFm.nowPlaying(applicationContext, song, song.durationMs)
            notePlay(song)

            syncSilenceSkip()
            maybeQueueNextEpisode(song)


            Playback.notifySong(song, index)
            loadLargeIcon(song)
            loadLyrics(song)
            announceInBackground(song)
        } catch (e: Exception) {
            logRadioError(e)
            onTrackError()
        }
    }

    /**
     * Identidade do item na fila. Reusa o formato de [PulsaLibraryTree.mediaIdFor] para os
     * itens que a árvore conhece; stream não está lá, então ganha um prefixo próprio.
     */
    private fun queueMediaId(song: Song): String = when {
        song.isStream -> "stream:${song.streamUrl}"
        else -> libraryTree.mediaIdFor(song) ?: "musica:${song.id}"
    }

    private fun mediaItemFor(song: Song): MediaItem {
        val streamUrl = song.streamUrl
        val radioUrl = song.radioUrl
        val remoteUrl = streamUrl ?: radioUrl
        val podcastUrl = podcastUrlOf(song)
        val uri = song.videoId?.let { VideoLibrary.contentUri(it) }
            ?: radioUrl?.let(Uri::parse)
            ?: podcastUrl?.let { Uri.parse(it) }
            ?: streamUrl?.let(Uri::parse)
            // Download por URL concluído: o `Song` guarda o `content://` do MediaStore no
            // `path` (não é stream nem podcast), e `Uri.fromFile` trataria isso como um
            // arquivo chamado "content:/..." — que não existe.
            ?: song.path.takeIf { it.startsWith("content://") }?.let(Uri::parse)
            ?: Uri.fromFile(File(song.path))
        return MediaItem.Builder()
            .setUri(uri)
            // O Cast reencontra o Song pelo mediaId, não pela URI (que muda de local para
            // HTTP na conexão). O formato é o mesmo da árvore de biblioteca (`musica:`,
            // `video:`, `radio:`, `e:`) para o Auto/Wear continuarem resolvendo os itens.
            .setMediaId(queueMediaId(song))
            // F2: HLS/DASH na URL sem extensão (o Media3 1.3.1 só infere pela extensão, ver
            // StreamKind) e nenhum mime type para arquivo local — aí o Media3 infere como
            // sempre. `setMimeType(null)` é o mesmo que não chamar. Vale para rádio também:
            // emissoras como `.../stream?type=hls` não têm extensão e caíam no progressivo.
            .setMimeType(remoteUrl?.let { StreamKind.mimeTypeOf(it) })
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .build()
            )
            .build()
    }

    /**
 * F3 — o endereço real de um episódio de podcast.
     *
     * `mediaItemFor` roda no callback do ExoPlayer, na main thread, e o `PodcastDb` é Room: uma
     * query aqui lançaria `IllegalStateException` no exato instante de dar play. Por isso o
     * endereço vem do [PodcastCache], que o `PodcastDb` preenche no mesmo acesso que já leu os
     * episódios, num `Pool.post`.
     *
     * `null` quando o episódio não está no cache: o `Uri.fromFile` abaixo receberia a string
     * `"podcast:123"` e o player daria `onTrackError` — erro visível, que é melhor do que um
     * `ContentResolver` abrindo caminho nenhum em silêncio.
     */
    private fun podcastUrlOf(song: Song): String? {
        if (!song.isPodcast) return null
        val episodeId = song.podcastId ?: return null
        return PodcastCache.audioUrl(episodeId)
    }

    /** Religou os efeitos na sessão de áudio do ExoPlayer (estável por instância). */
    private fun attachEffects() {
        // Item 130 (fase 2) — o "ouvido" do crossfade por batida só precisa estar de pé quando
        // há crossfade ligado; sem ele, nem acumula envelope (economiza CPU no caso comum).
        BpmTap.enabled = crossfadeMs() > 0
        val p = player ?: return
        val sessionId = p.audioSessionId
        if (sessionId <= 0) return
        AudioFx.apply(applicationContext, sessionId, currentSongGenre(), isPodcastPlaying())
        // `sync` e não `attach`: um novo `attach` ignoraria a preferência e religaria a
        // captura que o usuário mandou desligar.
        MusicVisualizer.sync(applicationContext, sessionId)
    }

    /**
     * Cria um ExoPlayer com a mesma configuração (datasource, atributos, factory de
     * renderização com os processadores de áudio). Existe como função porque o crossfade
     * duplo (item 130) precisa de uma **segunda** instância idêntica à principal.
     */
    private class ClipTapDataSource(private val base: HttpDataSource) : DataSource by base {
        private var uri = ""

        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri.toString()
            return base.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val n = base.read(buffer, offset, length)
            if (n > 0 && uri.isNotEmpty()) RadioClipRecorder.feed(uri, buffer, offset, n)
            return n
        }
    }

    private fun buildPlayer(): ExoPlayer {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setConnectTimeoutMs(10000)
            .setReadTimeoutMs(10000)
            .setAllowCrossProtocolRedirects(true)
        val tapping = DataSource.Factory { ClipTapDataSource(http.createDataSource()) }
        val p = ExoPlayer.Builder(this, SpatialRenderersFactory(this))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.CONTENT_TYPE_MUSIC)
                    .build(),
                false
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(DefaultDataSource.Factory(this, tapping))
                    .setSubtitleParserFactory(DefaultSubtitleParserFactory())
            )
            .build()
        val l = listenerFor(p)
        playerListeners[p] = l
        p.addListener(l)
        return p
    }

    /**
     * Item 130 — crossfade duplo (dois players). Cada instância ganha um listener próprio, e
     * o listener ignora os eventos quando o player que os emitiu **não** é o ativo. Isso é o
     * que torna o swap seguro: o player que sai continua com o listener anexado, mas calado,
     * e o que entra passa a comandar quando vira `player`.
     */
    private fun listenerFor(p: ExoPlayer): Player.Listener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (p !== player) return
            attachEffects()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (p !== player) return
            if (::sessionPlayer.isInitialized && sessionPlayer.isCasting) return
            when (playbackState) {
                Player.STATE_READY -> onPlayerReady()
                Player.STATE_ENDED -> onTrackEnded()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (p !== player) return
            if (::sessionPlayer.isInitialized && sessionPlayer.isCasting) return
            // E3b: comandos vindos de fora (SystemUI, fone, MediaController) tocam o player
            // direto pela sessão — aqui o serviço sincroniza o que a reprodução precisa fazer
            // por conta própria. Os chamadores internos passam por play()/pause(), e o set é
            // idempotente, então o dobro de execução não muda nada.
            syncExternalPlaybackState(isPlaying)
            if (isPlaying) {
                RadioClipRecorder.setActive(currentSong?.radioUrl ?: currentSong?.streamUrl)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (p !== player) return
            if (::sessionPlayer.isInitialized && sessionPlayer.isCasting) return
            // Repetição é tratada aqui dentro (`onTrackEnded` → `player.seekTo(0)`), e o
            // player nunca recebe `setRepeatMode`, então REPEAT não muda de faixa.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
            adoptPlayerIndex()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (p !== player) return
            if (::sessionPlayer.isInitialized && sessionPlayer.isCasting) return
            if (currentSong?.isRadio == true) {
                logRadioError(error)
            } else {
                CrashLogger.writeLog(applicationContext, "PLAYBACK: erro em item local -> $error")
            }
            onTrackError()
        }

        override fun onMetadata(metadata: Metadata) {
            if (p !== player) return
            if (::sessionPlayer.isInitialized && sessionPlayer.isCasting) return
            IcyMetadata.title(metadata)?.let { onRadioTitle(it) }
        }
    }

    /**
     * O player andou para outro item sem passar pelo nosso [advanceIndex].
     *
     * "Tocar isto" chega de fora como `COMMAND_SEEK_TO_MEDIA_ITEM` — Android Auto, Wear,
     * Assistant, controle do Bluetooth — e o padrão do Media3 executa `player.seekTo(i)`
     * direto. O áudio sai da faixa A, mas `queue`/`index` continuam na A, e como
     * `currentSong` **é** `queue[index]` (ver [currentSong]), a mini player, a tela Now
     * Playing e o destaque da biblioteca passavam a descrever a música anterior enquanto
     * outra tocava. Pior: o desalinhamento não se desfaz sozinho, então só voltava a ficar
     * certo quando o app refazia a fila por outro caminho — era o "tá tocando outra mas o
     * mini player mostra a mesma", do AUTO e do fone.
     *
     * A reconciliação mora no evento do player, e não no comando, porque o mesmo
     * desalinhamento vem de qualquer transição que o player faça por conta própria. O
     * `if (at == index) return` é o que impede o laço: `start()`/`prepareCurrent()` já
     * publicam a faixa nova antes de o evento chegar, e nesse caso os dois já são iguais.
     */
    /**
     * F2 — registra o toque no log de aprendizado.
     *
     * Isto morava dentro do `if (djActive)` da cabine do DJ, e por isso as "Tendências
     * Locais" só-enchiam para quem usava a cabine: quem ouve música direto — tocando da
     * lista, pela mini player, pelo botão de próximo — nunca chegava ao `play_log`, e a
     * tela ficava vazia para sempre com o "toque mais músicas" mesmo depois de horas de
     * música. O registro é do motor, não da tela que deu o comando.
     *
     * Só entra áudio de biblioteca. Vídeo, stream e rádio dividem a fila (F2b) e não são a
     * música da pessoa; pior, o `id` deles pode bater com o de um áudio — o MediaStore
     * numera as coleções por conta própria — e a tendência passaria a contar um toque na
     * música errada.
     */
    private fun notePlay(song: Song?) {
        val s = song ?: return

        if (s.path.isBlank()) return
        val app = applicationContext
        // Música (song_id positivo da biblioteca): aprendizado normal, que também alimenta o
        // histórico da música pela linha sem `kind` (o DEFAULT é 'music').
        if (!s.isVideo && !s.isStream && !s.isRadio && !s.isPodcast) {
            val id = s.id
            if (id < 0L || id == learnedId) return
            learnedId = id
            // Gravação de banco fora da main: `prepareCurrent` roda no meio da troca de faixa.
            Pool.post { DjLearn.recordPlay(app, id) }
            return
        }
        // Vídeo/podcast/rádio/stream: só o histórico por tipo, com a chave negativa própria —
        // nunca pelo `recordPlay`, que mexeria no `dj_stats` de música com um id que não é dela.
        val key = DjLearn.typedKey(s) ?: return
        if (key == learnedId) return
        learnedId = key
        Pool.post { DjLearn.recordTyped(app, s) }
    }

    /** Último `id` já registrado no aprendizado; evita contar o mesmo toque duas vezes. */
    private var learnedId = -1L


    /**
     * Maratona de podcast: quando um episódio começa, o próximo não ouvido do mesmo feed
     * entra na fila em background — a troca vem sem buffer e o usuário não precisa voltar
     * na tela pra dar play no seguinte. Idempotente: se o próximo já está na fila (entrou
     * por refresh ou clique manual), não duplica.
     */
    private var bingeQueuedKey: String? = null

    private fun maybeQueueNextEpisode(song: Song) {
        if (!song.isPodcast) return
        val epId = song.podcastId ?: return
        val key = "podcast:$epId"
        if (bingeQueuedKey == key) return
        bingeQueuedKey = key
        val app = applicationContext
        Pool.post {
            val db = runCatching { PodcastDb.get(app) }.getOrNull() ?: return@post
            val current = runCatching { db.episode(epId) }.getOrNull() ?: return@post
            val unplayed = runCatching { db.unplayed(current.podcastId) }.getOrDefault(emptyList())
            val candidates = unplayed.filter { it.id != epId && !it.finished }
            // Maratona natural: a regra é a mesma do "próximo da série" (ver nextEpisodeToPlay).
            val next = nextEpisodeToPlay(candidates, current) ?: return@post
            val feedTitle = runCatching { db.feed(current.podcastId)?.title }
                .getOrNull() ?: song.artist
            val nextSong = runCatching { db.toSong(feedTitle, next) }.getOrNull() ?: return@post
            Pool.onUi {
                val already = queue.any { it.path == nextSong.path }
                if (already) return@onUi
                enqueue(listOf(nextSong))
                // Maratona é exatamente o caso do prefetch: o episódio já está na fila, então
                // baixá-lo agora evita o "carregando" na virada. Guarda de Wi-Fi e de já
                // pedido ficam no PodcastPrefetch.
                PodcastPrefetch.maybePrefetch(app, song, nextSong)
            }
        }
    }



    private fun adoptPlayerIndex() {
        val p = transport ?: return
        if (queue.isEmpty()) return
        val at = p.currentMediaItemIndex
        if (at == index) return
        index = at
        val song = queue.getOrNull(at) ?: return
        positionMs = p.currentPosition.coerceAtLeast(0L)
        resetAbLoop()
        // O `resume` (posição por faixa) ainda descreve a que acabou de sair; zerar faz o
        // próximo tick gravar a nova, e sem isso o restore do próximo processo voltaria
        // para a faixa errada — com a posição da outra.
        clearResumeState()
        consecutiveErrors = 0
        publishMetadata(song)
        refreshNotification()
        if (isScrobbleable(song)) LastFm.nowPlaying(applicationContext, song, song.durationMs)
        notePlay(song)

        syncSilenceSkip()
        maybeQueueNextEpisode(song)
        // O "próximo" pode já estar na fila por clique manual — aí a maratona acima não faz
        // nada, mas o download antecipado ainda vale. A guarda de id repetido em PodcastPrefetch
        // cobre o caso dos dois caminhos apontarem para o mesmo episódio.
        PodcastPrefetch.maybePrefetch(applicationContext, song, queue.getOrNull(index + 1))


        loadLargeIcon(song)
        loadLyrics(song)
        announceInBackground(song)
        Playback.notifySong(song, at)
        saveQueueState()
        publishState()
        scheduleTick()
        emitProgress()
    }

    /**
     * E3b — o roteamento da sessão Media3: comandos que o serviço precisa tratar com a própria
     * lógica (próxima/anterior refazem a fila no ExoPlayer; um `seekToNext` do sistema depois
     * seria uma segunda passada) são interceptados e bloqueados com um resultado de erro — o
     * [MediaSessionService] não re-executa, e o guia é só receber o "não", sem retry. Play/pause
     * e seek ficam com o comportamento padrão da sessão (a execução certa pra cada botão), e o
     * `onIsPlayingChanged` do listener cuida do resto. O STOP volta a ser no-op, como era no
     * callback legado da `MediaSessionCompat`.
     */
    /**
     * E6 — a árvore do Auto/Wear/Assistant, servida pela MESMA sessão e o MESMO player do app.
     * É aqui que `setMediaItems` de um browser externo entra na nossa fila, em vez de num
     * player separado.
     *
     * Fica no MESMO objeto que o [sessionCallback] de E3b, e não em um callback à parte,
     * porque o `MediaLibrarySession.Builder` aceita um callback só: separar os dois faria o
     * builder usar só um deles e perder o outro. `MediaLibrarySession.Callback` estende
     * `MediaSession.Callback`, então os dois conjuntos de override convivem aqui.
     */
    private val libraryTree by lazy { PulsaLibraryTree(applicationContext) }

    private val sessionCallback = object : MediaLibraryService.MediaLibrarySession.Callback {
        // `onPlayerCommandRequest` foi depreciado no Media3 1.3, mas ainda e o gancho que
        // entrega next/prev ao botao do carro e ao controle do Wear. Suprimido aqui de
        // proposito; migrar para `onConnect` + `Player` commands fica para quando a API
        // substituta estiver estavel.
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onPlayerCommandRequest(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int
        ): Int = when (playerCommand) {
            // `COMMAND_SEEK_TO_NEXT_WINDOW` e `COMMAND_SEEK_TO_PREVIOUS_WINDOW` foram
            // renomeados e valem o mesmo numero dos `..._MEDIA_ITEM`: deixa-los aqui daria
            // "duplicate label" e o when nem compilava.
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT -> {
                next()
                SessionResult.RESULT_ERROR_UNKNOWN
            }

            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS -> {
                prev()
                SessionResult.RESULT_ERROR_UNKNOWN
            }

            Player.COMMAND_STOP -> SessionResult.RESULT_ERROR_UNKNOWN
            else -> SessionResult.RESULT_SUCCESS
        }

        // --- E6: a árvore que o Auto/Wear/Assistant navegam. Fica no mesmo callback porque
        // o `MediaLibrarySession.Builder` aceita um callback só.

        override fun onGetLibraryRoot(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?
        ) = libraryTree.rootFuture(params)

        override fun onGetItem(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ) = libraryTree.itemFuture(mediaId, null)

        override fun onGetChildren(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ) = libraryTree.childrenFuture(parentId, page, pageSize, params)

        override fun onSearch(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: MediaLibraryService.LibraryParams?
        ) = libraryTree.voidFuture(params)

        override fun onGetSearchResult(
            mediaSession: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ) = libraryTree.searchFuture(query, page, pageSize, params)

        /**
         * O browser manda os `MediaItem` que quer tocar e o Media3 pede os completos de volta,
         * resolvendo pelo `mediaId`. É o que faz o "tocar" do sistema cair na NOSSA fila: o
         * item devolvido é o mesmo `MediaItem` que o app monta, então a sessão toca sem
         * traduzir nada.
         */
        // `onAddMediaItems` e `onSetMediaItems` são herdados de `MediaSession.Callback`, e lá o
        // primeiro parâmetro é `MediaSession` (não `MediaLibrarySession`, como nos callbacks de
        // biblioteca). O Kotlin exige correspondência exata no override, então este `MediaSession`
        // é obrigatório — foi o que compilation failed.
        //
        // Os dois chegam na main thread e [libraryTree] toca Room (favoritas, podcasts): uma
        // query síncrona ali é `IllegalStateException` no exato instante de o Assistant ou o
        // botão do carro mandar tocar. Por isso a resolução roda em background e o future é
        // um [SettableFuture] — o Media3 espera a resposta sem segurar a main.
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            // Cópia dos ids e dos itens originais ANTES de ir para background: a lista
            // recebida é do Media3 e não pode ser lida de outra thread sem garantia.
            val pares = mediaItems.map { it.mediaId to it }
            val kids = Settings.kidsMode(this@PlaybackService)
            val future = SettableFuture.create<MutableList<MediaItem>>()
            Pool.post {
                val out = if (kids) {
                    pares.mapNotNull { (id, orig) ->
                        val song = libraryTree.songFor(id)
                        if (song != null && KidsFilter.allow(song, true)) {
                            libraryTree.itemById(id) ?: orig
                        } else null
                    }
                } else {
                    pares.map { (id, orig) -> libraryTree.itemById(id) ?: orig }
                }
                future.set(out.toMutableList())
            }
            return future
        }

        /**
         * Um browser externo (Assistant, Wear, botão do carro) pedindo "tocar isto" chega aqui,
         * e o default do Media3 entregaria os `MediaItem` direto ao `ExoPlayer`. Isso deixaria
         * a nossa `queue` de `Song` desatualizada: `currentSong` continuaria null e a
         * notificação, o widget e o next/prev do app passariam a descrever a faixa errada.
         * Então traduzimos para `Song` e seguimos pelo nosso próprio `start()`, que é quem
         * monta a fila, prepara e publica o estado.
         *
         * A tradução (Room/MediaStore) roda em background; o `start()` volta para a main via
         * [Pool.onUi] porque o ExoPlayer só é chamado de lá.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val ids = mediaItems.map { it.mediaId }
            val kids = Settings.kidsMode(this@PlaybackService)
            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            Pool.post {
                val resolved = ids.mapNotNull { libraryTree.songFor(it) }
                val songs = KidsFilter.filter(resolved, kids)
                if (songs.isEmpty()) {
                    future.set(
                        MediaSession.MediaItemsWithStartPosition(ImmutableList.of(), 0, 0L)
                    )
                    return@post
                }
                // A lista devolvida ao Media3 tem de ser a MESMA que o `start()` monta. Antes
                // devolvíamos a `copia` (os itens originais do pedido), que o Media3 reaplica
                // por cima da fila do serviço: um item que `songFor` não resolveu ficava de um
                // lado só, e o índice `at` — calculado sobre `songs` — apontava para outra
                // faixa na `copia`. Resultado: "tocar isto" pelo Auto/Wear começava na música
                // errada. Agora derivamos os itens dos `songs` resolvidos, com os mesmos
                // índices, e o `at` vale para os dois.
                val requested = resolved.getOrNull(startIndex)
                val at = requested?.let { cur ->
                    songs.indexOfFirst { it.id == cur.id && it.path == cur.path }
                }?.takeIf { it >= 0 } ?: 0
                val items = songs.map { mediaItemFor(it) }
                Pool.onUi {
                    start(songs, at)
                    future.set(
                        MediaSession.MediaItemsWithStartPosition(items, at, startPositionMs)
                    )
                }
            }
            return future
        }
    }

    private var bgVoice: DjVoice? = null
    private var bgLastAnnounceId = -1L

    private fun announceInBackground(song: Song) {
        if (song.isVideo || song.isStream) return
        if (Playback.listener != null) return
        if (!Settings.djRadio(this) || !Settings.djVoice(this)) return
        if (song.id == bgLastAnnounceId) return
        bgLastAnnounceId = song.id
        val voice = bgVoice ?: DjVoice(
            this, Settings.languageTag(Settings.language(this))
        ).also { bgVoice = it }
        val leading = DjFacts.leadIn(Settings.djIntensity(this))
        val track = getString(R.string.dj_voice_track, song.title, song.artist)
        val songId = song.id
        val speakNow = { text: String ->
            voice.init { ready ->
                if (ready && song.id == bgLastAnnounceId) voice.speak(text)
            }
        }
        if (!DjFacts.curiosityDue()) {
            speakNow(track)
            return
        }
        val fact = DjFacts.curiosityFor(song.artist)
        if (fact != null) {
            DjFacts.markCuriositySpoken()
            speakNow("$leading $fact $track")
            return
        }
        speakNow(track)
        DjFacts.fetchRemoteCuriosity(this, song.artist) { remote ->
            if (remote == null || Playback.listener != null) return@fetchRemoteCuriosity
            if (song.id != songId || !DjFacts.curiosityDue()) return@fetchRemoteCuriosity
            DjFacts.markCuriositySpoken()
            voice.init { ready ->
                if (ready && song.id == songId && Playback.listener == null) {
                    voice.speak("$leading $remote")
                }
            }
        }
    }

    private fun onPlayerReady() {
        if (!awaitingReady) return
        awaitingReady = false
        // No Cast não há fade/volume/efeitos locais: o áudio está no receptor. Só mantém
        // o estado (índice, notificação, tick) coerente com ele.
        if (::sessionPlayer.isInitialized && sessionPlayer.isCasting) {
            consecutiveErrors = 0
            pendingAlarmRampMs = 0
            val paused = startPaused
            startPaused = false
            if (!paused) runCatching { transport?.play() }
            requestAudioFocus()
            publishState()
            scheduleTick()
            applyDanceParams()
            return
        }
        val p = player ?: return
        consecutiveErrors = 0
        restoreSavedPosition(p)
        val fadeMs = crossfadeMs()
        attachEffects()
        if (startPaused) {
            // Restore de fila: fica pronto e parado. Sem play, sem fade, sem foco de áudio
            // — o volume vai a 1 para o primeiro play do usuário não sair do zero.
            startPaused = false
            runCatching { p.setVolume(1f) }
            publishState()
            return
        }
        val rampMs = pendingAlarmRampMs
        pendingAlarmRampMs = 0
        if (rampMs > 0) {
            // Despertador progressivo: começa do zero e sobe devagar, ignorando o crossfade.
            runCatching { p.setVolume(0f) }
            runCatching { p.play() }
            startVolumeRamp(p, rampMs)
        } else {
            runCatching { p.setVolume(if (fadeMs > 0) 0f else 1f) }
            runCatching { p.play() }
            if (fadeMs > 0) fadeIn(p, fadeMs)
        }
        requestAudioFocus()
        publishState()
        scheduleTick()
        startEightD()
        applyDanceParams()
    }

    private fun restoreSavedPosition(p: ExoPlayer) {
        if (!Settings.resumeOn(this)) return
        val song = currentSong ?: return
        // Só áudio. O `resume_song_id` é um id solto e o id de um vídeo pode ser o mesmo de
        // uma música (coleções separadas do MediaStore): sem esta guarda, o vídeo 42
        // buscava a posição salva da música 42 e voltava no meio de um lugar aleatório.
        if (song.isVideo || song.isStream || song.isRadio) return
        // F3: o episódio tem posição **no podcast**, não no `Settings`. Voltar aqui buscaria
        // o `resume_song_id` de uma música e o episódio entraria no meio — ou, pior, não
        // voltaria de jeito nenhum, que é o que o usuário percebe como "perdi meu lugar".
        if (song.isPodcast) {
            restorePodcastPosition(song, p)
            return
        }
        if (song.id != Settings.resumeSongId(this)) return
        val savedPos = Settings.resumePosition(this)
        val dur = p.duration
        if (dur > 0L && savedPos in 5001L..(dur - 10000)) {
            runCatching { p.seekTo(savedPos) }
        }
    }

    /**
     * Traz o episódio de volta de onde parou.
     *
     * A leitura é no `post` e o `seekTo` volta para a main, porque `seekTo` do ExoPlayer
     * encosta em views do player e tem de rodar lá. O `index` é conferido na main para o caso
     * de o usuário ter pulado de faixa enquanto o banco respondia — sem isso o episódio que
     * entrou depois levaria o seek do anterior.
     */
    private fun restorePodcastPosition(song: Song, p: ExoPlayer) {
        val episodeId = song.podcastId ?: return
        val expectedKey = QueueKey.encode(song)
        Pool.post {
            val saved = runCatching {
                PodcastDb.get(applicationContext).episode(episodeId)
            }.getOrNull()
            val position = saved?.positionMs ?: 0L
            Pool.onUi {
                if (!QueueKey.sameType(Playback.currentKey, expectedKey)) return@onUi
                // A duração é lida AGORA, na main, e não no READY: numa fonte sem duração
                // declarada (episódio via HLS/proxy, `C.TIME_UNSET`), `duration` ainda era
                // <= 0 no primeiro READY e o seek era abortado de vez — o episódio voltava do
                // zero. Sem duração conhecida, confiamos só no saneamento da posição salva e
                // deixamos o player limitar (seek além do fim é inócuo).
                //
                // `runCatching` porque esta leitura acontece **depois** do banco responder: o
                // player pode ter sido liberado nesse intervalo (serviço destruído, crossfade
                // trocando a instância) e `duration` num player liberado lança
                // IllegalStateException — dentro de um `Handler.post` isso derruba o app.
                // Sem duração, o saneamento abaixo ainda segura a posição.
                val dur = runCatching { p.duration }.getOrDefault(0L)
                if (position <= 5000L) return@onUi
                if (dur > 0L && position >= dur - 10000L) return@onUi
                runCatching { p.seekTo(position) }
            }
        }
    }

    private fun fadeIn(p: ExoPlayer, ms: Int) {
        fadeInRunnable?.let { fadeHandler.removeCallbacks(it) }
        fadeInRunnable = null
        val stepMs = ms / FADE_STEPS
        var step = 0
        val r = object : Runnable {
            override fun run() {
                step++
                val volume = step.toFloat() / FADE_STEPS
                runCatching { p.setVolume(volume.coerceAtMost(1f)) }
                if (step < FADE_STEPS) {
                    fadeHandler.postDelayed(this, stepMs.toLong())
                } else {
                    fadeInRunnable = null
                }
            }
        }
        fadeInRunnable = r
        fadeHandler.post(r)
    }

    // ---------------------------------------------------------------------------------------
    // Item 130 — crossfade duplo (fase 1: sobreposição real + gapless; o alinhamento por BPM
    // fica para a fase 2). Enquanto a faixa atual se aproxima do fim, a próxima é preparada
    // numa segunda instância e as duas sobem/descem o volume ao mesmo tempo. No fim do fade o
    // "próximo" vira o ativo e o antigo é zerado. Só vale para música (o "modo festa contínuo");
    // vídeo/rádio/stream/podcast seguem a virada normal, que já é gapless pelo timeline do
    // Media3 (a fila inteira é entregue com `setMediaItems`, então o player troca sozinho sem
    // reabrir o áudio).
    // ---------------------------------------------------------------------------------------

    /** Próximo índice elegível a crossfade, ou -1 se não houver (fim da fila sem repeat, etc.). */
    private fun nextIndexForCrossfade(): Int {
        if (queue.size < 2) return -1
        if (shuffle || repeatOne || abActive || sleepMix) return -1
        val nxt = when {
            index < queue.lastIndex -> index + 1
            repeatAll -> 0
            else -> return -1
        }
        val s = queue.getOrNull(nxt) ?: return -1
        // Não entra em vídeo/rádio/stream/podcast com crossfade (não faz sentido e o datasource
        // pode nem estar pronto); nesses casos deixa a virada normal.
        if (s.isVideo || s.isStream || s.isRadio || s.isPodcast) return -1
        return nxt
    }

    private fun crossfadeEligible(): Boolean {
        if (crossfadeRunning) return false
        // O crossfade é dois ExoPlayers e efeitos locais; no Cast ele não existe.
        if (::sessionPlayer.isInitialized && sessionPlayer.isCasting) return false
        if (crossfadeMs() <= 0) return false
        val p = player ?: return false
        if (!p.isPlaying) return false
        val song = currentSong ?: return false
        if (song.isVideo || song.isStream || song.isRadio || song.isPodcast) return false
        return nextIndexForCrossfade() >= 0
    }

    /** Aborta um crossfade em andamento (troca manual, pausa, fim de fila). Idempotente. */
    private fun cancelCrossfade() {
        // Fase 2 — desmarca também a batida agendada: sem isto, um crossfade cancelado (troca
        // manual no meio da espera) ainda dispararia na batida seguinte.
        crossfadeStartRunnable?.let { fadeHandler.removeCallbacks(it) }
        crossfadeStartRunnable = null
        crossfadeScheduled = false
        crossfadeRunnable?.let { fadeHandler.removeCallbacks(it) }
        crossfadeRunnable = null
        if (crossfadeRunning) {
            runCatching { playerNext?.setVolume(0f) }
            runCatching { playerNext?.stop() }
            runCatching { playerNext?.clearMediaItems() }
            crossfadeRunning = false
            crossfadingTo = -1
            runCatching { player?.setVolume(1f) }
        }
    }

    /**
     * Começa a sobreposição: prepara a próxima faixa na instância reserva e rampa os volumes
     * em [rampMs] (o tempo que resta da faixa atual). Tudo na main — o ExoPlayer nasce nela.
     */
    private fun beginCrossfade(rampMs: Long) {
        val out = player ?: return
        if (crossfadeRunning) return
        crossfadeStartRunnable = null
        crossfadeScheduled = false
        val to = nextIndexForCrossfade()
        if (to < 0) return
        val next = playerNext ?: buildPlayer().also { playerNext = it }
        crossfadeRunning = true
        crossfadingTo = to
        val total = (rampMs / CROSSFADE_STEP_MS).toInt().coerceAtLeast(2)
        val started = runCatching {
            next.setPlaybackParameters(PlaybackParameters(effectiveSpeed(), 1f))
            next.setMediaItems(queue.map { mediaItemFor(it) }, to.coerceIn(0, queue.lastIndex), 0L)
            next.volume = 0f
            next.playWhenReady = true
            next.prepare()
            next.play()
        }.isSuccess
        if (!started) {
            cancelCrossfade()
            return
        }
        Telemetry.log(this, "CROSSFADE inicio $index->$to ${rampMs}ms")
        var step = 1
        val r = object : Runnable {
            override fun run() {
                val frac = (step.toFloat() / total).coerceIn(0f, 1f)
                runCatching { out.volume = (1f - frac).coerceIn(0f, 1f) }
                runCatching { next.volume = frac.coerceIn(0f, 1f) }
                if (step >= total) {
                    crossfadeRunnable = null
                    finishCrossfade()
                } else {
                    step++
                    fadeHandler.postDelayed(this, CROSSFADE_STEP_MS.toLong())
                }
            }
        }
        crossfadeRunnable = r
        fadeHandler.post(r)
    }

    /**
     * Encerra a sobreposição e promove o player reserva a ativo. A sessão de mídia é reapontada
     * (`setPlayer`) e o antigo é zerado. [adoptPlayerIndex] faz o resto (índice, metadados,
     * notificação) como se o player tivesse virado a faixa sozinho.
     */
    private fun finishCrossfade() {
        val old = player
        val fresh = playerNext
        if (old == null || fresh == null) {
            cancelCrossfade()
            return
        }
        scrobbleCurrentIfNeeded()
        clearResumeState()
        player = fresh
        playerNext = old
        runCatching { old.setPlayWhenReady(false) }
        runCatching { old.pause() }
        runCatching { old.stop() }
        runCatching { old.clearMediaItems() }
        runCatching { old.volume = 1f }
        // A sessão prendeu a instância no construtor; sem este `setPlayer` os controladores
        // (notificação, fone, SystemUI, Android Auto) continuariam falando com o player que
        // acabou de sair.
        // A sessão está presa no wrapper; o novo ExoPlayer local entra por dentro dele.
        if (::sessionPlayer.isInitialized) sessionPlayer.updateLocalPlayer(fresh)
        attachEffects()
        applyDanceParams()
        crossfadeRunning = false
        crossfadingTo = -1
        adoptPlayerIndex()
        runCatching { fresh.playWhenReady = true }
        runCatching { fresh.volume = 1f }
        runCatching { fresh.play() }
        Telemetry.log(this, "CROSSFADE fim agora index=$index")
        publishState()
        scheduleTick()
        startEightD()
    }

    private fun onTrackEnded() {
        // Item 130 — a virada já está sendo feita pelo crossfade (a faixa nova já entrou na
        // outra instância). Sem esta guarda, a faixa que chega ao fim no meio da sobreposição
        // dispararia um segundo avanço e a fila puliria duas posições.
        if (crossfadeRunning) return
        // Fase 2 — se havia uma batida agendada e a faixa acabou antes dela (palpite de tempo
        // errado), desmarca para não disparar um crossfade fantasma sobre a faixa seguinte.
        crossfadeStartRunnable?.let { fadeHandler.removeCallbacks(it) }
        crossfadeStartRunnable = null
        crossfadeScheduled = false
        scrobbleCurrentIfNeeded()
        clearResumeState()
        SleepTimer.onTrackCompleted()
        if (SleepTimer.isActive() && SleepTimer.isEndOfTrack()) return
        if (abActive) {
            try {
                transport?.seekTo(abA)
                transport?.play()
                positionMs = abA
                emitProgress()
            } catch (e: Exception) {
                CrashLogger.writeLog(applicationContext, "PLAYBACK: loop A-B falhou (id=${currentSong?.id}) -> $e")
            }
            publishState()
            scheduleTick()
            startEightD()
            return
        }
        if (repeatOne) {
            try {
                transport?.seekTo(0)
                transport?.play()
                positionMs = 0L
                emitProgress()
            } catch (e: Exception) {
                CrashLogger.writeLog(applicationContext, "PLAYBACK: repetir uma falhou (id=${currentSong?.id}) -> $e")
            }
            publishState()
            scheduleTick()
            startEightD()
            return
        }
        if (sleepMix && queue.isNotEmpty() && index >= queue.lastIndex) {
            startSleepFade()
            return
        }
        // F5 · Sumário falado: quando o episódio acabou de verdade (não é loop A-B nem "repetir
        // uma", que voltam ao início logo acima), a Virgin resume "o que ficou" e só então a
        // fila vira. Segurar a virada é o que impede a fala de começar por cima da próxima faixa.
        maybeSpeakEpisodeSummary { advanceOrStop() }
    }

    private fun advanceOrStop() {
        if (repeatAll || index < queue.lastIndex) {
            advanceIndex(1)
        } else {
            stopEightD()
            pause()
            try {
                transport?.seekTo(0)
            } catch (e: Exception) {
                CrashLogger.writeLog(applicationContext, "PLAYBACK: seek final falhou (id=${currentSong?.id}) -> $e")
            }
        }
    }

    /** Evita resumir o mesmo episódio duas vezes se o fim disparar mais de uma vez. */
    private var summarySpokenForId = -1L

    /**
     * Resume o episódio em voz alta antes de seguir, quando o recurso está ligado.
     *
     * Todo o trabalho pesado (ler a descrição no banco, eventual chamada ao Gemini) roda fora
     * da thread principal, porque `onTrackEnded` é chamado do listener do player. A fala só
     * começa quando o texto chega; [onContinue] — a virada da fila — sai no `onDone` da voz,
     * ou na hora, se não houver o que dizer, se a voz não subir ou se o resumo falhar.
     */
    private fun maybeSpeakEpisodeSummary(onContinue: () -> Unit) {
        val song = currentSong
        if (song == null || !song.isPodcast) { onContinue(); return }
        if (!Settings.podcastSummary(this)) { onContinue(); return }
        val epId = song.podcastId ?: run { onContinue(); return }
        if (song.id == summarySpokenForId) { onContinue(); return }
        summarySpokenForId = song.id

        val app = applicationContext
        val songId = song.id
        // A virada só pode acontecer se o episódio resumido ainda for o atual: se o usuário
        // pulou na mão enquanto o texto vinha, quem manda é o pulo dele, não o resumo.
        val proceed = Runnable { if (currentSong?.id == songId) onContinue() }
        Pool.post {
            val db = runCatching { PodcastDb.get(app) }.getOrNull()
            val ep = db?.let { runCatching { it.episode(epId) }.getOrNull() }
            val description = ep?.description.orEmpty()
            val summary = DjSuggest.summarizeEpisode(app, song.title, description)

            val nextTitle = runCatching {
                if (ep == null) null else {
                    val unplayed = db.unplayed(ep.podcastId)
                    val next = nextEpisodeToPlay(unplayed.filter { it.id != epId && !it.finished }, ep)
                    next?.title
                }
            }.getOrNull()

            Pool.onUi {
                if (summary.isNullOrBlank()) { proceed.run(); return@onUi }
                val voice = bgVoice ?: DjVoice(
                    this, Settings.languageTag(Settings.language(this))
                ).also { bgVoice = it }
                val text = buildString {
                    append(getString(R.string.dj_episode_summary_lead))
                    append(' ')
                    append(summary)
                    if (!nextTitle.isNullOrBlank()) {
                        append(getString(R.string.dj_episode_summary_next, nextTitle))
                    }
                }
                voice.init { ready ->
                    if (!ready) { proceed.run(); return@init }
                    // A virada não pode ficar pendurada no callback do TTS: se o `onDone` nunca
                    // vier (voz que engasga, engine que morre no meio), a maratona parava no fim
                    // do episódio. O watchdog dispara o `proceed` no pior caso; `proceed` já é
                    // idempotente o bastante (recheca a faixa atual e o `advanceIndex` avança a
                    // partir do índice vigente), e cancelamos o timeout quando a voz termina.
                    val watchdog = Runnable { proceed.run() }
                    mainHandler.postDelayed(watchdog, VOICE_WATCHDOG_MS)
                    voice.speak(text, onDone = {
                        mainHandler.removeCallbacks(watchdog)
                        proceed.run()
                    })
                }
            }
        }
    }

    private fun logRadioError(error: Throwable) {
        val song = currentSong ?: return
        if (!song.isRadio) return
        val url = song.radioUrl ?: return
        val playback = error as? PlaybackException
        val cause = error.cause
        val causeDetail = when (cause) {
            is HttpDataSource.InvalidResponseCodeException -> "HTTP ${cause.responseCode}"
            else -> cause?.javaClass?.simpleName ?: "sem causa"
        }
        val code = playback?.errorCodeName ?: error.javaClass.simpleName
        CrashLogger.writeLog(
            applicationContext,
            "RADIO: $code code=${playback?.errorCode ?: -1} causa=$causeDetail estação=${song.title} url=${CrashLogger.urlSemQuery(url)}"
        )
    }

    private fun onTrackError() {
        consecutiveErrors++
        // Se o restore falhou, o onPlayerReady nunca vem e a trava ficaria armada: a
        // próxima música que tocasse normalmente entraria calada. Aqui ela é desarmada.
        startPaused = false
        Playback.notifyTrackError(currentSong)
        if (queue.isNotEmpty() && consecutiveErrors <= MAX_CONSECUTIVE_ERRORS) {
            advanceIndex(1)
        } else {
            consecutiveErrors = 0
            pause()
        }
    }

    private fun publishState() {
        Playback.notifyPlayState(isPlaying)
        if (isPlaying) {
            currentSong?.let { ensureForeground(it) }
            // Mãos-livres acompanha a reprodução: liga ao tocar, desliga ao pausar.
            com.pulsa.player.dj.Hotword.startIfNeeded(this)
        } else if (!com.pulsa.player.dj.Hotword.somethingToListen()) {
            // Pausar VÍDEO não desliga o microfone. Desligar era certo para a música
            // (mic desligado = app quieto), mas no vídeo o pause é justamente o estado
            // em que se dá o comando seguinte: pausar matava a única via de dizer
            // "continua o filme", e sem ela o vídeo ficava preso parado.
            //
            // `somethingToListen()` é a MESMA definição que `Hotword.startIfNeeded` e
            // `HotwordService.staying` usam. Cada um tinha a sua cópia, e corrigir um
            // deixava os outros dois cobrando `Playback.isPlaying`.
            com.pulsa.player.dj.Hotword.stopIfRunning(this)
        }
        refreshNotification()
    }

    private fun isVideoOrStream(song: Song?): Boolean = song?.isVideo == true || song?.isStream == true

    fun currentArt(): android.graphics.Bitmap? = largeIcon

    private fun scheduleTick() {
        mainHandler.removeCallbacks(progressTick)
        mainHandler.post(progressTick)
    }

    private fun emitProgress() {
        val p = transport ?: return
        val pos = p.currentPosition
        val dur = p.duration.let { if (it > 0L) it else 0L }
        positionMs = pos
        Playback.notifyProgress(pos, dur)
        // Item 128 — mantém a letra e a barra da notificação andando com a música.
        refreshNotificationProgress(dur)
        if (abActive && isPlaying && dur > 0L && abB <= dur && pos >= abB) {
            seekTo(abA)
            return
        }
        if (isPlaying && isPodcastPlaying() && Settings.adSkip(this)) {
            val epId = currentSong?.podcastId ?: 0L
            val segs = AdSkip.cached(epId)
            if (segs != null) {
                val tgt = AdSkip.skipTarget(segs, pos)
                if (tgt != null) {
                    // Pula para o fim do bloco publicitário (não volta: não é loop AB).
                    seekTo(tgt)
                    return
                }
            }
        }
        // Item 130 — perto do fim (~tick de 500 ms), dispara a sobreposição com a próxima
        // faixa. O ramp dura exatamente o que resta, então o fade termina junto com a faixa.
        if (dur > 0L && pos > 0L && !crossfadeScheduled && crossfadeEligible()) {
            val rest = dur - pos
            val ms = crossfadeMs().toLong()
            if (rest in 1..ms) {
                // Duração alinhada às batidas das duas faixas (quando há BPM), começando cedo
                // o bastante para o fade terminar junto com a faixa que sai — sem silêncio.
                val nextId = queue.getOrNull(nextIndexForCrossfade())?.id
                val bpms = DjLearn.bpms(this, listOfNotNull(currentSong?.id, nextId))
                val plan = MixPlanner.plan(
                    outBpm = currentSong?.id?.let { bpms[it] } ?: 0f,
                    inBpm = nextId?.let { bpms[it] } ?: 0f,
                    baseFadeMs = ms,
                    restMs = rest,
                    minFadeMs = CROSSFADE_MIN_FADE_MS
                )
                val fadeMs = plan.fadeMs.coerceIn(1L, rest)
                val delay = (rest - fadeMs).coerceAtLeast(0L)
                if (delay >= CROSSFADE_MIN_FADE_MS) {
                    crossfadeScheduled = true
                    val start = object : Runnable {
                        override fun run() {
                            crossfadeScheduled = false
                            crossfadeStartRunnable = null
                            if (!crossfadeEligible()) return
                            val pl = player ?: return
                            // `duration` pode vir `C.TIME_UNSET` (valor negativo enorme); sem a
                            // guarda, `left` sairia negativo e o fade viraria um piscar de 100 ms.
                            val d = pl.duration
                            val left = if (d > 0L) d - pl.currentPosition else 0L
                            beginCrossfade(if (left > 0L) left.coerceAtMost(fadeMs) else 0L)
                        }
                    }
                    crossfadeStartRunnable = start
                    fadeHandler.postDelayed(start, delay)
                    return
                }
                beginCrossfade(fadeMs)
                return
            }
        }
        if (Settings.resumeOn(this) && pos - lastResumeSaveMs >= 5000L) {
            saveResumeState()
            lastResumeSaveMs = pos
        }
    }

    /**
     * F2b — o item só de áudio, para o Last.fm.
     *
     * O `scrobble` era o único ponto do serviço **sem** guarda de tipo: um vídeo de 30s
     * ouvido até a metade virava scrobble com `artist = ""` e `album = "Vídeos"`, e um
     * stream ia pelo mesmo caminho com o id do hash da URL. O `nowPlaying` já era filtrado,
     * mas `isVideo` sozinho deixava `isStream` passar — por isso a guarda é uma função só,
     * chamada nos dois lugares, e o motivo fica num lugar só.
     */
    private fun isScrobbleable(song: Song): Boolean =
        !song.isVideo && !song.isStream && !song.isRadio && !song.isPodcast

    private fun saveResumeState() {
        // O `syncExternalPlaybackState(false)` chega DEPOIS do `pause()` (o Media3 entrega o
        // evento do listener via Handler) e a chamada abaixo regravaria o rádio que o pause()
        // acabou de limpar, ressuscitando a estação no próximo restoreRadioResume.
        if (pauseWasDeliberate) return
        saveQueueState()
        // F2b — `currentSong` **é** `queue[index]`, e o `index` muda no `advanceIndex`
        // antes do motor sair da faixa anterior. Nesse intervalo `currentPosition` ainda é
        // o da música que acabou de terminar, então a gravação passava a guardar o par
        // trocado: id da música nova com o tempo da antiga.
        //
        // Depois o `restoreSavedPosition` via só o id, achava que aquela posição era da
        // música nova e fazia o seek — e ela entrava no meio. Era exatamente no fim natural
        // da faixa, que é quando o `onTrackEnded` chama `clearResumeState()` e um tick
        // na sequência imediato regrava tudo errado.
        //
        // `awaitingReady` cobre a janela inteira: ele é ligado no `prepareCurrent` e
        // desligado no `onPlayerReady`, e não existe posição confiável entre os dois.
        if (awaitingReady) return
        val song = currentSong ?: return
        if (!Settings.resumeOn(this)) return
        if (song.isVideo) return
        if (song.isRadio) {
            song.radioUrl?.let { Settings.setRadioResume(this, it, song.title, song.artist) }
            return
        }
        val pos = transport?.currentPosition ?: 0L
        if (pos <= 0) return
        if (song.isPodcast) {
            // F3: o progresso do episódio vai para o podcast, não para o `Settings`.
            //
            // Passaria pelo `Settings.setResumeState` com o `song.id` negativo, e o
            // `restoreSavedPosition` buscaria `songMeta(id)` e um `MediaStore` por esse número —
            // que pertence a uma música de verdade, ou a nada. O seek voltaria para a faixa
            // errada, ou o podcast entraria no meio.
            savePodcastPosition(song, pos)
            return
        }
        Settings.setResumeState(this, song.id, pos, song.title, song.artist)
    }

    /**
     * Grava onde o episódio parou, e marca como ouvido quando acabou.
     *
     * O `id` passado ao [PodcastDb] é o do episódio, e não o `song.id` negativo: o banco é
     * indexado pelo id local. As chaves negativas existem só para não colidirem com o
     * MediaStore na fila.
     *
     * O `markFinishedIfNeeded` está no DAO com a condição no `WHERE`, e não num `if` aqui:
     * este tick e o "marcar ouvido" da tela podem chegar no mesmo instante, e ler-depois-escrever
     * deixaria os dois sobrescrevendo o outro.
     */
    private fun savePodcastPosition(song: Song, positionMs: Long) {
        val episodeId = song.podcastId ?: return
        Pool.post {
            runCatching {
                val db = PodcastDb.get(applicationContext)
                db.setPosition(episodeId, positionMs)
                db.markFinishedIfNeeded(episodeId)
            }.onFailure {
                CrashLogger.writeLog(applicationContext, "PODCAST: pos do ep $episodeId falhou -> $it")
            }
        }
    }

    private fun clearResumeState() {
        if (Settings.resumeSongId(this) < 0L) return
        Settings.setResumeState(this, -1L, 0L, "", "")
    }

    /** E4 — estende o restore do `resume`: o rádio volta se o processo renasceu com a estação no ar. */
    private fun restoreRadioResume() {
        if (!Settings.resumeOn(this)) return
        val saved = Settings.radioResume(this) ?: return
        val (url, title, genre) = saved
        Settings.clearRadioResume(this)
        val song = Song(
            id = (url.hashCode() and 0x7fffffff).toLong(),
            title = title.ifBlank { getString(R.string.radio) },
            artist = genre,
            album = getString(R.string.radio),
            albumId = 0L,
            durationMs = 0L,
            path = Song.RADIO_PREFIX + url,
            year = 0
        )
        start(listOf(song), 0)
    }

    private fun scrobbleCurrentIfNeeded() {
        val song = currentSong ?: return
        if (!isScrobbleable(song)) return
        if (!Settings.lastFmKey(this).isNullOrBlank() &&
            Settings.lastFmUser(this).isNotBlank() && Settings.lastFmSession(this).isNotBlank()
        ) {
            val dur = transport?.duration?.let { if (it > 0L) it else 0L } ?: 0L
            if (dur >= 30000 && positionMs >= dur * 0.5) {
                LastFm.scrobble(applicationContext, song, dur)
            }
        }
    }

    private fun publishMetadata(song: Song) {
        val p = transport ?: return
        // E3b: a metadata da sessão vem dos MediaItems do player; trocar o item da posição
        // corrente dispara o snapshot novo (SystemUI/notificação do sistema).
        runCatching {
            p.replaceMediaItem(
                p.currentMediaItemIndex,
                p.getMediaItemAt(p.currentMediaItemIndex).buildUpon().setMediaMetadata(mediaItemFor(song).mediaMetadata).build()
            )
        }
    }

    /**
     * E3b: comandos de fora tocam o player direto pela sessão; este set é o que a reprodução
     * faz por conta própria. Idempotente de propósito: `play()`/`pause()` da fachada rodam o
     * mesmo conjunto logo depois do `onIsPlayingChanged` disparar.
     */
    private fun syncExternalPlaybackState(playing: Boolean) {
        if (playing) {
            requestAudioFocus()
            startEightD()
            scheduleTick()
            applyDanceParams()
            publishState()
        } else {
            saveResumeState()
            if (!pauseOnFocusLoss) abandonAudioFocus()
            stopEightD()
            mainHandler.removeCallbacks(progressTick)
            publishState()
        }
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(song: Song): Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prevIntent = PendingIntent.getService(
            this, 1,
            Intent(this, PlaybackService::class.java).setAction(ACTION_PREV),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val playPauseIntent = PendingIntent.getService(
            this, 2,
            Intent(this, PlaybackService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nextIntent = PendingIntent.getService(
            this, 3,
            Intent(this, PlaybackService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val playIcon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play

        // Item 128 — se há letra sincronizada, o texto da notificação é a linha atual;
        // senão volta a ser artista • álbum. A barra de progresso (arrastável pelo sistema
        // no Android 13+; aqui é a linha determinada que o MediaStyle já sabe desenhar)
        // acompanha a posição.
        val lyric = currentLyricLine(positionMs)
        val dur = transport?.duration?.takeIf { it > 0L } ?: 0L
        val subtitle = if (song.isRadio) {
            radioNowPlaying ?: (song.artist + " • " + song.album)
        } else {
            lyric ?: (song.artist + " • " + song.album)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(song.title)
            .setContentText(subtitle)
            .setContentIntent(contentIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setStyle(
                MediaStyle()
                    .setMediaSession(session.getSessionCompatToken())
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .addAction(R.drawable.ic_skip_prev, getString(R.string.prev_action), prevIntent)
            .addAction(playIcon, getString(R.string.play), playPauseIntent)
            .addAction(R.drawable.ic_skip_next, getString(R.string.next_action), nextIntent)

        if (dur > 0L && !song.isRadio && !song.isStream) {
            val pct = (positionMs.coerceIn(0L, dur) * 1000 / dur).toInt()
            builder.setProgress(1000, pct, false)
        }

        largeIcon?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    /** A linha de letra que corresponde à posição, ou `null` quando não há letra/não é música. */
    private fun currentLyricLine(posMs: Long): String? {
        val lines = lyricLines
        if (lines.isEmpty()) return null
        val idx = Lyrics.lineAt(lines, posMs)
        val text = lines.getOrNull(idx)?.text?.trim().orEmpty()
        return text.ifEmpty { null }
    }

    /**
     * E3b — o `MediaSessionService` decide quando entrar em foreground pelo controller interno
     * (playWhenReady + STATE_READY). Isso é frágil na hora de ir ao background: se a decisão
     * atrasar ou o controller oscilar, o serviço cai do foreground e o sistema mata o processo
     * ("toca uns minutos e para", notificação some junto). Enquanto toca, seguro o foreground
     * aqui também, com a nossa notificação (mesmo id 10) — igual ao E3a.
     */
    private fun ensureForeground(song: Song) {
        val notification = buildNotification(song)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildIdleNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(getString(R.string.app_name))
            .setContentIntent(contentIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(false)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .build()
    }

    /**
     * E3b — o `MediaSessionService` exige um provider e cuida do foreground por conta própria
     * (sobe ao tocar, desce ao pausar). O provider devolve a **nossa** notificação de sempre
     * (mesmo layout, id 10, actions); nada de notificação dupla porque o padrão do Media3 não
     * roda junto.
     */
    private val pulsaNotificationProvider = object : MediaNotification.Provider {
        override fun createNotification(
            mediaSession: MediaSession,
            customLayout: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            onNotificationChangedCallback: MediaNotification.Provider.Callback
        ): MediaNotification {
            notificationChangedCallback = onNotificationChangedCallback
            val song = currentSong
            val notification = if (song != null) buildNotification(song) else buildIdleNotification()
            return MediaNotification(NOTIFICATION_ID, notification)
        }

        override fun handleCustomCommand(
            mediaSession: MediaSession,
            action: String,
            extras: Bundle
        ): Boolean = false
    }

    private fun refreshNotification() {
        PulsaWidget.refresh(this)
        val song = currentSong ?: return
        val cb = notificationChangedCallback ?: return
        runCatching {
            cb.onNotificationChanged(MediaNotification(NOTIFICATION_ID, buildNotification(song)))
        }
    }

    /**
     * F2b — a capa da notificação, e ela só existe para áudio.
     *
     * `isVideo` não basta mais: o stream tem `albumId = 0` e `path` começando com
     * `stream:https://…`, então o `ArtLoader` ia abrir um `MediaMetadataRetriever` numa URL
     * e devolver sempre `null` — um retrabalho por faixa sem resultado. E a comparação de
     * `currentSong?.id` trocada por chave: com o id de um vídeo batendo com o de uma música,
     * a capa da música podia virar a capa do vídeo.
     */
    private fun loadLargeIcon(song: Song) {
        if (song.isVideo || song.isStream || song.isRadio) {
            largeIcon = null
            return
        }
        // Chave capturada agora: no `onUi` a fila pode já ter andado, e comparar `id` direto
        // deixaria a capa de uma faixa antiga virar a notificação da nova.
        val key = QueueKey.encode(song) ?: return
        Pool.post {
            val bmp = ArtLoader.decodeForSong(applicationContext, song)
            Pool.onUi {
                if (bmp != null) {
                    largeIcon = bmp
                    if (QueueKey.sameType(QueueKey.encode(currentSong ?: return@onUi), key)) {
                        refreshNotification()
                        PulsaWidget.refresh(applicationContext)
                    }
                }
            }
        }
    }

    /**
     * Item 128 — carrega a letra sincronizada da faixa para mostrar a linha atual na
     * notificação. Só para música da biblioteca: em vídeo/stream/rádio/podcast a "letra"
     * não faz sentido na bandeja. O próprio [Lyrics] cacheia o resultado (arquivo local,
     * depois LRCLIB), então tocar de novo não bate na rede.
     */
    private fun loadLyrics(song: Song) {
        lastNotifLyric = null
        lastNotifPct = -1
        if (song.isVideo || song.isStream || song.isRadio || song.isPodcast) {
            lyricLines = emptyList()
            lyricKey = null
            return
        }
        val key = QueueKey.encode(song) ?: return
        if (key == lyricKey) return
        lyricKey = key
        lyricLines = emptyList()
        Pool.postNetwork {
            val result = Lyrics.resolve(song, applicationContext)
            Pool.onUi {
                if (QueueKey.sameType(QueueKey.encode(currentSong ?: return@onUi), key)) {
                    lyricLines = result?.lines.orEmpty()
                }
            }
        }
    }

    /** Metadata ICY chegou na thread do player: publica na fachada e na notificação. */
    private fun onRadioTitle(title: String) {
        if (currentSong?.isRadio != true) return
        val clean = title.trim()
        if (clean.isEmpty() || clean == radioNowPlaying) return
        radioNowPlaying = clean
        Pool.onUi {
            val song = currentSong
            if (song?.isRadio != true) return@onUi
            Playback.notifyRadioMeta(clean)
            notificationChangedCallback?.let { cb ->
                cb.onNotificationChanged(MediaNotification(NOTIFICATION_ID, buildNotification(song)))
            }
        }
    }

    /**
     * Item 128 — a cada tick, se a linha de letra que está tocando ou o avanço da barra
     * mudaram, reenvia a notificação. Sem isto a letra só trocaria quando o resto do estado
     * mudasse (pausa, troca de faixa), o que a deixaria desatualizada durante a música.
     */
    private fun refreshNotificationProgress(dur: Long) {
        val song = currentSong ?: return
        val cb = notificationChangedCallback ?: return
        val lyric = currentLyricLine(positionMs)
        val pct = if (dur > 0L && !song.isRadio && !song.isStream) {
            (positionMs.coerceIn(0L, dur) * 100 / dur).toInt()
        } else {
            -1
        }
        if (lyric == lastNotifLyric && pct == lastNotifPct) return
        lastNotifLyric = lyric
        lastNotifPct = pct
        runCatching {
            cb.onNotificationChanged(MediaNotification(NOTIFICATION_ID, buildNotification(song)))
        }
    }
}
