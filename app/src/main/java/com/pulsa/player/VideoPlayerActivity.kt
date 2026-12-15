package com.pulsa.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.app.PictureInPictureParams
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import com.pulsa.player.core.CrashLogger
import com.pulsa.player.core.Helper
import com.pulsa.player.core.Settings
import com.pulsa.player.core.Pool
import com.pulsa.player.data.PeerTube
import com.pulsa.player.data.StreamHistory
import com.pulsa.player.data.VideoLibrary
import com.pulsa.player.media.SubtitleConfig
import com.pulsa.player.media.SubtitleCues
import com.pulsa.player.media.Subtitles
import com.pulsa.player.model.RemoteSongs
import com.pulsa.player.model.Song
import com.pulsa.player.model.Video
import com.pulsa.player.model.toSong
import com.pulsa.player.media.ChapterFiles
import com.pulsa.player.playback.Playback
import com.pulsa.player.playback.PlaybackSpeeds
import com.pulsa.player.playback.QueueKey
import com.pulsa.player.podcast.Chapter
import com.pulsa.player.podcast.Chapters
import com.pulsa.player.podcast.FeedParser
import com.pulsa.player.ui.ChapterSheetFragment
import com.pulsa.player.sync.Lyrics
import com.pulsa.player.util.GestureRules
import com.pulsa.player.util.TvFocus
import com.pulsa.player.util.UiMode
import java.io.File
import kotlin.math.abs

/**
 * E5 — a tela de vídeo agora é só uma tela: quem toca é o mesmo motor do rádio/música.
 *
 * Cada vídeo vira um `Song` com `path = "video:<id>"` ([Song.VIDEO_PREFIX]); a activity
 * anexa uma [androidx.media3.ui.PlayerView] ao `Player` do serviço ([Playback.player]) e
 * dirige o motor pela
 * fachada (play/pause/next/prev/seek). Entrar num vídeo substitui a fila da música — o
 * mesmo player é um só, então é impossível a música "invadir" o vídeo tocando junto (o
 * problema que este passo elimina). Sair da tela devolve a fila que estava tocando antes.
 */
@UnstableApi
class VideoPlayerActivity : AppCompatActivity(), Playback.Listener {

    companion object {
        private const val EXTRA_IDS = "video_ids"
        private const val EXTRA_INDEX = "video_index"
        private const val EXTRA_STREAM_URL = "stream_url"
        private const val EXTRA_STREAM_TITLE = "stream_title"
        private const val EXTRA_STREAM_CAPTIONS = "stream_captions"
        private const val EXTRA_STREAM_DESCRIPTION = "stream_description"
        private const val EXTRA_ATTACH = "video_attach"
        private const val HIDE_DELAY = 3000L

        /** Quanto o dedo anda antes de o arrasto virar seek (dp). */
        private const val SCRUB_TOUCH_SLOP_DP = 24f

        fun start(context: Context, videos: List<Video>, index: Int) {
            val ids = ArrayList(videos.map { it.id })
            context.startActivity(
                Intent(context, VideoPlayerActivity::class.java)
                    .putExtra(EXTRA_IDS, ids)
                    .putExtra(EXTRA_INDEX, index.coerceIn(0, ids.lastIndex))
            )
        }

        /**
         * F2: abre uma URL de stream (HLS/DASH/progressivo) direto na tela de vídeo.
         *
         * A diferença para [start] é que não há id do MediaStore: a fila é montada com um
         * `Song` de `path = "stream:<url>"`, e o `PlaybackService` descobre o formato da URL
         * (ver [com.pulsa.player.media.StreamKind]).
         *
         * [captions] são as trilhas opcionais do PeerTube. Se viessem só pela URL, o player
         * nunca descobriria que existem: a legenda do PeerTube está em `captions[].url` e
         * não no manifesto HLS, então sem passar as trilhas a tela ficaria sem legenda.
         */
        fun startStream(
            context: Context,
            url: String,
            title: String = "",
            captions: List<PeerTube.Caption> = emptyList(),
            uuid: String = "",
            pageUrl: String = "",
            thumbnail: String = "",
            description: String = ""
        ) {
            // F2 · registra no histórico aqui, e não em cada chamador: este é o único ponto
            // por onde um stream (ou o download dele) vira reprodução, então "toca o filme X"
            // depois acha o que a pessoa realmente abriu, sem repetir a gravação em três telas.
            StreamHistory.record(
                context.applicationContext,
                StreamHistory.Entry(
                    title = title,
                    url = url,
                    pageUrl = pageUrl,
                    uuid = uuid,
                    thumbnail = thumbnail,
                    description = description
                )
            )
            val intent = Intent(context, VideoPlayerActivity::class.java)
                .putExtra(EXTRA_STREAM_URL, url)
                .putExtra(EXTRA_STREAM_TITLE, title)
                .putExtra(EXTRA_STREAM_DESCRIPTION, description)
            if (captions.isNotEmpty()) {
                intent.putStringArrayListExtra(
                    EXTRA_STREAM_CAPTIONS,
                    ArrayList(captions.map { "${it.url}\n${it.label}\n${it.language}" })
                )
            }
            context.startActivity(intent)
        }

        /**
         * F2b — mostra em tela cheia o vídeo **que já está tocando** na fila única.
         *
         * É o caminho do vídeo que entrou pela fila (adicionar à fila, Android Auto,
         * controle do sistema) e chegou em "next" enquanto a música tocava: sem isto o
         * áudio do vídeo saía pela mini player e a imagem nunca aparecia, porque imagem
         * precisa de [androidx.media3.ui.PlayerView] e ela só existe nesta tela.
         *
         * A diferença para [start] é que **a fila não é tocada**: [start] monta a fila de
         * vídeo e chama `Playback.start`, que substitui tudo. Aqui a tela só gruda no motor,
         * por isso a guarda [onScreen] — sem ela, cada `onSongChanged` com vídeo abriria
         * outra instância da tela em cima da anterior.
         */
        @Volatile
        var onScreen = false

        fun showPlaying(context: Context) {
            if (onScreen) return
            runCatching {
                context.startActivity(
                    Intent(context, VideoPlayerActivity::class.java)
                        .putExtra(EXTRA_ATTACH, true)
                )
            }
        }
    }

    private lateinit var playerView: androidx.media3.ui.PlayerView
    private lateinit var loading: ProgressBar
    private lateinit var errorView: TextView
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var titleView: TextView
    private lateinit var currentText: TextView
    private lateinit var durationText: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var playBtn: ImageButton
    private lateinit var subtitleBtn: android.widget.TextView
    private lateinit var speedView: TextView
    
    private var videos: List<Video> = emptyList()
    private var videoSongs: List<Song> = emptyList()
    private var index = 0

    /**
     * F2: URL de stream aberta direto, sem passar pela biblioteca local. `videos` fica vazio
     * e a fila tem um item só — todos os pontos que falam de `videos` precisam considerar
     * isso, senão a tela abre e sai na hora.
     */
    private var streamUrl: String? = null
    private var streamTitle: String = ""
    /** Descrição do PeerTube: fonte dos capítulos do vídeo (o mesmo parser do podcast). */
    private var streamDescription: String = ""
    /** Índice já extraído da descrição; vazio esconde o botão de capítulos. */
    private var videoChapters: List<Chapter> = emptyList()

    /**
     * Os capítulos **embutidos no arquivo** do vídeo local (MKV/MP4).
     *
     * É o índice que o próprio arquivo carrega — o que o app não tinha antes: o vídeo
     * baixado vinha sem índice nenhum, porque o parser só lia a descrição do PeerTube. A
     * leitura é feita em background ([ChapterFiles]) porque abrir um MKV de 4 GB para
     * procurar o cabeçalho não pode travar a tela.
     */
    private var embeddedChapters: List<Chapter> = emptyList()

    /** O caminho do vídeo local em reprodução — a chave do marcador ([VideoBookmarks]). */
    private var currentVideoKey: String = ""
    private var resumeQueue: List<Song> = emptyList()
    private var resumeIndex = -1
    private var resumePlaying = false
    private var prevShuffle = false
    private var prevRepeatAll = true
    private var prevRepeatOne = false
    private var dragging = false
    private var autoplay = true
    private var finished = false

