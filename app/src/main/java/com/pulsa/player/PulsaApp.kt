package com.pulsa.player

import android.app.ActivityManager
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.pulsa.player.audio.Ambient
import com.pulsa.player.core.ChristmasLauncher
import com.pulsa.player.core.CrashLogger
import com.pulsa.player.core.Migrations
import com.pulsa.player.core.RadioBrowser
import com.pulsa.player.sync.MirrorSync
import com.pulsa.player.sync.RemoteSync
import com.pulsa.player.core.Settings
import com.pulsa.player.sync.Telemetry
import com.pulsa.player.work.PulsaWork
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PulsaApp : Application() {

    override fun onCreate() {
        super.onCreate()
        if (isImeProcess()) return
        try {
            ChristmasLauncher.sync(this)
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: tema de Natal falhou -> $t")
        }
        try {
            Migrations.run(this)
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: migracoes falharam -> $t")
        }
        try {
            RadioBrowser.purgeLegacyCache(this)
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: limpeza do cache legado falhou -> $t")
        }
        try {
            val lang = Settings.language(this)
            androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
                androidx.core.os.LocaleListCompat.forLanguageTags(Settings.languageTag(lang))
            )
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: idioma do sistema falhou -> $t")
        }
        try {
            val info = packageManager.getPackageInfo(packageName, 0)
            Telemetry.log(this, "APP start ${info.versionName} (${info.versionCode})")
        } catch (e: Exception) {
            Telemetry.log(this, "APP start (sem versao)")
        }
        try {
            // Item 76 — o `Ambient` guarda o tom num campo estático; repõe do disco no arranque
            // para o som nascer já com o ajuste salvo (inclusive quando quem liga é o alarme,
            // sem passar pela tela). O `Ambient` não tem `Context`, então a ponte fica aqui.
            Ambient.setTone(Settings.ambientTone(this))
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: tom ambiente falhou -> $t")
        }
        try {
            // Item 293 — modo família/kids: vigia o volume do sistema (rebaixa quando passar do
            // teto) e já aplica o teto agora, caso o modo tenha ficado ligado.
            com.pulsa.player.core.KidsMode.watchVolume(this)
            if (Settings.kidsMode(this)) com.pulsa.player.core.KidsMode.clampVolume(this)
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: modo crianca falhou -> $t")
        }
        try {
            RemoteSync.start(this)
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: sync remoto nao iniciou -> $t")
        }
        try {
            MirrorSync.start(this)
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: espelho de sessao nao iniciou -> $t")
        }
        try {
            // O tick de 3 s do RemoteSync morre com o processo; isto nao. E idempotente
            // (ExistingPeriodicWorkPolicy.KEEP), entao chamar aqui a cada arranque nao reinicia
            // a contagem do job.
            PulsaWork.schedule(this)
        } catch (t: Throwable) {
            CrashLogger.writeLog(this, "APP: agendamento do trabalho falhou -> $t")
        }
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                Telemetry.log(this, "UNCAUGHT: [$thread] $throwable")
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val version = try {
                    val info = packageManager.getPackageInfo(packageName, 0)
                    "${info.versionName} (${info.versionCode})"
                } catch (e: PackageManager.NameNotFoundException) {
                    "? (?)"
                }
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val text = "Pulsa $version\nTIME: $time\nTHREAD: ${thread.name}\n" +
                    "REASON: ${throwable}\n---STACK---\n$sw\n"
                CrashLogger.writeLog(this, text)
            } catch (t: Throwable) {
                CrashLogger.writeLog(this, "APP: falha ao registrar o crash -> $t")
            }
        }
    }

    private fun isImeProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            val manager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            manager.runningAppProcesses.firstOrNull { it.pid == Process.myPid() }?.processName
        }
        return name == "$packageName:ime"
    }
}
