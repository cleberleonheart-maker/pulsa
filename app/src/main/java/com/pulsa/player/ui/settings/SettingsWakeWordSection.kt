package com.pulsa.player.ui.settings

import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.pulsa.player.R
import com.pulsa.player.SettingsActivity
import com.pulsa.player.core.Pool
import com.pulsa.player.core.Settings
import com.pulsa.player.dj.Hotword
import com.pulsa.player.dj.HotwordRecorder
import com.pulsa.player.dj.HotwordSample

/**
 * DJ — a palavra de ativação personalizada (wake word).
 *
 * A gravação sai da main thread ([Pool.post]): são [HotwordRecorder.RECORD_MS] de
 * `AudioRecord` bloqueante, e travar a tela de Configurações por 3 segundos era o
 * sintoma, não o detalhe. O que se grava é o envelope de energia do [HotwordSample],
 * não o áudio — o diálogo diz isso na mensagem, porque microfone é assunto sensível e
 * a pessoa precisa ler a diferença antes de apertar.
 */

internal fun SettingsActivity.refreshWakeWord() {
    val temAmostra = Settings.hotwordSample(this).isNotBlank()
    findViewById<TextView>(R.id.wake_word_value)?.text =
        if (temAmostra) getString(R.string.wake_word_saved)
        else getString(R.string.wake_word_none)
}

/**
 * Diálogo de gravar/apagar a palavra. [enableAfterRecord] é o "vim do interruptor":
 * quem ligou o switch sem ter palavra pediu a gravação como condição de ligar, e o
 * interruptor tem que acender depois — senão a pessoa gravou, aceitou, e tudo continua
 * desligado sem ninguém ter desligado.
 */
internal fun SettingsActivity.promptWakeWord(enableAfterRecord: Boolean = false) {
    val builder = MaterialAlertDialogBuilder(this)
        .setTitle(R.string.wake_word_row)
        .setMessage(R.string.wake_word_dialog_msg)
        .setPositiveButton(R.string.wake_word_record) { _, _ ->
            startWakeWordRecording(enableAfterRecord)
        }
    if (Settings.hotwordSample(this).isNotBlank()) {
        builder.setNeutralButton(R.string.wake_word_delete) { _, _ -> deleteWakeWord() }
    }
    builder.setNegativeButton(R.string.cancel, null)
    builder.show()
}

internal fun SettingsActivity.startWakeWordRecording(enableAfterRecord: Boolean = false) {
    Toast.makeText(this, R.string.wake_word_recording, Toast.LENGTH_LONG).show()
    Pool.post {
        val sample = HotwordRecorder.record(this)
        Pool.onUi {
            if (sample == null) {
                Toast.makeText(this, R.string.wake_word_fail, Toast.LENGTH_LONG).show()
                return@onUi
            }
            Settings.setHotwordSample(
                this, HotwordSample.encode(sample.sampleRate, sample.envelope)
            )
            refreshWakeWord()
            Toast.makeText(this, R.string.wake_word_recorded, Toast.LENGTH_SHORT).show()
            if (enableAfterRecord) {
                // O listener do switch grava a preferência e pede o serviço — a palavra
                // já existe, então ele não cai no ramo de "pede a gravação de novo".
                findViewById<MaterialSwitch>(R.id.wake_word_switch)?.isChecked = true
            }
            // A palavra regravada com o serviço no ar precisa valer na hora: a escuta
            // guarda o envelope velho até o serviço nascer de novo. Parar e religar é
            // o mesmo caminho do keepAlive, só sem esperar a próxima sondagem de 5 s.
            Hotword.stopIfRunning(this)
            Hotword.startIfNeeded(this)
        }
    }
}

internal fun SettingsActivity.deleteWakeWord() {
    Settings.setHotwordSample(this, "")
    Settings.setHotwordWordOn(this, false)
    findViewById<MaterialSwitch>(R.id.wake_word_switch)?.isChecked = false
    refreshWakeWord()
    Toast.makeText(this, R.string.wake_word_deleted, Toast.LENGTH_SHORT).show()
    // Sem palavra e sem mãos-livres, o serviço não tem por que viver. Com mãos-livres
    // ligado ele continua: o botão "Ouvir" não depende da palavra.
    if (!Settings.hotword(this)) Hotword.stopIfRunning(this)
}