package com.pulsa.player.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * F2 · Histórico de streams (PeerTube e URL colada).
 *
 * O stream não tem item no MediaStore: sem isto, "toca o filme X" só alcança vídeo local,
 * e o que a pessoa acabou de ver no PeerTube some no próximo comando de voz. A identidade
 * aqui é a **URL** (e o uuid do PeerTube quando existe) — não o id do MediaStore, que o
 * stream não tem.
 *
 * Guardado no DataStore (JSON), teto de 30, mais novo primeiro. Duplicata por
 * url/uuid move o item pro topo em vez de encher a lista com a mesma entrada.
 */
object StreamHistory {

    internal interface Store {
        fun read(): String?
        fun write(value: String?)
    }

    data class Entry(
        val title: String,
        val url: String,
        val pageUrl: String = "",
        val uuid: String = "",
        val thumbnail: String = "",
        /**
         * Descrição original (PeerTube). Guardada porque é dela que saem os capítulos:
         * sem isso, reabrir pelo histórico perderia o índice que a busca já tinha trazido.
         */
        val description: String = "",
        val at: Long = 0L
    )

    private const val FILE = "pulsa_stream_history"
    private const val KEY = "entries"
    private const val MAX = 30

    private fun prefs(context: Context): SharedPreferences =
        com.pulsa.player.core.DataStorePreferences.preferences(context, FILE)

    private fun store(context: Context): Store {
        val preferences = prefs(context)
        return object : Store {
            override fun read(): String? = preferences.getString(KEY, null)

            override fun write(value: String?) {
                val editor = preferences.edit()
                if (value == null) editor.remove(KEY) else editor.putString(KEY, value)
                editor.apply()
            }
        }
    }

    fun list(context: Context): List<Entry> = list(store(context))

    internal fun list(store: Store): List<Entry> = runCatching {
        val raw = store.read().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val arr = JSONArray(raw)
        val out = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url").ifBlank { null } ?: continue
            out += Entry(
                title = o.optString("title").ifBlank { url },
                url = url,
                pageUrl = o.optString("pageUrl"),
                uuid = o.optString("uuid"),
                thumbnail = o.optString("thumbnail"),
                description = o.optString("description"),
                at = o.optLong("at", 0L)
            )
        }
        out
    }.getOrDefault(emptyList())

    /**
     * Grava no topo. Chave = uuid quando existe, senão a URL: o mesmo vídeo do PeerTube
     * resolvido por HLS e por MP4 tem URLs diferentes e o mesmo uuid — sem a uuid a lista
     * encheria de duplicata a cada clique.
     */
    fun record(context: Context, entry: Entry) {
        record(store(context), entry, System.currentTimeMillis())
    }

    internal fun record(store: Store, entry: Entry, at: Long) {
        if (entry.url.isBlank()) return
        val current = list(store).toMutableList()
        current.removeAll {
            it.uuid.isNotBlank() && it.uuid == entry.uuid ||
                it.uuid.isBlank() && it.url == entry.url
        }
        current.add(0, entry.copy(at = at))
        val arr = JSONArray()
        current.take(MAX).forEach { e ->
            arr.put(
                JSONObject()
                    .put("title", e.title)
                    .put("url", e.url)
                    .put("pageUrl", e.pageUrl)
                    .put("uuid", e.uuid)
                    .put("thumbnail", e.thumbnail)
                    .put("description", e.description)
                    .put("at", e.at)
            )
        }
        store.write(arr.toString())
    }

    /**
     * Melhor casamento do histórico para a voz. Mesma lógica do
     * [com.pulsa.player.dj.VirginMedia.findVideo]: igual vence, depois contém, depois o
     * título inteiro cabe na fala.
     */
    fun find(context: Context, query: String): Entry? {
        val q = com.pulsa.player.dj.DjCommander.norm(query).trim()
        if (q.isEmpty()) return null
        var best: Entry? = null
        var bestScore = -1
        for (e in list(context)) {
            val n = com.pulsa.player.dj.DjCommander.norm(e.title)
            if (n.isEmpty()) continue
            val score = when {
                n == q -> 1000
                n.contains(q) -> 100 + q.length
                q.contains(n) && q.length >= n.length -> 50 + n.length
                else -> -1
            }
            if (score > bestScore) {
                bestScore = score
                best = e
            }
        }
        return best
    }

    fun clear(context: Context) {
        clear(store(context))
    }

    internal fun clear(store: Store) {
        store.write(null)
    }
}
