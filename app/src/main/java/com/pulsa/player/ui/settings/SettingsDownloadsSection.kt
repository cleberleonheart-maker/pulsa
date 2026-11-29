package com.pulsa.player.ui.settings

import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.pulsa.player.R
import com.pulsa.player.SettingsActivity
import com.pulsa.player.core.Helper
import com.pulsa.player.core.KidsMode
import com.pulsa.player.core.Settings
import com.pulsa.player.core.ThreadPool
import com.pulsa.player.media.DownloadService
import com.pulsa.player.media.OfflineSpace
import com.pulsa.player.media.OfficialMediaResolver
import com.pulsa.player.media.UrlDownloader
import com.pulsa.player.playback.Playback
import com.pulsa.player.work.PulsaWork

/**
 * Downloads, dados e modo kids — download por URL, limites, capas e PIN.
 */

internal fun SettingsActivity.startDownload() {
    if (Settings.kidsMode(this)) {
        Toast.makeText(this, R.string.kids_download_blocked, Toast.LENGTH_SHORT).show()
        return
    }
    val url = findViewById<EditText>(R.id.download_url).text.toString().trim()
    val name = findViewById<EditText>(R.id.download_name).text.toString().trim()
    // #277 – a resolução vai para a rede em background: no main thread o
    // HttpURLConnection lançaria NetworkOnMainThreadException e o link era
    // tratado como página comum.
    OfficialMediaResolver.resolveAsync(url) { resolved ->
        val targetUrl = resolved?.directUrl ?: url
        if (resolved == null) {
            val errorRes = UrlDownloader.validate(url)
            if (errorRes != null) {
                Toast.makeText(
                    this, errorRes,
                    if (errorRes == R.string.download_direct_only) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                ).show()
            } else {
                enqueueDownload(targetUrl, name)
            }
        } else {
            // O nome sugerido pelo resolver (artista - faixa) é melhor que o da URL.
            enqueueDownload(targetUrl, name.ifEmpty { resolved.name.orEmpty() })
        }
    }
}

private fun SettingsActivity.enqueueDownload(targetUrl: String, name: String) {
    val finalName = name.ifEmpty { UrlDownloader.guessName(targetUrl) }
    val app = applicationContext
    // O teto e o espaço livre vêm do Room + MediaStore (podcast), então a leitura sai da main.
    ThreadPool.post {
        val limit = OfflineSpace.limitBytes(app)
        val used = OfflineSpace.usedBytes(app, fresh = true)
        val free = OfflineSpace.freeBytes(app)
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            when {
                limit > 0L && used >= limit -> MaterialAlertDialogBuilder(this)
                    .setMessage(R.string.downloads_limit_reached)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()

                free in 1 until OfflineSpace.LOW_FREE_BYTES -> MaterialAlertDialogBuilder(this)
                    .setMessage(getString(R.string.downloads_warning_free, Helper.formatBytes(free)))
                    .setPositiveButton(R.string.download) { _, _ -> enqueueNow(targetUrl, finalName) }
                    .setNegativeButton(R.string.cancel, null)
                    .show()

                else -> enqueueNow(targetUrl, finalName)
            }
        }
    }
}

private fun SettingsActivity.enqueueNow(targetUrl: String, finalName: String) {
    // Fila própria do Download Center: pausa/retomada, progresso e limite de espaço iguais
    // aos do vídeo. O Worker continua só para podcast e prefetch, que precisam gravar o
    // `file_path` do episódio no Room.
    DownloadService.enqueueUrl(this, finalName, targetUrl, finalName)
    Toast.makeText(this, R.string.download_started, Toast.LENGTH_SHORT).show()
}

internal fun SettingsActivity.refreshDownloadLimit(valueView: TextView?) {
    val mb = Settings.downloadLimitMb(this)
    valueView?.text = if (mb <= 0) {
        getString(R.string.downloads_limit_value_none)
    } else {
        Helper.formatBytes(mb * 1024L * 1024L)
    }
}

/**
 * Item 293 — modo família/kids. O interruptor é protegido por senha: ligar cria uma senha
 * (se ainda não houver), desligar exige a senha. A triagem das faixas está em `KidsFilter`
 * e o teto de volume em `KidsMode`.
 */
