package com.pulsa.player.ui

import android.os.Bundle

import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.pulsa.player.R
import com.pulsa.player.core.CrashLogger
import com.pulsa.player.data.ArtLoader
import com.google.android.gms.cast.framework.CastButtonFactory
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.playback.Playback
import com.pulsa.player.playback.PlaybackSpeeds
import com.pulsa.player.dj.DjAnnounce
import com.pulsa.player.audio.Ambient
import com.pulsa.player.audio.AudioFx
import com.pulsa.player.core.Helper
import com.pulsa.player.playback.QueueKey
import com.pulsa.player.sync.Lyrics
import com.pulsa.player.sync.LyricsTranslator
import com.pulsa.player.dj.AvatarFavorites
import com.pulsa.player.core.Settings
import com.pulsa.player.audio.SleepTimer
import com.pulsa.player.core.Pool
import com.pulsa.player.podcast.Chapters
import com.pulsa.player.podcast.PodcastDb
import com.pulsa.player.util.GestureRules
import com.pulsa.player.util.GestureSwipeListener

class NowPlayingFragment : Fragment() {

    private var art: ImageView? = null
    private var titleView: TextView? = null
    private var artistView: TextView? = null
    private var seekBar: SeekBar? = null
    private var currentView: TextView? = null
    private var durationView: TextView? = null
    private var playButton: FloatingActionButton? = null
    private var shuffleView: ImageView? = null
    private var repeatView: ImageView? = null
    private var likeView: ImageView? = null
    private var sleepButton: com.google.android.material.button.MaterialButton? = null
    private var ambientButton: com.google.android.material.button.MaterialButton? = null
    private var abButtonA: com.google.android.material.button.MaterialButton? = null
    private var abButtonB: com.google.android.material.button.MaterialButton? = null
    private var abButtonClear: com.google.android.material.button.MaterialButton? = null
    private var visualizerView: AudioVisualizerView? = null
    private var shaderView: MusicShaderView? = null
    private var speedRow: View? = null
    private var speedView: TextView? = null
    private var tvButton: ImageView? = null
    private var castButton: androidx.mediarouter.app.MediaRouteButton? = null
    private var userSeeking = false
    private var lyricsPanel: View? = null
    private var lyricsList: androidx.recyclerview.widget.RecyclerView? = null
    private var lyricsAdapter: com.pulsa.player.ui.adapter.LyricsAdapter? = null
    private var lastLyricsIndex = -1
    private var lyricsForSong = -1L
    private var lyricsLines: List<Lyrics.Line> = emptyList()
    private var lyricsTranslations: List<String> = emptyList()
    private var lyricsLoading = false
    private var captionLines: List<Lyrics.Line> = emptyList()
    private var captionKey: String? = null
    private var artSwipe: GestureSwipeListener? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_now_playing, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        art = view.findViewById(R.id.np_art)
        titleView = view.findViewById(R.id.np_title)
        artistView = view.findViewById(R.id.np_artist)
        seekBar = view.findViewById(R.id.np_seekbar)
        currentView = view.findViewById(R.id.np_current)
        durationView = view.findViewById(R.id.np_duration)
        playButton = view.findViewById(R.id.np_play)
        shuffleView = view.findViewById(R.id.np_shuffle)
        repeatView = view.findViewById(R.id.np_repeat)
        likeView = view.findViewById(R.id.np_like)
        sleepButton = view.findViewById(R.id.np_sleep)
        ambientButton = view.findViewById(R.id.np_ambient)
        abButtonA = view.findViewById(R.id.np_ab_a)
        abButtonB = view.findViewById(R.id.np_ab_b)
        abButtonClear = view.findViewById(R.id.np_ab_clear)
        sleepButton?.setOnClickListener { showSleepDialog() }
        ambientButton?.setOnClickListener { showAmbientDialog() }
        abButtonA?.setOnClickListener {
            Playback.setMarkerA()
            refreshAbButtons()
        }
        abButtonB?.setOnClickListener {
            if (Playback.markerA < 0L) {
                android.widget.Toast.makeText(
                    requireContext(),
                    getString(R.string.ab_needs_a),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            } else {
                Playback.setMarkerB()
            }
            refreshAbButtons()
        }
        abButtonClear?.setOnClickListener {
            Playback.clearAbLoop()
            refreshAbButtons()
        }
        view.findViewById<View>(R.id.np_eq).setOnClickListener { showEqDialog() }
        view.findViewById<View>(R.id.np_lyrics).setOnClickListener { manualLyricsSearch() }
        view.findViewById<View>(R.id.np_karaoke).setOnClickListener {
            startActivity(android.content.Intent(requireContext(), com.pulsa.player.KaraokeActivity::class.java))
        }
        lyricsPanel = view.findViewById(R.id.np_lyrics_panel)
        lyricsList = view.findViewById(R.id.np_lyrics_list)
        lyricsList?.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(requireContext())
        lyricsAdapter = com.pulsa.player.ui.adapter.LyricsAdapter().also {
            lyricsList?.adapter = it
        }
        visualizerView = view.findViewById(R.id.np_visualizer)
        shaderView = view.findViewById(R.id.np_shader)

        // F5 · velocidade e salto de 15s: linha própria, visível só em episódio (o vídeo faz
        // isso na tela de vídeo). A velocidade de episódio é separada da de vídeo no Settings.
        speedRow = view.findViewById(R.id.np_speed_row)
        speedView = view.findViewById(R.id.np_speed)
        view.findViewById<View>(R.id.np_rewind).setOnClickListener { podcastJump(-GestureRules.SEEK_STEP_MS) }
        view.findViewById<View>(R.id.np_forward).setOnClickListener { podcastJump(GestureRules.SEEK_STEP_MS) }
        speedView?.setOnClickListener { cyclePodcastSpeed() }
        view.findViewById<View>(R.id.np_chapters).setOnClickListener { showChapters() }

        // Arrastar a capa para cima abre a fila. A capa vive dentro de um ScrollView: o
        // `requestDisallowInterceptTouchEvent` impede que o pai roube o arrasto vertical.
        artSwipe = GestureSwipeListener(
            requireContext(),
            GestureSwipeListener.Direction.UP,
            onSwipe = { QueueSheetFragment.show(parentFragmentManager) },
            onDrag = { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true) }
        )
        view.findViewById<View>(R.id.np_art_frame).setOnTouchListener { v, event ->
            artSwipe?.onTouch(v, event) ?: false
        }
        if (com.pulsa.player.util.UiMode.isTv(requireContext())) {
            val artFrame = view.findViewById<View>(R.id.np_art_frame)
            com.pulsa.player.util.TvFocus.apply(artFrame)
            artFrame.isFocusable = true
            artFrame.isFocusableInTouchMode = true
            artFrame.setOnClickListener { QueueSheetFragment.show(parentFragmentManager) }
            listOf(R.id.np_prev, R.id.np_play, R.id.np_next, R.id.np_shuffle, R.id.np_repeat, R.id.np_like).forEach { id ->
                view.findViewById<View>(id)?.let { v ->
                    com.pulsa.player.util.TvFocus.apply(v)
                    v.isFocusable = true
                    v.isFocusableInTouchMode = true
                }
            }
            listOf(R.id.np_rewind, R.id.np_forward, R.id.np_speed, R.id.np_chapters).forEach { id ->
                view.findViewById<View>(id)?.let { v ->
                    com.pulsa.player.util.TvFocus.apply(v)
                    v.isFocusable = true
                    v.isFocusableInTouchMode = true
                }
            }
            // Controles abaixo da dobra (sleep, A-B, EQ, letras, karaokê, playlist) também
            // precisam de foco e de rolagem automática para serem alcançáveis no controle.
            listOf(
                R.id.np_seekbar, R.id.np_sleep, R.id.np_ambient, R.id.np_ab_a, R.id.np_ab_b,
                R.id.np_ab_clear, R.id.np_eq, R.id.np_lyrics, R.id.np_karaoke,
                R.id.np_add_playlist, R.id.np_tv
            ).forEach { id ->
                view.findViewById<View>(id)?.let { v ->
                    com.pulsa.player.util.TvFocus.apply(v)
                    v.isFocusable = true
                    v.isFocusableInTouchMode = true
                }
            }
            // Sem foco inicial o D-pad fica mudo até o usuário adivinhar uma direção.
            playButton?.post { if (isAdded) playButton?.requestFocus() }
        }

