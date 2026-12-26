package com.pulsa.player.core

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.pulsa.player.R
import com.pulsa.player.playback.QueueKey


/**
 * Configurações centralizadas do Pulsa.
 *
 * Armazenamento:
 * - `pulsa_settings` — namespace DataStore Preferences (preferências não sensíveis)
 * - `pulsa_secrets` — EncryptedSharedPreferences via Android Keystore (tokens/segredos)
 *
 * Organização por seções:
 * - Avatares e constantes de valores aceitos
 * - Infraestrutura de preferências
 * - Sincronização (ouvir juntos, controle remoto, handoff, servidor)
 * - Secrets (tokens e credenciais)
 * - Aparência e idioma
 * - Áudio (EQ, efeitos espaciais, crossfade, velocidades)
 * - Alarmes
 * - DJ/IA
 * - Mídia (pendrive, visualizador, skin, karaokê, PeerTube)
 * - Downloads, dados e modo kids
 * - TV
 * - Gestos e EQ personalizado
 * - Last.fm
 * - Estado (retomada, fila, rádio)
 * - Cache
 *
 * Documentação: CONFIGURACOES.md
 */
object Settings {
    // Ids de avatar. Ficam publicos porque as telas desenham o avatar e a voz por causa
    // deles; o numero e gravado em prefs, entao nao pode mudar depois.
    // ============================================================
    // AVATARES
    // ============================================================
    const val VIRGIN = 0
    const val VICTOR = 1
    const val VERA = 2

    // ============================================================
    // ARQUIVOS DE PREFERÊNCIAS
    // ============================================================
    private const val FILE = "pulsa_settings"
    private const val SECRET_FILE = "pulsa_secrets"
    private const val PREF_TAG = "PulsaSettings"
    // ============================================================
    // CHAVES DE PREFERÊNCIA
    // ============================================================
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_MIRROR_CODE = "mirror_code"
    private const val KEY_MIRROR_HOST = "mirror_host"
    private const val KEY_REMOTE_CODE = "remote_control_code"
    private const val KEY_HANDOFF_AUTO = "handoff_auto_assume"
    private const val KEY_SERVER = "server_base"
    private const val TUNNEL_INFO_HOST = "https://raw.githubusercontent.com/cleberleonheart-maker/pulsaweb/main/tunnel.txt"
    private const val KEY_ALARM_HOUR = "alarm_hour"
    private const val KEY_ALARM_MINUTE = "alarm_minute"
    private const val KEY_ALARM_AMBIENT = "alarm_ambient"
    private const val KEY_ALARM_GENTLE = "alarm_gentle"

    // ============================================================
    // SERVIDOR (constantes)
    // ============================================================
    const val SERVER_LAN = ""
    const val SERVER_ONLINE = "auto"
    private const val DEFAULT_TELEMETRY_TOKEN = "pulsa-local-2026"

    /** Servidor público fixo do Pulsa (Elastic IP + sslip.io). Entra sozinho, sem configurar nada. */
    const val DEFAULT_SERVER_URL = "https://pulsa.3.151.24.62.sslip.io"

    /** Servidor do dono na rede local (modo LAN). É em claro — por isso é só do modo LAN. */
    const val LAN_SERVER_URL = "http://192.168.100.7:8081"

    /** Servidor na própria máquina (servidor de teste). */
    const val LOCAL_SERVER_URL = "http://127.0.0.1:8081"

    // ============================================================
    // APARÊNCIA (constantes)
    // ============================================================
    const val ACCENT_PURPLE = "purple"
    const val ACCENT_BLUE = "blue"
    const val ACCENT_GREEN = "green"
    const val ACCENT_AMBER = "amber"
    const val ACCENT_RED = "red"
    const val ACCENT_PINK = "pink"
    const val ACCENT_TEAL = "teal"

    // ============================================================
    // ÁUDIO (constantes)
    // ============================================================
    const val QUALITY_AUTO = "auto"
    const val QUALITY_DEFAULT = "default"
    const val QUALITY_BASS = "bass"
    const val QUALITY_VOICES = "voices"
    const val QUALITY_TREBLE = "treble"
    const val QUALITY_ROCK = "rock"
    const val QUALITY_DANCE = "dance"
    const val QUALITY_POP = "pop"
    const val QUALITY_JAZZ = "jazz"
    const val QUALITY_ACOUSTIC = "acoustic"
    const val QUALITY_CLASSICAL = "classical"
    const val QUALITY_LOUDNESS = "loudness"
    const val QUALITY_PODCAST = "podcast"
    const val DANCE_SPEED = 1.12f
    const val DANCE_PITCH = 1.06f

    const val CROSSFADE_OFF = "off"
    const val CROSSFADE_SHORT = "short"
    const val CROSSFADE_MEDIUM = "medium"
    const val CROSSFADE_LONG = "long"

    const val LANG_PT = "pt"
    const val LANG_EN = "en"
    const val LANG_ES = "es"
    const val LANG_PT_PT = "pt-PT"

    // ============================================================
    // DJ / IA (constantes)
    // ============================================================
    const val DJ_ALL = "all"
    const val DJ_FAVORITES = "favorites"

    const val DJ_CALM = "calm"
    const val DJ_BALANCED = "balanced"
    const val DJ_WILD = "wild"

    // ============================================================
    // SKINS DO PLAYER
    // ============================================================
    const val SKIN_OFF = "off"
    const val SKIN_NEON = "neon"
    const val SKIN_AURORA = "aurora"
    const val SKIN_PARTICLES = "particles"
    const val SKIN_NEBULA = "nebula"
    val SKIN_ORDER = arrayOf(SKIN_OFF, SKIN_NEON, SKIN_AURORA, SKIN_PARTICLES, SKIN_NEBULA)

    // ============================================================
    // INFRAESTRUTURA (DataStore Preferences)
    // ============================================================
    private fun prefs(context: Context): SharedPreferences =
        DataStorePreferences.preferences(context, FILE)

    /**
     * URI do arquivo de log espelhado no `Download`, guardado para ser reaproveitado.
     *
     * O CrashLogger não consegue reencontrá-lo por nome: o MediaStore acrescenta a extensão
     * do MIME ("pulsa-erros.log" vira "pulsa-erros.log.txt") e em `MediaStore.Downloads`
     * não dá para filtrar por `RELATIVE_PATH`. Cada busca voltava vazia e o espelho
     * virava um arquivo novo por erro. Guardando o URI, a escrita reaproveita o mesmo.
     */
    // ============================================================
    // GERAL — ID DO APARELHO E LOG
    // ============================================================
    fun mirrorLogUri(context: Context): String? =
        prefs(context).getString("mirror_log_uri", null)?.takeIf { it.isNotBlank() }

    fun setMirrorLogUri(context: Context, uri: String?) {
        prefs(context).edit().apply {
            if (uri.isNullOrBlank()) remove("mirror_log_uri") else putString("mirror_log_uri", uri)
        }.apply()
    }

    /** Prefs de dados/controle interno (não sensível). */
    // ============================================================
    // ACESSO DIRETO ÀS PREFS
    // ============================================================
    fun dataPrefs(context: Context): SharedPreferences = prefs(context)

