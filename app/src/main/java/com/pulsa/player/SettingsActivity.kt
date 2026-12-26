package com.pulsa.player
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsSeekBar
import android.widget.HorizontalScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.tabs.TabLayout
import com.journeyapps.barcodescanner.ScanContract
import com.pulsa.player.dj.Hotword
import com.pulsa.player.playback.Playback
import com.pulsa.player.ui.AnimatedBackground
import com.pulsa.player.sync.MirrorQr
import com.pulsa.player.core.Settings
import com.pulsa.player.core.Pool
import com.pulsa.player.data.PlaylistBackup
import com.pulsa.player.util.GestureRules
import com.pulsa.player.ui.settings.bindAppearance
import com.pulsa.player.ui.settings.bindAudio
import com.pulsa.player.ui.settings.bindSync
import com.pulsa.player.ui.settings.bindDj
import com.pulsa.player.ui.settings.bindDownloads
import com.pulsa.player.ui.settings.bindMaintenance
import com.pulsa.player.ui.settings.bindAccount
import com.pulsa.player.ui.settings.joinWithCode
import com.pulsa.player.ui.settings.buildBackup
import com.pulsa.player.ui.settings.applyRestore
import com.pulsa.player.ui.settings.showRestoreReport
import com.pulsa.player.ui.settings.SettingsSectionNav
import com.pulsa.player.ui.settings.promptWakeWord
import com.pulsa.player.ui.settings.refreshKeyboardStatus
import com.pulsa.player.ui.settings.refreshSoundProfileLabel

class SettingsActivity : AppCompatActivity() {

    private var sectionNav: SettingsSectionNav? = null
    private val swipeSlop by lazy { GestureRules.SECTION_SWIPE_DP * resources.displayMetrics.density }
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeDownAtMs = 0L
    private var swipePointerId = MotionEvent.INVALID_POINTER_ID
    private var swipeActive = false
    private var swipeBlocked = false
    private var swipeMulti = false

