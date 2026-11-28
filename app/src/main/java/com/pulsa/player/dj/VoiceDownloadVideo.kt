package com.pulsa.player.dj

import android.content.Context
import android.net.Uri
import com.pulsa.player.R
import com.pulsa.player.core.ThreadPool
import com.pulsa.player.data.PeerTube
import com.pulsa.player.data.StreamHistory
import com.pulsa.player.media.DownloadService
import com.pulsa.player.media.DownloadStore
import com.pulsa.player.playback.Playback
import com.pulsa.player.sync.Telemetry

object VoiceDownloadVideo {
    data class Outcome(val messageRes: Int, val title: String = "")

    fun enqueueCurrent(context: Context, onResult: (Outcome) -> Unit) {
        val song = Playback.currentSong
        when {
            song == null -> onResult(Outcome(R.string.dj_voice_download_video_none))
            song.isVideo -> onResult(Outcome(R.string.dj_voice_download_video_already, song.title))
            !song.isStream || song.streamUrl.isNullOrBlank() ->
                onResult(Outcome(R.string.dj_voice_download_video_none))
            else -> {
                val streamUrl = song.streamUrl.orEmpty()
                ThreadPool.post {
                    DownloadStore.ensureLoaded(context)
                    val entry = StreamHistory.list(context).firstOrNull { it.url == streamUrl }
                    val existing = entry?.let { DownloadStore.byId(it.uuid) }
                    when {
                        entry == null || entry.uuid.isBlank() || entry.pageUrl.isBlank() ->
                            emit(onResult, Outcome(R.string.dj_voice_download_video_fail))
                        existing?.isDone() == true ->
                            emit(onResult, Outcome(R.string.dj_voice_download_video_already, entry.title))
                        existing?.isActive() == true ->
                            emit(onResult, Outcome(R.string.dj_voice_download_video_queued, entry.title))
                        else -> {
                            val item = PeerTube.Item(
                                uuid = entry.uuid,
                                title = entry.title,
                                durationSec = 0,
                                pageUrl = entry.pageUrl,
                                thumbnail = entry.thumbnail,
                                instanceRoot = entry.pageUrl.substringBefore("/videos/watch")
                            )
                            PeerTube.resolve(item) { resolved ->
                                val url = resolved?.downloadUrl
                                if (url == null) {
                                    onResult(Outcome(R.string.dj_voice_download_video_fail))
                                    return@resolve
                                }
                                val ext = runCatching {
                                    val value = Uri.parse(url).path.orEmpty()
                                        .substringAfterLast('.', "").lowercase()
                                    if (value.length in 2..4 && value.all { it.isLetterOrDigit() }) value else "mp4"
                                }.getOrDefault("mp4")
                                DownloadService.enqueue(
                                    context = context,
                                    id = entry.uuid,
                                    title = entry.title,
                                    url = url,
                                    pageUrl = entry.pageUrl,
                                    fileName = "${entry.uuid}.$ext"
                                )
                                Telemetry.log(context, "DJ download_video uuid=${entry.uuid}")
                                onResult(Outcome(R.string.dj_voice_download_video_start, entry.title))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun emit(onResult: (Outcome) -> Unit, outcome: Outcome) {
        ThreadPool.onUi { onResult(outcome) }
    }
}