internal fun SettingsActivity.setupKidsMode() {
    val kidsSwitch = findViewById<MaterialSwitch>(R.id.kids_mode_switch)
    val pinRow = findViewById<View>(R.id.kids_pin_row)
    val pinButton = findViewById<MaterialButton>(R.id.kids_pin_button)

    fun refreshPinRow() {
        pinRow.visibility =
            if (Settings.kidsPin(self).isNotBlank()) View.VISIBLE else View.GONE
    }

    fun enableKidsMode() {
        Settings.setKidsMode(self, true)
        KidsMode.clampVolume(self)
        if (Playback.applyKidsFilter() == 0) {
            Toast.makeText(self, R.string.kids_queue_cleared, Toast.LENGTH_LONG).show()
        }
        refreshPinRow()
    }

    kidsSwitch.isChecked = Settings.kidsMode(this)
    refreshPinRow()

    kidsSwitch.setOnCheckedChangeListener { _, checked ->
        if (checked) {
            if (Settings.kidsPin(self).isBlank()) {
                promptNewPin(
                    onOk = { hash ->
                        Settings.setKidsPin(self, hash)
                        enableKidsMode()
                    },
                    onCancel = { kidsSwitch.isChecked = false }
                )
            } else {
                enableKidsMode()
            }
        } else {
            val stored = Settings.kidsPin(self)
            if (stored.isBlank()) {
                Settings.setKidsMode(self, false)
            } else {
                promptPin(R.string.kids_pin_ask_off) { pin ->
                    if (pin != null && KidsMode.matches(pin, stored)) {
                        Settings.setKidsMode(self, false)
                    } else {
                        if (pin != null) {
                            Toast.makeText(
                                self, R.string.kids_pin_wrong, Toast.LENGTH_SHORT
                            ).show()
                        }
                        // Cancelou ou errou: o modo continua ligado, então o interruptor volta.
                        kidsSwitch.isChecked = true
                    }
                }
            }
        }
    }

    pinButton.setOnClickListener {
        val stored = Settings.kidsPin(self)
        promptPin(R.string.kids_pin_ask_change) { pin ->
            if (pin != null && KidsMode.matches(pin, stored)) {
                promptNewPin(titleRes = R.string.kids_pin_change_new, onOk = { hash ->
                    Settings.setKidsPin(self, hash)
                    Toast.makeText(
                        self, R.string.kids_pin_saved, Toast.LENGTH_SHORT
                    ).show()
                    refreshPinRow()
                })
            } else if (pin != null) {
                Toast.makeText(
                    self, R.string.kids_pin_wrong, Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}

/** Diálogo de senha: devolve o texto digitado, ou `null` se cancelar. */
internal fun SettingsActivity.promptPin(titleRes: Int, onResult: (String?) -> Unit) {
    val input = EditText(this).apply {
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or
            android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(android.text.InputFilter.LengthFilter(8))
    }
    MaterialAlertDialogBuilder(this)
        .setTitle(titleRes)
        .setView(input)
        .setPositiveButton(R.string.save) { _, _ -> onResult(input.text.toString()) }
        .setNegativeButton(R.string.cancel) { _, _ -> onResult(null) }
        .setOnCancelListener { onResult(null) }
        .show()
}

/** Diálogo de nova senha, com confirmação. Só chama [onOk] quando as duas batem. */
internal fun SettingsActivity.promptNewPin(
    titleRes: Int = R.string.kids_pin_create,
    onOk: (String) -> Unit,
    onCancel: () -> Unit = {}
) {
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (20 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad / 2, pad, 0)
    }
    fun field(hint: Int) = EditText(this).apply {
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or
            android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(android.text.InputFilter.LengthFilter(8))
        this.hint = getString(hint)
    }
    val first = field(R.string.kids_pin_new)
    val second = field(R.string.kids_pin_confirm)
    box.addView(first)
    box.addView(second)
    MaterialAlertDialogBuilder(this)
        .setTitle(titleRes)
        .setView(box)
        .setPositiveButton(R.string.save) { _, _ ->
            val a = first.text.toString()
            val b = second.text.toString()
            when {
                a.isBlank() ->
                    Toast.makeText(this, R.string.kids_pin_empty, Toast.LENGTH_SHORT).show()
                a.length < 4 ->
                    Toast.makeText(this, R.string.kids_pin_short, Toast.LENGTH_SHORT).show()
                a != b ->
                    Toast.makeText(this, R.string.kids_pin_mismatch, Toast.LENGTH_SHORT).show()
                else -> onOk(KidsMode.hash(a))
            }
        }
        .setNegativeButton(R.string.cancel) { _, _ -> onCancel() }
        .setOnCancelListener { onCancel() }
        .show()
}

internal fun SettingsActivity.promptDownloadLimit(valueView: TextView?) {
    val current = Settings.downloadLimitMb(this)
    val options = intArrayOf(0, 1024, 2048, 5120)
    val labels = options.map { mb ->
        if (mb <= 0) getString(R.string.downloads_limit_value_none)
        else Helper.formatBytes(mb * 1024L * 1024L)
    }.toTypedArray()
    MaterialAlertDialogBuilder(this)
        .setTitle(R.string.downloads_limit)
        .setSingleChoiceItems(labels, options.indexOfFirst { it == current }.let { if (it < 0) 0 else it }) { _, which ->
            Settings.setDownloadLimitMb(this, options[which])
            refreshDownloadLimit(valueView)
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

internal fun SettingsActivity.refreshOfflineCleanup(valueView: TextView?) {
    val days = Settings.offlineCleanupDays(this)
    valueView?.text = if (days <= 0) {
        getString(R.string.offline_cleanup_value_off)
    } else {
        getString(R.string.offline_cleanup_days, days)
    }
}

internal fun SettingsActivity.promptOfflineCleanup(valueView: TextView?) {
    val current = Settings.offlineCleanupDays(this)
    val options = intArrayOf(0, 7, 30, 60)
    val labels = options.map { days ->
        if (days <= 0) getString(R.string.offline_cleanup_value_off)
        else getString(R.string.offline_cleanup_days, days)
    }.toTypedArray()
    MaterialAlertDialogBuilder(this)
        .setTitle(R.string.offline_cleanup)
        .setSingleChoiceItems(labels, options.indexOfFirst { it == current }.let { if (it < 0) 0 else it }) { _, which ->
            Settings.setOfflineCleanupDays(this, options[which])
            refreshOfflineCleanup(valueView)
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

internal fun SettingsActivity.refreshPodcastAutoDownload(valueView: TextView?) {
    val count = Settings.podcastAutoDownloadCount(this)
    valueView?.text = if (count <= 0) {
        getString(R.string.podcast_auto_download_off)
    } else {
        getString(R.string.podcast_auto_download_value, count)
    }
}

internal fun SettingsActivity.promptPodcastAutoDownload(valueView: TextView?) {
    val current = Settings.podcastAutoDownloadCount(this)
    val options = intArrayOf(0, 1, 3, 5)
    val labels = options.map { count ->
        if (count <= 0) getString(R.string.podcast_auto_download_off)
        else getString(R.string.podcast_auto_download_value, count)
    }.toTypedArray()
    MaterialAlertDialogBuilder(this)
        .setTitle(R.string.podcast_auto_download)
        .setSingleChoiceItems(
            labels,
            options.indexOfFirst { it == current }.let { if (it < 0) 0 else it }
        ) { _, which ->
            Settings.setPodcastAutoDownloadCount(this, options[which])
            refreshPodcastAutoDownload(valueView)
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

/**
 * A credencial do Podcast Index, que é **opcional**.
 *
 * Sem ela, a busca de podcast usa a iTunes Search API, que é pública e não pede conta. Com
 * ela, o Podcast Index entra primeiro: o catálogo é maior, a busca é melhor e a API também
 * traz transcrição — que o app usa para responder pergunta sobre o episódio.
 *
 * Os dois campos (chave e segredo) são guardados como segredo, no `EncryptedSharedPreferences`,
 * como a chave do Gemini.
 */
internal fun SettingsActivity.refreshPodcastIndexKey(valueView: TextView?) {
    valueView?.text = if (Settings.hasPodcastIndex(this)) {
        getString(R.string.podcast_index_key_saved)
    } else {
        getString(R.string.podcast_index_key_missing)
    }
}

internal fun SettingsActivity.promptPodcastIndexKey(valueView: TextView?) {
    val keyInput = EditText(this).apply {
        setText(Settings.podcastIndexKey(this@promptPodcastIndexKey))
        hint = getString(R.string.podcast_index_key_label)
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        maxLines = 1
        isSingleLine = true
        setPadding(48, 16, 48, 16)
    }
    val secretInput = EditText(this).apply {
        setText(Settings.podcastIndexSecret(this@promptPodcastIndexKey))
        hint = getString(R.string.podcast_index_secret_label)
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        maxLines = 1
        isSingleLine = true
        setPadding(48, 16, 48, 16)
    }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(keyInput)
        addView(secretInput)
    }
    MaterialAlertDialogBuilder(this)
        .setTitle(R.string.podcast_index_key_row)
        .setMessage(R.string.podcast_index_key_subtitle)
        .setView(box)
        .setPositiveButton(R.string.save) { _, _ ->
            Settings.setPodcastIndexKey(this, keyInput.text.toString().trim())
            Settings.setPodcastIndexSecret(this, secretInput.text.toString().trim())
            refreshPodcastIndexKey(valueView)
            Toast.makeText(this, R.string.podcast_index_key_saved, Toast.LENGTH_SHORT).show()
        }
        .setNeutralButton(R.string.podcast_index_key_clear) { _, _ ->
            Settings.setPodcastIndexKey(this, "")
            Settings.setPodcastIndexSecret(this, "")
            refreshPodcastIndexKey(valueView)
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

internal fun SettingsActivity.startCoverDownload() {    val id = PulsaWork.downloadCovers(this)
    if (id == null) {
        Toast.makeText(this, R.string.covers_failed, Toast.LENGTH_SHORT).show()
        return
    }
    Toast.makeText(this, R.string.covers_started, Toast.LENGTH_SHORT).show()
    // O contexto é o de aplicação: o job termina quando o usuário já pode ter saído da tela.
    PulsaWork.watchCovers(applicationContext, id) { count ->
        val msg = if (count > 0) getString(R.string.covers_done, count) else getString(R.string.covers_none)
        Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
    }
}