        view.findViewById<View>(R.id.np_prev).setOnClickListener { Playback.prev() }
        view.findViewById<View>(R.id.np_next).setOnClickListener { Playback.next() }
        playButton?.setOnClickListener { Playback.toggle() }
        shuffleView?.setOnClickListener {
            Playback.setShuffle(!Playback.shuffle)
            updateModeIcons()
        }
        repeatView?.setOnClickListener {
            Playback.cycleRepeat()
            updateModeIcons()
        }
        likeView?.setOnClickListener { togglerLike() }
        seekBar?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val song = Playback.currentSong ?: return
                currentView?.text = Helper.formatDuration(progress.toLong() * song.durationMs / 1000)
                // No D-pad o SeekBar muda sem start/stopTrackingTouch: aplica direto.
                if (!userSeeking) Playback.seekTo(progress.toLong() * song.durationMs / 1000)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val song = Playback.currentSong
                if (song != null && seekBar != null) {
                    Playback.seekTo(seekBar.progress.toLong() * song.durationMs / 1000)
                }
                userSeeking = false
            }
        })
        view.findViewById<View>(R.id.np_add_playlist).setOnClickListener {
            Playback.currentSong?.let { song -> PlaylistDialog.showAdd(requireContext(), song) }
        }

        // Tocar na TV (item 290): idle → conecta/descobre; conectado → abre o painel de
        // controle da TV (o Roku não aceita deep-link, então a navegação na TV é do
        // próprio Roku Media Player — daqui só vai keypress ECP).
        tvButton = view.findViewById(R.id.np_tv)
        tvButton?.setOnClickListener { onTvClicked() }
        updateTvIcon(com.pulsa.player.media.tv.TvLink.state)
        castButton = view.findViewById(R.id.np_cast)
        try {
            CastButtonFactory.setUpMediaRouteButton(requireContext(), castButton!!)
        } catch (t: Throwable) {
            context?.applicationContext?.let { CrashLogger.writeLog(it, "CAST: preparar botao de Cast falhou -> $t") }
        }
    }

    private val tvListener: (com.pulsa.player.media.tv.TvLink.State) -> Unit = { state ->
        if (isAdded) updateTvIcon(state)
    }

    private fun updateTvIcon(state: com.pulsa.player.media.tv.TvLink.State) {
        val on = state is com.pulsa.player.media.tv.TvLink.State.Connected
        tvButton?.tint(if (on) R.color.primary else R.color.text_secondary)
    }

    private fun onTvClicked() {
        com.pulsa.player.media.tv.TvUi.onClicked(this)
    }

    fun render() {
        val song = Playback.currentSong ?: return
        titleView?.text = song.title
        artistView?.text = song.artist + " • " + song.album
        durationView?.text = Helper.formatDuration(song.durationMs)
        art?.let { ArtLoader.loadSong(song, it) }
        updatePlayIcon()
        updateModeIcons()
        updateLikeIcon()
        refreshProgress(Playback.position, song.durationMs)
        syncLyricsFor(song)
        refreshModButtons()
        refreshAbButtons()
        refreshDreamTeam(song.id)
        refreshPodcastControls()
    }

    /** Só episódio tem a linha de velocidade/salto; vídeo faz isso na tela de vídeo. */
    private fun refreshPodcastControls() {
        val song = Playback.currentSong ?: return
        val podcast = song.isPodcast
        speedRow?.visibility = if (podcast) View.VISIBLE else View.GONE
        if (podcast) {
            speedView?.text = PlaybackSpeeds.label(Settings.podcastSpeed(requireContext()))
        }
    }

    private fun podcastJump(deltaMs: Long) {
        val song = Playback.currentSong ?: return
        if (song.durationMs > 0L) Playback.seekBy(deltaMs, song.durationMs)
    }

    /**
     * F5 · Capítulos e marcadores do episódio: lê a descrição do feed (que já tem o índice
     * "00:00 ...") em background e abre a folha. Mesmo sem capítulos a folha abre, porque o
     * usuário ainda pode criar marcadores no ponto atual.
     */
    private fun showChapters() {
        val song = Playback.currentSong ?: return
        val epId = song.podcastId ?: return
        val app = requireContext().applicationContext
        Pool.post {
            val desc = runCatching { PodcastDb.get(app).episode(epId)?.description }
                .getOrNull().orEmpty()
            val chapters = Chapters.parse(desc)
            Pool.onUi {
                if (!isAdded) return@onUi
                ChapterSheetFragment.show(
                    parentFragmentManager,
                    chapters,
                    Playback.position,
                    song.durationMs,
                    epId
                )
            }
        }
    }

    /**
     * F5 — passa o passo de velocidade do episódio e a Virgin anuncia.
     *
     * O contador em [Settings.speedUses] é o "ganhando voz": enquanto a pessoa mexe pouco, a
     * Virgin diz o número novo; depois de [Settings.SPEED_FAN_THRESHOLD] vezes ela troca pelo
     * comentário que aprendeu que a pessoa é fã de acelerar. A mesma fala é usada no vídeo.
     */
    private fun cyclePodcastSpeed() {
        val escolhido = Playback.cyclePodcastSpeed()
        speedView?.text = PlaybackSpeeds.label(escolhido)
        val ctx = requireContext()
        Settings.bumpSpeedUses(ctx)
        val fan = Settings.speedUses(ctx) >= Settings.SPEED_FAN_THRESHOLD
        val line = if (fan) getString(R.string.dj_voice_speed_fan)
        else getString(R.string.dj_voice_speed, PlaybackSpeeds.speech(escolhido))
        DjAnnounce.speak(requireContext(), line)
    }

    /** Quando a música favorita do avatar toca, o casal dança junto na capa. */
    private fun refreshDreamTeam(songId: Long) {
        val partner = view?.findViewById<com.pulsa.player.ui.DancingVirginView>(R.id.np_virgin_dance_b) ?: return
        val single = view?.findViewById<com.pulsa.player.ui.DancingVirginView>(R.id.np_virgin_dance)
        val style = Settings.avatarStyle(requireContext())
        if (AvatarFavorites.favoriteId(requireContext()) != songId) {
            single?.forceStyle = null
            partner.visibility = View.GONE
            return
        }
        // Sao tres avatares, mas o casal continua sendo dois: o ativo e o oposto
        // classico (Virgin <-> Victor). Com a Vera no comando, ela dança com a Virgin.
        val other = if (style == Settings.VICTOR) Settings.VIRGIN else Settings.VICTOR
        single?.forceStyle = style
        partner.forceStyle = other
        partner.visibility = View.VISIBLE
    }

    fun refreshAbButtons() {
        val a = abButtonA ?: return
        val b = abButtonB ?: return
        val clear = abButtonClear ?: return
        val onColor = requireContext().getColor(R.color.primary)
        val offColor = requireContext().getColor(R.color.text_secondary)
        a.setTextColor(if (Playback.markerA >= 0L) onColor else offColor)
        b.setTextColor(if (Playback.markerB >= 0L) onColor else offColor)
        clear.visibility = if (Playback.abActive) View.VISIBLE else View.GONE
    }

    fun refreshPlayIcon() {
        updatePlayIcon()
    }

    fun refreshVisuals() {
        if (!isAdded) return
        val skin = Settings.skin(requireContext())
        visualizerView?.refresh(skin)
        shaderView?.refresh(skin)
    }

    fun refreshProgress(positionMs: Long, durationMs: Long) {
        if (userSeeking) return
        val dur = durationMs.coerceAtLeast(0L)
        if (dur <= 0) return
        seekBar?.progress = ((positionMs.coerceIn(0, dur)) * 1000 / dur).toInt()
        currentView?.text = Helper.formatDuration(positionMs)
        durationView?.text = Helper.formatDuration(dur)
        updateLyricsKaraoke(positionMs, dur)
    }

    fun setCaptionLyrics(lines: List<Lyrics.Line>) {
        val song = Playback.currentSong ?: return
        captionKey = QueueKey.encode(song)
        captionLines = lines
        lyricsLoading = false
        lyricsForSong = -1L
        lyricsLines = emptyList()
        lyricsTranslations = emptyList()
        lastLyricsIndex = -1
    }

    fun isCaptionMode(): Boolean =
        captionLines.isNotEmpty() && QueueKey.sameType(Playback.currentKey, captionKey)

    /** Carrega as letras da música atual (uma vez por troca) e mostra o painel. */
    private fun syncLyricsFor(song: com.pulsa.player.model.Song) {
        if (lyricsLoading) return
        if (captionLines.isNotEmpty() && !QueueKey.sameType(Playback.currentKey, captionKey)) {
            captionLines = emptyList()
            captionKey = null
        }
        val captions = isCaptionMode()
        if (!captions && song.id == lyricsForSong) return
        val app = context?.applicationContext ?: return
        val key = QueueKey.encode(song)
        lyricsForSong = song.id
        lyricsLines = emptyList()
        lyricsTranslations = emptyList()
        lastLyricsIndex = -1
        lyricsPanel?.visibility = View.GONE
        if (captions) {
            lyricsLines = captionLines
            lyricsAdapter?.submit(lyricsLines)
            lyricsPanel?.visibility = View.VISIBLE
            updateLyricsKaraoke(Playback.position)
            return
        }
        lyricsLoading = true
        Pool.postNetwork {
            val result = Lyrics.resolve(song, app)
            Pool.onUi {
                if (!isAdded || !QueueKey.sameType(Playback.currentKey, key)) {
                    lyricsLoading = false
                    lyricsForSong = -1L
                    return@onUi
                }
                lyricsLoading = false
                lyricsLines = result?.lines.orEmpty()
                if (lyricsLines.isEmpty()) {
                    lyricsAdapter?.submit(emptyList())
                    lyricsPanel?.visibility = View.GONE
                } else {
                    // Tradução ao vivo: traduz cada linha para o idioma oposto (pt↔en/es)
                    // para exibir embaixo do original, sincronizada pelo mesmo timeMs.
                    val from = when (Settings.language(app)) {
                        "pt", "pt-PT" -> LyricsTranslator.Lang.PT
                        "es" -> LyricsTranslator.Lang.ES
                        else -> LyricsTranslator.Lang.EN
                    }
                    val to = if (from == LyricsTranslator.Lang.PT) {
                        LyricsTranslator.Lang.EN
                    } else {
                        LyricsTranslator.Lang.PT
                    }
                    lyricsTranslations = LyricsTranslator.translateLines(
                        lyricsLines, from, to
                    ).map { it.translation }
                    lyricsAdapter?.submit(lyricsLines, lyricsTranslations)
                    lyricsPanel?.visibility = View.VISIBLE
                    updateLyricsKaraoke(Playback.position)
                }
            }
        }
    }

    /** Destaque karaokê: a lista rola para manter a linha atual em evidência. */
    private fun updateLyricsKaraoke(positionMs: Long, durationMs: Long = 0L) {
        val lines = lyricsLines
        val adapter = lyricsAdapter ?: return
        if (lines.isEmpty()) return
        val idx = Lyrics.lineAt(lines, positionMs)
        adapter.setCurrent(idx)
        if (idx in lines.indices) {
            // Karaokê palavra-a-palavra (item 126): a fração cantada da linha vai do início
            // até o início da próxima (o fim da última é o fim da faixa).
            val start = lines[idx].timeMs
            val end = lines.getOrNull(idx + 1)?.timeMs
                ?: durationMs.takeIf { it > start } ?: (start + 4_000L)
            adapter.setCursor(com.pulsa.player.sync.Karaoke.fractionFor(positionMs, start, end))
        }
        if (idx in lines.indices && idx != lastLyricsIndex) {
            lastLyricsIndex = idx
            lyricsList?.smoothScrollToPosition(idx)
        }
        lyricsPanel?.apply {
            if (visibility != View.VISIBLE) visibility = View.VISIBLE
        }
    }

    private fun updatePlayIcon() {
        val icon = if (Playback.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        playButton?.setImageResource(icon)
    }

    private fun updateModeIcons() {
        shuffleView?.tint(if (Playback.shuffle) R.color.primary else R.color.text_secondary)
        val (icon, color) = when {
            Playback.repeatOne -> R.drawable.ic_repeat_one to R.color.primary
            Playback.repeatAll -> R.drawable.ic_repeat to R.color.primary
            else -> R.drawable.ic_repeat to R.color.text_secondary
        }
        repeatView?.setImageResource(icon)
        repeatView?.tint(color)
    }

    private fun updateLikeIcon() {
        val song = Playback.currentSong ?: return
        updateLikeIconFor(song)
    }

    private fun updateLikeIconFor(song: com.pulsa.player.model.Song) {
        val songId = song.id
        val key = QueueKey.encode(song)
        val app = context?.applicationContext ?: return
        Pool.post {
            val fav = PlaylistDb.get(app).isFavorite(songId)
            Pool.onUi {
                if (!isAdded) return@onUi
                if (!QueueKey.sameType(Playback.currentKey, key)) return@onUi
                likeView?.setImageResource(if (fav) R.drawable.ic_favorite else R.drawable.ic_heart)
                likeView?.tint(if (fav) R.color.primary else R.color.text_secondary)
            }
        }
    }

    private fun togglerLike() {
        val song = Playback.currentSong ?: return
        val songId = song.id
        val app = context?.applicationContext ?: return
        Pool.post {
            // runCatching: o pool e o mesmo do RemoteSync, e um crash la derrubava esta
            // thread junto -- o coracao parecia "nao fazer nada" sem nenhum erro na tela.
            runCatching {
                val db = PlaylistDb.get(app)
                val fav = db.isFavorite(songId)
                db.setFavorite(song, !fav)
            }.onFailure { e ->
                CrashLogger.writeLog(app, "FAVORITAR falhou id=$songId -> $e")
                Pool.onUi {
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            R.string.favorite_error,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            Pool.onUi {
                if (isAdded) updateLikeIconFor(song)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SleepTimer.setListener(sleepListener)
        com.pulsa.player.media.tv.TvLink.addListener(tvListener)
        // TV já pareada: sobe o servidor DLNA em segundo plano para a TV achar "Pulsa" no
        // Roku Media Player sem o app precisar tomar a tela da TV. Silencioso de propósito.
        com.pulsa.player.media.tv.TvLink.prepareIfPaired(requireContext().applicationContext)
        render()
        refreshVisuals()
    }

    override fun onPause() {
        super.onPause()
        SleepTimer.setListener(null)
        com.pulsa.player.media.tv.TvLink.removeListener(tvListener)
        // O tween do visualizador fica invalidando a cada 60ms; parado fora da tela ele só
        // gasta bateria desenhando barras que ninguém vê. O `onResume` religa.
        visualizerView?.stopTween()
        shaderView?.stopTween()
    }

    private val sleepListener = object : SleepTimer.Listener {
        override fun onSleepActive(remainingMs: Long) {
            if (!isAdded) return
            val label = if (remainingMs < 0L) getString(R.string.sleep_end_track)
            else getString(R.string.sleep_active, (remainingMs / 60_000).toInt())
            sleepButton?.text = label
        }

        override fun onSleepDone() {
            if (!isAdded) return
            sleepButton?.text = getString(R.string.sleep_title)
            ambientButton?.let {
                if (Ambient.isOn()) it.text = ambientLabel(Ambient.currentMode())
                else it.text = getString(R.string.ambient_title)
            }
            requireActivity().let { ctx ->
                android.widget.Toast.makeText(ctx, getString(R.string.sleep_done), android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        override fun onSleepCancelled() {
            if (!isAdded) return
            sleepButton?.text = getString(R.string.sleep_title)
        }
    }

    private fun showSleepDialog() {
        val options = arrayOf(
            getString(R.string.sleep_off),
            getString(R.string.sleep_15),
            getString(R.string.sleep_30),
            getString(R.string.sleep_45),
            getString(R.string.sleep_60),
            getString(R.string.sleep_end_track)
        )
        val minutes = intArrayOf(0, 15, 30, 45, 60)
        var checked = if (!SleepTimer.isActive()) 0 else {
            val rem = SleepTimer.remainingMs()
            if (rem <= 0L) 5 else minutes.indices.reversed().firstOrNull { minutes[it] * 60_000L <= rem } ?: 0
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sleep_title)
            .setSingleChoiceItems(options, checked) { _, which -> checked = which }
            .setPositiveButton(android.R.string.ok) { d, _ ->
                d.dismiss()
                when {
                    checked == 0 -> if (SleepTimer.isActive()) SleepTimer.cancel() else Unit
                    checked == 5 -> SleepTimer.scheduleEndOfTrack()
                    else -> SleepTimer.schedule(minutes[checked])
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAmbientDialog() {
        val modes = listOf(
            Ambient.NIGHT, Ambient.RAIN, Ambient.OCEAN, Ambient.WIND,
            Ambient.FOREST, Ambient.WHITE, Ambient.PINK, Ambient.BROWN,
            Ambient.STORM, Ambient.FIRE, Ambient.RIVER, Ambient.BIRDS
        )
        val labels = ArrayList<String>()
        labels.add(getString(R.string.ambient_off))
        modes.forEach { labels.add(ambientLabel(it)) }
        val current = Ambient.currentMode()
        val checked = if (Ambient.isOn() && current != null) modes.indexOf(current) + 1 else 0
        var selected = checked
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ambient_select)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { _, which -> selected = which }
            .setPositiveButton(android.R.string.ok) { d, _ ->
                d.dismiss()
                when {
                    selected == 0 -> if (Ambient.isOn()) {
                        Ambient.stop()
                        Toast.makeText(requireContext(), getString(R.string.ambient_stopped), Toast.LENGTH_SHORT).show()
                    }
                    selected - 1 in modes.indices -> {
                        val mode = modes[selected - 1]
                        Ambient.start(mode, Ambient.state().volume)
                        Toast.makeText(requireContext(), getString(R.string.ambient_started, ambientLabel(mode)), Toast.LENGTH_SHORT).show()
                    }
                }
                refreshModButtons()
            }
            .setNeutralButton(R.string.ambient_volume) { d, _ ->
                d.dismiss()
                showAmbientVolume()
            }
            .setNegativeButton(R.string.ambient_tone) { d, _ ->
                d.dismiss()
                showAmbientTone()
            }
            .show()
    }

    /**
     * Item 76 — tom do passa-banda: 0% afofa (chuva mais fechada), 100% abre a presença
     * (oceano com mais presença), 50% é neutro. Vale na hora e fica salvo.
     */
    private fun showAmbientTone() {
        val slider = SeekBar(requireContext()).apply {
            max = 100
            progress = (Settings.ambientTone(requireContext()) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val tone = progress / 100f
                    Settings.setAmbientTone(requireContext(), tone)
                    Ambient.setTone(tone)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        val box = LinearLayout(requireContext()).apply {
            setPadding(56, 24, 56, 8)
            addView(slider)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ambient_tone)
            .setMessage(R.string.ambient_tone_hint)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showAmbientVolume() {
        val slider = SeekBar(requireContext()).apply {
            max = 100
            progress = (Ambient.state().volume * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) Ambient.setVolume(progress / 100f)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        val box = LinearLayout(requireContext()).apply {
            setPadding(56, 24, 56, 8)
            addView(slider)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ambient_volume)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun ambientLabel(mode: String?): String = when (mode) {
        Ambient.NIGHT -> getString(R.string.ambient_night)
        Ambient.RAIN -> getString(R.string.ambient_rain)
        Ambient.OCEAN -> getString(R.string.ambient_ocean)
        Ambient.WIND -> getString(R.string.ambient_wind)
        Ambient.FOREST -> getString(R.string.ambient_forest)
        Ambient.WHITE -> getString(R.string.ambient_noise)
        Ambient.PINK -> getString(R.string.ambient_pink)
        Ambient.BROWN -> getString(R.string.ambient_brown)
        Ambient.STORM -> getString(R.string.ambient_storm)
        Ambient.FIRE -> getString(R.string.ambient_fire)
        Ambient.RIVER -> getString(R.string.ambient_river)
        Ambient.BIRDS -> getString(R.string.ambient_birds)
        else -> getString(R.string.ambient_title)
    }

    private fun showEqDialog() {
        val context = requireContext()
        val freqs = AudioFx.deviceFrequencies(Playback.audioSessionId)
        val realBands = freqs.isNotEmpty()
        val bandCount = if (realBands) freqs.size.coerceAtMost(10) else 5
        val stored = if (Settings.customEqOn(context)) AudioFx.customBands(context)
        else intArrayOf(0, 0, 0, 0, 0)
        val initial = AudioFx.rescale(stored, bandCount)
        val bandNames = if (realBands) {
            Array(bandCount) { "${AudioFx.formatFreq(freqs[it])}Hz" }
        } else arrayOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")
        val sliders = arrayOfNulls<SeekBar>(bandCount)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
        }
        for (i in 0 until bandCount) {
            val label = TextView(context).apply {
                text = bandNames[i]
                textSize = 13f
                setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
                minWidth = 64.dp()
                gravity = android.view.Gravity.END
            }
            val slider = SeekBar(context).apply {
                max = 200
                progress = initial[i] + 100
            }
            sliders[i] = slider
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(label, LinearLayout.LayoutParams(96.dp(), LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(slider, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            box.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val subtitle = TextView(context).apply {
            text = if (realBands)
                context.getString(R.string.eq_device_bands, bandCount)
            else context.getString(R.string.eq_fallback_bands)
            textSize = 12f
            setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(48, 0, 48, 4)
        }
        box.addView(subtitle, 0, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.eq_title)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val bands = IntArray(bandCount) { (sliders[it]?.progress ?: 100) - 100 }
                Settings.setCustomEqBands(context, bands.joinToString(","))
                Settings.setCustomEqOn(context, true)
                Playback.refreshFx()
                Toast.makeText(context, getString(R.string.eq_saved), Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.eq_reset) { _, _ ->
                val flat = IntArray(bandCount)
                Settings.setCustomEqBands(context, flat.joinToString(","))
                Settings.setCustomEqOn(context, false)
                Playback.refreshFx()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * Busca de novo a letra da faixa atual e mostra no painel embutido.
     *
     * A resolução automática já roda a cada troca de faixa ([syncLyricsFor]); este é o
     * caminho manual do botão "Letra" — útil quando a primeira tentativa falhou (sem rede,
     * por exemplo) e a letra apareceu no cache depois.
     */
    private fun manualLyricsSearch() {
        val song = Playback.currentSong ?: return
        if (isCaptionMode()) {
            lyricsLines = captionLines
            lastLyricsIndex = -1
            lyricsAdapter?.submit(lyricsLines)
            lyricsPanel?.visibility = View.VISIBLE
            updateLyricsKaraoke(Playback.position)
            return
        }
        val app = context?.applicationContext ?: return
        Toast.makeText(requireContext(), getString(R.string.lyrics_searching), Toast.LENGTH_SHORT).show()
        Pool.postNetwork {
            val inicio = SystemClock.elapsedRealtime()
            val result = Lyrics.resolve(song, app)
            // Sem isto, "não achou" e "demorou e desistiu" eram indistinguíveis: a tela
            // mostrava "Buscando letras..." e nada mais, e o log não dizia qual dos dois
            // foi. Agora o motivo e o tempo ficam registrados para o próximo teste.
            CrashLogger.writeLog(
                app,
                "MARK: letra id=${song.id} '${song.title}' fonte=${result?.source} " +
                    "linhas=${result?.lines?.size ?: 0} em ${SystemClock.elapsedRealtime() - inicio}ms " +
                    "path=${song.path}"
            )
            Pool.onUi {
                if (!isAdded) return@onUi
                if (result == null || result.lines.isEmpty()) {
                    Toast.makeText(requireContext(), getString(R.string.lyrics_none), Toast.LENGTH_SHORT).show()
                    return@onUi
                }
                if (result.source == Lyrics.Result.Source.ONLINE_SYNCED) {
                    Toast.makeText(requireContext(), getString(R.string.lyrics_downloaded), Toast.LENGTH_SHORT).show()
                }
                lyricsForSong = song.id
                lyricsLines = result.lines
                lastLyricsIndex = -1
                val from = when (Settings.language(app)) {
                    "pt", "pt-PT" -> LyricsTranslator.Lang.PT
                    "es" -> LyricsTranslator.Lang.ES
                    else -> LyricsTranslator.Lang.EN
                }
                val to = if (from == LyricsTranslator.Lang.PT) {
                    LyricsTranslator.Lang.EN
                } else {
                    LyricsTranslator.Lang.PT
                }
                lyricsTranslations = LyricsTranslator.translateLines(
                    lyricsLines, from, to
                ).map { it.translation }
                lyricsAdapter?.submit(lyricsLines, lyricsTranslations)
                lyricsPanel?.visibility = View.VISIBLE
                updateLyricsKaraoke(Playback.position)
            }
        }
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()

    private fun refreshModButtons() {
        if (!isAdded) return
        sleepButton?.text = when {
            !SleepTimer.isActive() -> getString(R.string.sleep_title)
            SleepTimer.isEndOfTrack() -> getString(R.string.sleep_end_track)
            else -> getString(R.string.sleep_active, (SleepTimer.remainingMs() / 60_000).toInt())
        }
        ambientButton?.text = if (Ambient.isOn()) ambientLabel(Ambient.currentMode())
        else getString(R.string.ambient_title)
    }

    private fun ImageView.tint(colorRes: Int) {
        setColorFilter(androidx.core.content.ContextCompat.getColor(context, colorRes))
    }

    fun title(): String = getString(R.string.now_playing)
}
