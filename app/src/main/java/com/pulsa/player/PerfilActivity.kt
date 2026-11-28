package com.pulsa.player

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.materialswitch.MaterialSwitch
import com.pulsa.player.data.Library
import com.pulsa.player.ui.AnimatedBackground
import com.pulsa.player.ui.VoiceDiagnostics
import com.pulsa.player.core.Changelog
import com.pulsa.player.dj.DjLearn
import com.pulsa.player.core.Profile
import com.pulsa.player.core.Settings
import com.pulsa.player.core.ThreadPool
import com.pulsa.player.ui.settings.clearCache
import com.pulsa.player.ui.settings.updateCacheLabel

class PerfilActivity : AppCompatActivity() {

    private val pickPhoto =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) applyPhoto(uri)
        }

    private val accentOrder = arrayOf(
        Settings.ACCENT_PURPLE,
        Settings.ACCENT_BLUE,
        Settings.ACCENT_GREEN,
        Settings.ACCENT_AMBER,
        Settings.ACCENT_RED,
        Settings.ACCENT_PINK,
        Settings.ACCENT_TEAL
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Settings.accentStyle(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_perfil)

        AnimatedBackground.apply(this)
        findViewById<View>(R.id.btn_perfil_back).setOnClickListener { finish() }

        val avatar = findViewById<ShapeableImageView>(R.id.profile_avatar)
        renderPhoto(avatar)
        avatar.setOnClickListener { pickPhoto.launch("image/*") }
        avatar.setOnLongClickListener {
            if (Profile.hasPhoto(this)) {
                confirmRemovePhoto(avatar)
            }
            true
        }

        val nick = findViewById<EditText>(R.id.profile_nick)
        nick.setText(Profile.nick(this))
        nick.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) saveNick(nick)
        }

        val status = findViewById<EditText>(R.id.profile_status)
        status.setText(Profile.status(this))
        status.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) saveStatus(status)
        }

        findViewById<MaterialSwitch>(R.id.dj_radio_switch).apply {
            isChecked = Settings.djRadio(this@PerfilActivity)
            setOnCheckedChangeListener { _, checked ->
                Settings.setDjRadio(this@PerfilActivity, checked)
            }
        }
        findViewById<MaterialSwitch>(R.id.dj_voice_switch).apply {
            isChecked = Settings.djVoice(this@PerfilActivity)
            setOnCheckedChangeListener { _, checked ->
                Settings.setDjVoice(this@PerfilActivity, checked)
            }
        }

        findViewById<View>(R.id.voice_diag_row).setOnClickListener { showVoiceDiagnostics() }

        findViewById<View>(R.id.stats_row).setOnClickListener { showStats() }
        findViewById<View>(R.id.rewind_row).setOnClickListener {
            startActivity(Intent(this, RewindActivity::class.java))
        }

        val cacheValue = findViewById<TextView>(R.id.cache_value)
        updateCacheLabel(cacheValue)
        findViewById<View>(R.id.cache_row).setOnClickListener { clearCache(cacheValue) }

        findViewById<View>(R.id.changelog_row).setOnClickListener { Changelog.show(this) }

        findViewById<View>(R.id.full_settings_row).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        findViewById<TextView>(R.id.perfil_version).apply {
            text = getString(
                R.string.app_version,
                runCatching { packageManager.getPackageInfo(packageName, 0).versionName }
                    .getOrDefault("?")
            )
        }

        setupAccentSwatches()
        findAccentValue().text = getString(Settings.accentLabelRes(Settings.accent(this)))

        val scroll = findViewById<ScrollView>(R.id.perfil_scroll)
        scroll.post { scroll.scrollY = savedInstanceState?.getInt(KEY_SCROLL, 0) ?: 0 }

        com.pulsa.player.util.TvFocus.applyTo(findViewById(android.R.id.content))
    }

    override fun onStart() {
        super.onStart()
        AnimatedBackground.apply(this)
    }

    override fun onStop() {
        AnimatedBackground.stop()
        super.onStop()
    }

    override fun onPause() {
        saveNick(findViewById(R.id.profile_nick))
        saveStatus(findViewById(R.id.profile_status))
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_SCROLL, findViewById<ScrollView>(R.id.perfil_scroll).scrollY)
        super.onSaveInstanceState(outState)
    }

    private fun saveNick(input: EditText) {
        Profile.setNick(this, input.text.toString())
    }

    private fun saveStatus(input: EditText) {
        Profile.setStatus(this, input.text.toString())
    }

    private fun renderPhoto(target: ShapeableImageView?) {
        val t = target ?: return
        val photo = Profile.getPhoto(this)
        if (photo != null) {
            t.setImageBitmap(photo)
            t.clearColorFilter()
        } else {
            t.setImageResource(R.drawable.ic_person)
        }
    }

    private fun applyPhoto(uri: Uri) {
        val bmp = decodeSampled(uri, 600, 600)
        if (bmp == null) {
            Toast.makeText(this, R.string.photo_failed, Toast.LENGTH_SHORT).show()
            return
        }
        Profile.setPhoto(this, bmp)
        renderPhoto(findViewById(R.id.profile_avatar))
        Toast.makeText(this, R.string.profile_saved, Toast.LENGTH_SHORT).show()
    }

    private fun confirmRemovePhoto(avatar: ShapeableImageView) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.remove_photo)
            .setMessage(R.string.remove_photo_confirm)
            .setPositiveButton(R.string.remove_photo) { d, _ ->
                d.dismiss()
                Profile.clearPhoto(this)
                renderPhoto(avatar)
                Toast.makeText(this, R.string.profile_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun decodeSampled(uri: Uri, maxW: Int, maxH: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > maxW * 2 || bounds.outHeight / sample > maxH * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    private fun findAccentValue(): TextView = findViewById(R.id.accent_value)

    private fun setupAccentSwatches() {
        val row = findViewById<LinearLayout>(R.id.accent_row)
        val current = Settings.accent(this)
        accentOrder.forEach { key ->
            val dot = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    marginStart = dp(8)
                    marginEnd = dp(8)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(swatchColor(key))
                    setStroke(dp(3), if (key == current) 0xFFFFFFFF.toInt() else 0x22FFFFFF)
                }
                alpha = if (key == current) 1f else 0.75f
                isClickable = true
                contentDescription = getString(Settings.accentLabelRes(key))
                setOnClickListener {
                    val currentKey = Settings.accent(this@PerfilActivity)
                    if (key == currentKey) return@setOnClickListener
                    Settings.setAccent(this@PerfilActivity, key)
                    recreate()
                }
                // O swatch é criado em código sem focusable: no controle ele nem era
                // alcançável, então a troca de accent ficava impossível na TV.
                com.pulsa.player.util.TvFocus.track(this)
            }
            row.addView(dot)
        }
    }

    private fun swatchColor(key: String): Int = when (key) {
        Settings.ACCENT_BLUE -> ContextCompat.getColor(this, R.color.primary_blue)
        Settings.ACCENT_GREEN -> ContextCompat.getColor(this, R.color.primary_green)
        Settings.ACCENT_AMBER -> ContextCompat.getColor(this, R.color.primary_amber)
        Settings.ACCENT_RED -> ContextCompat.getColor(this, R.color.primary_red)
        Settings.ACCENT_PINK -> ContextCompat.getColor(this, R.color.primary_pink)
        Settings.ACCENT_TEAL -> ContextCompat.getColor(this, R.color.primary_teal)
        else -> ContextCompat.getColor(this, R.color.primary)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun showStats() {
        ThreadPool.post {
            val now = System.currentTimeMillis() / 1000L
            val summary = DjLearn.rangeSummary(this, now - 30L * 24 * 60 * 60, now, 10)
            val songsById = Library.allSongs(this).associateBy { it.id }
            val lines = if (summary.top.isEmpty()) {
                listOf(getString(R.string.stats_empty))
            } else {
                summary.top.mapNotNull { (id, count) ->
                    val song = songsById[id] ?: return@mapNotNull null
                    getString(R.string.stats_item, "${song.title} · ${song.artist}", count)
                }
            }
            ThreadPool.onUi {
                if (isFinishing || isDestroyed) return@onUi
                MaterialAlertDialogBuilder(this)
                    .setTitle(
                        getString(R.string.stats_title) + "  ·  " +
                            getString(R.string.stats_recent, summary.plays)
                    )
                    .setMessage(lines.joinToString("\n"))
                    .setNegativeButton(R.string.close, null)
                    .show()
            }
        }
    }

    private fun showVoiceDiagnostics() {
        VoiceDiagnostics.inspect(
            this,
            Settings.languageTag(Settings.language(this))
        ) { report ->
            if (isFinishing || isDestroyed) return@inspect
            val yes = getString(R.string.voice_diag_yes)
            val no = getString(R.string.voice_diag_no)
            val onDevice = when {
                report.androidTooOld -> getString(R.string.voice_diag_android_old)
                report.onDeviceAvailable -> yes
                else -> no
            }
            val message = buildString {
                appendLine(
                    getString(
                        R.string.voice_diag_recognition,
                        if (report.recognitionAvailable) yes else no
                    )
                )
                appendLine(getString(R.string.voice_diag_on_device, onDevice))
                appendLine(
                    getString(
                        R.string.voice_diag_language,
                        if (report.languageAvailable) yes else no
                    )
                )
                appendLine(
                    getString(
                        R.string.voice_diag_voices,
                        report.languageLabel,
                        report.localVoices,
                        report.networkVoices
                    )
                )
                append(getString(R.string.voice_diag_hint))
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.voice_diag_title)
                .setMessage(message)
                .setPositiveButton(R.string.voice_diag_open_tts) { _, _ -> openTtsSettings() }
                .setNeutralButton(R.string.voice_diag_open_google) { _, _ -> openGoogleApp() }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun openTtsSettings() {
        runCatching {
            startActivity(Intent("com.android.settings.TTS_SETTINGS"))
        }.onFailure {
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
    }

    private fun openGoogleApp() {
        runCatching {
            startActivity(
                Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:com.google.android.googlequicksearchbox")
                )
            )
        }.onFailure {
            runCatching {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=com.google.android.googlequicksearchbox")
                    )
                )
            }
        }
    }

    private companion object {
        const val KEY_SCROLL = "perfil_scroll"
    }
}
