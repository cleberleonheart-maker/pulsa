package com.pulsa.player

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.pulsa.player.model.Song
import com.pulsa.player.playback.Playback
import com.pulsa.player.core.Settings
import com.pulsa.player.sync.Lyrics
import com.pulsa.player.ui.AnimatedBackground
import com.pulsa.player.ui.NowPlayingFragment
import com.pulsa.player.util.UiMode

/**
 * Now Playing como Activity própria: abre por cima da navegação, tem toolbar
 * e back próprios — desacopla o player da tira de abas (esqueleto novo).
 */
class NowPlayingActivity : AppCompatActivity(), Playback.Listener {

    private fun fragment(): NowPlayingFragment? =
        supportFragmentManager.findFragmentByTag(TAG) as? NowPlayingFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Settings.accentStyle(this))
        super.onCreate(savedInstanceState)
        // O manifest trava retrato no celular; em TV a tela é sempre paisagem e o retrato
        // apareceria com tarjas pretas nas laterais.
        if (UiMode.isTv(this)) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        setContentView(R.layout.activity_now_playing)
        AnimatedBackground.apply(this)

        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.np_toolbar)
            .setNavigationOnClickListener { finish() }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.np_container, NowPlayingFragment(), TAG)
                .commit()
            supportFragmentManager.executePendingTransactions()
        }
        val captionLines = intent.getStringArrayExtra(EXTRA_CAPTION_LYRICS)
            ?.mapNotNull { Lyrics.decodeCaptionLine(it) }
            .orEmpty()
        fragment()?.setCaptionLyrics(captionLines)
    }

    override fun onStart() {
        super.onStart()
        current = this
        Playback.listener = this
    }

    override fun onResume() {
        super.onResume()
        fragment()?.render()
    }

    override fun onStop() {
        if (Playback.listener === this) Playback.listener = null
        if (current === this) current = null
        super.onStop()
    }

    fun refreshVisuals() {
        fragment()?.refreshVisuals()
    }

    override fun onSongChanged(song: Song?, index: Int) {
        fragment()?.render()
        // F2b: o mesmo da home — vídeo que virou o item atual precisa da tela de vídeo para
        // ter imagem. A tela abre grudada no motor, sem trocar a fila. `needsVideoScreen`
        // também cobre o episódio de podcast em vídeo (F3).
        if (song?.needsVideoScreen == true && fragment()?.isCaptionMode() != true) {
            VideoPlayerActivity.showPlaying(this)
        }
    }

    override fun onPlayStateChanged(isPlaying: Boolean) {
        fragment()?.refreshPlayIcon()
    }

    override fun onProgress(positionMs: Long, durationMs: Long) {
        fragment()?.refreshProgress(positionMs, durationMs)
    }

    companion object {
        const val EXTRA_CAPTION_LYRICS = "caption_lyrics"
        private const val TAG = "now_playing"

        @Volatile
        var current: NowPlayingActivity? = null
    }
}