    /**
     * F2 — arrasto de seek (scrub).
     *
     * [scrubbing] vale enquanto o dedo está na tela depois de passar do [SCRUB_TOUCH_SLOP];
     * [scrubStart] é a posição do motor no primeiro pixel do gesto, e é ela — não a posição
     * corrente, que continua andando durante o arrasto — que serve de origem. Sem isso o
     * cursor "escapa" do dedo quando o vídeo está tocando.
     */
    private var scrubbing = false
    private var scrubStart = 0L
    private var scrubDuration = 0L
    private var scrubPointerId = MotionEvent.INVALID_POINTER_ID
    private var touchMulti = false

    private val scrubSlopPx: Float
        get() = SCRUB_TOUCH_SLOP_DP * resources.displayMetrics.density

    private val scrubWidth: Float
        get() = if (seekBar.width > 0) {
            seekBar.width.toFloat()
        } else {
            findViewById<View>(R.id.vp_root)?.width?.toFloat() ?: 0f
        }

    /** Texto do botão de legenda: "CC" quando há uma trilha, "CC 2" quando há várias. */
    private var currentTrackLabel = ""

    /** Trilhas que o PeerTube declarou no detalhe do vídeo, se o stream veio de lá. */
    private var streamCaptions: List<PeerTube.Caption> = emptyList()

    /**
     * F2b — a tela só vai **assistir** ao que já está tocando na fila única.
     *
     * Nesse modo nada do que a tela faz pode mexer na fila: nem o [startVideos] no
     * `Playback.start`, nem o `onDestroy` devolvendo a fila da música (aqui a fila é a mesma
     * que estava tocando, e "restaurá-la" seria recarregar do zero a faixa que estava no
     * minuto 34). Fechar a tela devolve para a mini player com o vídeo **ainda tocando**,
     * que é o comportamento que o usuário espera de um player.
     */
    private var attached = false

