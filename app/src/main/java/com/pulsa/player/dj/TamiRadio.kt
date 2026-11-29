package com.pulsa.player.dj

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.pulsa.player.R
import com.pulsa.player.core.Settings
import com.pulsa.player.core.ThreadPool
import com.pulsa.player.data.Library
import com.pulsa.player.model.Song
import com.pulsa.player.playback.Playback
import com.pulsa.player.sync.Telemetry
import java.util.Calendar

/**
 * Modo "Rádio TAMI": embaralha todas as músicas e toca sem parar, com
 * saudação + hora na virada (ou no tick seguinte, até 1 minuto depois), sem clima.
 * Não interfere no rádio de estações (RadioActivity) nem na locutora do DJ.
 */
object TamiRadio {

    private const val POLL_MS = 30_000L

    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var voice: DjVoice? = null
    private var lastHour = -1

    @Volatile
    private var active = false

    @Volatile
    var onChange: (() -> Unit)? = null

    val isActive: Boolean
        get() = active

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val now = Calendar.getInstance()
            val hour = now.get(Calendar.HOUR_OF_DAY)
            if (TamiRadioClock.shouldAnnounceHour(hour, now.get(Calendar.MINUTE), lastHour)) {
                lastHour = hour
                speakClock()
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    fun startup(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        active = Settings.tamiRadio(ctx)
        lastHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        handler.removeCallbacks(tick)
        if (active) handler.postDelayed(tick, POLL_MS)
    }

    fun bind(callback: (() -> Unit)?) {
        onChange = callback
    }

    fun start(context: Context) {
        if (active) return
        val ctx = context.applicationContext
        app = ctx
        ThreadPool.post {
            val songs = Library.allSongs(ctx)
            if (songs.isEmpty()) {
                ThreadPool.onUi {
                    speak(ctx.getString(R.string.radio_need_format, Settings.assistantName(ctx)))
                }
                return@post
            }
            val fav = AvatarFavorites.favorite(ctx)
            val queue = songs.shuffled().toMutableList()
            if (fav != null) {
                queue.remove(fav)
                queue.add(0, fav)
            }
            ThreadPool.onUi {
                Telemetry.log(ctx, "TamiRadio start n=${queue.size} fav=${fav?.title}")
                Playback.setShuffle(true)
                Playback.setRepeatAll(true)
                Playback.setSleepMix(false)
                Playback.start(queue, 0)
                lastHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                active = true
                Settings.setTamiRadio(ctx, true)
                handler.removeCallbacks(tick)
                handler.postDelayed(tick, POLL_MS)
                speak(
                    listOf(
                        ctx.getString(
                            R.string.radio_welcome_format,
                            Settings.assistantName(ctx),
                            queue.size
                        ),
                        fav?.let {
                            ctx.getString(
                                R.string.radio_fav_format,
                                Settings.assistantName(ctx),
                                it.title,
                                it.artist
                            )
                        } ?: ""
                    ).filter { it.isNotBlank() }.joinToString(" ")
                )
                onChange?.invoke()
            }
        }
    }

    fun stop(context: Context) {
        if (!active) return
        val ctx = context.applicationContext
        active = false
        Settings.setTamiRadio(ctx, false)
        handler.removeCallbacks(tick)
        speak(ctx.getString(R.string.tami_radio_off))
        onChange?.invoke()
    }

    private fun speakClock() {
        val ctx = app ?: return
        if (!active || !Settings.djVoice(ctx)) return
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val minute = now.get(Calendar.MINUTE)
        val (greetRes, startRes) = when {
            hour < 12 -> R.string.tami_clock_greet_day to R.string.tami_clock_start_day
            hour < 18 -> R.string.tami_clock_greet_after to R.string.tami_clock_start_after
            else -> R.string.tami_clock_greet_night to R.string.tami_clock_start_night
        }
        val time = if (minute == 0) {
            ctx.getString(R.string.tami_clock_time_sharp, hour)
        } else {
            ctx.getString(R.string.tami_clock_time, hour, minute)
        }
        val greet = ctx.getString(greetRes)

        // Ja tem musica no ar: a Virgin anuncia a hora e o que continua tocando.
        // Nao promete "vamos comecar com essa musica", porque ai ela estaria
        // chamando de "comeco" uma musica que ja estava tocando.
        val current = Playback.currentSong?.takeIf { Playback.isPlaying }
        if (current != null) {
            speak(
                listOf(greet, time, ctx.getString(R.string.tami_clock_now), track(current))
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
            )
            return
        }

        // Radio ligada mas nada tocando: a Virgin comeca uma musica de verdade,
        // e so entao fala qual e. Antes ela falava "vamos comecar com essa
        // musica" e nao tocava nada.
        ThreadPool.post {
            val songs = Library.allSongs(ctx)
            val picked = songs.shuffled().firstOrNull()
            ThreadPool.onUi {
                if (!active) return@onUi
                if (picked == null) {
                    speak(listOf(greet, time).filter { it.isNotBlank() }.joinToString(" "))
                    return@onUi
                }
                val queue = ArrayList(songs)
                queue.remove(picked)
                queue.add(0, picked)
                Telemetry.log(ctx, "TamiRadio hora em ponto tocando ${picked.title}")
                Playback.setShuffle(true)
                Playback.setRepeatAll(true)
                Playback.setSleepMix(false)
                Playback.start(queue, 0)
                speak(
                    listOf(greet, time, ctx.getString(startRes), track(picked))
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                )
            }
        }
    }

    private fun track(song: Song): String =
        app?.getString(R.string.dj_voice_track, song.title, song.artist) ?: ""

    private fun speak(text: String) {
        val ctx = app ?: return
        if (text.isBlank() || !Settings.djVoice(ctx)) return
        voice ?: DjVoice(ctx, Settings.languageTag(Settings.language(ctx))).also { voice = it }
        voice?.init { ready -> if (ready) voice?.speak(text) }
    }
}

object TamiRadioClock {
    fun shouldAnnounceHour(hour: Int, minute: Int, previousHour: Int): Boolean =
        hour != previousHour && minute <= 1
}
