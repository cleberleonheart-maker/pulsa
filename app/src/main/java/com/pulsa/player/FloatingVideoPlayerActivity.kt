package com.pulsa.player

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.media3.ui.PlayerView
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.media.MusicEditor
import com.pulsa.player.playback.Playback

/**
 * Item 30x — player flutuante de verdade sobre outros apps (áudio sobre vídeo).
 *
 * É uma activity de tema translucido lançada com FLAG_ACTIVITY_NEW_TASK a partir da
 * tela de vídeo / mini player. Anexa ao [Playback.player] existente (mesma sessão, mesma
 * posicao, mesma fila) sem chamar [Playback.start], igual ao modo "anexo" da
 * [VideoPlayerActivity].
 *
 * Requer a permissao SYSTEM_ALERT_WINDOW (concedida manualmente em "Aparencia especial").
 * Se nao houver permissao, mostra um dialog explicativo e oferece ir aos ajustes do sistema.
 */
class FloatingVideoPlayerActivity : ComponentActivity() {

    private lateinit var playerView: PlayerView
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnClose: ImageButton
    private lateinit var root: android.view.View

    private var playbackBind: Playback.Bind? = null
    private var isPlaying = false
    private var xOffset = 0f
    private var yOffset = 0f

    private val prefs by lazy {
        ContextCompat.getApplicationContext(this)
            .getSharedPreferences("pulsa_floating", Context.MODE_PRIVATE)
    }

    companion object {
        const val KEY_FLOAT_X = "fvp_x"
        const val KEY_FLOAT_Y = "fvp_y"

        fun start(context: Context) {
            val intent = Intent(context, FloatingVideoPlayerActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Sem permissao de sobreposicao: nao e possivel desenhar sobre outros apps.
        if (!android.provider.Settings.canDrawOverlays(this)) {
            showOverlayPermissionDialog()
            finish()
            return
        }

        setContentView(R.layout.activity_floating_video_player)

        playerView = findViewById(R.id.fvp_player)
        btnPlayPause = findViewById(R.id.fvp_play_pause)
        btnClose = findViewById(R.id.fvp_close)
        root = findViewById(R.id.fvp_root)

        // Tamanho e posicao da janela flutuante.
        applyWindowParams()

        // Arrastar a janela: o toque fora dos botoes move a janela.
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    xOffset = event.rawX - window.attributes.x
                    yOffset = event.rawY - window.attributes.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    updatePosition(event.rawX - xOffset, event.rawY - yOffset)
                    true
                }
                else -> false
            }
        }
        // Os botoes nao devem mover a janela ao tocar.
        btnPlayPause.isClickable = true
        btnClose.isClickable = true

        btnPlayPause.setOnClickListener { togglePlayback() }
        btnClose.setOnClickListener {
            cleanup()
            finish()
        }

        // Anexa ao player existente (mesma sessao, mesma posicao, mesma fila).
        playbackBind = Playback.connect(this) {
            playerView.player = Playback.player
            Playback.setVideoTrackEnabled(true)
            isPlaying = Playback.isPlaying
            updatePlayPauseIcon()
        }
    }

    private fun applyWindowParams() {
        val params = window.attributes
        params.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        params.format = android.graphics.PixelFormat.TRANSLUCENT
        params.gravity = Gravity.TOP or Gravity.START
        params.width = WindowManager.LayoutParams.WRAP_CONTENT
        params.height = WindowManager.LayoutParams.WRAP_CONTENT
        // Restaura posicao salva ou usa canto superior-direito.
        params.x = prefs.getInt(KEY_FLOAT_X, -1).coerceAtLeast(0)
        params.y = prefs.getInt(KEY_FLOAT_Y, -1).coerceAtLeast(0)
        if (params.x == 0 && params.y == 0) {
            // Primeira vez: posicao default no canto superior direito.
            params.x = 50
            params.y = 150
        }
        window.attributes = params
    }

    private fun updatePosition(x: Float, y: Float) {
        val params = window.attributes
        params.x = x.toInt().coerceAtLeast(0)
        params.y = y.toInt().coerceAtLeast(0)
        window.attributes = params
    }

    private fun savePosition() {
        val params = window.attributes
        prefs.edit().putInt(KEY_FLOAT_X, params.x).putInt(KEY_FLOAT_Y, params.y).apply()
    }

    private fun togglePlayback() {
        if (Playback.isPlaying) Playback.pause() else Playback.play()
        isPlaying = Playback.isPlaying
        updatePlayPauseIcon()
    }

    private fun updatePlayPauseIcon() {
        btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun showOverlayPermissionDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.fvp_grant_overlay_title)
            .setMessage(R.string.fvp_grant_overlay_msg)
            .setPositiveButton(R.string.fvp_grant_overlay_action) { _, _ ->
                val intent = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                    .setData(android.net.Uri.parse("package:${packageName}"))
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setCancelable(false)
            .show()
    }

    override fun onUserLeaveHint() {
        // Mantem a janela flutuante visível quando o usuario sai do app.
        super.onUserLeaveHint()
    }

    override fun onPause() {
        super.onPause()
        // Nao pausa o player nem desanexa: a janela continua visível sobre outro app.
        savePosition()
    }

    override fun onStop() {
        super.onStop()
        savePosition()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        savePosition()
        playbackBind?.let { Playback.release(it) }
        playbackBind = null
        playerView.player = null
        // So desliga a trilha de video se o usuario fechou explicitamente (nao quando o
        // sistema recolhe a janela). A chamada eh inofensiva para itens sem video.
        Playback.setVideoTrackEnabled(false)
    }

    /** Ponto de entrada unico: usa [start] em vez de instanciar direto. */
    @SuppressLint("MissingSuperCall")
    fun start(context: Context) = start(context)
}