    /** ID anônimo único do aparelho (UUID), para distinguir usuários na telemetria. */
    fun deviceId(context: Context): String {
        val sp = prefs(context)
        sp.getString(KEY_DEVICE_ID, null)?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        sp.edit().putString(KEY_DEVICE_ID, id).apply()
        return id
    }

    /** Código da sessão "ouvir juntos" (vazio = sem sessão). */
    // ============================================================
    // SINCRONIZAÇÃO — OUVIR JUNTOS / REMOTO / HANDOFF
    // ============================================================
    fun mirrorCode(context: Context): String =
        prefs(context).getString(KEY_MIRROR_CODE, "") ?: ""

    fun setMirrorCode(context: Context, code: String) {
        prefs(context).edit().putString(KEY_MIRROR_CODE, code.trim().uppercase()).apply()
    }

    /** True se este aparelho criou a sessão (anfitrião) em vez de apenas entrar. */
    fun mirrorHost(context: Context): Boolean = prefs(context).getBoolean(KEY_MIRROR_HOST, false)

    fun setMirrorHost(context: Context, host: Boolean) {
        prefs(context).edit().putBoolean(KEY_MIRROR_HOST, host).apply()
    }

    /** Código da sessão que este aparelho está controlando (controle remoto). */
    fun remoteCode(context: Context): String =
        prefs(context).getString(KEY_REMOTE_CODE, "") ?: ""

    fun setRemoteCode(context: Context, code: String) {
        prefs(context).edit().putString(KEY_REMOTE_CODE, code.trim().uppercase()).apply()
    }

    /**
     * Item 289 (handoff · modo 1): assumir a sessão automaticamente ao entrar, em vez de
     * espelhar o anfitrião. Desligado por padrão porque o comportamento legado do "ouvir
     * juntos" (item 133) é o convidado seguir o dono — quem liga aqui troca isso por
     * handoff: ao entrar, este aparelho vira a fonte e o dono antigo pausa.
     */
    fun handoffAutoAssume(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HANDOFF_AUTO, false)

