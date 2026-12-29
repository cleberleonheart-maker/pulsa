package com.pulsa.player

import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.Menu
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.appbar.MaterialToolbar
import com.pulsa.player.data.ArtLoader
import com.pulsa.player.model.Album
import com.pulsa.player.model.Artist
import com.pulsa.player.model.Playlist
import com.pulsa.player.model.Song
import com.pulsa.player.playback.Playback
import com.pulsa.player.data.Library
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.data.db.PodcastFeedRow
import com.pulsa.player.playback.QueueKey
import com.pulsa.player.ui.AlbumsTabFragment
import com.pulsa.player.ui.ArtistTimelineFragment
import com.pulsa.player.ui.ArtistsTabFragment
import com.pulsa.player.ui.BibliotecaFragment
import com.pulsa.player.ui.FavoritesTabFragment
import com.pulsa.player.ui.HighlightSync
import com.pulsa.player.ui.LibraryDetailFragment
import com.pulsa.player.ui.PlaylistDetailFragment
import com.pulsa.player.ui.PlaylistsTabFragment
import com.pulsa.player.ui.PodcastDetailFragment
import com.pulsa.player.ui.PodcastsTabFragment
import com.pulsa.player.ui.SongsTabFragment
import com.pulsa.player.ui.TrendsFragment
import com.pulsa.player.ui.VideosTabFragment
import com.pulsa.player.ui.QueueSheetFragment
import com.pulsa.player.ui.VirginHomeFragment
import com.pulsa.player.core.Account
import com.pulsa.player.audio.Ambient
import com.pulsa.player.ui.AnimatedBackground
import com.pulsa.player.core.Changelog
import com.pulsa.player.core.CrashLogger
import com.pulsa.player.dj.MainVirgin
import com.pulsa.player.dj.TamiRadio
import com.pulsa.player.media.MusicDeleter
import com.pulsa.player.media.VideoDeleter
import com.pulsa.player.media.MusicEditor
import com.pulsa.player.core.MotionControls
import com.pulsa.player.core.Permissions
import com.google.android.gms.cast.framework.CastContext
import com.pulsa.player.core.Blacklist
import com.pulsa.player.core.SeasonGreeting
import com.pulsa.player.core.SeasonLauncher
import com.pulsa.player.core.Settings
import com.pulsa.player.sync.AccountRegister
import com.pulsa.player.sync.Telemetry
import com.pulsa.player.core.Pool
import com.pulsa.player.util.GestureSwipeListener
import com.pulsa.player.util.TvFocus
import com.pulsa.player.util.UiMode
import com.pulsa.player.util.UpdateChecker

class MainActivity : AppCompatActivity(), Playback.Listener {

    companion object {
        private const val KEY_TAG = "tab"

        // F5 — atalhos estáticos (res/xml/shortcuts.xml). O valor de cada um viaja como
        // extra do intent explícito que aponta para esta Activity; o XML e estas constantes
        // têm de continuar batendo (o extra se chama "shortcut" nos dois lados).
        const val EXTRA_SHORTCUT = "shortcut"
        const val SHORTCUT_DOWNLOADS = "downloads"
        const val SHORTCUT_RESUME = "resume"
        const val SHORTCUT_NEW_EPISODE = "new_episode"
        const val SHORTCUT_VIRGIN_FM = "virgin_fm"
    }

    private lateinit var toolbar: MaterialToolbar
    private lateinit var bottomNav: com.google.android.material.bottomnavigation.BottomNavigationView
    private lateinit var miniPlayer: View
    private lateinit var miniArt: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniPlay: ImageView
    private lateinit var miniShuffle: ImageView
    private lateinit var miniRepeat: ImageView
    private lateinit var miniLike: ImageView
    private lateinit var miniVirgin: ImageView
    private lateinit var miniRadioNext: ImageView
    private var miniSwipe: GestureSwipeListener? = null
    private var currentTag = VirginHomeFragment::class.java.simpleName
    private var playbackBind: Playback.Bind? = null
    private var appliedAccent: String = Settings.ACCENT_PURPLE
    private var pendingSection: String? = null

    /** Atalho "Continuar" disparado no arranque frio: espera o motor conectar para retomar. */
    private var pendingResumeShortcut = false

