package com.pulsa.player.core

import android.content.Context
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

data class RadioResult(
    val stations: List<UserStation>,
    val cached: Boolean
)

/**
 * Busca no radio-browser com dois comportamentos que a tela não tinha:
 *
 * - mais de um host. O `de1` cai sozinho com frequência, e a busca/sintonia ficavam sem
 *   resultado por causa de um único DNS;
 * - cache da última resposta por consulta. Sem rede (ou com todos os hosts fora), a busca
 *   devolve o que já tinha sido encontrado em vez de falhar — a sintonia automática continua
 *   funcionando offline.
 *
 * O cache guarda o JSON bruto, não as estações: o parser pode mudar sem invalidar o que já
 * está salvo.
 */
object RadioBrowser {
    private const val NS = "pulsa_radio_browser"
    private const val CACHE_BODY_PREFIX = "rb:"
    private const val CACHE_TIME_PREFIX = "rt:"
    private const val LEGACY_CACHE_PREFIX = "q:"
    private const val CACHE_TTL_MS = 48L * 60L * 60L * 1000L
    private const val USER_AGENT = "PulsaRadio/5.12.51 (Android)"

    private val HOSTS = listOf(
        "de1.api.radio-browser.info",
        "de2.api.radio-browser.info",
        "fi1.api.radio-browser.info",
        "nl1.api.radio-browser.info"
    )

    fun search(context: Context, query: String, limit: Int = 15): RadioResult {
        val params = "name=${encode(query)}&hidebroken=true"
        return request(context, params, limit)
    }

    fun byState(context: Context, state: String, limit: Int = 60): RadioResult {
        val params = "state=${encode(state)}&countrycode=BR&hidebroken=true" +
            "&order=clickcount&reverse=true"
        return request(context, params, limit)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun request(context: Context, params: String, limit: Int): RadioResult {
        val now = System.currentTimeMillis()
        pruneExpired(context, now)
        val hash = cacheKey(params)
        val bodyKey = CACHE_BODY_PREFIX + hash
        val timeKey = CACHE_TIME_PREFIX + hash
        var lastError: Exception? = null
        for (host in HOSTS) {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("https://$host/json/stations/search?$params&limit=$limit")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val stations = parse(body, limit)
                prefs(context).edit()
                    .putString(bodyKey, body)
                    .putLong(timeKey, now)
                    .apply()
                return RadioResult(stations, cached = false)
            } catch (e: Exception) {
                lastError = e
            } finally {
                conn?.disconnect()
            }
        }
        val preferences = prefs(context)
        val cached = preferences.getString(bodyKey, null)
        val storedAt = preferences.getLong(timeKey, 0L)
        if (!cached.isNullOrBlank() && isCacheFresh(storedAt, now)) {
            return RadioResult(parse(cached, limit), cached = true)
        }
        if (!cached.isNullOrBlank()) {
            preferences.edit().remove(bodyKey).remove(timeKey).apply()
        }
        throw lastError ?: IOException("radio-browser: nenhum host respondeu")
    }

    internal fun cacheKey(params: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(params.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }

    internal fun isCacheFresh(storedAt: Long, now: Long): Boolean =
        storedAt > 0L && now >= storedAt && now - storedAt < CACHE_TTL_MS

    fun clearCache(context: Context) {
        val preferences = prefs(context)
        val editor = preferences.edit()
        preferences.getAll().keys.forEach { key ->
            if (key.startsWith(CACHE_BODY_PREFIX) ||
                key.startsWith(CACHE_TIME_PREFIX) ||
                key.startsWith(LEGACY_CACHE_PREFIX)
            ) {
                editor.remove(key)
            }
        }
        editor.apply()
    }

    internal fun purgeLegacyCache(context: Context) {
        val preferences = prefs(context)
        val editor = preferences.edit()
        preferences.getAll().keys.forEach { key ->
            if (key.startsWith(LEGACY_CACHE_PREFIX)) editor.remove(key)
        }
        editor.apply()
    }

    private fun pruneLegacyKeys(context: Context) {
        val preferences = prefs(context)
        val editor = preferences.edit()
        var changed = false
        preferences.getAll().keys.forEach { key ->
            when {
                key.startsWith(LEGACY_CACHE_PREFIX) -> {
                    editor.remove(key)
                    changed = true
                }
                key.startsWith(CACHE_TIME_PREFIX) -> {
                    val bodyKey = CACHE_BODY_PREFIX + key.removePrefix(CACHE_TIME_PREFIX)
                    if (!preferences.contains(bodyKey)) {
                        editor.remove(key)
                        changed = true
                    }
                }
            }
        }
        if (changed) editor.apply()
    }

    /**
     * Parser do radio-browser, usado pela busca por nome e pela sintonia automática — os dois
     * endpoints devolvem o mesmo formato.
     *
     * Descarta URL quebrada/não-http e nome vazio, e remove duplicata por URL normalizada:
     * o mesmo stream volta com query e barra diferentes conforme o host.
     */
    fun parse(body: String, limit: Int): List<UserStation> {
        if (body.isBlank()) return emptyList()
        val out = mutableListOf<UserStation>()
        val arr = JSONArray(body)
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("url_resolved").ifBlank { obj.optString("url") }
            if (rawUrl.isBlank() || !rawUrl.startsWith("http")) continue
            if (!seen.add(RadioStations.normUrl(rawUrl))) continue
            val name = obj.optString("name").trim()
            if (name.isEmpty()) continue
            var genre = obj.optString("tags").trim()
            val state = obj.optString("state").trim()
            val city = obj.optString("city").trim()
            val local = listOf(city, state).filter { it.isNotEmpty() }.joinToString("/")
            if (local.isNotEmpty()) genre = if (genre.isEmpty()) local else "$genre · $local"
            out += UserStation(name, genre, rawUrl)
            if (out.size >= limit) break
        }
        return out
    }

    private fun prefs(context: Context) = DataStorePreferences.preferences(context, NS)
}