    fun setHandoffAutoAssume(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_HANDOFF_AUTO, on).apply()
    }

    /** Endereço do servidor de telemetria (vazio = padrão da LAN/localhost). */
    // ============================================================
    // SERVIDOR (configuração e descoberta)
    // ============================================================
    fun serverBase(context: Context): String = prefs(context).getString(KEY_SERVER, "") ?: ""

    fun setServerBase(context: Context, url: String) {
        val cleaned = url.trim().trimEnd('/')
        prefs(context).edit().putString(KEY_SERVER, cleaned).apply()
    }

    /** "lan" | "online" (auto via túnel) | "custom". */
    fun serverMode(context: Context): String {
        val base = serverBase(context)
        return when {
            base.isEmpty() -> "lan"
            base == SERVER_ONLINE -> "online"
            else -> "custom"
        }
    }

    private var cachedTunnel: String? = null
    private var lastTunnelFetch = 0L

    /** URL pública atual do servidor, lida do pulsaweb (cache de 120s). */
    fun onlineServer(context: Context): String? {
        val now = System.currentTimeMillis()
        if (cachedTunnel != null && now - lastTunnelFetch < 120_000L) return cachedTunnel
        var url: String? = null
        try {
            val conn = java.net.URL(TUNNEL_INFO_HOST).openConnection() as java.net.HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            val text = conn.inputStream.bufferedReader().use { it.readText() }.trim()
            runCatching { conn.disconnect() }
            if (text.startsWith("https://")) url = text
        } catch (t: Throwable) {
        }
        if (url != null) {
            cachedTunnel = url
            lastTunnelFetch = now
        }
        return cachedTunnel
    }

    /**
     * Hosts a tentar, na ordem.
     *
     * A escolha em si é a parte pura ([serverCandidatesFor]); esta função só junta o que
     * está guardado nas preferências.
     */
    fun serverCandidates(context: Context): List<String> =
        serverCandidatesFor(serverMode(context), serverBase(context), onlineServer(context))

    /**
     * Os hosts a tentar, a partir do modo e dos endereços.
     *
     * Os candidatos **em claro** (`http://`) são só do modo LAN — o servidor do dono da rede,
     * que é a razão de o modo existir. Antes eles eram acrescentados em **todos** os modos:
     * com um servidor configurado (ou o túnel) fora do ar, o app caía no `192.168.100.7` e
     * mandava o token, a biblioteca e o e-mail da pessoa em claro, sem ninguém ver. O
     * configurado é a escolha de quem configurou; o padrão não é.
     *
     * Separado em função pura para ter teste: a regra é de segurança, e segurança sem
     * teste é intenção.
     */
    fun serverCandidatesFor(mode: String, custom: String, online: String?): List<String> {
        val out = ArrayList<String>(4)
        when (mode) {
            "online" -> online?.let { if (it.isNotEmpty() && !out.contains(it)) out.add(it) }
            "custom" -> custom.let { if (it.isNotEmpty() && !out.contains(it)) out.add(it) }
            "lan" -> {
                for (def in listOf(DEFAULT_SERVER_URL, LAN_SERVER_URL, LOCAL_SERVER_URL)) {
                    if (!out.contains(def)) out.add(def)
                }
            }
            else -> {
                // Modo que o app não conhece: só o servidor público em HTTPS. O default de
                // segurança é o oposto do que o usuário pediu, e não o contrário.
                if (!out.contains(DEFAULT_SERVER_URL)) out.add(DEFAULT_SERVER_URL)
            }
        }
        if (mode != "lan") {
            // Fora do modo LAN, o servidor público em HTTPS ainda é uma opção — mas nunca o
            // claro: o app não desce de segurança sozinho.
            if (!out.contains(DEFAULT_SERVER_URL)) out.add(DEFAULT_SERVER_URL)
        }
        return out
    }

    /** Prefs criptografadas (Android Keystore) para chaves/secrets/sessão. */
    // ============================================================
    // SECRETS (EncryptedSharedPreferences)
    // ============================================================

    /**
     * As chaves que **são** segredo: moram cifradas, nunca em prefs comuns.
     *
     * As preferências não sensíveis moram no DataStore. O que é credencial precisa sair
     * de lá — por isso estas chaves são cifradas e nunca entram no namespace do DataStore.
     */
    val secretKeys: List<String> = listOf(
        "telemetry_token",
        "server_token",
        "cloud_token",
        "admin_token",
        "gemini_key",
        "lastfm_key",
        "lastfm_secret",
        "lastfm_session",
        "podcast_index_key",
        "podcast_index_secret",
        "rec_token",
        "kids_pin"
    )

    @Volatile private var secretPrefsCache: SharedPreferences? = null

    private fun secretPrefs(context: Context): SharedPreferences {
        secretPrefsCache?.let { return it }
        synchronized(this) {
            secretPrefsCache?.let { return it }
            val masterKey = MasterKey.Builder(context.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val created = EncryptedSharedPreferences.create(
                context.applicationContext,
                SECRET_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            secretPrefsCache = created
            return created
        }
    }

    /**
     * Lê um secret, migrando o valor em texto puro (das versões antigas) na primeira leitura.
     *
     * A cópia em texto puro é **apagada** depois da migração: ela morava no
     * `pulsa_settings.xml` legado. E, se as prefs cifradas não abrirem (keystore quebrado),
     * o valor antigo ainda aparece — o app continua funcionando em vez de entrar em reset.
     */
    private fun secret(context: Context, key: String): String {
        val stored = runCatching { secretPrefs(context).getString(key, null) }.getOrNull()
        if (stored != null) return stored
        val legacy = runCatching {
            val value = LegacyPreferencesFile.read(context, FILE)[key]
            (value as? PreferenceValue.Text)?.value.orEmpty()
        }.getOrDefault("")
        if (legacy.isEmpty()) return ""
        val migrated = runCatching {
            secretPrefs(context).edit().putString(key, legacy).commit()
        }.onFailure { Log.e(PREF_TAG, "falha ao gravar secret cifrado $key", it) }.getOrDefault(false)
        if (migrated && !LegacyPreferencesFile.remove(context, FILE, setOf(key))) {
            Log.e(PREF_TAG, "falha ao remover secret legado $key")
        }
        return legacy
    }

    private fun setSecret(context: Context, key: String, value: String) {
        val saved = runCatching {
            secretPrefs(context).edit().putString(key, value.trim()).commit()
        }.onFailure { Log.e(PREF_TAG, "falha ao gravar secret cifrado $key", it) }.getOrDefault(false)
        if (saved && !LegacyPreferencesFile.remove(context, FILE, setOf(key))) {
            Log.e(PREF_TAG, "falha ao remover secret legado $key")
        }
    }

    /**
     * Passa para as prefs cifradas tudo o que ainda estiver em texto puro.
     *
     * O [secret] já migra na leitura, mas uma chave que ninguém lê ficaria em texto puro
     * para sempre — e o backup levaria junto. Esta migração roda uma vez por aparelho
     * (ver [Migrations]) e limpa as sobras.
     */
    fun migrateLegacySecrets(context: Context) {
        migrateLegacySecretsResult(context)
    }

    internal fun migrateLegacySecretsResult(context: Context): Boolean {
        val legacy = try {
            LegacyPreferencesFile.read(context, FILE)
        } catch (t: Throwable) {
            return false
        }
        val keys = secretKeys.filter { legacy.containsKey(it) }
        if (keys.isEmpty()) return true
        val editor = runCatching { secretPrefs(context).edit() }.getOrNull() ?: return false
        var hasValues = false
        for (key in keys) {
            val value = (legacy[key] as? PreferenceValue.Text)?.value ?: continue
            val stored = runCatching { secretPrefs(context).getString(key, null) }.getOrNull()
            if (stored != null) continue
            editor.putString(key, value)
            hasValues = true
        }
        if (hasValues) {
            val migrated = runCatching { editor.commit() }
                .onFailure { Log.e(PREF_TAG, "falha ao migrar secrets legados", it) }
                .getOrDefault(false)
            if (!migrated) return false
        }
        val removed = LegacyPreferencesFile.remove(context, FILE, keys.toSet())
        if (!removed) Log.e(PREF_TAG, "falha ao remover secrets legados")
        return removed
    }

    // ============================================================
    // SECRETS — TOKEN DE TELEMETRIA
    // ============================================================
    fun telemetryToken(context: Context): String =
        secret(context, "telemetry_token").ifEmpty { DEFAULT_TELEMETRY_TOKEN }

    fun setTelemetryToken(context: Context, value: String) =
        setSecret(context, "telemetry_token", value)

    /**
     * O token das rotas protegidas do servidor: `/session` e `/cmd`.
     *
     * O servidor público do Pulsa usa o mesmo token do servidor para as rotas protegidas.
     * Este campo fica como override opcional para servidores próprios que usem segredo
     * separado; em branco, vale o token normal do servidor.
     */
    fun protectedToken(context: Context): String =
        resolveProtectedToken(secret(context, "server_token"), telemetryToken(context))

    fun setProtectedToken(context: Context, value: String) {
        setSecret(context, "server_token", value)
    }

    /** `true` quando as rotas protegidas têm token próprio (e não o token normal). */
    fun hasCustomProtectedToken(context: Context): Boolean =
        secret(context, "server_token").isNotBlank()

    /**
     * Regra pura do token das rotas protegidas: o token próprio manda; em branco, vale o
     * token normal. Separada do `Context` de propósito — é a regra inteira, e ela se
     * testa na JVM.
     */
    fun resolveProtectedToken(own: String, fallback: String): String =
        own.trim().ifBlank { fallback }

    /**
     * Token do blob da nuvem (`/cloud`).
     *
     * No servidor público do Pulsa, `/cloud` usa o mesmo token do servidor. O campo fica
     * como override opcional para servidores próprios com segredo separado; em branco,
     * herda o token das rotas protegidas e, por fim, o token normal do servidor.
     */
    fun cloudToken(context: Context): String =
        resolveCloudToken(secret(context, "cloud_token"), protectedToken(context))

    fun setCloudToken(context: Context, value: String) {
        setSecret(context, "cloud_token", value)
    }

    /** `true` quando a nuvem tem token próprio (e não o token normal). */
    fun hasCustomCloudToken(context: Context): Boolean =
        secret(context, "cloud_token").isNotBlank()

    /**
     * Regra pura do token da nuvem: o token próprio manda; em branco, vale o token normal.
     *
     * Separada do `Context` de propósito — é a regra inteira, e ela se testa na JVM.
     */
    fun resolveCloudToken(own: String, fallback: String): String =
        own.trim().ifBlank { fallback }

    fun hasCustomTelemetryToken(context: Context): Boolean =
        secret(context, "telemetry_token").isNotEmpty()

    // ============================================================
    // APARÊNCIA
    // ============================================================
    fun setAccent(context: Context, value: String) {
        prefs(context).edit().putString("accent", value).apply()
    }

    fun accent(context: Context): String =
        prefs(context).getString("accent", ACCENT_PURPLE) ?: ACCENT_PURPLE

    fun accentStyle(context: Context): Int = when (accent(context)) {
        ACCENT_BLUE -> R.style.Theme_Pulsa_Blue
        ACCENT_GREEN -> R.style.Theme_Pulsa_Green
        ACCENT_AMBER -> R.style.Theme_Pulsa_Amber
        ACCENT_RED -> R.style.Theme_Pulsa_Red
        ACCENT_PINK -> R.style.Theme_Pulsa_Pink
        ACCENT_TEAL -> R.style.Theme_Pulsa_Teal
        else -> R.style.Theme_Pulsa
    }

    fun accentLabelRes(accent: String): Int = when (accent) {
        ACCENT_BLUE -> R.string.accent_blue
        ACCENT_GREEN -> R.string.accent_green
        ACCENT_AMBER -> R.string.accent_amber
        ACCENT_RED -> R.string.accent_red
        ACCENT_PINK -> R.string.accent_pink
        ACCENT_TEAL -> R.string.accent_teal
        else -> R.string.accent_purple
    }

    fun setAnimatedBg(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("animated_bg", value).apply()
    }

    fun animatedBg(context: Context): Boolean =
        prefs(context).getBoolean("animated_bg", true)

    fun setStarsOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("stars_on", value).apply()
    }

    fun starsOn(context: Context): Boolean =
        prefs(context).getBoolean("stars_on", true)

    fun setSortAlphabetical(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("sort_alpha", value).apply()
    }

    fun sortAlphabetical(context: Context): Boolean =
        prefs(context).getBoolean("sort_alpha", false)

    // ============================================================
    // ÁUDIO — EQUALIZADOR E EFEITOS
    // ============================================================
    fun setEqualizerOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("equalizer_on", value).apply()
    }

    fun equalizerOn(context: Context): Boolean =
        prefs(context).getBoolean("equalizer_on", false)

    /**
     * Item 76 — tom do passa-banda do som ambiente: `0` fecha/abafa (chuva mais fechada),
     * `1` abre/presença (oceano com mais presença) e `0.5` é neutro (passa reto). O
     * [com.pulsa.player.audio.Ambient] lê este valor ao iniciar e a cada vez que o usuário
     * mexe no controle pela tela ou por voz.
     */
    fun setAmbientTone(context: Context, value: Float) {
        prefs(context).edit().putFloat("ambient_tone", value.coerceIn(0f, 1f)).apply()
    }

    fun ambientTone(context: Context): Float =
        prefs(context).getFloat("ambient_tone", 0.5f).coerceIn(0f, 1f)

    fun setAudio8d(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("audio_8d", value).apply()
    }

    fun audio8d(context: Context): Boolean =
        prefs(context).getBoolean("audio_8d", false)

    fun setSpatial3d(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("spatial_3d", value).apply()
    }

    fun spatial3d(context: Context): Boolean =
        prefs(context).getBoolean("spatial_3d", false)

    fun setSpatial3dDepth(context: Context, value: Int) {
        prefs(context).edit().putInt("spatial_3d_depth", value).apply()
    }

    fun spatial3dDepth(context: Context): Int =
        prefs(context).getInt("spatial_3d_depth", 60).coerceIn(0, 100)

    fun setSurround(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("spatial_surround", value).apply()
    }

    fun surround(context: Context): Boolean =
        prefs(context).getBoolean("spatial_surround", false)

    fun setSurroundIntensity(context: Context, value: Int) {
        prefs(context).edit().putInt("spatial_surround_intensity", value).apply()
    }

    fun surroundIntensity(context: Context): Int =
        prefs(context).getInt("spatial_surround_intensity", 50).coerceIn(0, 100)

    fun setSoundProfilesAuto(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("sound_profiles_auto", value).apply()
    }

    fun soundProfilesAuto(context: Context): Boolean =
        prefs(context).getBoolean("sound_profiles_auto", false)

    fun setSoundProfilesJson(context: Context, value: String) {
        prefs(context).edit().putString("sound_profiles", value).apply()
    }

    fun soundProfilesJson(context: Context): String =
        prefs(context).getString("sound_profiles", "{}") ?: "{}"

    fun setHotword(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("hotword", value).apply()
    }

    fun hotword(context: Context): Boolean =
        prefs(context).getBoolean("hotword", false)

    fun setHotwordWordOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("hotword_word_on", value).apply()
    }

    fun hotwordWordOn(context: Context): Boolean =
        prefs(context).getBoolean("hotword_word_on", false)

    /**
     * A palavra de ativação gravada pelo usuário, no texto de [com.pulsa.player.dj.HotwordSample.encode]
     * (`""` = não gravada).
     *
     * **Não** entra em `secretKeys`: o que se guarda é o desenho de energia da palavra
     * (RMS de 50 ms), não áudio nem credencial — não autentica em nada e não dá para
     * reproduzir como voz. Mora junto das outras preferências, e o backup do Google leva.
     */
    fun setHotwordSample(context: Context, value: String) {
        prefs(context).edit().putString("hotword_word", value).apply()
    }

    fun hotwordSample(context: Context): String =
        prefs(context).getString("hotword_word", "") ?: ""

    fun setVoiceMacros(context: Context, value: String) {
        prefs(context).edit().putString("voice_macros", value).apply()
    }

    fun voiceMacros(context: Context): String =
        prefs(context).getString("voice_macros", "") ?: ""

    fun setAudioQuality(context: Context, value: String) {
        prefs(context).edit().putString("audio_quality", value).apply()
    }

    fun audioQuality(context: Context): String =
        prefs(context).getString("audio_quality", QUALITY_DEFAULT) ?: QUALITY_DEFAULT

    // ============================================================
    // ÁUDIO — DANCE E VELOCIDADES
    // ============================================================
    fun danceSpeed(context: Context): Float =
        if (audioQuality(context) == QUALITY_DANCE) DANCE_SPEED else 1f

    fun dancePitch(context: Context): Float =
        if (audioQuality(context) == QUALITY_DANCE) DANCE_PITCH else 1f

    /**
     * F2 — velocidade escolhida pelo usuário, só para vídeo/stream.
     *
     * Fica em `Settings` porque a tela de vídeo pode ser fechada e reaberta a qualquer
     * momento: sem persistir, o botão marcava 1,5x e o vídeo voltava a 1x assim que a
     * fila mudasse de faixa.
     */
    fun videoSpeed(context: Context): Float =
        prefs(context).getFloat("video_speed", 1f).coerceIn(0.5f, 2.0f)

    fun setVideoSpeed(context: Context, value: Float) {
        prefs(context).edit().putFloat("video_speed", value.coerceIn(0.5f, 2.0f)).apply()
    }

    /**
     * F5 — velocidade escolhida pelo usuário para **episódio de podcast**.
     *
     * Separada da de vídeo de propósito: 1,5x num podcast não é pedido para 1,5x num vídeo, e o
     * mesmo campo faria acelerar um vazar no outro. O motor aplica conforme o tipo do item.
     */
    fun podcastSpeed(context: Context): Float =
        prefs(context).getFloat("podcast_speed", 1f).coerceIn(0.5f, 2.0f)

    fun setPodcastSpeed(context: Context, value: Float) {
        prefs(context).edit().putFloat("podcast_speed", value.coerceIn(0.5f, 2.0f)).apply()
    }

    /**
     * F5 — sumário falado do episódio ao terminar ("o que ficou").
     *
     * Padrão `false`: é um recurso que **fala no ouvido** logo depois do último segundo, e
     * ligá-lo sozinho transformaria um player silencioso num que te interrompe toda vez que um
     * episódio acaba. Quem quer a Virgin resumindo, liga.
     */
    fun podcastSummary(context: Context): Boolean =
        prefs(context).getBoolean("podcast_summary", false)

    fun setPodcastSummary(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("podcast_summary", value).apply()
    }

    /** Quantas vezes o usuário mexeu na velocidade (vídeo ou episódio) — vira fala da Virgin. */
    fun speedUses(context: Context): Int = prefs(context).getInt("speed_uses", 0)

    fun bumpSpeedUses(context: Context) {
        prefs(context).edit().putInt("speed_uses", speedUses(context) + 1).apply()
    }

    /** A partir de quantas mudanças de velocidade a Virgin troca o anúncio pela fala curiosa. */
    const val SPEED_FAN_THRESHOLD = 5

    // ============================================================
    // ÁUDIO — RÓTULOS DE QUALIDADE
    // ============================================================
    fun qualityLabelRes(quality: String): Int = when (quality) {
        QUALITY_AUTO -> R.string.quality_auto
        QUALITY_BASS -> R.string.quality_bass
        QUALITY_VOICES -> R.string.quality_voices
        QUALITY_TREBLE -> R.string.quality_treble
        QUALITY_ROCK -> R.string.quality_rock
        QUALITY_DANCE -> R.string.quality_dance
        QUALITY_POP -> R.string.quality_pop
        QUALITY_JAZZ -> R.string.quality_jazz
        QUALITY_ACOUSTIC -> R.string.quality_acoustic
        QUALITY_CLASSICAL -> R.string.quality_classical
        QUALITY_LOUDNESS -> R.string.quality_loudness
        QUALITY_PODCAST -> R.string.quality_podcast
        else -> R.string.quality_default
    }

    // ============================================================
    // ÁUDIO — CROSSFADE (seleção)
    // ============================================================
    fun setCrossfade(context: Context, value: String) {
        prefs(context).edit().putString("crossfade", value).apply()
    }

    fun crossfade(context: Context): String =
        prefs(context).getString("crossfade", CROSSFADE_OFF) ?: CROSSFADE_OFF

    // ============================================================
    // IDIOMA
    // ============================================================
    fun setLanguage(context: Context, value: String) {
        prefs(context).edit().putString("language", value).apply()
    }

    fun language(context: Context): String =
        prefs(context).getString("language", LANG_PT) ?: LANG_PT

    fun languageLabelRes(language: String): Int = when (language) {
        LANG_EN -> R.string.language_en
        LANG_ES -> R.string.language_es
        LANG_PT_PT -> R.string.language_pt_pt
        else -> R.string.language_pt
    }

    fun languageTag(language: String): String = when (language) {
        LANG_EN -> "en"
        LANG_ES -> "es"
        LANG_PT_PT -> "pt-PT"
        else -> "pt"
    }

    // ============================================================
    // ALARMES
    // ============================================================
    fun alarmHour(context: Context): Int = prefs(context).getInt(KEY_ALARM_HOUR, -1)

    fun alarmMinute(context: Context): Int = prefs(context).getInt(KEY_ALARM_MINUTE, 0)

    fun alarmAmbient(context: Context): String =
        prefs(context).getString(KEY_ALARM_AMBIENT, "") ?: ""

    fun setAlarm(context: Context, hour: Int, minute: Int, ambient: String?) {
        prefs(context).edit()
            .putInt(KEY_ALARM_HOUR, hour)
            .putInt(KEY_ALARM_MINUTE, minute)
            .putString(KEY_ALARM_AMBIENT, ambient ?: "")
            .apply()
    }

    fun clearAlarm(context: Context) {
        prefs(context).edit()
            .putInt(KEY_ALARM_HOUR, -1)
            .putInt(KEY_ALARM_MINUTE, 0)
            .putString(KEY_ALARM_AMBIENT, "")
            .apply()
    }

    /** Item 170 — despertador progressivo (volume sobe devagar). Ligado por padrão. */
    fun alarmGentle(context: Context): Boolean = prefs(context).getBoolean(KEY_ALARM_GENTLE, true)

    fun setAlarmGentle(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ALARM_GENTLE, value).apply()
    }

    // ============================================================
    // ÁUDIO — CROSSFADE (duração/rótulo)
    // ============================================================
    fun crossfadeMs(value: String): Int = when (value) {
        CROSSFADE_SHORT -> 2000
        CROSSFADE_MEDIUM -> 5000
        CROSSFADE_LONG -> 8000
        else -> 0
    }

    fun crossfadeLabelRes(value: String): Int = when (value) {
        CROSSFADE_SHORT -> R.string.crossfade_short
        CROSSFADE_MEDIUM -> R.string.crossfade_medium
        CROSSFADE_LONG -> R.string.crossfade_long
        else -> R.string.crossfade_off
    }

    // ============================================================
    // DJ / IA
    // ============================================================
    fun setDjSource(context: Context, value: String) {
        prefs(context).edit().putString("dj_source", value).apply()
    }

    fun djSource(context: Context): String =
        prefs(context).getString("dj_source", DJ_ALL) ?: DJ_ALL

    fun setDjIntensity(context: Context, value: String) {
        prefs(context).edit().putString("dj_intensity", value).apply()
    }

    fun djIntensity(context: Context): String =
        prefs(context).getString("dj_intensity", DJ_BALANCED) ?: DJ_BALANCED

    fun setDjVoice(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("dj_voice", value).apply()
    }

    fun djVoice(context: Context): Boolean =
        prefs(context).getBoolean("dj_voice", true)

    fun masculineAvatar(context: Context): Boolean =
        prefs(context).getBoolean("avatar_masculino", false)

    /**
     * Qual dos tres avatares esta em uso.
     *
     * Foi um boolean so (virgem/Victor) e virou um id de 0 a 2 por causa da Vera. O
     * `avatar_masculino` antigo continua sendo lido/escrito no mesmo lugar por compat, e
     * a Vera entra como um valor novo do id -- quem ja tinha o Victor como masculino
     * continua com o Victor, sem migracao.
     */
    fun avatarStyle(context: Context): Int = prefs(context).getInt("avatar_style", -1).let { stored ->
        if (stored >= 0 && stored <= 2) {
            stored
        } else {
            // Sem id gravado: deriva do boolean legado.
            if (prefs(context).getBoolean("avatar_masculino", false)) VICTOR else VIRGIN
        }
    }

    fun setAvatarStyle(context: Context, value: Int) {
        val safe = value.coerceIn(VIRGIN, VERA)
        prefs(context).edit()
            .putInt("avatar_style", safe)
            // Mantem o flag antigo coerente, para o caso de algo legado ainda o leia.
            .putBoolean("avatar_masculino", safe == VICTOR)
            .apply()
    }

    fun assistantName(context: Context): String =
        context.getString(
            when (avatarStyle(context)) {
                VICTOR -> R.string.dj_voice_name_male
                VERA -> R.string.dj_voice_name_vera
                else -> R.string.dj_voice_name
            }
        )

    fun setDjRadio(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("dj_radio", value).apply()
    }

    fun djRadio(context: Context): Boolean =
        prefs(context).getBoolean("dj_radio", true)

    fun setTamiRadio(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("tami_radio", value).apply()
    }

    fun tamiRadio(context: Context): Boolean =
        prefs(context).getBoolean("tami_radio", false)

    fun setRecToken(context: Context, value: String) =
        setSecret(context, "rec_token", value)

    fun recToken(context: Context): String =
        secret(context, "rec_token")

    // ============================================================
    // SECRETS — TOKEN DE ADMINISTRAÇÃO
    // ============================================================
    fun setAdminToken(context: Context, value: String) = setSecret(context, "admin_token", value)

    fun adminToken(context: Context): String =
        secret(context, "admin_token")

    // ============================================================
    // MÍDIA — PENDRIVE, VISUALIZADOR, SKIN, KARAOKÊ
    // ============================================================
    fun setPendriveTreeUri(context: Context, value: String) {
        prefs(context).edit().putString("pendrive_tree_uri", value).apply()
    }

    fun pendriveTreeUri(context: Context): String? =
        prefs(context).getString("pendrive_tree_uri", null)

    fun setVisualizerOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("visualizer_on", value).apply()
    }

    fun visualizerOn(context: Context): Boolean =
        prefs(context).getBoolean("visualizer_on", true)

    fun setSkin(context: Context, value: String) {
        prefs(context).edit().putString("player_skin", value).apply()
    }

    fun skin(context: Context): String =
        prefs(context).getString("player_skin", SKIN_NEON) ?: SKIN_NEON

    fun setKaraokeOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("karaoke_on", value).apply()
    }

    fun karaokeOn(context: Context): Boolean =
        prefs(context).getBoolean("karaoke_on", false)

    // ============================================================
    // DJ / IA — GEMINI
    // ============================================================
    fun setGeminiKey(context: Context, value: String) {
        setSecret(context, "gemini_key", value)
    }

    fun geminiKey(context: Context): String =
        secret(context, "gemini_key")

    /**
     * Credencial do **Podcast Index**, quando a pessoa tem uma.
     *
     * A busca de podcast usava só a iTunes, e a razão estava escrita: o Podcast Index é
     * melhor indexado, mas exige cadastro — e um app que não pode pedir chave na tela de
     * busca não pode depender dele. Agora a chave é **opcional** e mora aqui: com ela, a
     * busca usa o índice (que tem catálogo maior e transcrição); sem ela, a iTunes continua
     * respondendo e nada trava.
     *
     * São dois valores porque a API exige os dois: a chave vai no cabeçalho e o segredo
     * entra na assinatura. Guardados como segredo (EncryptedSharedPreferences), como a chave
     * do Gemini.
     */
    fun setPodcastIndexKey(context: Context, value: String) {
        setSecret(context, "podcast_index_key", value)
    }

    fun podcastIndexKey(context: Context): String =
        secret(context, "podcast_index_key")

    fun setPodcastIndexSecret(context: Context, value: String) {
        setSecret(context, "podcast_index_secret", value)
    }

    fun podcastIndexSecret(context: Context): String =
        secret(context, "podcast_index_secret")

    /** `true` quando há credencial completa: sem o segredo, a API recusa a chamada. */
    fun hasPodcastIndex(context: Context): Boolean =
        podcastIndexKey(context).isNotBlank() && podcastIndexSecret(context).isNotBlank()

    fun setGeminiOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("gemini_on", value).apply()
    }

    fun geminiOn(context: Context): Boolean =
        prefs(context).getBoolean("gemini_on", false)

    /**
     * Instância do PeerTube usada na busca de vídeo (F2).
     *
     * Federado não é sinônimo de permanente: instância pública muda de nome, cai ou começa a
     * responder 403, e quem busca vídeo do PeerTube é justamente quem quer o link direto que
     * o YouTube esconde. Por isso é configurável, e o valor é normalizado na gravação para
     * não depender de o usuário digitar o esquema.
     */
    // ============================================================
    // MÍDIA — PEERTUBE
    // ============================================================
    fun peerTubeInstance(context: Context): String =
        com.pulsa.player.data.PeerTube.normalizeInstance(
            prefs(context).getString("peertube_instance", "").orEmpty()
        )

    fun setPeerTubeInstance(context: Context, value: String) {
        prefs(context).edit()
            .putString("peertube_instance", com.pulsa.player.data.PeerTube.normalizeInstance(value))
            .apply()
    }

    fun resumeOn(context: Context): Boolean =
        prefs(context).getBoolean("resume_on", true)

    /**
     * F2 · Download Center — só baixa em rede não medida (Wi‑Fi/cabo).
     *
     * Padrão `true`: baixar um vídeo de centenas de MB no 4G sem avisar é o jeito mais rápido
     * de a primeira experiência do Download Center virar uma conta de dados. Quem quiser baixar
     * pelos dados desliga aqui.
     */
    // ============================================================
    // DOWNLOADS / DADOS / MODO KIDS
    // ============================================================
    fun setDownloadWifiOnly(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("download_wifi_only", value).apply()
    }

    fun downloadWifiOnly(context: Context): Boolean =
        prefs(context).getBoolean("download_wifi_only", true)

    /**
     * Item 291 — economia de dados: rebaixar o vídeo quando a rede é medida (4G/5G).
     *
     * Padrão `true`: fora do Wi-Fi, um vídeo em 1080p vira uma conta de dados sem aviso nenhum.
     * Ligado, o `PlaybackService` limita a trilha a ~480p (ver [DataSaver]); no Wi-Fi a
     * qualidade não muda. Quem tem plano folgado desliga aqui e assiste em 1080p/4K no 4G.
     */
    fun setDataSaver(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("data_saver", value).apply()
    }

    fun dataSaver(context: Context): Boolean =
        prefs(context).getBoolean("data_saver", true)

    /**
     * Modo família/kids (item 293): trava o volume, tira rádio/stream do ar e filtra faixas e
     * podcasts por palavra (ver [KidsFilter]). Desligar exige a senha [kidsPin].
     */
    fun setKidsMode(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("kids_mode", value).apply()
    }

    fun kidsMode(context: Context): Boolean =
        prefs(context).getBoolean("kids_mode", false)

    /** Senha do modo kids, guardada como hash PBKDF2 com salt (ver [KidsMode.hash]). */
    fun setKidsPin(context: Context, hash: String) {
        setSecret(context, "kids_pin", hash)
    }

    fun kidsPin(context: Context): String =
        secret(context, "kids_pin")

    /**
     * Prefetch da fila de podcast — baixar o episódio **seguinte** enquanto o atual toca.
     *
     * Padrão `true`: é o que faz "tocar um episódio" já adiantar o próximo e a virada abrir
     * do disco, sem a pausa do "carregando". Só roda no Wi-Fi (ver
     * [com.pulsa.player.podcast.PodcastPrefetch]), então ligar por padrão não gasta dados.
     * Quem não quer o arquivo ocupando espaço desliga aqui.
     */
    fun setPodcastPrefetch(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("podcast_prefetch", value).apply()
    }

    fun podcastPrefetch(context: Context): Boolean =
        prefs(context).getBoolean("podcast_prefetch", true)

    /**
     * Quantos episódios novos de cada feed baixar automaticamente. `0` desliga.
     *
     * Padrão desligado: diferente do prefetch (que só adianta o próximo da fila), esta regra
     * baixa episódios que a pessoa ainda nem escolheu ouvir. Ligar é uma decisão explícita.
     */
    fun setPodcastAutoDownloadCount(context: Context, value: Int) {
        prefs(context).edit()
            .putInt("podcast_auto_download_count", value.coerceAtLeast(0))
            .apply()
    }

    fun podcastAutoDownloadCount(context: Context): Int =
        prefs(context).getInt("podcast_auto_download_count", 0).coerceAtLeast(0)

    /**
     * Pular silêncios no podcast — corta as pausas longas do episódio (blocos, respiro antes da
     * propaganda). Só vale para podcast, nunca para música (ver
     * [com.pulsa.player.audio.SilenceSkipper]): numa faixa, pausa é parte da obra.
     *
     * Padrão `true`: é o comportamento que se espera de um player de podcast. Quem prefere ouvir
     * o episódio cru desliga aqui.
     */
    fun setSkipSilence(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("skip_silence", value).apply()
    }

    fun skipSilence(context: Context): Boolean =
        prefs(context).getBoolean("skip_silence", true)


    /**
     * Enviar diagnóstico ao servidor do Pulsa (telemetria).
     *
     * **Por que existe.** A telemetria (`sync/Telemetry.kt`) manda eventos de diagnóstico
     * com o token e o identificador do aparelho. Sem interruptor, a coleta é obrigatória —
     * e isso é o que a ficha de dados tem de declarar. Aqui a pessoa decide.
     *
     * **O que continua existindo com o interruptor desligado:** os logs **locais** de erro
     * (`core/CrashLogger.kt`), que não saem do aparelho. Só o envio ao servidor é cortado.
     *
     * **Padrão `true`:** não muda o comportamento de quem já usa o app — quem nunca mexeu
     * continua com o diagnóstico como estava.
     */
    fun setTelemetryEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("telemetry_enabled", value).apply()
    }

    fun telemetryEnabled(context: Context): Boolean =
        prefs(context).getBoolean("telemetry_enabled", true)


    /**
     * Pular propaganda falada em podcast (item 278) — usa a transcrição já gerada para
     * marcar blocos de patrocínio e pular até o fim da leitura, sem cortar pausas musicais.
     *
     * Ligado, transcreve o episódio no Wi‑Fi quando ainda não há transcrição (usa a chave do
     * Gemini) e marca os blocos de patrocínio. Desligado, nada acontece. Padrão `false`.
     */
    fun setAdSkip(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("ad_skip", value).apply()
    }

    fun adSkip(context: Context): Boolean =
        prefs(context).getBoolean("ad_skip", false)


    /**
     * F2 · Download Center — limite de espaço (MB) que o app pode ocupar com downloads.
     * `0` = sem limite.
     *
     * Padrão `0`: quem já tem cartão grande não quer que o app corte download sozinho. Quer
     * proteger o cartão — o caso do "baixei 20 vídeos e o aparelho parou" — coloca um número
     * e o serviço recusa o que passar do teto, em vez de encher até o sistema reclamar.
     */
    fun setDownloadLimitMb(context: Context, value: Int) {
        prefs(context).edit().putInt("download_limit_mb", value).apply()
    }

    fun downloadLimitMb(context: Context): Int =
        prefs(context).getInt("download_limit_mb", 0)


    /**
     * F5 · Limpeza automática do offline — apaga o que não foi usado há [offlineCleanupDays]
     * dias. `0` = desligado.
     *
     * Padrão `0`: apagar arquivo sozinho é a decisão que mais dói se erra, então começa
     * desligado e só liga por escolha explícita. Os valores oferecidos (7/30/60) evitam a
     * zona ambígua de "1 dia", que apagaria o que a pessoa baixou ontem para ver hoje.
     */
    fun setOfflineCleanupDays(context: Context, value: Int) {
        prefs(context).edit().putInt("offline_cleanup_days", value).apply()
    }

    fun offlineCleanupDays(context: Context): Int =
        prefs(context).getInt("offline_cleanup_days", 0)

    /** Aviso de voz pendente da última limpeza automática: o que ela apagou e quanto liberou. */
    fun setPendingOfflineClean(context: Context, count: Int, bytes: Long) {
        prefs(context).edit()
            .putInt("offline_clean_pending_count", count)
            .putLong("offline_clean_pending_bytes", bytes)
            .apply()
    }

    fun pendingOfflineClean(context: Context): Pair<Int, Long>? {
        val count = prefs(context).getInt("offline_clean_pending_count", 0)
        if (count <= 0) return null
        return count to prefs(context).getLong("offline_clean_pending_bytes", 0L)
    }

    fun clearPendingOfflineClean(context: Context) {
        prefs(context).edit()
            .remove("offline_clean_pending_count")
            .remove("offline_clean_pending_bytes")
            .apply()
    }

    /**
     * Última TV Roku pareada ("tocar na TV", item 290): host ECP + nome amigável.
     *
     * Guardado para o segundo toque ser direto — sem isso a pessoa reconecta a mesma TV
     * toda vez esperando 3s de descoberta, e em roteador que filtra multicast a descoberta
     * pode falhar e o botão "não achar" uma TV que está ali ligada.
     */
    // ============================================================
    // TV
    // ============================================================
    fun setTvDevice(context: Context, host: String, name: String) {
        prefs(context).edit()
            .putString("tv_host", host)
            .putString("tv_name", name)
            .apply()
    }

    fun tvDevice(context: Context): Pair<String, String>? {
        val host = prefs(context).getString("tv_host", "") ?: ""
        if (host.isBlank()) return null
        val name = prefs(context).getString("tv_name", "") ?: ""
        return host to name
    }

    /**
     * Id do Roku Media Player capturado do `/query/active-app` numa vez em que o player
     * estava aberto (a primeira vez o usuário abre na mão). Em TV cujo `/query/apps` não
     * responde este id é o único caminho automático — sem ele, launch vira chute de canal
     * (e o id 12 "chutado" era o Netflix).
     */
    fun setTvRmpId(context: Context, id: String) {
        prefs(context).edit().putString("tv_rmp_id", id).apply()
    }

    fun tvRmpId(context: Context): String? =
        prefs(context).getString("tv_rmp_id", "")?.ifBlank { null }



    // ============================================================
    // GESTOS E EQ PERSONALIZADO
    // ============================================================
    fun setGesturesOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("gestures_on", value).apply()
    }

    fun gesturesOn(context: Context): Boolean =
        prefs(context).getBoolean("gestures_on", false)

    fun setCustomEqOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("custom_eq_on", value).apply()
    }

    fun customEqOn(context: Context): Boolean =
        prefs(context).getBoolean("custom_eq_on", false)

    fun setCustomEqBands(context: Context, value: String) {
        prefs(context).edit().putString("custom_eq_bands", value).apply()
    }

    fun customEqBands(context: Context): String =
        prefs(context).getString("custom_eq_bands", "0,0,0,0,0") ?: "0,0,0,0,0"

    // ============================================================
    // LAST.FM
    // ============================================================
    fun setLastFmKey(context: Context, value: String) {
        setSecret(context, "lastfm_key", value)
    }

    fun lastFmKey(context: Context): String =
        secret(context, "lastfm_key")

    fun setLastFmSecret(context: Context, value: String) {
        setSecret(context, "lastfm_secret", value)
    }

    fun lastFmSecret(context: Context): String =
        secret(context, "lastfm_secret")

    fun setLastFmUser(context: Context, value: String) {
        prefs(context).edit().putString("lastfm_user", value.trim()).apply()
    }

    fun lastFmUser(context: Context): String =
        prefs(context).getString("lastfm_user", "") ?: ""

    fun setLastFmSession(context: Context, value: String) {
        setSecret(context, "lastfm_session", value)
    }

    fun lastFmSession(context: Context): String =
        secret(context, "lastfm_session")

    // Última reprodução salva (retomar onde parou)
    // ============================================================
    // ESTADO — RETOMADA DA FAIXA
    // ============================================================
    fun setResumeState(context: Context, songId: Long, positionMs: Long, songTitle: String, songArtist: String) {
        prefs(context).edit()
            .putLong("resume_song_id", songId)
            .putLong("resume_position", positionMs)
            .putString("resume_title", songTitle)
            .putString("resume_artist", songArtist)
            .apply()
    }

    fun resumeSongId(context: Context): Long = prefs(context).getLong("resume_song_id", -1L)

    fun resumePosition(context: Context): Long = prefs(context).getLong("resume_position", 0L)

    fun resumeSongTitle(context: Context): String = prefs(context).getString("resume_title", "") ?: ""

    fun resumeSongArtist(context: Context): String = prefs(context).getString("resume_artist", "") ?: ""

    /**
     * Fila salva para atravessar morte de processo e atualização do app.
     *
     * O [resumeState] acima guarda só UMA música, e nada no boot a devolvia: o restore
     * automático era exclusivo do rádio. Numa atualização o Android mata o processo e o
     * `onDestroy` não chegava a rodar, então a fila inteira se perdia.
     *
     * Guarda as chaves em JSON, na ordem, com o índice e a posição. A faixa continua vindo
     * do MediaStore no restore — a chave é a referência, o resto é reconstruído, o que
     * sobrevive bem a uma tag do app ter mudado de id entre versões.
     *
     * F2b: o `keys` é `List<String>` (chave tipada, ver [QueueKey]) e não mais `List<Long>`,
     * porque o MediaStore numera áudio e vídeo em coleções separadas e o número sozinho não
     * diz de que mídia o item é. A preference continua se chamando `queue_ids` para não
     * invalidar o que já está gravado — o leitor aceita o número solto como sendo áudio.
     */
    // ============================================================
    // ESTADO — FILA
    // ============================================================
    fun setQueueState(context: Context, keys: List<String>, index: Int, positionMs: Long) {
        if (keys.isEmpty()) {
            clearQueueState(context)
            return
        }
        prefs(context).edit()
            .putString("queue_ids", org.json.JSONArray(keys).toString())
            .putInt("queue_index", index)
            .putLong("queue_position", positionMs)
            .putLong("queue_saved_at", System.currentTimeMillis())
            .apply()
    }

    /**
     * F2b — chaves (`a:42`, `v:7`) na ordem salva, o índice da faixa atual e a posição, em ms.
     *
     * A chave tipada substituiu o `id` solto porque o MediaStore numera áudio e vídeo em
     * coleções separadas: só o número não diz de que mídia o item é. A compatibilidade com o
     * formato antigo fica no leitor — um `JSONArray` de números ainda volta, tudo como áudio,
     * que é o que era.
     */
    fun queueState(context: Context): Triple<List<String>, Int, Long>? {
        val raw = prefs(context).getString("queue_ids", "") ?: ""
        if (raw.isBlank()) return null
        val keys = runCatching {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { QueueKey.decode(arr.optString(it)) }
        }.getOrNull()
        if (keys.isNullOrEmpty()) return null
        return Triple(
            keys,
            prefs(context).getInt("queue_index", 0),
            prefs(context).getLong("queue_position", 0L)
        )
    }

    /**
     * F5 — quando a fila foi salva, para a Virgin dizer "de ontem" em vez de um horário.
     *
     * `0` quando nunca houve sessão; o [com.pulsa.player.core.ResumeInfo] lê isso como
     * "da outra vez" e não inventa uma data.
     */
    fun queueSavedAt(context: Context): Long = prefs(context).getLong("queue_saved_at", 0L)

    /**
     * Fila universal — o que o MediaStore não sabe sobre rádio e stream.
     *
     * A chave de rádio/stream é a URL (ver [QueueKey]), mas ela não carrega título nem
     * artista. Como esses itens não têm linha no MediaStore para o restore reconstruir, o
     * texto vai à parte, indexado pela própria chave. É um `JSONObject` de `chave -> {t,a}`;
     * assim os dois elementos que faltam voltam junto com a fila e uma URL estranha não
     * precisa caber em nenhum formato de chave.
     */
    fun setQueueExtras(context: Context, json: String) {
        prefs(context).edit().putString("queue_extras", json).apply()
    }

    fun queueExtras(context: Context): String =
        prefs(context).getString("queue_extras", "") ?: ""

    fun clearQueueState(context: Context) {
        prefs(context).edit()
            .remove("queue_ids")
            .remove("queue_index")
            .remove("queue_position")
            .remove("queue_saved_at")
            .remove("queue_extras")
            .apply()
    }

    // Rádio guardado para continuar tocando caso o processo renasça (E4). Só enquanto
    // estava de fato tocando/pausado por estado "tem som"; limpo no pause deliberado.
    // ============================================================
    // RÁDIO — RETOMADA
    // ============================================================
    fun setRadioResume(context: Context, url: String, title: String, genre: String) {
        prefs(context).edit()
            .putString("radio_resume_url", url)
            .putString("radio_resume_title", title)
            .putString("radio_resume_genre", genre)
            .apply()
    }

    fun radioResume(context: Context): Triple<String, String, String>? {
        val url = prefs(context).getString("radio_resume_url", "") ?: ""
        if (url.isBlank()) return null
        val title = prefs(context).getString("radio_resume_title", "") ?: ""
        val genre = prefs(context).getString("radio_resume_genre", "") ?: ""
        return Triple(url, title, genre)
    }

    fun clearRadioResume(context: Context) {
        prefs(context).edit()
            .remove("radio_resume_url")
            .remove("radio_resume_title")
            .remove("radio_resume_genre")
            .apply()
    }

    // ============================================================
    // CACHE
    // ============================================================
    private fun isArtDir(file: java.io.File): Boolean = file.isDirectory && file.name == "art"

    fun cacheSize(context: Context): Long {
        return context.cacheDir.walkTopDown()
            .filter { it.isFile && !it.path.contains("/art/") }
            .sumOf { it.length() }
    }

    fun clearCache(context: Context): Long {
        var freed = 0L
        context.cacheDir.listFiles()?.forEach { file ->
            if (isArtDir(file)) return@forEach
            freed += if (file.isDirectory) {
                val size = file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                file.deleteRecursively()
                size
            } else {
                val size = file.length()
                file.delete()
                size
            }
        }
        return freed
    }
}
