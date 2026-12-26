package com.pulsa.player
import com.pulsa.player.core.UserStation

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.pulsa.player.model.RemoteSongs
import com.pulsa.player.model.Song
import com.pulsa.player.playback.Playback
import com.pulsa.player.ui.AnimatedBackground
import com.pulsa.player.core.CrashLogger
import com.pulsa.player.core.RadioBrowser
import com.pulsa.player.core.RadioStations
import com.pulsa.player.core.Settings
import com.pulsa.player.core.Pool
import com.pulsa.player.audio.RadioClipRecorder

class RadioActivity : AppCompatActivity() {

    private data class Station(
        val name: String,
        val genre: String,
        val url: String
    )


    private var playbackBind: Playback.Bind? = null
    private var activeStation: Station? = null
    private var errorShownFor: String? = null
    private var radioNowPlaying: String? = null

    /** Botão de sintonia do diálogo de adicionar, para mostrar a contagem de locais. */
    private var tuneButton: Button? = null
    private var pendingStation: Station? = null
    private lateinit var statusText: TextView
    private lateinit var listContainer: LinearLayout
    private val rowByIndex = mutableListOf<View>()
    private var stations: List<Station> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Settings.accentStyle(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_radio)
        AnimatedBackground.apply(this)

        statusText = findViewById(R.id.radio_status)
        listContainer = findViewById(R.id.radio_list)

        findViewById<View>(R.id.btn_radio_back).setOnClickListener { finish() }
        rebuildList()
        renderStatus()