    /**
     * Seletor de arquivo do sistema para a legenda.
     *
     * `OpenDocument` e não `GetContent`: o primeiro concede acesso **persistente** ao
     * `content://`, então a legenda continua legível depois de reiniciar o app, enquanto o
     * segundo dá uma permissão de uma leitura só e a config salva vira uri morto.
     */
    private val pickSubtitleLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onSubtitlePicked(uri) }

    /**
     * O usuário pediu o Picture-in-Picture pelo botão.
     *
     * Existe porque o gesto de arrastar o vídeo para o PiP só faz sentido depois de uma
     * intenção explícita. Sem isso, sair da activity (qualquer uma) auto-reduz o vídeo.
     * Reinicia a cada entrada na tela cheia: o botão passa a ser o gatilho de novo.
     */
    private var pipWanted = false

    /**
     * O usuário pediu para SAIR da tela de vídeo (botão voltar ou gesto do sistema),
     * em vez de só fechar o PiP. Só nesse caso a fila da música é restaurada.
     *
     * É um AtomicBoolean e não um Boolean porque o onDestroy roda na main, mas o
     * Picture-in-Picture pode ter mudado a activity em outra thread de estado.
     */
    private val closingForMusic = java.util.concurrent.atomic.AtomicBoolean(false)
    private var playbackBind: Playback.Bind? = null
    private val handler = Handler(Looper.getMainLooper())

    private val hideRunnable = Runnable { hideControls() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_video_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        playerView = findViewById(R.id.vp_video)
        applySubtitleStyle()
        loading = findViewById(R.id.vp_loading)
        errorView = findViewById(R.id.vp_error)
        topBar = findViewById(R.id.vp_top)
        bottomBar = findViewById(R.id.vp_bottom)
        titleView = findViewById(R.id.vp_title)
        currentText = findViewById(R.id.vp_current)
        durationText = findViewById(R.id.vp_duration)
        seekBar = findViewById(R.id.vp_seek)
        playBtn = findViewById(R.id.vp_play)

        findViewById<ImageButton>(R.id.vp_back).setOnClickListener {
            closingForMusic.set(true)
            finish()
        }
        // O gesto de voltar (botão do sistema/gesto) chama finish() por fora do listener
        // do botão, então precisa do mesmo tratamento — senão fechar a tela de vídeo pelo
        // gesto não devolveria a fila da música.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                closingForMusic.set(true)
                finish()
            }
        })
        findViewById<ImageButton>(R.id.vp_pip).setOnClickListener { togglePip() }
        // Item 30x — abre o player flutuante sobre outros apps (pede permissao se necessario).
        findViewById<ImageButton>(R.id.vp_float).setOnClickListener {
            FloatingVideoPlayerActivity.start(this@VideoPlayerActivity)
        }
        subtitleBtn = findViewById(R.id.vp_subtitle)
        subtitleBtn.setOnClickListener {
            val song = Playback.currentSong
            if (song == null) {
                Toast.makeText(this, R.string.video_subtitle_none, Toast.LENGTH_SHORT).show()
            } else {
                showSubtitleDialog(song)
            }
        }
        playBtn.setOnClickListener { togglePlayback() }
        findViewById<ImageButton>(R.id.vp_prev).setOnClickListener { step(-1) }
        findViewById<ImageButton>(R.id.vp_next).setOnClickListener { step(1) }

        // F2: saltos de 15s. São passos de *tempo*, então ficam perto do play/pause —
        // é onde o dedo já está, e é a operação mais usada depois de pausa.
        findViewById<ImageButton>(R.id.vp_rewind).setOnClickListener { seekBy(-GestureRules.SEEK_STEP_MS) }
        findViewById<ImageButton>(R.id.vp_forward).setOnClickListener { seekBy(GestureRules.SEEK_STEP_MS) }

        speedView = findViewById(R.id.vp_speed)
        speedView.setOnClickListener { cycleSpeed() }

        // Capítulos do vídeo longo: só aparece quando a descrição trouxe um índice de verdade
        // (dois carimbos em ordem), então um vídeo local não ganha um botão que só daria erro.
        // A visibilidade é decidida quando os extras são lidos, mais abaixo.
        findViewById<View>(R.id.vp_chapters).apply {
            visibility = View.GONE
            setOnClickListener { showChapters() }
        }

        findViewById<ImageButton>(R.id.vp_rotate).setOnClickListener { toggleOrientation() }

        // F2 — os controles nascem do tamanho da tela atual, e a activity não é recriada
        // ao girar (o manifest declara configChanges de orientation justamente para o
        // vídeo não reiniciar). Sem isto, girar deixaria os botões de 48dp minúsculos
        // numa tela de 2400px de largura.
        applyOrientation(resources.configuration.orientation)
        setupTv()

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seek: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                currentText.text = Helper.formatDuration(progress.toLong())
                // No D-pad o AbsSeekBar muda o progresso sem chamar start/stopTrackingTouch,
                // então o seek precisa ser aplicado aqui — no toque quem aplica é o onStop.
                if (!dragging) Playback.seekTo(progress.toLong())
            }

            override fun onStartTrackingTouch(seek: SeekBar) {
                dragging = true
                handler.removeCallbacks(hideRunnable)
            }

            override fun onStopTrackingTouch(seek: SeekBar) {
                dragging = false
                Playback.seekTo(seekBar.progress.toLong())
                scheduleHide()
            }
        })

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                // Só o arrasto e o toque duplo fazem algo aqui. Mostrar os controles no
                // `onSingleTapUp` brigava com o `onSingleTapConfirmed`: um toque duplo
                // mostrava a barra e, logo em seguida, o salto a escondia de novo.
                return true
            }

            /**
             * F2: arrastar na horizontal **avança o tempo**, que é o que se espera de um
             * player de vídeo. Antes esse gesto trocava de faixa — e era o gesto mais usado
             * da tela, então "voltar 10 segundos" era impossível.
             *
             * Next/prev continuam nos botões e nas teclas; o toque duplo nas bordas é o
             * salto temporal padrão de player. Pular de faixa por arrasto sem querer é pior.
             */
            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (e1 == null || touchMulti) return false
                val dx = e1.x - e2.x
                val dy = e1.y - e2.y
                // Só horizontal, e só quando ainda não começou: o vertical é do sistema.
                if (abs(dy) > abs(dx)) return false
                if (!scrubbing) {
                    if (abs(dx) < scrubSlopPx) return false
                    scrubbing = true
                    // Congela o cursor: sem isso a posição segue correndo por baixo do dedo e
                    // o texto de tempo mostra um número que não é o que está sendo arrastado.
                    handler.removeCallbacks(hideRunnable)
                    scrubDuration = seekBar.max.toLong()
                    scrubStart = Playback.position
                }
                val total = scrubDuration.coerceAtLeast(1L)
                val delta = (dx * total / scrubWidth).toLong()
                val alvo = (scrubStart + delta).coerceIn(0L, total)
                seekBar.progress = alvo.toInt()
                currentText.text = Helper.formatDuration(alvo)
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                toggleControls()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val w = scrubWidth
                if (w <= 0f) return false
                // Bordas de 1/3 da tela: toque duplo à esquerda volta, à direita avança.
                // No meio não há ação — o toque simples já abre/fecha os controles.
                return when {
                    e.x < w / 3f -> seekBy(-GestureRules.SEEK_STEP_MS)
                    e.x > w * 2f / 3f -> seekBy(GestureRules.SEEK_STEP_MS)
                    else -> false
                }
            }
        })
        findViewById<View>(R.id.vp_root).setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    scrubPointerId = e.getPointerId(0)
                    touchMulti = false
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    touchMulti = true
                    cancelScrub()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (e.pointerCount > 1 || e.findPointerIndex(scrubPointerId) < 0) {
                        touchMulti = true
                        cancelScrub()
                    }
                }
                MotionEvent.ACTION_CANCEL -> cancelScrub()
            }
            val handled = if (touchMulti && e.actionMasked == MotionEvent.ACTION_MOVE) {
                false
            } else {
                detector.onTouchEvent(e)
            }
            // O `onScroll` do detector já reposiciona a barra a cada pixel; o `ACTION_UP`
            // é o que entrega a posição ao motor, porque durante o arrasto ela é só
            // pré-visualização — o vídeo não deve pular 40 vezes enquanto o dedo anda.
            if (e.actionMasked == MotionEvent.ACTION_UP) commitScrub()
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                scrubPointerId = MotionEvent.INVALID_POINTER_ID
                touchMulti = false
            }
            e.actionMasked == MotionEvent.ACTION_DOWN || handled
        }

        // F2b: terceiro modo de entrada — a tela gruda no que a fila já está tocando. Vem
        // primeiro porque os outros dois modos sempre trazem id ou URL; sem nenhum deles e
        // com o extra presente, é um vídeo que chegou pelo "next" da fila única.
        attached = intent.getBooleanExtra(EXTRA_ATTACH, false)
        if (attached) {
            val song = Playback.currentSong
            if (song?.isVideo != true && song?.isStream != true) {
                // Chegou aqui tarde demais (o vídeo já pulou para a música) ou o extra veio
                // sem nada tocando. Sair em silêncio: a mini player está certa e uma tela de
                // vídeo preta não ajuda ninguém.
                finish()
                return
            }
            onScreen = true
            // Quem chama isto é o "next" da fila, então normalmente já está tocando. Se
            // chegou pausado (a pessoa pausou e o vídeo virou o item atual de outro jeito),
            // forçar o play aqui desmentiria o estado do motor na cara dela.
            //
            // F2b: `isPlaying` sozinho não separava "a pessoa parou" de "o Media3 ainda
            // não voltou a tocar depois de trocar de faixa". O vídeo que acabou de virar o
            // item atual cai na segunda — e a tela abria mostrando o vídeo **pausado**, que
            // é o jeito normal de um vídeo aparecer na fila misturada. `pausedDeliberately`
            // distingue as duas: só a pausa de verdade impede o play.
            autoplay = Playback.isPlaying || !Playback.pausedDeliberately
            // A "fila de vídeo" desta tela é a fila inteira do motor: os controles de
            // next/prev precisam saber o tamanho real, e `videoSongs` é o que vários pontos
            // usam para decidir se há vídeo tocando.
            videoSongs = Playback.queue
            index = Playback.index.coerceAtLeast(0)
            if (song.isStream) {
                streamUrl = song.streamUrl
                streamTitle = song.title
            }
            videos = VideoLibrary.all(this).filter { videoSongs.any { s -> s.videoId == it.id } }
            attachToPlaying()
            return
        }

        @Suppress("DEPRECATION")
        val ids = intent.getSerializableExtra(EXTRA_IDS) as? ArrayList<Long> ?: arrayListOf()
        val byId = VideoLibrary.all(this).associateBy { it.id }
        videos = ids.mapNotNull { byId[it] }

        // F2: dois modos de entrada. Ou a tela abre a biblioteca (ids do MediaStore) ou abre
        // uma URL de stream. O stream tem precedência porque não tem id nenhum.
        val url = intent.getStringExtra(EXTRA_STREAM_URL)?.trim()
        if (!url.isNullOrEmpty()) {
            streamUrl = url
            streamTitle = intent.getStringExtra(EXTRA_STREAM_TITLE).orEmpty()
                .ifBlank { getString(R.string.stream_default_title) }
            streamDescription = intent.getStringExtra(EXTRA_STREAM_DESCRIPTION).orEmpty()
            videoChapters = Chapters.parse(FeedParser.stripHtml(streamDescription))
            updateChaptersButton()
            videoSongs = listOf(
                RemoteSongs.stream(
                    url,
                    streamTitle,
                    getString(R.string.tab_videos)
                )
            )
            index = 0
            streamCaptions = intent.getStringArrayListExtra(EXTRA_STREAM_CAPTIONS)
                ?.mapNotNull { parseCaptionExtra(it) }
                .orEmpty()
        } else {
            if (videos.isEmpty()) {
                showError(getString(R.string.video_player_error))
                return
            }
            index = (intent.getIntExtra(EXTRA_INDEX, 0)).coerceIn(0, videos.lastIndex)
            videoSongs = videos.map { it.toSong(getString(R.string.tab_videos)) }
            loadEmbeddedChapters(videos.getOrNull(index))
        }

        // Guarda o que estava tocando para devolver na saída — o motor é único, então lançar
        // o vídeo já corta a música (nada de dois tocadores ao mesmo tempo).
        resumeQueue = Playback.queue
        resumeIndex = Playback.index
        resumePlaying = Playback.isPlaying
        prevShuffle = Playback.shuffle
        prevRepeatAll = Playback.repeatAll
        prevRepeatOne = Playback.repeatOne

        playbackBind = Playback.connect(this) { startVideos() }
        showControls()
    }

    private fun startVideos() {
        if (videoSongs.isEmpty()) return
        // F2b: no modo anexo quem manda é a fila única do app — a tela só mostra. Chamar
        // `Playback.start` aqui recomeçaria a fila de vídeo do zero e apagaria a música que
        // está depois dela na linha do tempo.
        if (attached) {
            render()
            return
        }
        // O vídeo anda como fila normal do motor: repeat-all, sem shuffle nem repeat-one,
        // para "next" avançar em vez de repetir/embaralhar o próprio vídeo.
        Playback.setShuffle(false)
        Playback.setRepeatAll(true)
        Playback.setRepeatOne(false)
        onScreen = true
        Playback.start(videoSongs, index)
        // Tela de vídeo sempre começa com a trilha de vídeo ligada.
        Playback.setVideoTrackEnabled(true)
        render()
    }

    /**
     * F2b — anexa a tela ao motor sem tocar em nada: [PlayerView] no player, listener na
     * activity e desenho do estado atual.
     *
     * Separado do [startVideos] porque aqui não há fila para montar. O listener é o mesmo
     * slot único do resto do app, então é esta tela que passa a desenhar — inclusive se o
     * usuário fechar e outro vídeo entrar no "next" enquanto ela estiver aberta.
     */
    private fun attachToPlaying() {
        Playback.listener = this
        playerView.player = Playback.player
        // Tela de vídeo sempre começa com a trilha de vídeo ligada.
        Playback.setVideoTrackEnabled(true)
        Playback.currentSong?.let { if (it.isVideo) applySubtitle(it) }
        render()
        showControls()
    }

    private fun currentVideoTitle(): String {
        val song = Playback.currentSong
        if (song?.isStream == true) return streamTitle
        if (song?.isVideo == true) {
            val video = videos.firstOrNull { it.id == song.videoId }
            if (video != null) return video.title
        }
        return ""
    }

    private fun render() {
        subtitleBtn.text = if (currentTrackLabel.isEmpty()) getString(R.string.video_subtitle) else currentTrackLabel
        titleView.text = currentVideoTitle().ifBlank { getString(R.string.tab_videos) }
        val dur = Playback.currentSong?.durationMs ?: 0L
        if (dur > 0L) {
            seekBar.max = dur.toInt()
            durationText.text = Helper.formatDuration(dur)
        } else {
            seekBar.max = 1000
        }
        errorView.visibility = View.GONE
        updateState()
    }

    private fun togglePlayback() {
        if (errorView.visibility == View.VISIBLE) return
        if (Playback.isPlaying) Playback.pause() else Playback.play()
        updateState()
    }

    private fun step(delta: Int) {
        if (videoSongs.isEmpty()) return
        // A posição viva é a do motor, não o `index` da activity: o `index` só é setado na
        // criação da tela, então quem já pulei de vídeo e voltasse pelo gesto cairia aqui
        // com o número antigo e o item do fim voltaria a "dar a volta" no lugar errado.
        val current = Playback.index
        // F2b: no modo anexo a fila é a fila única do app, e "dar a volta" aqui significaria
        // saltar do fim da playlist para o começo — que é o repeat que o motor já faz. O
        // next/prev sai direto para o motor, sem o atalho do item único.
        if (!attached) {
            // Stream tem um item só: "next" no fim volta a começo em vez de não fazer nada, que
            // é o que o gesto de arrastar espera de um item só.
            if (delta > 0 && current >= videoSongs.lastIndex) {
                Playback.seekTo(0)
                Playback.play()
                showControls()
                return
            }
        }
        // O `delta` precisa chegar ao motor. Antes o "voltar" — botão e gesto de arrastar
        // para a esquerda — caía no `Playback.next()` abaixo, que só avança: voltar andava
        // para a frente e o gesto parecia não ter efeito nenhum.
        if (delta > 0) Playback.next() else Playback.prev()
        showControls()
    }

    /**
     * F2 — salto fixo de tempo, usado pelo toque duplo nas bordas.
     *
     * Clampa nas pontas: em 3 s de vídeo, "voltar 10" não pode virar posição negativa
     * nem travar o motor.
     */
    private fun seekBy(deltaMs: Long): Boolean {
        // `Playback` não expõe a duração; a barra é quem já recebeu a duração real do
        // motor em `onProgress`, e é a mesma que o usuário está vendo.
        val dur = seekBar.max.toLong()
        if (dur <= 0L) return false
        val alvo = (Playback.position + deltaMs).coerceIn(0L, dur)
        Playback.seekTo(alvo)
        // Os controles precisam aparecer, senão o salto acontece sem feedback nenhum e
        // parece que o toque não fez nada.
        showControls()
        currentText.text = Helper.formatDuration(alvo)
        Toast.makeText(
            this,
            if (deltaMs > 0) "+${deltaMs / 1000}s" else "${deltaMs / 1000}s",
            Toast.LENGTH_SHORT
        ).show()
        return true
    }

    /**
     * F2 — gira a tela entre retrato e paisagem.
     *
     * `SCREEN_ORIENTATION_USER` (e não `SENSOR`) porque o botão precisa ** inverter** o que
     * o usuário está fazendo: com sensor, girar o aparelho de novo desfaria o botão na hora.
     * E `LANDSCAPE` fixo, não o descape do sensor, para o vídeo não virar de cabeça para
     * baixo quando o aparelho for segurado deitado.
     *
     * Não há `ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED` no meio do caminho: sair do
     * estado travado é o que devolve a rotação automática, e é o que o botão de fechar
     * precisa fazer ao voltar para a música.
     */
    private fun toggleOrientation() {
        val paisagem = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (paisagem) {
            ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        }
    }

    /**
     * F2 — a activity sobrevive à rotação (configChanges no manifest), então o layout não
     * é re-inflado. Aqui é que a tela se adapta: alvos maiores e barras mais finas em
     * paisagem, onde a barra de status e a de navegação comem as pontas da tela.
     *
     * Paisagem **não** vira um layout diferente: os mesmos botões, maiores. Duas cópias
     * do layout divergem na primeira alteração de um controle, e o vertical já funciona
     * bem.
     */
    private fun applyOrientation(orientation: Int) {
        val paisagem = orientation == Configuration.ORIENTATION_LANDSCAPE
        val lado = if (paisagem) 64.dp else 48.dp
        for (id in intArrayOf(
            R.id.vp_back, R.id.vp_pip, R.id.vp_rotate, R.id.vp_prev, R.id.vp_next,
            R.id.vp_rewind, R.id.vp_forward, R.id.vp_play, R.id.vp_chapters
        )) {
            findViewById<View>(id)?.let { b ->
                b.layoutParams = b.layoutParams.apply { width = lado; height = lado }
            }
        }
        // Em paisagem a barra de status ocupa a ponta, então o padding fixo de 8dp
        // deixava o botão de voltar colado no notch. some com ela nos dois casos, que é
        // o que o inset-aware faz sozinho.
        topBar.setPadding(0, 0, if (paisagem) 8.dp else 16.dp, 0)
        // O rodapé é onde o polegar fica, então em paisagem ele precisa de respiro da
        // barra de navegação — sem isso o "próximo" cai embaixo do gesto do sistema.
        bottomBar.setPadding(0, 0, 0, if (paisagem) 20.dp else 0)
        titleView.textSize = if (paisagem) 18f else 16f
        applyImmersive(paisagem)
    }

    /**
     * F2 — em paisagem as barras do sistema viram duas faixas pretas nas pontas da tela,
     * e num celular deitado elas comem altura, que é a dimensão que falta. Esconder as
     * duas é o que dá a tela inteira para o vídeo, que é o motivo de girar.
     *
     * Em retrato as barras voltam: retrato é o jeito de navegar o app, e esconder a de
     * navegação ali tira o botão "voltar" sem dar nada em troca.
     *
     * `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` (e não o default) para que um arrasto
     * traga a barra de volta temporariamente em vez de prendê-la na tela.
     */
    private fun applyImmersive(paisagem: Boolean) {
        val controller = androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
        if (paisagem) {
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }

    private val Int.dp: Int
        get() = (this * resources.displayMetrics.density).toInt()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientation(newConfig.orientation)
    }

    /** Gesto cancelado (barra do sistema, interrupção): devolve a barra ao tempo real. */
    private fun cancelScrub() {
        if (!scrubbing) return
        scrubbing = false
        val real = Playback.position
        seekBar.progress = real.coerceIn(0L, seekBar.max.toLong()).toInt()
        currentText.text = Helper.formatDuration(real)
        scheduleHide()
    }

    /** Fim do arrasto: o que o dedo deixou vira a posição real do motor. */
    private fun commitScrub() {
        if (!scrubbing) return
        scrubbing = false
        val alvo = seekBar.progress.toLong()
        Playback.seekTo(alvo)
        currentText.text = Helper.formatDuration(alvo)
        // A barra some sozinha de novo: um arrasto é uma consulta de tempo, não um
        // pedido para deixar a interface aberta.
        scheduleHide()
    }

    /**
     * F2 — botão de velocidade. Percorre os passos de [PlaybackSpeeds] e persiste.
     *
     * O rótulo mostra o valor **escolhido**, não o efetivo: com o modo dance ligado o
     * efetivo é 1,12x maior, e mostrar esse número aqui faria o botão pular passos que
     * ninguém pediu (1x → 1,4x). O que o usuário escolheu é o que ele reconhece.
     */
    private fun cycleSpeed() {
        val escolhido = Playback.cycleVideoSpeed()
        speedView.text = PlaybackSpeeds.label(escolhido)
        // F5 · a Virgin ganha voz: anuncia o passo novo e, quem mexe muito, ganha o comentário.
        Settings.bumpSpeedUses(this)
        val fan = Settings.speedUses(this) >= Settings.SPEED_FAN_THRESHOLD
        com.pulsa.player.dj.DjAnnounce.speak(
            this,
            if (fan) getString(R.string.dj_voice_speed_fan)
            else getString(R.string.dj_voice_speed, PlaybackSpeeds.speech(escolhido))
        )
        // Os controles precisam aparecer, senão o número troca sozinho e parece não ter
        // acontecido nada.
        showControls()
    }

    /**
     * Capítulos do vídeo longo: a descrição do PeerTube já traz o índice "00:00 ...", então
     * o parser é o mesmo do podcast ([Chapters]). Tocar num capítulo usa o
     * [ChapterSheetFragment] existente, que pula direto com `Playback.seekTo`.
     */
    private fun showChapters() {
        val chapters = allChapters()
        if (chapters.isEmpty()) {
            Toast.makeText(this, R.string.video_chapters_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val duration = Playback.currentSong?.durationMs?.takeIf { it > 0L }
            ?: seekBar.max.toLong()
        ChapterSheetFragment.show(
            supportFragmentManager,
            chapters,
            Playback.position,
            duration,
            videoKey = currentVideoKey
        )
        showControls()
    }

    /**
     * Os capítulos do vídeo: o índice da descrição (PeerTube) **e** o índice embutido no
     * arquivo (MKV/MP4).
     *
     * Os dois são "capítulo", então entram na mesma folha e na mesma ordem por tempo. Quando
     * os dois existem, a descrição vem primeiro só porque ela é a que a pessoa reconhece;
     * a lista é ordenada por instante, então a ordem final é a do tempo.
     */
    private fun allChapters(): List<Chapter> {
        val all = videoChapters + embeddedChapters
        return all.sortedBy { it.startMs }
    }

    /** O botão de capítulos só aparece quando há índice de verdade. */
    private fun updateChaptersButton() {
        findViewById<View>(R.id.vp_chapters)?.visibility =
            if (allChapters().isEmpty()) View.GONE else View.VISIBLE
    }

    /**
     * Lê os capítulos embutidos no arquivo do vídeo local.
     *
     * O arquivo pode ser grande (e o `moov` do MP4 pode estar no fim dele), então a leitura
     * acontece em background e o botão só aparece quando o índice foi encontrado. Um vídeo
     * sem índice não ganha botão — botão que abre folha vazia é pior do que botão nenhum.
     */
    private fun loadEmbeddedChapters(video: Video?) {
        embeddedChapters = emptyList()
        currentVideoKey = video?.path.orEmpty()
        val path = video?.path?.takeIf { it.isNotBlank() } ?: return
        Pool.post {
            val found = runCatching { ChapterFiles.read(File(path)) }.getOrDefault(emptyList())
            val titled = found.map {
                if (it.title.isBlank()) it.copy(title = Chapters.formatTime(it.startMs)) else it
            }
            Pool.onUi {
                if (!isFinishing && !isDestroyed) {
                    embeddedChapters = titled
                    updateChaptersButton()
                }
            }
        }
    }

    override fun onSpeedChanged(speed: Float) {
        // A faixa mudou de tipo (música → vídeo na fila misturada) ou o dance mudou: o
        // botão reflete o que está valendo agora.
        if (!::speedView.isInitialized) return
        speedView.text = PlaybackSpeeds.label(speed)
    }

    override fun onSongChanged(song: Song?, index: Int) {
        if (song?.isVideo != true && song?.isStream != true) {
            // F2b: no modo anexo a fila é misturada, então o item atual deixa de ser vídeo
            // com frequência — o vídeo acabou e a música seguinte entrou. A tela só serve
            // para vídeo: ficar aberta com a área preta enquanto a música toca é pior do
            // que voltar para o app, que é para onde a pessoa vai de qualquer jeito.
            if (attached) finish()
            return
        }
        render()
        // Cada video tem sua legenda: reavalia no START, senão a legenda do video
        // anterior ficaria desenhada no seguinte (e alguns nem tem legenda nenhuma).
        // Stream remoto não tem arquivo de lado no MediaStore, então só o que o
        // usuário escolheu (SubtitleConfig) entra — o resto fica vazio.
        applySubtitle(song)
        // O mesmo vale para o índice: o capítulo embutido é do **arquivo** que está
        // tocando, então trocar de vídeo troca o índice (e a chave do marcador).
        val current = videos.firstOrNull { it.id == song?.videoId }
        if (current != null && current.path != currentVideoKey) {
            loadEmbeddedChapters(current)
        }
    }

    /**
     * Aplica a legenda escolhida ao item que está tocando.
     *
     * Ordem de prioridade: o que o usuário escolheu ([SubtitleConfig]) substitui a de
     * convenção de nome ([Subtitles.attach]). Sem config salva, vale a convenção — o
     * comportamento antigo, que é o caso comum. Sem nenhuma das duas, o item fica sem
     * legenda e nada acontece.
     *
     * A busca toca o disco (MediaStore) e o load por link toca a rede, então vai para a
     * `Pool`. Só trocamos o item se ainda for o MESMO: senão a legenda do vídeo
     * anterior entraria no seguinte, e o `MediaItem` novo seria sobrescrito por um velho.
     */
    private fun applySubtitle(song: Song) {
        val player = Playback.player
        if (player == null) return
        val before = player.currentMediaItem?.localConfiguration?.uri
        val ctx = applicationContext
        val mediaId = song.id
        Pool.post {
            val withTrack = runCatching {
                val base = player.currentMediaItem ?: return@runCatching null
                // Base sem legenda: a convenção primeiro, e a config por cima.
                val withAuto = Subtitles.attach(ctx, base) ?: base
                SubtitleConfig.apply(ctx, withAuto, mediaId)
            }.getOrNull()
            Pool.onUi {
                if (isFinishing || isDestroyed) return@onUi
                if (player.currentMediaItem?.localConfiguration?.uri != before) return@onUi
                // `withTrack` pode ser o mesmo item (sem legenda nenhuma) — nesse caso não
                // troca nada, para não reiniciar a decodificação à toa.
                if (withTrack == null || withTrack == player.currentMediaItem) return@onUi
                player.replaceMediaItem(player.currentMediaItemIndex, withTrack)
                updateSubtitleLabel()
            }
        }
    }

    /**
     * Rótulo do botão: "CC" com uma trilha, "CC 2" com duas. Sem trilha nenhuma fica só
     * "Legenda" — que é o convite a abrir o diálogo e carregar uma.
     */
    private fun updateSubtitleLabel() {
        val n = runCatching {
            Playback.player?.currentMediaItem?.localConfiguration?.subtitleConfigurations?.size ?: 0
        }.getOrDefault(0)
        currentTrackLabel = if (n > 1) getString(R.string.video_subtitle_count, n) else ""
        if (::subtitleBtn.isInitialized) {
            subtitleBtn.text = currentTrackLabel.ifEmpty { getString(R.string.video_subtitle) }
        }
    }

    private fun applySubtitleStyle() {
        if (!::playerView.isInitialized) return
        val view = playerView.subtitleView ?: return
        val style = SubtitleConfig.style(this)
        val fraction = when (style.textSize) {
            0 -> 0.04f
            2 -> 0.07f
            else -> 0.055f
        }
        view.setFractionalTextSize(fraction)
        val background = if (style.highContrast) Color.BLACK else Color.TRANSPARENT
        view.setStyle(
            CaptionStyleCompat(
                Color.WHITE,
                background,
                Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                Color.BLACK,
                Typeface.DEFAULT_BOLD
            )
        )
    }

    private fun showSubtitleStyleDialog() {
        val current = SubtitleConfig.style(this)
        val labels = arrayOf(
            getString(R.string.video_subtitle_style_small),
            getString(R.string.video_subtitle_style_medium),
            getString(R.string.video_subtitle_style_large),
            getString(
                if (current.highContrast) R.string.video_subtitle_style_contrast_off
                else R.string.video_subtitle_style_contrast_on
            )
        )
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.video_subtitle_style)
            .setItems(labels) { d, which ->
                if (which in 0..2) {
                    SubtitleConfig.saveStyle(this, current.copy(textSize = which))
                } else {
                    SubtitleConfig.saveStyle(this, current.copy(highContrast = !current.highContrast))
                }
                applySubtitleStyle()
                d.dismiss()
            }
            .show()
    }

    /**
     * Diálogo da legenda: **Automático** (a de convenção de nome) e **Normal** (a que você
     * carregou por link ou arquivo), mais desligar. Tudo é aplicado na hora no player
     * atual, com `replaceMediaItem`, para não perder a posição do vídeo.
     */
    private fun showSubtitleDialog(song: Song) {
        val ctx = this
        val player = Playback.player
        val base = player?.currentMediaItem ?: run {
            Toast.makeText(ctx, R.string.video_subtitle_none, Toast.LENGTH_SHORT).show()
            return
        }
        val mediaId = song.id
        val saved = SubtitleConfig.tracks(ctx, mediaId)
        val autoUri = runCatching { Subtitles.autoUri(ctx, base) }.getOrNull()

        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        labels += getString(R.string.video_subtitle_off)
        actions += { applyTrackChoice(base, emptyList()) }

        if (autoUri != null) {
            labels += getString(R.string.video_subtitle_auto, displayName(autoUri))
            actions += {
                applyTrackChoice(
                    base,
                    listOf(
                        Subtitles.Loaded(
                            autoUri,
                            Subtitles.mimeOfName(autoUri.lastPathSegment.orEmpty()),
                            Subtitles.languageFrom(autoUri.lastPathSegment.orEmpty())
                        )
                    )
                )
            }
        }
        saved.forEach { track ->
            labels += getString(R.string.video_subtitle_manual, track.label)
            actions += { applyTrackChoice(base, listOf(track.toLoaded())) }
        }
        // As do PeerTube entram junto das "Normais": para o usuário é a mesma coisa
        // (uma legenda que ele escolheu), e o `autoGenerated` é transparente no WebVTT.
        streamCaptions.forEach { cap ->
            val track = SubtitleConfig.Track(
                cap.url,
                MimeTypes.TEXT_VTT,
                cap.label,
                cap.language.ifBlank { "pt" }
            )
            labels += getString(R.string.video_subtitle_manual, cap.label)
            actions += {
                applyTrackChoice(base, listOf(track.toLoaded()))
                SubtitleConfig.save(ctx, mediaId, listOf(track))
            }
        }
        if (saved.isNotEmpty()) {
            labels += getString(R.string.video_subtitle_clear)
            actions += {
                SubtitleConfig.clear(ctx, mediaId)
                applyTrackChoice(base, emptyList())
            }
        }

        labels += getString(R.string.video_subtitle_find_time)
        actions += { promptSubtitleTime(song) }
        labels += getString(R.string.video_subtitle_as_lyrics)
        actions += { showSubtitleAsLyrics(song) }
        labels += getString(R.string.video_subtitle_from_url)
        actions += { promptSubtitleUrl(song) }
        labels += getString(R.string.video_subtitle_from_file)
        actions += { pickSubtitleLauncher.launch(SubtitleConfig.MIME_FILTER) }
        labels += getString(R.string.video_subtitle_style)
        actions += { showSubtitleStyleDialog() }
        labels += getString(R.string.close)
        actions += { }

        com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.video_subtitle)
            .setItems(labels.toTypedArray()) { d, which -> actions[which].invoke(); d.dismiss() }
            .show()
    }

    /**
     * Troca as trilhas de legenda do item **que está tocando** e salva a escolha.
     *
     * `replaceMediaItem` e não `setMediaItems`: o primeiro mantém posição e fila, o segundo
     * jogaria o vídeo de volta ao segundo zero — trocar legenda não pode custar a hora aonde
     * a pessoa parou.
     */
    private fun applyTrackChoice(base: MediaItem, tracks: List<Subtitles.Loaded>) {
        val player = Playback.player ?: return
        val song = Playback.currentSong ?: return
        // Lista vazia significa "desligado", e aí tem que remover as trilhas de verdade.
        // Não dá para passar a lista vazia para o [Subtitles.withSubtitle] e esperar: ele
        // devolve o item intacto, e o item intacto ainda tem a legenda antiga ligada.
        val target = if (tracks.isEmpty()) {
            base.buildUpon().setSubtitleConfigurations(emptyList()).build()
        } else {
            Subtitles.withSubtitle(base, tracks)
        }
        player.replaceMediaItem(player.currentMediaItemIndex, target)
        if (tracks.isEmpty()) {
            SubtitleConfig.clear(this, song.id)
        } else {
            SubtitleConfig.save(this, song.id, tracks.map {
                SubtitleConfig.Track(
                    it.uri.toString(),
                    it.mimeType,
                    displayName(it.uri),
                    it.language
                )
            })
        }
        updateSubtitleLabel()
        Toast.makeText(this, R.string.video_subtitle_applied, Toast.LENGTH_SHORT).show()
    }

    /**
     * Troca o item por um já pronto, como o que [Subtitles.attachFromUrl] devolve.
     *
     * Separado do [applyTrackChoice] porque aqui o `MediaItem` já vem com a trilha dentro:
     * passar por ele com lista vazia apagaria justamente a legenda que foi baixada.
     */
    private fun applyPreparedItem(item: MediaItem) {
        val player = Playback.player ?: return
        player.replaceMediaItem(player.currentMediaItemIndex, item)
        updateSubtitleLabel()
    }

    private fun currentSubtitleTrack(song: Song): Subtitles.Loaded? {
        SubtitleConfig.tracks(this, song.id).firstOrNull()?.let { return it.toLoaded() }
        val base = Playback.player?.currentMediaItem ?: return null
        val auto = runCatching { Subtitles.autoUri(this, base) }.getOrNull()
        if (auto != null) {
            return Subtitles.Loaded(
                auto,
                Subtitles.mimeOfName(auto.lastPathSegment.orEmpty()),
                Subtitles.languageFrom(auto.lastPathSegment.orEmpty())
            )
        }
        return streamCaptions.firstOrNull()?.let { cap ->
            Subtitles.Loaded(
                Uri.parse(cap.url),
                MimeTypes.TEXT_VTT,
                cap.language.ifBlank { "pt" }
            )
        }
    }

    private fun promptSubtitleTime(song: Song) {
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.video_subtitle_time_hint)
            setSingleLine()
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.video_subtitle_find_time)
            .setView(input)
            .setPositiveButton(R.string.video_subtitle_time_go) { _, _ ->
                val raw = input.text?.toString().orEmpty()
                val target = Chapters.timeMs(raw)
                if (target == null) {
                    Toast.makeText(this, R.string.video_subtitle_time_bad, Toast.LENGTH_SHORT).show()
                } else {
                    searchSubtitleTime(song, target)
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun searchSubtitleTime(song: Song, targetMs: Long) {
        val loaded = currentSubtitleTrack(song)
        if (loaded == null) {
            Toast.makeText(this, R.string.video_subtitle_none, Toast.LENGTH_SHORT).show()
            return
        }
        val key = QueueKey.encode(song)
        Pool.post {
            val hit = SubtitleCues.nearest(Subtitles.readLines(applicationContext, loaded), targetMs)
            Pool.onUi {
                if (isFinishing || isDestroyed) return@onUi
                if (!QueueKey.sameType(Playback.currentKey, key)) return@onUi
                if (hit == null) {
                    Toast.makeText(this, R.string.video_subtitle_time_none, Toast.LENGTH_SHORT).show()
                } else {
                    Playback.seekTo(hit.timeMs)
                    Toast.makeText(
                        this,
                        getString(R.string.video_subtitle_time_found, Chapters.formatTime(hit.timeMs), hit.text.take(90)),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun showSubtitleAsLyrics(song: Song) {
        val loaded = currentSubtitleTrack(song)
        if (loaded == null) {
            Toast.makeText(this, R.string.video_subtitle_none, Toast.LENGTH_SHORT).show()
            return
        }
        val key = QueueKey.encode(song)
        Pool.post {
            val lines = Subtitles.readLines(applicationContext, loaded)
                .map { Lyrics.Line(it.timeMs, it.text) }
            Pool.onUi {
                if (isFinishing || isDestroyed) return@onUi
                if (!QueueKey.sameType(Playback.currentKey, key)) return@onUi
                if (lines.isEmpty()) {
                    Toast.makeText(this, R.string.video_subtitle_failed, Toast.LENGTH_SHORT).show()
                    return@onUi
                }
                startActivity(
                    Intent(this, NowPlayingActivity::class.java).putExtra(
                        NowPlayingActivity.EXTRA_CAPTION_LYRICS,
                        lines.map(Lyrics::encodeCaptionLine).toTypedArray()
                    )
                )
            }
        }
    }

    /** Pede o link do `.srt`/`.vtt` e baixa. */
    private fun promptSubtitleUrl(song: Song) {
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.video_subtitle_url_hint)
            setSingleLine()
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.video_subtitle_from_url)
            .setView(input)
            .setPositiveButton(R.string.video_stream_play) { _, _ ->
                val url = input.text?.toString()?.trim().orEmpty()
                if (url.isEmpty()) return@setPositiveButton
                downloadSubtitle(song, url)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Baixa a legenda por link e aplica. A rede acontece na `Pool`. */
    private fun downloadSubtitle(song: Song, url: String) {
        val player = Playback.player
        val base = player?.currentMediaItem ?: return
        val before = base.localConfiguration?.uri
        Toast.makeText(this, R.string.video_subtitle_downloading, Toast.LENGTH_SHORT).show()
        Pool.post {
            val updated = Subtitles.attachFromUrl(applicationContext, base, url)
            Pool.onUi {
                if (isFinishing || isDestroyed) return@onUi
                if (player.currentMediaItem?.localConfiguration?.uri != before) return@onUi
                if (updated == null) {
                    Toast.makeText(this, R.string.video_subtitle_failed, Toast.LENGTH_LONG).show()
                    return@onUi
                }
                applyPreparedItem(updated)
                // A extensão vem do link, não da resposta: a API do PeerTube serve `.vtt` e
                // alguns servidores devolvem `.srt` no mesmo campo, então o que vale é o
                // endereço que a pessoa digitou.
                val ext = Subtitles.extOf(url) ?: "srt"
                val mime = if (ext == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                val song2 = Playback.currentSong
                if (song2 != null) {
                    SubtitleConfig.save(
                        this, song2.id,
                        listOf(
                            SubtitleConfig.Track(
                                url,
                                mime,
                                displayName(Uri.parse(url)),
                                Subtitles.languageFrom(url)
                            )
                        )
                    )
                }
                Toast.makeText(this, R.string.video_subtitle_applied, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** `.srt` escolhido pelo seletor do sistema: usa a `content://` como está. */
    private fun onSubtitlePicked(uri: Uri) {
        val player = Playback.player ?: return
        val base = player.currentMediaItem ?: return
        // O `OpenDocument` pede permissão persistente, mas ela só é **retida** se alguém
        // chamar `takePersistableUriPermission`. Sem esta linha o `content://` salvo
        // funciona na hora e morre no próximo reinício do aparelho — a legenda escolhida
        // sumiria sozinha, e a culpa pareceria do app.
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val ext = Subtitles.extOf(uri.lastPathSegment.orEmpty()) ?: "srt"
        // O terceiro campo de `Loaded` é `language`, não rótulo: o nome do arquivo é
        // guardado pelo `applyTrackChoice`, e aqui só interessa o idioma.
        val loaded = Subtitles.Loaded(
            uri,
            if (ext == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP,
            Subtitles.languageFrom(uri.lastPathSegment.orEmpty())
        )
        applyTrackChoice(base, listOf(loaded))
    }

    /**
     * Desmonta uma trilha que veio no extra da intent.
     *
     * `\n` separa os campos porque o rótulo do PeerTube é texto livre e pode ter espaços,
     * mas nunca quebra de linha. linhas a menos são uma intent velha/ corrompida: melhor
     * descartar a trilha do que oferecer um item que quebra ao tocar.
     */
    private fun parseCaptionExtra(raw: String): PeerTube.Caption? {
        val parts = raw.split('\n')
        if (parts.size < 2) return null
        val url = parts[0].trim()
        val label = parts[1].trim()
        if (url.isEmpty() || label.isEmpty()) return null
        return PeerTube.Caption(url = url, label = label, language = parts.getOrNull(2)?.trim().orEmpty())
    }

    private fun displayName(uri: Uri): String =
        runCatching { uri.lastPathSegment?.substringBeforeLast('.').orEmpty() }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty()

    override fun onPlayStateChanged(isPlaying: Boolean) {
        updateState()
    }

    override fun onProgress(positionMs: Long, durationMs: Long) {
        // `scrubbing` é o arrasto do dedo; `dragging` é o SeekBar. Os dois precisam
        // segurar o cursor, senão o progresso que chega a cada tique repõe a barra no
        // meio do gesto e o dedo "briga" com o vídeo.
        if (dragging || scrubbing) return
        if (durationMs > 0L) {
            seekBar.max = durationMs.toInt()
            durationText.text = Helper.formatDuration(durationMs)
        }
        seekBar.progress = positionMs.toInt().coerceIn(0, seekBar.max)
        currentText.text = Helper.formatDuration(positionMs)
    }

    override fun onTrackError(song: Song?) {
        if (song?.isVideo == true) showError(getString(R.string.video_player_error))
    }

    private fun updateState() {
        if (errorView.visibility == View.VISIBLE) {
            loading.visibility = View.GONE
            return
        }
        val p = Playback.player
        val playing = Playback.isPlaying
        val buffering = p?.playbackState == Player.STATE_IDLE || p?.playbackState == Player.STATE_BUFFERING
        loading.visibility = if (buffering) View.VISIBLE else View.GONE
        playBtn.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        if (playing) scheduleHide()
    }

    private fun showError(msg: String) {
        loading.visibility = View.GONE
        errorView.visibility = View.VISIBLE
        errorView.text = msg
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    /**
     * Modo TV: sem toque, os controles precisam ser alcançáveis pelo D-pad e as teclas de
     * mídia do controle precisam agir direto, sem o usuário navegar até o botão.
     *
     * PiP e rotação não existem na TV: esconder evita dois botões mortos disputando foco.
     */
    private fun setupTv() {
        if (!UiMode.isTv(this)) return
        listOf(
            R.id.vp_back, R.id.vp_prev, R.id.vp_next, R.id.vp_rewind, R.id.vp_forward,
            R.id.vp_play, R.id.vp_subtitle, R.id.vp_speed, R.id.vp_chapters
        ).forEach { id ->
            findViewById<View>(id)?.let { v ->
                TvFocus.apply(v)
                v.isFocusable = true
                v.isFocusableInTouchMode = true
            }
        }
        TvFocus.apply(seekBar)
        seekBar.isFocusable = true
        seekBar.isFocusableInTouchMode = true
        findViewById<View>(R.id.vp_pip)?.visibility = View.GONE
        findViewById<View>(R.id.vp_rotate)?.visibility = View.GONE
        playBtn.post { if (!isFinishing) playBtn.requestFocus() }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!UiMode.isTv(this)) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                togglePlayback()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                step(1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                step(-1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekBy(GestureRules.SEEK_STEP_MS)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekBy(-GestureRules.SEEK_STEP_MS)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                // Controles escondidos: o D-pad "acorda" a interface em vez de mover um foco
                // invisível. Esquerda/direita mantém o salto de 15 s do toque duplo.
                if (topBar.visibility != View.VISIBLE) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> seekBy(-GestureRules.SEEK_STEP_MS)
                        KeyEvent.KEYCODE_DPAD_RIGHT -> seekBy(GestureRules.SEEK_STEP_MS)
                        else -> showControls()
                    }
                    playBtn.requestFocus()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun toggleControls() {
        if (topBar.visibility == View.VISIBLE) hideControls() else showControls()
    }

    private fun showControls() {
        topBar.visibility = View.VISIBLE
        bottomBar.visibility = View.VISIBLE
        updateState()
        if (Playback.isPlaying) scheduleHide()
    }

    private fun hideControls() {
        if (errorView.visibility == View.VISIBLE || !Playback.isPlaying) return
        // Na TV o foco não pode sumir junto com a barra: se algum controle está focado, os
        // controles ficam abertos até o usuário sair deles.
        if (UiMode.isTv(this) && (topBar.findFocus() != null || bottomBar.findFocus() != null)) return
        topBar.visibility = View.GONE
        bottomBar.visibility = View.GONE
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, HIDE_DELAY)
    }

    /**
     * Entra (ou sai) do Picture-in-Picture.
     *
     * O toque do botão chama [togglePip] explicitamente; o gesto do sistema (arrastar o vídeo
     * pro canto, ou o botão do player do Android) chega por [onUserLeaveHint] /
     * [onPictureInPictureModeChanged]. No gesto do sistema nós só *autorizamos* — quem entra
     * de fato é o framework, senão a activity tentaria se reduzir duas vezes.
     */
    private fun togglePip() {
        if (isInPictureInPictureMode) {
            // Sai do PiP voltando a tela cheia; o vídeo segue tocando. Usa o
            // onPictureInPictureModeChanged(boolean, Configuration) com a config real.
            pipWanted = false
            onPictureInPictureModeChanged(false, resources.configuration)
        } else if (supportsPiP()) {
            pipWanted = true
            try {
                enterPictureInPictureMode(pipParams())
            } catch (e: IllegalStateException) {
                //alguns ROMs recusam fora de fullscreen; nesse caso seguimos fullscreen
                CrashLogger.writeLog(this, "PIP recusado: $e")
            }
        } else {
            Toast.makeText(this, R.string.video_pip_unsupported, Toast.LENGTH_SHORT).show()
        }
    }

    private fun supportsPiP(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.N || packageManager.hasSystemFeature(
            PackageManager.FEATURE_PICTURE_IN_PICTURE
        )

    private fun pipParams(): PictureInPictureParams {
        // O `Video` do modelo não guarda largura/altura, então pegamos o tamanho real do
        // vídeo que o player já decodificou. Antes do primeiro frame (ou para um áudio
        // escapado na fila) cai no 16:9, que é o formato de vídeo mais comum e nunca
        // deixa o PiP esticado.
        val ratio = Playback.player?.videoSize?.let { size ->
            if (size.width > 0 && size.height > 0) {
                size.width.toFloat() / size.height
            } else null
        } ?: (16f / 9f)
        return PictureInPictureParams.Builder()
            .setAspectRatio(
                android.util.Rational(
                    (ratio * 1000).toInt().coerceIn(420, 2390),
                    1000
                )
            )
            .build()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Autoriza o sistema a reduzir quando o usuário sair (botão home/recente).
        //
        // Só depois que o PiP foi pedido explicitamente pelo botão (pipWanted). Sem essa
        // trava, `onUserLeaveHint` dispara a cada saída da activity — abrir o WhatsApp,
        // trocar de aba, tocar numa notificação — e o vídeo cairia no cantinho sozinho,
        // que não é o que o usuário pediu nem o que o Youtube faz.
        if (pipWanted && videoSongs.isNotEmpty() && Playback.isPlaying && supportsPiP()) {
            try {
                setPictureInPictureParams(pipParams())
            } catch (e: IllegalStateException) {
                CrashLogger.writeLog(this, "PIP params recusado: $e")
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPipMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPipMode, newConfig)
        if (isInPipMode) {
            // Esconde as barras direto, sem passar por hideControls(): aquele método volta
            // cedo quando o player está pausado, e esconder as barras dentro da janela
            // minúscula do PiP ocupa metade dela. Aqui não há como pausado ser erro —
            // pausado no PiP é um estado legítimo.
            handler.removeCallbacks(hideRunnable)
            topBar.visibility = View.GONE
            bottomBar.visibility = View.GONE
        } else {
            // Voltou a tela cheia — reanexar o surface e mostrar as barras de novo.
            handler.removeCallbacks(hideRunnable)
            playerView.player = Playback.player
            render()
            // Voltando do PiP, a legenda foi solta no onStop: religa.
            Playback.currentSong?.let { if (it.isVideo) applySubtitle(it) }
            if (Playback.isPlaying) scheduleHide()
        }
    }

    override fun onResume() {
        super.onResume()
        // Volta a manter a tela acesa: o onStop limpa a flag ao sair (inclusive para o PiP).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // F2: o rótulo da velocidade é lido do `Settings`, então precisa ser reposto ao
        // voltar para a tela — inclusive quando ela foi aberta em modo anexo por um
        // vídeo que já estava tocando a 1,5x, e nesse caso abriram-se os controles com
        // "1x" por baixo de um vídeo correndo a 1,5x.
        if (::speedView.isInitialized) {
            speedView.text = PlaybackSpeeds.label(Settings.videoSpeed(this))
        }
        // F2: ao voltar do background o sistema pode ter trazido as barras de volta (um
        // arrasto do usuário esconde-as só temporariamente), e o vídeo ficaria espremido
        // de novo sem ninguém ter pedido. Reaplica a orientação em vez de confiar no
        // estado que ficou.
        applyOrientation(resources.configuration.orientation)
        // A condição é `videoSongs`, não `videos`: stream (F2) não tem id do MediaStore, então
        // `videos` fica vazio e esta tela nunca anexava o player — o áudio saía (o player toca
        // sozinho, sem surface) e o vídeo não, porque não havia nem `PlayerView.player`
        // nem `onSongChanged` para renderizar. A tela abria, o áudio tocava, e a área de
        // vídeo ficava preta. Checagem equivalente em onPause/onDestroy.
        if (videoSongs.isNotEmpty() && !finished) {
            Playback.listener = this
            playerView.player = Playback.player
            if (autoplay) Playback.play()
            render()
            // Recomecando, religa a legenda do video que ja esta tocando.
            Playback.currentSong?.let { if (it.isVideo) applySubtitle(it) }
        }
    }

    override fun onPause() {
        handler.removeCallbacks(hideRunnable)
        if (Playback.listener === this) Playback.listener = null
        // Em PiP a activity fica em pausa mas o vídeo TEM de continuar tocando. Por isso o
        // pause e o clear do surface são pulados quando estamos no modo PiP — pausar aqui
        // mataria justamente o recurso que o usuário pediu.
        if (isInPictureInPictureMode) {
            super.onPause()
            return
        }
        playerView.player = null
        // F2b: no modo anexo a tela é só um visor da fila, e a fila continua sozinha. Pausar
        // aqui mataria a música que está tocando por baixo da fila misturada — e "saiu da
        // tela do vídeo" é justamente o gesto de voltar para o app, não um pedido de pausa.
        if (videoSongs.isNotEmpty() && !attached) {
            autoplay = Playback.isPlaying
            Playback.pause()
        }
        super.onPause()
    }

    override fun onStop() {
        if (Playback.listener === this) Playback.listener = null
        // KEEP_SCREEN_ON só faz sentido com a tela de vídeo na mão. Em PiP deixava a tela
        // acesa o tempo todo; e a flag é do lado do SO, então sobreviveria à activity.
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
    }

    override fun onDestroy() {
        // Fechar o PiP (arrastando pra fora) mata a activity. Sem esta guarda, o
        // onDestroy restaurava a fila da música ou dava Playback.stop(), e o vídeo
        // MORRIA junto — um player que não sobrevive ao PiP não serve pra nada.
        // O destino correto é voltar pro app em tela cheia, com o vídeo tocando.
        val leftForMusic = closingForMusic.get()
        finished = true
        handler.removeCallbacks(hideRunnable)
        if (Playback.listener === this) Playback.listener = null
        playerView.player = null
        playbackBind?.let { Playback.release(it) }
        playbackBind = null
        // F2b: o modo anexo não mexe em shuffle/repeat nem devolve fila — quem toca é a fila
        // única do app e o repeat dela é o do usuário. Mexer aqui trocaria o repeat de quem
        // estava ouvindo música só por ter aberto a tela do vídeo.
        //
        // `onScreen` é zerado **antes** dos dois retornos: ele é a trava contra uma segunda
        // tela de vídeo, e valem os dois modos de entrada. Marcando só no anexo, um vídeo
        // aberto pela biblioteca deixava a trava livre, e o `showPlaying` do `onSongChanged`
        // podia abrir outra tela de vídeo por cima desta.
        onScreen = false
        if (attached) {
            super.onDestroy()
            return
        }
        Playback.setShuffle(prevShuffle)
        Playback.setRepeatAll(prevRepeatAll)
        Playback.setRepeatOne(prevRepeatOne)
        if (leftForMusic) {
            // F2: a rotação é travada por `setRequestedOrientation` enquanto esta tela
            // existe, e a activity **não** morre ao girar (configChanges), então a trava
            // sobrevive à rotação — que é o objetivo. Mas a trava também sobreviveria à
            // activity: sem desfazer aqui, a próxima tela do app abriria deitada por ter
            // herdado a orientação pedida por uma tela que já foi embora.
            //
            // Só no caminho "voltar para a música": fechar o PiP mantém a trava, porque
            // a activity volta a abrir em tela cheia e o vídeo continua tocando.
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            val current = Playback.currentSong
            val videoContent = (current?.isVideo == true || current?.isStream == true)
            if (videoContent) {
                // Item 30x — retorno ao áudio ao fechar o vídeo: mesma sessão, mesma posição,
                // só desliga a trilha de vídeo. Não recomeça a fila antiga nem para, para o
                // conteúdo continuar na mini player como áudio. Tocar na mini player reabre
                // a tela de vídeo (que reabilita a trilha de vídeo em attachToPlaying/startVideos).
                Playback.setVideoTrackEnabled(false)
            } else {
                // Só o "voltar" da tela cheia devolve a fila da música. Fechar o PiP é o
                // contrário: o usuário quer CONTINUAR no vídeo.
                //
                // F2b: "devolve a fila da música" só faz sentido quando HÁ uma. O vídeo é
                // aberto pela biblioteca com `Playback.start`, que substitui a fila do motor,
                // e a fila anterior é guardada em `resumeQueue` para voltar no fim. Quando nada
                // estava tocando, essa fila guardada está vazia — e a ramificação de baixo caía
                // no `Playback.stop()`, que derrubava o vídeo junto. Resultado: sair do vídeo
                // deixava o app em silêncio, sem mini player, como se nada estivesse tocando,
                // mesmo com o vídeo na tela.
                //
                // Sem fila para devolver, o certo é o comportamento do modo anexo: o vídeo
                // continua na mini player (o áudio tocando, a miniatura no quadrado), e tocar
                // nele reabre a tela de vídeo.
                //
                // Só toca se não foi uma pausa pedida: quem parou o vídeo e depois saiu quer
                // que ele continue parado na mini player, não que o app volte a fazer barulho
                // sozinho.
                if (resumeQueue.isEmpty()) {
                    if (!Playback.pausedDeliberately) Playback.play()
                } else if (resumePlaying) {
                    Playback.start(resumeQueue, resumeIndex.coerceAtLeast(0))
                } else {
                    Playback.stop()
                }
            }
        }
        super.onDestroy()
    }
}