    internal val backupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@registerForActivityResult
            // Fora da main: `PlaylistBackup.export` varre a biblioteca uma vez para traduzir os
            // ids das correções de nome em caminho, e isso é uma consulta ao MediaStore. Com a
            // biblioteca grande, fazer isso no callback do launcher trava a tela.
            Pool.post {
                val json = runCatching { buildBackup().toString() }.getOrElse {
                    Pool.onUi {
                        Toast.makeText(this, R.string.backup_failed, Toast.LENGTH_SHORT).show()
                    }
                    return@post
                }
                Pool.onUi {
                    runCatching {
                        contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                        Toast.makeText(this, R.string.backup_done, Toast.LENGTH_SHORT).show()
                    }.onFailure {
                        Toast.makeText(this, R.string.backup_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

    internal val restoreLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            // Fora da main pelo mesmo motivo do backup: resolver caminho → faixa é MediaStore.
            // O restore inteiro vai junto, para o trabalho antigo (que era rápido e síncrono)
            // não ficar metade na main e metade fora — um `Playback.refreshFx()` disparado no
            // meio do restore mostraria o som antigo enquanto a biblioteca já mudou.
            Pool.post {
                val applied = runCatching {
                    val text = contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: return@post
                    applyRestore(text)
                }.getOrNull() ?: return@post
                Pool.onUi {
                    if (applied.settingsChanged) Playback.refreshFx()
                    showRestoreReport(applied.report, applied.profileChanged, applied.hotwordRestored)
                }
            }
        }

    // Mãos-livres precisa do microfone; se negado, o switch volta desligado.
    internal val hotwordLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val sw = findViewById<MaterialSwitch>(R.id.hotword_switch)
            sw.isChecked = granted
            Settings.setHotword(this, granted)
            if (granted) Hotword.startIfNeeded(this) else Hotword.stopIfRunning(this)
            if (!granted) {
                Toast.makeText(this, R.string.hands_free_no_mic, Toast.LENGTH_LONG).show()
            }
        }

    /**
     * Se o pedido de microfone da palavra veio do interruptor (e não da linha). Só
     * precisa viver até o resultado do launcher: é o "vim do switch" que o diálogo de
     * gravação usa para ligar o interruptor depois de gravar.
     */
    internal var wakeWordFromSwitch = false

    // A palavra de ativação também precisa do microfone. Concedida, abre direto o
    // diálogo de gravação (era o toque que pediu a permissão); negada, o switch
    // continua desligado — sem palavra gravada ele não tem o que ouvir.
    internal val wakeWordMicLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val viaSwitch = wakeWordFromSwitch
            wakeWordFromSwitch = false
            if (granted) {
                promptWakeWord(enableAfterRecord = viaSwitch)
            } else {
                Toast.makeText(this, R.string.wake_word_no_mic, Toast.LENGTH_LONG).show()
            }
        }

    /** QR lido pelo convidado: entra na sessão se o conteúdo for o código do Pulsa. */
    internal val scanLauncher =
        registerForActivityResult(ScanContract()) { result ->
            val contents = result?.contents
            if (contents == null) return@registerForActivityResult
            val code = MirrorQr.codeFrom(contents)
            if (code == null) {
                Toast.makeText(this, R.string.mirror_scan_invalid, Toast.LENGTH_SHORT).show()
            } else {
                joinWithCode(code)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Settings.accentStyle(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<View>(R.id.btn_settings_back).setOnClickListener { finish() }

        // Seções extraídas
        bindAppearance()
        bindAudio()
        bindSync()
        bindDj()
        bindDownloads()
        bindMaintenance()
        bindAccount()

        sectionNav = SettingsSectionNav(this).also { it.setup() }

        com.pulsa.player.util.TvFocus.applyTo(findViewById(android.R.id.content))
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        sectionNav?.restore(
            savedInstanceState.getInt(KEY_SECTION, 0),
            savedInstanceState.getInt(KEY_SCROLL, 0)
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        sectionNav?.snapshot()?.let { (section, scroll) ->
            outState.putInt(KEY_SECTION, section)
            outState.putInt(KEY_SCROLL, scroll)
        }
        super.onSaveInstanceState(outState)
    }

    /**
     * Abas horizontais: deslizar troca de seção. O toque é cancelado na view de baixo para não
     * virar clique acidental. Controles que já usam arrasto horizontal — sliders, abas e
     * scrolls horizontais — ficam de fora, e multi-toque nunca troca de seção.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val nav = sectionNav
        if (nav != null) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipePointerId = ev.getPointerId(0)
                    swipeStartX = ev.rawX
                    swipeStartY = ev.rawY
                    swipeDownAtMs = SystemClock.elapsedRealtime()
                    swipeActive = false
                    swipeMulti = false
                    swipeBlocked = touchStartsOnHorizontalControl(ev)
                }

                MotionEvent.ACTION_POINTER_DOWN -> swipeMulti = true

                MotionEvent.ACTION_MOVE -> {
                    if (ev.pointerCount > 1 || ev.findPointerIndex(swipePointerId) < 0) {
                        swipeMulti = true
                    }
                    if (swipeActive) return true
                    if (!swipeBlocked && !swipeMulti) {
                        val dx = ev.rawX - swipeStartX
                        val dy = ev.rawY - swipeStartY
                        val elapsedMs = SystemClock.elapsedRealtime() - swipeDownAtMs
                        val direction = GestureRules.sectionDirection(dx, dy, elapsedMs, swipeSlop)
                        if (direction != 0) {
                            swipeActive = true
                            val cancel = MotionEvent.obtain(ev)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            super.dispatchTouchEvent(cancel)
                            cancel.recycle()
                            nav.goBy(direction)
                            return true
                        }
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    swipePointerId = MotionEvent.INVALID_POINTER_ID
                    swipeMulti = false
                    if (swipeActive) {
                        swipeActive = false
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun touchStartsOnHorizontalControl(ev: MotionEvent): Boolean {
        var v: View? = findViewById(android.R.id.content)
        val location = IntArray(2)
        while (v != null) {
            if (v.visibility != View.VISIBLE) return false
            v.getLocationOnScreen(location)
            val inside = ev.rawX >= location[0] &&
                ev.rawX < location[0] + v.width &&
                ev.rawY >= location[1] &&
                ev.rawY < location[1] + v.height
            if (!inside) return false
            if (v is AbsSeekBar || v is TabLayout || v is HorizontalScrollView ||
                v.canScrollHorizontally(1) || v.canScrollHorizontally(-1)
            ) return true
            v = childAtPoint(v as? ViewGroup, ev.rawX, ev.rawY)
        }
        return false
    }

    private fun childAtPoint(group: ViewGroup?, x: Float, y: Float): View? {
        if (group == null) return null
        val location = IntArray(2)
        for (i in group.childCount - 1 downTo 0) {
            val child = group.getChildAt(i) ?: continue
            if (child.visibility != View.VISIBLE) continue
            child.getLocationOnScreen(location)
            if (x >= location[0] && x < location[0] + child.width &&
                y >= location[1] && y < location[1] + child.height
            ) return child
        }
        return null
    }

    override fun onStart() {
        super.onStart()
    }

    override fun onResume() {
        super.onResume()
        window.decorView.setBackgroundResource(R.drawable.bg_aurora)
        AnimatedBackground.stop()
        refreshKeyboardStatus()
        refreshSoundProfileLabel()
    }

    override fun onStop() {
        AnimatedBackground.stop()
        super.onStop()
    }

    /**
     * Busca segura: devolve `null` em vez de estourar quando o id some do layout.
     *
     * `findViewById` devolve tipo plataforma (`TextView!`) e o Kotlin só insere o check-null no
     * ponto do uso, então a falta do id estourava como NPE em `TextView.setText` — longe da
     * causa. Com o id no log dá para ver o que falta em vez de adivinhar pela linha do
     * stack trace.
     */
    internal inline fun <reified T : View> viewOrNull(id: Int): T? {
        val found = findViewById<T>(id)
        if (found == null) {
            Log.e(TAG, "view ausente no layout: " + resources.getResourceEntryName(id))
        }
        return found
    }

    internal companion object {
        const val TAG = "PulsaSettings"
        const val KEY_SECTION = "settings_section"
        const val KEY_SCROLL = "settings_scroll"
    }
}