        com.pulsa.player.util.TvFocus.applyTo(findViewById(android.R.id.content))
    }

    override fun onStart() {
        super.onStart()
        playbackBind = Playback.connect(this) {
            pendingStation?.let { flushPending(it) }
            syncActiveFromPlayback()
            renderStatus()
            highlightActive()
        }
        Playback.listener = playbackListener
    }

    override fun onStop() {
        if (Playback.listener === playbackListener) Playback.listener = null
        playbackBind?.let { Playback.release(it) }
        playbackBind = null
        super.onStop()
    }

    /** E4: o rádio agora toca no mesmo motor do app; esta tela só dirige a fachada. */
    private val playbackListener = object : Playback.Listener {
        override fun onSongChanged(song: Song?, index: Int) {
            syncActiveFromPlayback()
        }

        override fun onPlayStateChanged(isPlaying: Boolean) {
            renderStatus()
            highlightActive()
        }

        override fun onProgress(positionMs: Long, durationMs: Long) = Unit

        override fun onTrackError(song: Song?) {
            errorShownFor = song?.radioUrl
            renderStatus()
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(this@RadioActivity, R.string.radio_error, Toast.LENGTH_SHORT).show()
            }
        }

        override fun onRadioMeta(title: String?) {
            radioNowPlaying = title
            renderStatus()
        }
    }

    private fun rebuildList() {
        // `RadioStations.all` traz as padrão E as salvas, na ordem em que o botão de avançar
        // percorre no `PlaybackService`. As duas telas precisam ver a mesma lista, senão avançar
        // sai da estação que a tela acabou de mostrar.
        stations = RadioStations.all(this).map {
            Station(it.name, if (it.genre.isBlank()) getString(R.string.radio) else it.genre, it.url)
        }
        syncTuneButton()
        listContainer.removeAllViews()
        rowByIndex.clear()
        buildRows()
    }

    private fun buildRows() {
        val addRow = LayoutInflater.from(this).inflate(R.layout.item_radio, listContainer, false)
        addRow.findViewById<TextView>(R.id.radio_row_name).text = getString(R.string.radio_add)
        addRow.findViewById<TextView>(R.id.radio_row_genre).text = getString(R.string.radio_add_subtitle)
        addRow.findViewById<ImageView>(R.id.radio_row_icon).setImageResource(R.drawable.ic_add)
        val addBtn = addRow.findViewById<ImageButton>(R.id.radio_row_btn)
        addBtn.setImageResource(R.drawable.ic_add)
        addRow.setOnClickListener { openAddDialog() }
        addBtn.setOnClickListener { openAddDialog() }
        listContainer.addView(addRow)

        val saved = RadioStations.list(this)
        if (saved.isNotEmpty()) {
            val header = TextView(this)
            header.text = getString(R.string.radio_your_stations)
            header.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            header.textSize = 12f
            header.setPadding(
                (16 * resources.displayMetrics.density).toInt(),
                (16 * resources.displayMetrics.density).toInt(),
                0,
                (4 * resources.displayMetrics.density).toInt()
            )
            listContainer.addView(header)
        }

        stations.forEachIndexed { idx, station ->
            val row = LayoutInflater.from(this).inflate(R.layout.item_radio, listContainer, false)
            row.findViewById<TextView>(R.id.radio_row_name).text = station.name
            row.findViewById<TextView>(R.id.radio_row_genre).text = station.genre
            val btn = row.findViewById<ImageButton>(R.id.radio_row_btn)
            btn.contentDescription = getString(R.string.radio_play)
            row.setOnClickListener { toggleStation(idx) }
            btn.setOnClickListener { toggleStation(idx) }
            row.setOnLongClickListener {
                showStationMenu(station)
                true
            }
            listContainer.addView(row)
            rowByIndex.add(row)
        }
        val clips = clipFiles()
        if (clips.isNotEmpty()) {
            val clipsRow = LayoutInflater.from(this).inflate(R.layout.item_radio, listContainer, false)
            clipsRow.findViewById<TextView>(R.id.radio_row_name).text =
                getString(R.string.radio_clips_title, clips.size)
            clipsRow.findViewById<TextView>(R.id.radio_row_genre).text =
                getString(R.string.radio_clips_desc)
            clipsRow.findViewById<ImageButton>(R.id.radio_row_btn).setImageResource(R.drawable.ic_radio)
            clipsRow.setOnClickListener { showClipsDialog(clips) }
            listContainer.addView(clipsRow)
        }
        // A lista é reconstruída a cada mudança; o foco precisa ser reaplicado junto.
        com.pulsa.player.util.TvFocus.applyTo(listContainer)
    }

    private fun clipFiles(): List<java.io.File> =
        java.io.File(filesDir, "radio_clips").listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    private fun showClipsDialog(clips: List<java.io.File>) {
        AlertDialog.Builder(this, Settings.accentStyle(this))
            .setTitle(getString(R.string.radio_clips_title, clips.size))
            .setItems(clips.map { it.name }.toTypedArray()) { d, which ->
                val file = clips.getOrNull(which) ?: return@setItems
                val uri = runCatching {
                    FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                }.getOrNull()
                if (uri != null) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "audio/*"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { startActivity(Intent.createChooser(send, getString(R.string.radio_clips_share))) }
                }
                d.dismiss()
            }
            .setNeutralButton(R.string.radio_clips_clear) { _, _ ->
                clips.forEach { runCatching { it.delete() } }
                rebuildList()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun captureMoment(station: Station) {
        Toast.makeText(this, R.string.radio_capture_wait, Toast.LENGTH_SHORT).show()
        Pool.post {
            val file = RadioClipRecorder.capture(applicationContext, station.name)
            Pool.onUi {
                if (isFinishing || isDestroyed) return@onUi
                if (file == null) {
                    Toast.makeText(this, R.string.radio_capture_empty, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, R.string.radio_capture_saved, Toast.LENGTH_SHORT).show()
                    rebuildList()
                }
            }
        }
    }

    /**
     * O rótulo do botão de sintonia diz quantas rádios locais já estão na lista, para o
     * botão não parecer não fazer nada numa segunda visita — a busca substitui o grupo
     * inteiro, então o número é o que dá pra conferir.
     */
    private fun syncTuneButton() {
        tuneButton?.let { btn ->
            btn.text = if (RadioStations.hasLocals(this)) {
                getString(R.string.radio_tune_auto_have, RadioStations.locals(this).size)
            } else {
                getString(R.string.radio_tune_auto)
            }
        }
    }

    private fun openAddDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_radio_add, null)
        val nameInput = view.findViewById<EditText>(R.id.radio_add_name)
        val urlInput = view.findViewById<EditText>(R.id.radio_add_url)
        view.findViewById<View>(R.id.btn_radio_search).setOnClickListener {
            val query = nameInput.text.toString().trim()
            if (query.isEmpty()) {
                Toast.makeText(this, R.string.radio_add_name_hint, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            searchOnline(query)
        }
        val dialog = AlertDialog.Builder(this, Settings.accentStyle(this))
            .setTitle(R.string.radio_add)
            .setView(view)
            .setNeutralButton(R.string.radio_tune_auto) { d, _ -> d.dismiss(); tuneAutomatic() }
            .setPositiveButton(R.string.radio_add_save) { d, _ ->
                val name = nameInput.text.toString().trim()
                val url = urlInput.text.toString().trim()
                if (name.isEmpty() || url.isEmpty()) {
                    Toast.makeText(this, R.string.radio_add_url_hint, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                d.dismiss()
                saveStation(name, url)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.show()
        // getButton() só devolve o botão DEPOIS do show() — antes disso o AlertDialog
        // ainda não inflou a barra de botões e retorna null sempre.
        tuneButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        syncTuneButton()
    }

    private fun saveStation(name: String, url: String) {
        RadioStations.save(this, name, "", url)
        Toast.makeText(this, getString(R.string.radio_saved, name), Toast.LENGTH_SHORT).show()
        rebuildList()
    }

    /**
     * Menu da estação: tocar, enfileirar ou remover.
     *
     * O toque longo antes removia direto — e só fazia sentido nas estações que o usuário tinha
     * salvo. Com a "Adicionar à fila" (a fila universal), o toque longo virou menu, e a
     * remoção continua destrutiva como era: com a confirmação dela.
     *
     * "Adicionar à fila" não substitui o que está tocando: a rádio entra no fim, como
     * qualquer outro item, e o `QueueKey` recusa o que já está na fila — por isso o aviso é
     * o do número que o motor aceitou, e não o do que foi pedido.
     */
    private fun showStationMenu(station: Station) {
        val saved = RadioStations.list(this).any {
            RadioStations.normUrl(it.url) == RadioStations.normUrl(station.url)
        }
        val labels = mutableListOf(
            getString(R.string.radio_play),
            getString(R.string.add_to_queue)
        )
        val actions = mutableListOf<() -> Unit>(
            {
                val idx = stations.indexOf(station)
                if (idx >= 0) toggleStation(idx)
            },
            { enqueueStation(station) }
        )
        val isActive = activeStation?.url?.let { RadioStations.normUrl(it) } ==
            RadioStations.normUrl(station.url)
        if (isActive) {
            labels += getString(R.string.radio_capture)
            actions += { captureMoment(station) }
        }
        if (saved) {
            labels += getString(R.string.delete)
            actions += { confirmRemove(station) }
        }
        AlertDialog.Builder(this, Settings.accentStyle(this))
            .setTitle(station.name)
            .setItems(labels.toTypedArray()) { d, which ->
                actions.getOrNull(which)?.invoke()
                d.dismiss()
            }
            .show()
    }

    /** Junta a estação no fim da fila, sem trocar o que está tocando. */
    private fun enqueueStation(station: Station) {
        val added = Playback.enqueue(listOf(songFor(station)))
        Toast.makeText(
            this,
            if (added > 0) getString(R.string.radio_added_to_queue)
            else getString(R.string.radio_already_in_queue),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun confirmRemove(station: Station) {
        AlertDialog.Builder(this, Settings.accentStyle(this))
            .setTitle(R.string.radio_removed)
            .setMessage(getString(R.string.radio_remove_confirm, station.name))
            .setPositiveButton(R.string.delete) { d, _ ->
                d.dismiss()
                RadioStations.remove(this, station.url)
                if (activeStation?.url?.let { RadioStations.normUrl(it) } ==
                    RadioStations.normUrl(station.url)
                ) Playback.toggle()
                Toast.makeText(this, R.string.radio_removed, Toast.LENGTH_SHORT).show()
                rebuildList()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun searchOnline(query: String) {
        statusText.text = getString(R.string.radio_status_connecting)
        Pool.postNetwork {
            val result = try {
                RadioBrowser.search(this, query)
            } catch (e: Exception) {
                CrashLogger.writeLog(this, "RADIO busca falhou (${e::class.java.simpleName})")
                null
            }
            Pool.onUi {
                if (isFinishing || isDestroyed) return@onUi
                renderStatus()
                if (result == null) {
                    Toast.makeText(this@RadioActivity, R.string.radio_search_fail, Toast.LENGTH_SHORT).show()
                    return@onUi
                }
                if (result.stations.isEmpty()) {
                    Toast.makeText(this@RadioActivity, R.string.radio_search_empty, Toast.LENGTH_SHORT).show()
                    return@onUi
                }
                if (result.cached) toastCached()
                showSearchResults(result.stations)
            }
        }
    }

    private fun toastCached() {
        Toast.makeText(this, R.string.radio_search_cached, Toast.LENGTH_SHORT).show()
    }

    /**
     * Sintonia no automático: busca as rádios do estado e devolve para a sintonia girar por
     * elas, somando às que já estavam no app — nenhuma das existentes é removida.
     *
     * Filtra por **estado**, e não por cidade, por um motivo medido: no radio-browser a maior
     * parte das estações tem o campo `city` vazio, e buscar por `city=Porto Alegre` e
     * `city=Canoas` devolve exatamente a mesma lista — incluindo "Jovem Pan - Florianópolis"
     * e "Alpha FM - São Paulo". Por estado o filtro acerta. Também não dá para usar
     * `bygeo` (o scanner por distância, que seria a sintonia mais fiel): o endpoint responde 404.
     */
    private fun tuneAutomatic() {
        val state = RadioStations.state(this)
        statusText.text = getString(R.string.radio_status_connecting)
        Pool.postNetwork {
            val result = try {
                RadioBrowser.byState(this, state)
            } catch (e: Exception) {
                CrashLogger.writeLog(this, "RADIO sintonia falhou (${e::class.java.simpleName})")
                null
            }
            Pool.onUi {
                if (isFinishing || isDestroyed) return@onUi
                renderStatus()
                if (result == null || result.stations.isEmpty()) {
                    Toast.makeText(
                        this@RadioActivity,
                        R.string.radio_tune_fail,
                        Toast.LENGTH_SHORT
                    ).show()
                    return@onUi
                }
                RadioStations.saveLocals(this, result.stations)
                rebuildList()
                if (result.cached) toastCached()
                Toast.makeText(
                    this@RadioActivity,
                    getString(R.string.radio_tune_done, result.stations.size),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun showSearchResults(results: List<UserStation>) {
        val names = results.map {
            if (it.genre.isBlank()) it.name else "${it.name} — ${it.genre}"
        }.toTypedArray()
        AlertDialog.Builder(this, Settings.accentStyle(this))
            .setTitle(R.string.radio_add_search_btn)
            .setItems(names) { _, which ->
                val pick = results[which]
                saveStation(pick.name, pick.url)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toggleStation(idx: Int) {
        val station = stations[idx]
        val current = Playback.currentSong
        // Normaliza a URL: a lista pode trazer a mesma estação com esquema/query diferente
        // da que está tocando (o usuário salvou `http://` de uma que vinha `https://`), e a
        // comparação exata fazia o clique reiniciar a rádio em vez de pausar.
        val playingUrl = current?.radioUrl
        if (current?.isRadio == true && playingUrl != null &&
            RadioStations.normUrl(playingUrl) == RadioStations.normUrl(station.url)
        ) {
            Playback.toggle()
            return
        }
        startStation(station)
    }

    private fun startStation(station: Station) {
        activeStation = station
        errorShownFor = null
        pendingStation = station
        setStatusConnecting()
        highlightActive()
        if (Playback.isReady) flushPending(station)
    }

    private fun flushPending(station: Station) {
        val pending = pendingStation ?: return
        if (RadioStations.normUrl(pending.url) != RadioStations.normUrl(station.url)) return
        pendingStation = null
        activeStation = station
        errorShownFor = null
        Playback.start(listOf(songFor(station)), 0)
        renderStatus()
    }

    private fun songFor(station: Station) = RemoteSongs.radio(
        station.url,
        station.name,
        station.genre,
        getString(R.string.radio)
    )

    private fun syncActiveFromPlayback() {
        val current = Playback.currentSong
        if (current?.isRadio == true) {
            val url = current.radioUrl ?: ""
            val previous = activeStation?.url
            if (previous != null && RadioStations.normUrl(previous) != RadioStations.normUrl(url)) {
                radioNowPlaying = null
            }
            activeStation = stations.firstOrNull {
                RadioStations.normUrl(it.url) == RadioStations.normUrl(url)
            } ?: Station(
                current.title, current.artist, url
            )
            errorShownFor = null
        }
    }

    private fun renderStatus() {
        val station = activeStation
        when {
            station == null -> {
                if (isFinishing || isDestroyed) return
                setStatusStopped()
            }
            errorShownFor != null &&
                RadioStations.normUrl(errorShownFor!!) == RadioStations.normUrl(station.url) -> {
                if (isFinishing || isDestroyed) return
                setStatusError()
            }
            Playback.isPlaying -> setStatusLive(station.name, radioNowPlaying)
            else -> {
                if (isFinishing || isDestroyed) return
                setStatusStopped()
            }
        }
    }

    private fun highlightActive() {
        val activeUrl = activeStation?.url
        stations.forEachIndexed { idx, station ->
            val row = rowByIndex.getOrNull(idx) ?: return@forEachIndexed
            val btn = row.findViewById<ImageButton>(R.id.radio_row_btn)
            val icon = row.findViewById<ImageView>(R.id.radio_row_icon)
            if (activeUrl != null &&
                RadioStations.normUrl(station.url) == RadioStations.normUrl(activeUrl) && Playback.isPlaying
            ) {
                btn.setImageResource(R.drawable.ic_pause)
                btn.contentDescription = getString(R.string.radio_pause)
                icon.tint(R.color.primary)
                row.setBackgroundColor(
                    ContextCompat.getColor(this, R.color.surface_variant)
                )
            } else {
                btn.setImageResource(R.drawable.ic_play)
                btn.contentDescription = getString(R.string.radio_play)
                icon.tint(R.color.text_secondary)
                row.setBackgroundColor(0)
            }
        }
    }

    private fun setStatusStopped() {
        statusText.text = getString(R.string.radio_status_stopped)
    }

    private fun setStatusConnecting() {
        statusText.text = getString(R.string.radio_status_connecting)
    }

    private fun setStatusLive(stationName: String, nowPlaying: String? = null) {
        val title = if (nowPlaying.isNullOrBlank()) stationName else "$stationName · $nowPlaying"
        statusText.text = getString(R.string.radio_status_live) + " · " + title
    }

    private fun setStatusError() {
        statusText.text = getString(R.string.radio_status_error)
    }

    override fun onDestroy() {
        AnimatedBackground.stop()
        super.onDestroy()
    }

    private fun ImageView.tint(colorRes: Int) {
        setColorFilter(ContextCompat.getColor(context, colorRes))
    }
}
