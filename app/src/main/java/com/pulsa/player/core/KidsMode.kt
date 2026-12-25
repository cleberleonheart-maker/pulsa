package com.pulsa.player.core

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Modo família/kids (item 293) — a parte que fala com o Android.
 *
 * Aqui mora o que precisa de `Context`: travar o volume do stream de música e guardar/checar a
 * senha (hash). A triagem de conteúdo é pura e vive em [KidsFilter].
 */
object KidsMode {

    /** Teto do volume de música no modo kids, em porcentagem do máximo do aparelho. */
    const val MAX_PERCENT = 70

    private const val PIN_ITERATIONS = 600_000
    private const val PIN_SALT_BYTES = 16

    /**
     * Hash do PIN novo: PBKDF2-HMAC-SHA256 com salt, o mesmo [AccountPasswordHash] das
     * senhas da conta. O SHA-256 sem salt caía em força bruta em segundos — um PIN de 4 a
     * 8 dígitos tem no máximo 10^8 possibilidades e hash é barato; o salt obriga a
     * recalcular por candidato e as iterações tornam cada tentativa cara.
     */
    fun hash(pin: String): String = hash(pin, PIN_ITERATIONS)

    /** Sobrecarga interna: os testes baixam as iterações para não gastar segundos por derive. */
    internal fun hash(pin: String, iterations: Int): String {
        val salt = ByteArray(PIN_SALT_BYTES).also { SecureRandom().nextBytes(it) }
        return AccountPasswordHash.create(pin, salt, iterations)
    }

    /** O formato anterior ao PBKDF2 (SHA-256 em hex): existe só para verificar e atualizar hashes velhos. */
    internal fun legacyHash(pin: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(pin.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    /**
     * Verificação pura — aceita PBKDF2 e o SHA-256 legado. Devolve `null` quando o hash
     * gravado é do formato legado **e** bateu: é o sinal para [matches] atualizar o valor
     * guardado (upgrade-on-verify, igual ao [Account.verify]).
     */
    internal fun verify(pin: String, storedHash: String): Boolean? {
        val stored = storedHash.trim()
        if (stored.isEmpty()) return false
        val modern = AccountPasswordHash.matches(pin, stored)
        if (modern != null) return modern
        val legacyMatched = MessageDigest.isEqual(
            legacyHash(pin).toByteArray(Charsets.UTF_8),
            stored.toByteArray(Charsets.UTF_8)
        )
        return if (legacyMatched) null else false
    }

    /**
     * Verifica o PIN; quando o hash guardado ainda é o SHA-256 legado e bateu, o valor é
     * atualizado para PBKDF2 sem o usuário perceber. Se a preferências cifradas falharem,
     * o PIN atual continua valendo — a próxima troca grava no formato novo.
     */
    fun matches(context: Context, pin: String, storedHash: String): Boolean {
        val result = verify(pin, storedHash)
        if (result == null) {
            runCatching { Settings.setKidsPin(context, hash(pin)) }
            return true
        }
        return result
    }

    private fun audio(context: Context): AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** Índice máximo permitido de `STREAM_MUSIC` (mínimo 1, para nunca zerar o áudio). */
    fun maxStreamIndex(am: AudioManager): Int {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return (max * MAX_PERCENT / 100).coerceAtLeast(1)
    }

    /** Baixa o volume para o teto quando ele passou — sem mostrar a UI de volume. */
    fun clampVolume(context: Context) {
        val am = audio(context) ?: return
        runCatching {
            val cap = maxStreamIndex(am)
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) > cap) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, cap, 0)
            }
        }
    }

    @Volatile
    private var observer: ContentObserver? = null

    /**
     * Passa a vigiar o volume do sistema: toda vez que ele mudar **com o modo kids ligado**,
     * o volume é rebaixado para o teto. O observador fica registrado a vida toda do processo
     * (é barato) e só age quando o modo está ligado; assim vale também quando o modo é ligado
     * depois, sem precisar religar o vigia.
     */
    fun watchVolume(context: Context) {
        if (observer != null) return
        val app = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        val obs = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                if (Settings.kidsMode(app)) clampVolume(app)
            }
        }
        runCatching {
            app.contentResolver.registerContentObserver(
                AndroidSettings.System.CONTENT_URI, true, obs
            )
            observer = obs
        }
    }
}
