package com.pulsa.player.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.pulsa.player.R
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.media.MusicEditor
import com.pulsa.player.playback.Playback
import com.pulsa.player.ui.adapter.SongListAdapter
import com.pulsa.player.core.Pool
import com.pulsa.player.playback.QueueKey

class FavoritesTabFragment : Fragment(), HighlightSync {

    private var headerContainer: View? = null
    private var headerTitle: TextView? = null
    private var headerSubtitle: TextView? = null
    private var list: RecyclerView? = null
    private var emptyView: View? = null
    private var emptyText: TextView? = null
    private var adapter: SongListAdapter? = null
    private var selectionBar: SelectionBar? = null
    private var emptyAction: View? = null
    private var loading = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_list, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        list = view.findViewById(R.id.list)
        headerContainer = view.findViewById(R.id.header_container)
        headerTitle = view.findViewById(R.id.header_title)
        headerSubtitle = view.findViewById(R.id.header_subtitle)
        emptyView = view.findViewById(R.id.empty_view)
        emptyText = view.findViewById(R.id.empty_text)
        emptyAction = view.findViewById(R.id.empty_action)
        emptyAction?.visibility = View.GONE
        val a = SongListAdapter(
            onPlay = { song, pos ->
                adapter?.highlightId = song.id
                adapter?.let { Playback.start(it.songs, pos) }
            },
            onMenu = { song ->
                SongActions.show(requireContext(), song, onDeleted = { load() })
            }
        )
        adapter = a
        selectionBar = SelectionWiring.setUpSelection(this, view, a,
            onAction = { songs, reload -> SongActions.confirmDeleteMany(requireContext(), songs, reload) },
            reload = { load() },
            onExtraAction = { songs -> SongActions.enqueue(requireContext(), songs) },
            onThirdAction = { songs -> SongActions.playNext(requireContext(), songs) },
            onEditAction = { songs -> MusicEditor.editBatch(requireContext(), songs) { load() } })
        list?.apply {
            layoutManager = LinearLayoutManager(this@FavoritesTabFragment.context)
            adapter = a
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    fun load() {
        if (view == null) return
        if (loading) return
        // contexto pego na UI: requireContext() na thread do pool lancava e matava o processo
        val app = context?.applicationContext ?: return
        loading = true
        Pool.post {
            val songs = try {
                PlaylistDb.get(app).favorites()
            } catch (t: Throwable) {
                emptyList()
            }
            Pool.onUi {
                loading = false
                if (isAdded) {
                    headerContainer?.visibility = View.GONE
                    adapter?.songs = songs
                    selectionBar?.setAvailable(songs.map { it.id })
                    syncHighlight()
                    val empty = songs.isEmpty()
                    emptyView?.visibility = if (empty) View.VISIBLE else View.GONE
                    emptyText?.text = getString(R.string.empty_favorites)
                    list?.visibility = if (empty) View.GONE else View.VISIBLE
                }
            }
        }
    }

    fun title(): String = requireContext().getString(R.string.tab_favorites)

    /**
     * Reposiciona o "tocando agora" depois que a faixa mudou fora da lista (mini player,
     * notificação, próximo/anterior). Quem preenche no `load()` é o mesmo caminho.
     */
    override fun syncHighlight() {
        val cur = Playback.currentSong
        adapter?.highlightKey = cur?.let { QueueKey.encode(it) }
        adapter?.highlightId = cur?.id
    }

}