    private val mainViewsReady: Boolean
        get() = ::toolbar.isInitialized &&
            ::miniPlayer.isInitialized && ::miniArt.isInitialized &&
            ::miniTitle.isInitialized && ::miniArtist.isInitialized && ::miniPlay.isInitialized &&
            ::miniShuffle.isInitialized && ::miniRepeat.isInitialized && ::miniLike.isInitialized &&
            ::miniVirgin.isInitialized

    private val writeRequest =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            MusicEditor.onWriteRequestResult(result.resultCode == RESULT_OK)
        }

    /**
     * Seletor de imagem para a capa manual do diálogo de edição de música (plano de
     * metadados, fase 3). `GetContent` e não `PickVisualMedia`: este exige
     * androidx.activity 1.7+ e o projeto não declara essa versão; o `GetContent` já
     * serve a foto do avatar no `PerfilActivity`, abre o mesmo seletor do sistema e
     * não precisa de permissão. Quem casa o resultado com a faixa é o `MusicEditor`
     * (a pendência vive lá, como as demais).
     */
    private val coverPickLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            MusicEditor.onCoverPickResult(uri)
        }

    fun launchCoverPick() {
        coverPickLauncher.launch("image/*")
    }

    /**
     * Exclusão de música vinda do menu da faixa (Excluir).
     *
     * Do Android 11 em diante o app não apaga direto arquivo que não criou, e o
     * `resolver.delete` virava "permissão negada" para o usuário. O pedido precisa passar
     * pela confirmação do sistema, e isso exige uma Activity — o `SongActions` é um
     * `object` sem Activity, então o launcher mora aqui e é entregue ao `MusicDeleter`.
     */
    private val songDeleteLauncher: ActivityResultLauncher<IntentSenderRequest> =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            MusicDeleter.onDeleteRequestResult(result.resultCode == RESULT_OK)
        }

    /**
     * Exclusão de VÍDEO em lote, vinda da seleção múltipla da aba Vídeos.
     *
     * Precisa do seu próprio launcher porque o `PendingIntent` do sistema não carrega de
     * volta qual app pediu o quê: dois `registerForActivityResult` para o mesmo contract
     * receberiam o resultado um no lugar do outro, e o `MusicDeleter` acabaria limpando
     * as playlists de músicas que ninguém mandou apagar.
     */
    private val videoDeleteLauncher: ActivityResultLauncher<IntentSenderRequest> =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            VideoDeleter.onDeleteRequestResult(result.resultCode == RESULT_OK)
        }

    private val virginDeleteLauncher: ActivityResultLauncher<IntentSenderRequest> =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            virgin.onDeleteRequestResult(result.resultCode == RESULT_OK)
        }

    private val virginDuplicatesLauncher: ActivityResultLauncher<IntentSenderRequest> =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            virgin.onDuplicatesRequestResult(result.resultCode == RESULT_OK)
        }

    private val pendriveTreeLauncher: ActivityResultLauncher<Uri?> =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            virgin.onPendriveTreeResult(uri)
        }

    private val virgin by lazy {
        MainVirgin(
            this,
            MainVirgin.Launchers(virginDeleteLauncher, virginDuplicatesLauncher, pendriveTreeLauncher),
            object : MainVirgin.Host {
                override fun syncVirginIcon() = this@MainActivity.syncVirginIcon()
                override fun syncMiniPlayer() = this@MainActivity.syncMiniPlayer()
                override fun refreshPlayerVisuals() {
                    NowPlayingActivity.current?.refreshVisuals()
                }
            }
        )
    }

    fun launchWriteRequest(intentSender: android.content.IntentSender?) {
        if (intentSender != null) {
            writeRequest.launch(IntentSenderRequest.Builder(intentSender).build())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Telemetry.log(this, "MAIN onCreate ENTRADA")
        // Exclusão de música pelo menu da faixa depende deste launcher para a confirmação
        // do sistema; ligado antes de qualquer tela, porque o SongActions só é um `object`.
        MusicDeleter.attachLauncher { sender ->
            songDeleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
        }
        VideoDeleter.attachLauncher { sender ->
            videoDeleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
        }
        if (!Account.loggedIn(this)) {
            super.onCreate(savedInstanceState)
            startActivity(
                Intent(this, LoginActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
            return
        }
        try {
            Telemetry.log(this, "MAIN logado, createMain inicio")
            createMain(savedInstanceState)
            CrashLogger.writeLog(this, "MARK ok: onCreate completou")
            Telemetry.log(this, "MAIN createMain FIM OK")
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "EXCEPTION em onCreate:\n" + stackTrace(t))
            Telemetry.log(this, "MAIN createMain EXCEPTION: " + t)
            showCrashFallback(t)
        }
        if (intent?.action == MainVirgin.ACTION_VIRGIN_ALARM) {
            virgin.onVirginAlarm(intent)
        }
        handleShortcut(intent)
        // Se o cadastro foi feito com o servidor fora, o registro da conta nunca
        // confirmou; reenvia em background na abertura (best-effort, nao trava a tela).
        AccountRegister.retryPending(this)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.action == MainVirgin.ACTION_VIRGIN_ALARM) {
            virgin.onVirginAlarm(intent)
        } else {
            setIntent(intent)
            handleShortcut(intent)
        }
    }

    /**
     * F5 — atalhos estáticos do launcher (Baixados offline, Continuar, Novo episódio, Rádio
     * Virgin). O intent é explícito (`targetClass=MainActivity`) e só carrega um extra de
     * texto; a Activity decide o destino. Nenhuma tela nova e nenhum intent-filter: o
     * `MainActivity` já é `singleTask`, então um atalho com o app aberto cai no
     * `onNewIntent` e reaproveita a mesma instância.
     */
    private fun handleShortcut(intent: Intent?) {
        val kind = intent?.getStringExtra(EXTRA_SHORTCUT) ?: return
        // Consumido uma vez: sem isso um `recreate()` (troca de tema) ou um `onNewIntent`
        // alheio reprocessaria o mesmo atalho e a Virgin retomaria a música de novo.
        intent.removeExtra(EXTRA_SHORTCUT)
        when (kind) {
            SHORTCUT_DOWNLOADS -> openLibrarySection(BibliotecaFragment.SECTION_DOWNLOADS)
            SHORTCUT_NEW_EPISODE -> openLibrarySection(BibliotecaFragment.SECTION_PODCASTS)
            SHORTCUT_VIRGIN_FM -> startActivity(Intent(this, TamiRadioActivity::class.java))
            SHORTCUT_RESUME -> {
                // A retomada precisa do motor ligado: sem bind o `Playback.start` é no-op e
                // a Virgin anunciaria a faixa que nunca começou. Com o app já aberto dá pra
                // chamar direto; no arranque frio espera o `connect` (abaixo).
                if (Playback.isReady) virgin.resumeLastSession()
                else pendingResumeShortcut = true
            }
        }
    }

    private fun stackTrace(t: Throwable): String {
        val sw = java.io.StringWriter()
        t.printStackTrace(java.io.PrintWriter(sw))
        return sw.toString()
    }

    private fun showCrashFallback(t: Throwable) {
        try {
            val tv = TextView(this)
            tv.setTextSize(12f)
            tv.setPadding(32, 32, 32, 32)
            tv.text = "Pulsa: ocorreu um erro na tela inicial.\n\n" + t + "\n\n" + stackTrace(t)
            setContentView(tv)
        } catch (t: Throwable) {
            runCatching { CrashLogger.writeLog(this, "MAIN: falha ao montar a tela de erro -> $t") }
        }
    }

    private fun createMain(savedInstanceState: Bundle?) {
        appliedAccent = Settings.accent(this)
        setTheme(Settings.accentStyle(this))
        try {
            CastContext.getSharedInstance(this)
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "CAST: contexto do Cast falhou -> $t")
        }
        super.onCreate(savedInstanceState)
        Telemetry.log(this, "createMain: super.onCreate ok")
        setContentView(R.layout.activity_main)
        Telemetry.log(this, "createMain: setContentView ok")
        virgin.initWelcomeVoice(savedInstanceState)

        AnimatedBackground.apply(this)

        TamiRadio.startup(applicationContext)

        toolbar = findViewById(R.id.main_toolbar)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_sort -> {
                    val on = !Settings.sortAlphabetical(this)
                    Settings.setSortAlphabetical(this, on)
                    toolbar.menu.findItem(R.id.action_sort)?.icon = ContextCompat.getDrawable(
                        this,
                        if (on) R.drawable.ic_sort_alpha else R.drawable.ic_sort
                    )
                    (topFragment() as? SongsTabFragment)?.load()
                    true
                }
                R.id.action_tami_radio -> {
                    startActivity(Intent(this, TamiRadioActivity::class.java))
                    true
                }
                R.id.action_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    true
                }
                R.id.action_trends -> {
                    pushDetail(TrendsFragment(), "trends")
                    true
                }
                else -> false
            }
        }
        toolbar.setNavigationOnClickListener {
            if (supportFragmentManager.backStackEntryCount > 0) {
                supportFragmentManager.popBackStack()
            }
        }

        bottomNav = findViewById(R.id.bottom_nav)
        if (UiMode.isTv(this)) {
            bottomNav.isFocusable = true
            bottomNav.isFocusableInTouchMode = true
            bottomNav.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            bottomNav.requestFocus()
        }
        bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    openTab(VirginHomeFragment::class.java.simpleName, VirginHomeFragment())
                    true
                }
                R.id.nav_songs -> {
                    openTab(SongsTabFragment::class.java.simpleName, SongsTabFragment())
                    true
                }
                R.id.nav_library -> {
                    openTab(BibliotecaFragment::class.java.simpleName, BibliotecaFragment())
                    true
                }
                R.id.nav_search -> {
                    val intent = Intent(this, SearchActivity::class.java)
                    intent.action = Intent.ACTION_SEARCH
                    startActivity(intent)
                    false
                }
                R.id.nav_profile -> {
                    startActivity(Intent(this, PerfilActivity::class.java))
                    false
                }
                else -> false
            }
        }

        miniPlayer = findViewById(R.id.mini_player)
        miniArt = findViewById(R.id.mini_art)
        miniTitle = findViewById(R.id.mini_title)
        miniArtist = findViewById(R.id.mini_artist)
        miniPlay = findViewById(R.id.mini_play)
        miniShuffle = findViewById(R.id.mini_shuffle)
        miniRepeat = findViewById(R.id.mini_repeat)
        miniLike = findViewById(R.id.mini_like)
        miniVirgin = findViewById(R.id.mini_virgin)
        miniRadioNext = findViewById(R.id.mini_radio_next)
        miniRadioNext.setOnClickListener { Playback.next() }
        miniVirgin.setOnClickListener { virgin.toggleVirgin() }
        miniVirgin.setOnLongClickListener {
            virgin.onMiniVirginLongPress()
            true
        }
        miniPlayer.setOnClickListener { openNowPlaying() }
        // Sentido usual do player: dedo para a esquerda avança, para a direita volta.
        miniSwipe = GestureSwipeListener(
            this,
            GestureSwipeListener.Direction.HORIZONTAL,
            onSwipe = { direction ->
                if (Playback.queue.isNotEmpty()) {
                    if (direction > 0) Playback.next() else Playback.prev()
                }
            }
        )
        miniPlayer.setOnTouchListener { v, event -> miniSwipe?.onTouch(v, event) ?: false }
        // Android TV: sem toque, o D-pad precisa focar o mini player inteiro para abrir a
        // reprodução; o foco cai primeiro nele quando há algo tocando.
        if (UiMode.isTv(this)) {
            TvFocus.apply(miniPlayer)
            miniPlayer.isFocusable = true
            miniPlayer.isFocusableInTouchMode = true
        }
        miniPlay.setOnClickListener { Playback.toggle() }
        miniShuffle.setOnClickListener {
            Playback.setShuffle(!Playback.shuffle)
            syncMiniPlayer()
        }
        miniRepeat.setOnClickListener {
            Playback.cycleRepeat()
            syncMiniPlayer()
        }
        miniLike.setOnClickListener { toggleMiniLike() }

        supportFragmentManager.addOnBackStackChangedListener { syncToolbar() }

        if (savedInstanceState == null) {
            showTab(VirginHomeFragment::class.java.simpleName, VirginHomeFragment())
        } else {
            currentTag = savedInstanceState.getString(KEY_TAG) ?: VirginHomeFragment::class.java.simpleName
            showTab(currentTag, fragmentFor(currentTag))
        }

        // F1/E2: a ligação com o motor é da fachada. A Activity só diz "me avisa quando
        // estiver pronto" — ela não sabe mais qual classe de serviço é essa.
        playbackBind = Playback.connect(this) {
            syncMiniPlayer()
            // Atalho "Continuar" no arranque frio: agora o motor responde.
            if (pendingResumeShortcut) {
                pendingResumeShortcut = false
                virgin.resumeLastSession()
            }
        }
        Telemetry.log(this, "createMain: bindService ok")

        if (!Permissions.hasAccess(this)) {
            Permissions.request(this)
        }
        syncToolbar()
        refreshSortIcon()
        Telemetry.log(this, "createMain: fim")
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val ok = super.onCreateOptionsMenu(menu)
        menu.findItem(R.id.action_tami_radio)?.title =
            getString(R.string.radio_title_format, Settings.assistantName(this))
        return ok
    }

    override fun onStart() {
        super.onStart()
        Telemetry.log(this, "MAIN onStart")
        CrashLogger.writeLog(this, "MARK: onStart")
        AnimatedBackground.apply(this)
        if (!Account.loggedIn(this)) return
        if (!mainViewsReady) return
        if (appliedAccent != Settings.accent(this)) {
            appliedAccent = Settings.accent(this)
            recreate()
        }
        Playback.listener = this
        syncMiniPlayer()
        refreshSortIcon()
        seedAutoPlaylists()
        UpdateChecker.check(this)
        val updated = Changelog.checkUpdated(this)
        val changelog = Changelog.check(this)
        SeasonGreeting.showOncePerDay(this, skip = updated || changelog)
        Pool.post {
            Blacklist.refresh(this)
            Pool.onUi {
                if (!isFinishing && !isDestroyed &&
                    Blacklist.isBanned(this) && !Blacklist.warnedOnce(this)
                ) {
                    Blacklist.markWarned(this)
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.blacklist_title)
                        .setMessage(R.string.blacklist_message)
                        .setPositiveButton(R.string.close, null)
                        .show()
                }
            }
        }
    }

    private fun seedAutoPlaylists() {
        val ctx = applicationContext
        Pool.post {
            try {
                val db = PlaylistDb.get(ctx)
                db.ensureSpecialPlaylists(ctx)
                if (Permissions.hasAccess(ctx)) {
                    db.syncAutoSongs(ctx, Library.allSongs(ctx))
                }
            } catch (t: Throwable) {
                CrashLogger.writeLog(ctx, "MAIN: playlists automaticas falharam -> $t")
            }
        }
    }

    override fun onStop() {
        if (Playback.listener === this) Playback.listener = null
        AnimatedBackground.stop()
        MotionControls.detach()
        virgin.stopForBackground()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        Telemetry.log(this, "MAIN onResume")
        CrashLogger.writeLog(this, "MARK: onResume")
        if (!mainViewsReady) return
        // O slot do `Playback.listener` é único e a Activity de baixo nem sempre é parada: no
        // PiP de vídeo ela só é pausada, e a VideoPlayerActivity toma o slot no onResume e o
        // devolve como `null` no onPause/onStop. Nesse caminho o `onStart` da MainActivity
        // NÃO roda de novo, então ninguém ficava com o slot e todo `notifySong` era
        // descartado — a mini player congelava na faixa antiga enquanto o áudio (e a
        // notificação, que leem `currentSong` direto) seguiam certos. Revindicar aqui
        // conserta: quando esta tela está em foreground é ela que tem o slot.
        Playback.listener = this
        syncMiniPlayer()
        syncToolbar()
        // Reavalia a estação sempre que o app volta ao foreground: se a meia-noite passou
        // enquanto o app estava aberto, o gorro de Papai Noel / enfeites somem imediatamente.
        SeasonLauncher.sync(this)
        MotionControls.attachIfEnabled(
            this,
            onShake = {
                if (Playback.queue.isNotEmpty() && Playback.isReady) Playback.next()
            },
            onTilt = { dir ->
                val am = getSystemService(AudioManager::class.java)
                am?.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (dir > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI
                )
            }
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (Ambient.isOn()) {
            val step = 0.05f
            val vol = when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> Ambient.state().volume + step
                KeyEvent.KEYCODE_VOLUME_DOWN -> Ambient.state().volume - step
                else -> null
            }
            if (vol != null) {
                Ambient.setVolume(vol.coerceIn(0f, 1f))
                Toast.makeText(
                    this,
                    getString(R.string.ambient_volume, (Ambient.state().volume * 100).toInt()),
                    Toast.LENGTH_SHORT
                ).show()
                return true
            }
        }
        // TV: botão "Play/Pause" global ou abrir fila rapidamente
        if (UiMode.isTv(this)) {
            when (keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    Playback.toggle()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    Playback.next()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    Playback.prev()
                    return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    if (Playback.queue.isNotEmpty()) {
                        QueueSheetFragment.show(supportFragmentManager)
                        return true
                    }
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        playbackBind?.let { Playback.release(it) }
        playbackBind = null
        virgin.destroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_TAG, currentTag)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == Permissions.REQUEST_AUDIO) {
            syncMiniPlayer()
            syncToolbar()
            return
        }
        val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        if (requestCode == MainVirgin.REQ_VIRGIN_MIC || requestCode == MainVirgin.REQ_VIRGIN_STORAGE) {
            virgin.onPermissionResult(requestCode, granted)
        }
    }

    private fun syncVirginIcon() {
        if (::miniVirgin.isInitialized) {
            val color = ContextCompat.getColor(
                this,
                if (virgin.isActive) R.color.primary else R.color.text_secondary
            )
            miniVirgin.setColorFilter(color)
        }
    }

    private fun fragmentFor(tag: String): Fragment {
        return when (tag) {
            VirginHomeFragment::class.java.simpleName -> VirginHomeFragment()
            BibliotecaFragment::class.java.simpleName -> BibliotecaFragment()
            FavoritesTabFragment::class.java.simpleName -> FavoritesTabFragment()
            VideosTabFragment::class.java.simpleName -> VideosTabFragment()
            AlbumsTabFragment::class.java.simpleName -> AlbumsTabFragment()
            ArtistsTabFragment::class.java.simpleName -> ArtistsTabFragment()
            PlaylistsTabFragment::class.java.simpleName -> PlaylistsTabFragment()
            PodcastsTabFragment::class.java.simpleName -> PodcastsTabFragment()
            else -> SongsTabFragment()
        }
    }

    fun openTab(tag: String, fragment: Fragment) {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        showTab(tag, fragment)
    }

    private fun showTab(tag: String, fragment: Fragment) {
        currentTag = tag
        CrashLogger.writeLog(this, "MARK: showTab $tag iniciado")
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.frag_tab_in, R.anim.frag_slide_up_out)
            .replace(R.id.fragment_container, fragment, tag)
            .commit()
        crashContainerCheck()
        syncToolbar()
    }

    private fun crashContainerCheck() {
        CrashLogger.writeLog(
            this,
            "MARK: container apos commit visivel=${supportFragmentManager.findFragmentById(R.id.fragment_container)?.let { it.javaClass.simpleName } ?: "NULL"} " +
                "views=" + (findViewById<android.widget.FrameLayout>(R.id.fragment_container))?.let { it.childCount } ?: "sem container"
        )
    }

    private fun pushDetail(fragment: Fragment, tag: String) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.frag_slide_up_in, R.anim.frag_slide_up_out, R.anim.frag_pop_in, R.anim.frag_slide_down_out)
            .replace(R.id.fragment_container, fragment, tag)
            .addToBackStack(tag)
            .commit()
        syncToolbar()
    }

    fun openAlbum(album: Album) {
        pushDetail(LibraryDetailFragment.album(album), "album_detail")
    }

    fun openArtist(artist: Artist) {
        pushDetail(ArtistTimelineFragment.artist(artist), "artist_timeline")
    }

    fun openArtistLibrary(artist: Artist) {
        pushDetail(LibraryDetailFragment.artist(artist), "artist_detail")
    }

    fun openPlaylist(playlist: Playlist) {
        pushDetail(PlaylistDetailFragment.forPlaylist(playlist), "playlist_detail")
    }

    /** F3: abre os episódios de uma assinatura, com título, autor e capa que a lista já tem. */
    fun openPodcast(feed: PodcastFeedRow) {
        pushDetail(
            PodcastDetailFragment.forPodcast(
                feed.id,
                feed.title?.takeIf { it.isNotBlank() } ?: getString(R.string.podcast),
                feed.author.orEmpty(),
                feed.artworkUrl.orEmpty()
            ),
            "podcast_detail"
        )
    }

    /** Abre a tela de reprodução própria (usado pela home e pelo mini player). */
    fun openNowPlaying() {
        // F2b: com um vídeo no item atual, a NowPlaying é a tela ERRADA. Ela mostra a arte
        // grande e os controles de música, mas não tem superfície de vídeo — o áudio do
        // vídeo saía e a imagem nunca aparecia, com a miniatura do vídeo no lugar da tela.
        //
        // Não dá para consertar só redirecionando dentro do `onSongChanged` da
        // NowPlayingActivity (que era o caminho do vídeo que *virou* o item atual): aqui o
        // vídeo já é o item atual quando a tela abre, então nenhuma troca de faixa dispara
        // nada e o redirecionamento nunca acontecia. A decisão é no clique, com o motor já
        // no estado em que vai ficar.
        val song = Playback.currentSong
        if (song != null && song.needsVideoScreen) {
            VideoPlayerActivity.showPlaying(this)
            return
        }
        startActivity(Intent(this, NowPlayingActivity::class.java))
    }

    /** Atalho do dashboard da Virgin: troca a bottom nav / seção da Biblioteca. */
    fun openHomeShortcut(key: String) {
        when (key) {
            "songs" -> {
                bottomNav.selectedItemId = R.id.nav_songs
                openTab(SongsTabFragment::class.java.simpleName, SongsTabFragment())
            }
            else -> {
                pendingSection = key
                BibliotecaFragment.pending = key
                bottomNav.selectedItemId = R.id.nav_library
            }
        }
    }

    /** Abre a Biblioteca já numa seção (usado pelos atalhos do dashboard). */
    fun openLibrarySection(section: String) {
        pendingSection = section
        BibliotecaFragment.pending = section
        bottomNav.selectedItemId = R.id.nav_library
    }

    private fun syncToolbar() {
        if (!mainViewsReady) return
        val fragment = topFragment()
        val hasBackStack = supportFragmentManager.backStackEntryCount > 0
        val isVirginHome = fragment is VirginHomeFragment

        miniPlayer.visibility = if (Playback.currentSong != null) View.VISIBLE else View.GONE

        toolbar.navigationIcon = if (hasBackStack) {
            ContextCompat.getDrawable(this, R.drawable.ic_arrow_back)
        } else {
            null
        }

        if (isVirginHome && !hasBackStack) {
            toolbar.title = ""
            toolbar.background = null
        } else {
            toolbar.background = ContextCompat.getDrawable(this, R.drawable.bg_navbar)
            toolbar.title = when (fragment) {
                is BibliotecaFragment -> fragment.title()
                is PlaylistsTabFragment -> getString(R.string.tab_playlists)
                is SongsTabFragment -> getString(R.string.tab_songs)
                is AlbumsTabFragment -> getString(R.string.tab_albums)
                is ArtistsTabFragment -> getString(R.string.tab_artists)
                is FavoritesTabFragment -> getString(R.string.tab_favorites)
                is VideosTabFragment -> getString(R.string.tab_videos)
                is LibraryDetailFragment -> fragment.title()
                is PlaylistDetailFragment -> fragment.title()
                else -> tabTitle(currentTag)
            }
        }
    }

    private fun refreshSortIcon() {
        if (!mainViewsReady) return
        val item = toolbar.menu.findItem(R.id.action_sort) ?: return
        item.icon = ContextCompat.getDrawable(
            this,
            if (Settings.sortAlphabetical(this)) R.drawable.ic_sort_alpha else R.drawable.ic_sort
        )
    }

    private fun tabTitle(tag: String): String {
        return when (tag) {
            VirginHomeFragment::class.java.simpleName -> getString(R.string.tab_virgin)
            BibliotecaFragment::class.java.simpleName -> getString(R.string.tab_biblioteca)
            FavoritesTabFragment::class.java.simpleName -> getString(R.string.tab_favorites)
            VideosTabFragment::class.java.simpleName -> getString(R.string.tab_videos)
            AlbumsTabFragment::class.java.simpleName -> getString(R.string.tab_albums)
            ArtistsTabFragment::class.java.simpleName -> getString(R.string.tab_artists)
            PlaylistsTabFragment::class.java.simpleName -> getString(R.string.tab_playlists)
            else -> getString(R.string.tab_songs)
        }
    }

    private fun topFragment(): Fragment? {
        val fm = supportFragmentManager
        val count = fm.backStackEntryCount
        if (count > 0) {
            val name = fm.getBackStackEntryAt(count - 1).name
            return fm.findFragmentByTag(name)
        }
        return fm.findFragmentByTag(currentTag)
    }

    private fun syncMiniPlayer() {
        if (!mainViewsReady) return
        val song = Playback.currentSong
        if (song == null) {
            // Antes ficava com o texto da faixa anterior e a barra aparecia de novo por causa
            // do `syncToolbar`. Limpar aqui evita o flash da música velha quando a fila volta.
            miniTitle.text = ""
            miniArtist.text = ""
            miniArt.setImageDrawable(null)
            miniRadioNext.visibility = View.GONE
            miniPlayer.visibility = View.GONE
            return
        }
        miniTitle.text = song.title
        miniArtist.text = song.artist
        ArtLoader.loadSong(song, miniArt)
        // O botão de girar só faz sentido no rádio: em música ele pularia faixa como um
        // "próxima" comum, que o swipe e o botão de fone já cobrem.
        miniRadioNext.visibility = if (song.isRadio) View.VISIBLE else View.GONE
        val playing = Playback.isPlaying
        miniPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        miniShuffle.tint(if (Playback.shuffle) R.color.primary else R.color.text_secondary)
        val (icon, color) = when {
            Playback.repeatOne -> R.drawable.ic_repeat_one to R.color.primary
            Playback.repeatAll -> R.drawable.ic_repeat to R.color.primary
            else -> R.drawable.ic_repeat to R.color.text_secondary
        }
        miniRepeat.setImageResource(icon)
        miniRepeat.tint(color)
        val songId = song.id
        val key = QueueKey.encode(song)
        Pool.post {
            val fav = PlaylistDb.get(applicationContext).isFavorite(songId)
            Pool.onUi {
                if (!mainViewsReady) return@onUi
                if (!QueueKey.sameType(Playback.currentKey, key)) return@onUi
                miniLike.setImageResource(if (fav) R.drawable.ic_favorite else R.drawable.ic_heart)
                miniLike.tint(if (fav) R.color.primary else R.color.text_secondary)
            }
        }
    }

    private fun ImageView.tint(colorRes: Int) {
        setColorFilter(androidx.core.content.ContextCompat.getColor(context, colorRes))
    }

    private fun toggleMiniLike() {
        val song = Playback.currentSong ?: return
        val songId = song.id
        Pool.post {
            val db = PlaylistDb.get(applicationContext)
            val fav = db.isFavorite(songId)
            db.setFavorite(song, !fav)
            Pool.onUi {
                if (mainViewsReady) syncMiniPlayer()
            }
        }
    }

    override fun onSongChanged(song: Song?, index: Int) {
        if (!mainViewsReady) return
        if (song == null) {
            if (miniPlayer.visibility != View.GONE) miniPlayer.visibility = View.GONE
        } else {
            syncMiniPlayer()
            syncToolbar()
            virgin.announceRadioSong(song)
            // A faixa mudou fora da lista: o fundo de "tocando agora" andou para a música
            // antiga e ficava lá até a lista recarregar. As telas que mostram o destaque se
            // avisam por conta própria — veja [HighlightSync].
            syncListHighlight()
            // F2b: vídeo entrou na fila misturada e virou o item atual. Sem isto o áudio sai
            // pela mini player e a imagem não aparece em lugar nenhum — vídeo precisa de
            // surface, e a surface só existe na tela de vídeo, que abre aqui já grudada no
            // motor (sem `Playback.start`, para não trocar a fila).
            if (song.needsVideoScreen) VideoPlayerActivity.showPlaying(this)
        }
    }

    /**
     * Avisa a lista visível de que a faixa mudou.
     *
     * Percorre o fragmento de topo **e** os filhos: álbum, artista, playlist e favoritas
     * são filhos da Biblioteca, e é lá que a lista fica quando o usuário troca de faixa pela
     * mini player — justamente com a lista aberta na tela.
     */
    private fun syncListHighlight() {
        val root = supportFragmentManager.findFragmentById(R.id.fragment_container) ?: return
        (root as? HighlightSync)?.syncHighlight()
        root.childFragmentManager.fragments.forEach { (it as? HighlightSync)?.syncHighlight() }
    }

    override fun onPlayStateChanged(isPlaying: Boolean) {
        if (!mainViewsReady) return
        miniPlay.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
    }

    override fun onProgress(positionMs: Long, durationMs: Long) {
    }
}