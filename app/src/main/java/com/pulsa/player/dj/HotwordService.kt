package com.pulsa.player.dj

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pulsa.player.MainActivity
import com.pulsa.player.R
import com.pulsa.player.core.CrashLogger
import com.pulsa.player.core.Settings
import com.pulsa.player.playback.Playback

/**
 * Mãos-livres: mantém a Virgínia escutando enquanto a música toca,
 * mesmo com o app em segundo plano (foreground service de microfono).
 */
class HotwordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var listener: DjCommandListener? = null
    private var windowOpen = false

    /** A escuta da wake word personalizada (null quando desarmada ou sem amostra). */
    private var wordListener: HotwordWordListener? = null
    private var wordStartMs = 0L
    private var corruptSampleLogged = false

    private val keepAlive = Runnable { checkAlive() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // O servico entra por startForegroundService: no Android 12+ o
        // startForeground() e obrigatorio ANTES de qualquer return, senao o
        // sistema mata o processo com ForegroundServiceDidNotStartInTime e o
        // app entra em loop de splash. Por isso ele vem primeiro, e a decisao
        // de continuar ou parar vem depois.
        if (!goForeground() || !staying()) {
            stopNow()
            return
        }
        Hotword.running = true
        // Sem microfone por padrao: a notificacao fica "esperando" e quem abre a janela de
        // escuta e o botao "Ouvir". Abrir sozinho era o laço infinito — nao existe escuta de
        // palavra com o ponto laranja apagado, e o usuario escolheu pedir para escutar.
        // A exceção é a wake word personalizada: quem a liga pediu escuta de palavra sabendo
        // que o indicador acende (ver HotwordWordListener).
        Playback.setMicListening(false)
        startWordListenerIfNeeded()
        refreshNotification()
        mainHandler.postDelayed(keepAlive, POLL_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!staying()) {
            stopNow()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_LISTEN) openWindow()
        return START_STICKY
    }

    override fun onDestroy() {
        Hotword.running = false
        windowOpen = false
        mainHandler.removeCallbacks(keepAlive)
        listener?.destroy()
        listener = null
        wordListener?.stop()
        wordListener = null
        Playback.setMicListening(false)
        super.onDestroy()
    }

    /**
     * Abre a janela de escuta, chamada pelo botao "Ouvir" da notificacao (ou pela wake
     * word). Depois de um comando, reabre ate duas vezes para encadear outra fala;
     * silencio ou limite fecha.
     */
    private fun openWindow() {
        // O reconhecedor de comando precisa do microfone: a escuta da palavra sai de
        // cena enquanto a janela existe (dois AudioRecord do mesmo app brigam, e o
        // segundo ficaria mudo — ou pior, mudo e "ligado").
        wordListener?.pause()
        listener?.destroy()
        listener = DjCommandListener(
            this, MicMode.FOLLOW_UP,
            onResult = { text ->
                HotwordBridge.deliver(text)
            },
            onClosed = { _ -> windowEnded() },
            followUpReady = { HotwordBridge.canHandsFreeFollowUp() },
            onFollowUpOpen = {
                Playback.setMicListening(true)
                refreshNotification()
            }
        )
        windowOpen = true
        listener?.start(LISTEN_WINDOW_MS)
        Playback.setMicListening(true)
        refreshNotification()
    }

    /** A janela fechou (ouviu comando, silencio, ou o tempo acabou): volta a esperar. */
    private fun windowEnded() {
        if (!Hotword.running) return
        windowOpen = false
        Playback.setMicListening(false)
        // A escuta da palavra volta — com o buffer limpo (ver HotwordWordListener.resume):
        // a fala que abriu a janela ainda estaria lá, e dispararia outra janela na hora.
        wordListener?.resume()
        refreshNotification()
    }

    /**
     * Liga a escuta da wake word quando ela está armada, religa quando a thread
     * morreu e desliga quando desarmada. Chamada na criação e a cada `keepAlive` —
     * é por aí que uma palavra regravada com o serviço no ar entra em vigor (a
     * tela de Configurações reinicia o serviço depois de gravar, para não esperar
     * a próxima sondagem).
     *
     * O `wordStartMs` segura as religações: se o microfone está ocupado por outro
     * app, o `AudioRecord` falha na hora e religar a cada sondagem de 5 s só
     * encheria o log. Depois de [WORD_RETRY_MS] vale tentar de novo — o outro app
     * pode ter soltado.
     */
    private fun startWordListenerIfNeeded() {
        if (wordListener != null && wordListener?.isAlive() == true) return
        if (!Hotword.wordArmed(this)) {
            wordListener?.stop()
            wordListener = null
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (wordListener != null && now - wordStartMs < WORD_RETRY_MS) return
        val sample = runCatching {
            HotwordSample.decode(Settings.hotwordSample(this))
        }.getOrNull()
        if (sample == null) {
            // Amostra corrompida (backup de outra versão, mão): trata como "sem palavra",
            // nunca como crash — e o interruptor continua dizendo a verdade na tela.
            // O aviso sai uma vez só: o keepAlive chama isto a cada 5 s, e log por
            // sondagem viraria ruído no mesmo arquivo que serves para depurar o resto.
            if (!corruptSampleLogged) {
                corruptSampleLogged = true
                CrashLogger.writeLog(this, "WORD: amostra gravada e ilegivel, escuta desligada")
            }
            wordListener?.stop()
            wordListener = null
            return
        }
        if (!micGranted()) return
        wordListener?.stop()
        wordStartMs = now
        wordListener = HotwordWordListener(this, sample) {
            // O callback vem da thread da escuta: tudo que toca UI/serviço volta pra main.
            mainHandler.post {
                if (Hotword.running && !windowOpen) openWindow()
            }
        }.also { it.start() }
        refreshNotification()
    }

    private fun refreshNotification() {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIF_ID, notification(windowOpen))
        }
    }

    /** Devolve false se o sistema recusou o primeiro plano: ai o servico nem deve continuar. */
    private fun goForeground(): Boolean {
        createChannel()
        return runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIF_ID,
                    notification(windowOpen),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIF_ID, notification(windowOpen))
            }
            true
        }.getOrElse {
            CrashLogger.writeLog(this, "HOTWORD: startForeground falhou $it")
            false
        }
    }

    /** Para o servico tirando a notificacao junto (senao fica residue na bandeja). */
    private fun stopNow() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    // O serviço só faz sentido com um dos dois toggles ligados, microfone liberado e algo
    // para ouvir — e "algo para ouvir" inclui vídeo pausado, que é onde se diz "continua o
    // filme". Antes isto era `Playback.isPlaying` puro e o serviço se matava sozinho no
    // primeiro `keepAlive` depois do pause.
    private fun staying(): Boolean =
        (Settings.hotword(this) || Hotword.wordArmed(this)) &&
            Hotword.somethingToListen() && micGranted()

    private fun checkAlive() {
        // Se algo mudou (tirou o toggle, vídeo saiu da fila) para o servico.
        // Sem destino (app fechado) o serviço continua: a janela de escuta abre, mas o
        // comando só é entregue quando a MainVirgin voltar (HotwordBridge.rebind).
        if (!staying()) {
            stopNow()
            return
        }
        // A escuta da palavra também passa por aqui: se a thread morreu (microfone
        // ocupado por outro app, por exemplo), religa — com a espera de WORD_RETRY_MS.
        startWordListenerIfNeeded()
        mainHandler.postDelayed(keepAlive, POLL_MS)
    }

    private fun micGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun notification(listeningNow: Boolean): Notification {
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val ouvir = PendingIntent.getService(
            this, 1,
            Intent(this, HotwordService::class.java).setAction(ACTION_LISTEN),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Quando a escuta da palavra está de pé, a notificação diz a verdade: o
        // microfone está aberto esperando a palavra — não é mais só "toque em Ouvir".
        val text = when {
            listeningNow -> getString(R.string.hotword_notif_listening)
            wordListener?.isAlive() == true -> getString(R.string.hotword_notif_word)
            else -> getString(R.string.hotword_notif_text)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.hotword_notif_title))
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(R.drawable.ic_mic, getString(R.string.hotword_action_listen), ouvir)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.hotword_channel),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.hotword_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "hotword"
        private const val NOTIF_ID = 1001
        private const val POLL_MS = 5000L

        /** Janela unica de escuta do botao "Ouvir". */
        private const val LISTEN_WINDOW_MS = 6000L

        /**
         * Espera antes de religar a escuta da palavra depois de uma falha. O
         * `keepAlive` sonda a cada 5 s; sem esta espera, um microfone ocupado por
         * outro app viraria uma tentativa (e uma linha de log) a cada sondagem.
         */
        private const val WORD_RETRY_MS = 30000L
        const val ACTION_LISTEN = "com.pulsa.player.action.LISTEN"
    }
}