package com.pulsa.player.dj

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.pulsa.player.audio.AudioFingerprint
import com.pulsa.player.data.Library
import com.pulsa.player.data.PlaylistDb
import com.pulsa.player.data.VideoLibrary
import com.pulsa.player.model.Song
import com.pulsa.player.model.Video
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Operações de MediaStore/biblioteca compartilhadas entre o assistente da tela
 * principal (MainVirgin) e o da cabine do DJ (DjSession).
 */
object VirginMedia {

    private val exts = setOf(
        "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "wma", "3gp", "mid", "midi", "amr"
    )

    data class PendriveFile(
        val uri: Uri,
        val name: String,
        val title: String?,
        val artist: String?
    )

    class SongKeys(
        val names: HashSet<String>,
        val tags: HashSet<String>
    )

    data class DuplicateSet(
        val songsCopies: List<Song>,
        val videoCopiesList: List<Video>,
        val pairs: Int,
        val copies: Int
    )

    data class PendriveScan(
        val files: List<PendriveFile>,
        val newFiles: List<PendriveFile>,
        val skipped: Int
    )

    fun findArtist(context: Context, query: String?): String? {
        val q = DjCommander.norm(query.orEmpty()).trim()
        if (q.isEmpty()) return null
        val names = runCatching {
            Library.allSongs(context).map { it.artist }.toSet()
        }.getOrDefault(emptySet())
        var best: String? = null
        var bestScore = -1
        for (name in names) {
            val n = DjCommander.norm(name)
            if (n.isEmpty()) continue
            val score = when {
                n == q -> 1000
                n.contains(q) -> 100 + q.length
                q.contains(n) && q.length >= n.length -> 50 + n.length
                else -> -1
            }
            if (score > bestScore) {
                bestScore = score
                best = name
            }
        }
        return best
    }

    /**
     * Música pelo nome no pulso (Wear OS): mesmo fuzzy do [findArtist], contra o título
     * **e** o artista da faixa.
     *
     * O relógio manda só o texto falado ("tocar bohemian rhapsody"), sem passar pela
     * `MainVirgin`, que é presa a uma `Activity`. Aqui é o mínimo para resolver o pedido
     * sem abrir a tela do celular. O artista entra no placar porque no pulso é comum falar
     * "toca Legião Urbana" esperando a música mais conhecida, e o título sozinho devolveria
     * nada; quando o melhor resultado é de artista, o `WearBridgeService` expande para a
     * discografia em vez de tocar uma faixa aleatória.
     */
    fun findSong(context: Context, query: String?): Song? {
        val q = DjCommander.norm(query.orEmpty()).trim()
        if (q.isEmpty()) return null
        val songs = runCatching { Library.allSongs(context) }.getOrDefault(emptyList())
        var best: Song? = null
        var bestScore = -1
        for (s in songs) {
            val title = DjCommander.norm(s.title)
            val artist = DjCommander.norm(s.artist)
            val titleScore = scoreName(title, q)
            // Artista vale menos que o título: "toca X" onde X é música não pode perder
            // para uma faixa qualquer do artista X.
            val artistScore = if (artist.isNotEmpty()) scoreName(artist, q) / 2 else -1
            val score = maxOf(titleScore, artistScore)
            if (score > bestScore) {
                bestScore = score
                best = s
            }
        }
        return best
    }

    private fun scoreName(name: String, q: String): Int = when {
        name.isEmpty() -> -1
        name == q -> 1000
        name.contains(q) -> 100 + q.length
        q.contains(name) && q.length >= name.length -> 50 + name.length
        else -> -1
    }

    /**
     * F2 · Vídeo local pelo nome ("toca o filme X"). Mesmo fuzzy do [findArtist], contra o
     * título do MediaStore — sem artista, porque vídeo não tem. Quem não achar aqui cai no
     * histórico de streams ([com.pulsa.player.data.StreamHistory.find]) no handler.
     */
    fun findVideo(context: Context, query: String?): Video? {
        val q = DjCommander.norm(query.orEmpty()).trim()
        if (q.isEmpty()) return null
        val videos = runCatching { VideoLibrary.all(context) }.getOrDefault(emptyList())
        var best: Video? = null
        var bestScore = -1
        for (v in videos) {
            val n = DjCommander.norm(v.title)
            if (n.isEmpty()) continue
            val score = when {
                n == q -> 1000
                n.contains(q) -> 100 + q.length
                q.contains(n) && q.length >= n.length -> 50 + n.length
                else -> -1
            }
            if (score > bestScore) {
                bestScore = score
                best = v
            }
        }
        return best
    }

    fun findDuplicates(context: Context): DuplicateSet {
        val all = Library.allSongs(context)

        // Filtra músicas locais de arquivo com duração suficiente para fingerprint.
        val localSongs = all.filter { s ->
            s.path.startsWith("/") && s.durationMs >= 30_000L && !s.isRadio && !s.isVideo && !s.isStream
        }

        // Agrupa por artista+título (mesma regra de sempre).
        val groups = LinkedHashMap<String, MutableList<Song>>()
        for (s in localSongs) {
            if (s.title.isBlank()) continue
            val key = "${s.artist.lowercase()}|${s.title.lowercase()}"
                .trim().replace("\\s+".toRegex(), " ")
            groups.getOrPut(key) { mutableListOf() }.add(s)
        }

        // Dentro de cada grupo de tags, só considera duplicata se o áudio também bate
        // (fingerprint). Isso evita marcar como duplicata versões diferentes da mesma
        // música (rádio edit vs. álbum ao vivo) que compartilham artista+título.
        val songsCopies = mutableListOf<Song>()
        var songPairs = 0
        val fingerprints = hashMapOf<Long, AudioFingerprint.Fingerprint>()
        for (list in groups.values) {
            if (list.size <= 1) continue
            val sameAudio = mutableListOf<Song>()
            for (s in list) {
                val fp = fingerprints.getOrPut(s.id) {
                    readPcmFingerprint(context, s)
                }
                if (sameAudio.isEmpty() || sameAudio.any { o ->
                    val ofp = fingerprints[o.id]
                    ofp != null && AudioFingerprint.isSame(fp, ofp)
                }) {
                    sameAudio.add(s)
                } else {
                    songsCopies.add(s)
                }
            }
            if (sameAudio.size > 1) songPairs++
            songsCopies.addAll(sameAudio.drop(1))
        }

        val videos = VideoLibrary.all(context)
        val videoGroups = LinkedHashMap<String, MutableList<Video>>()
        for (v in videos) {
            if (v.title.isBlank()) continue
            val key = v.title.lowercase().trim().replace("\\s+".toRegex(), " ")
            videoGroups.getOrPut(key) { mutableListOf() }.add(v)
        }
        val videoCopiesList = mutableListOf<Video>()
        var videoPairs = 0
        for (list in videoGroups.values) {
            if (list.size > 1) {
                videoCopiesList += list.drop(1)
                videoPairs++
            }
        }
        return DuplicateSet(
            songsCopies, videoCopiesList,
            songPairs + videoPairs,
            songsCopies.size + videoCopiesList.size
        )
    }

    /**
     * Lê os primeiros 30 s de PCM 16-bit de uma música local e devolve o
     * [AudioFingerprint.Fingerprint]. Nunca lança: arquivo estragado ou ilegível vira
     * fingerprint vazio, que nunca casa com nada.
     */
    @OptIn(UnstableApi::class)
    private fun readPcmFingerprint(context: Context, song: Song): AudioFingerprint.Fingerprint {
        return runCatching {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            var result: AudioFingerprint.Fingerprint = AudioFingerprint.Fingerprint(FloatArray(0), song.durationMs)
            try {
                extractor.setDataSource(song.path)
                var pista = -1
                var mime = ""
                for (i in 0 until extractor.trackCount) {
                    val formato = extractor.getTrackFormat(i)
                    val m = formato.getString(MediaFormat.KEY_MIME) ?: continue
                    if (m.startsWith("audio/")) {
                        pista = i
                        mime = m
                        break
                    }
                }
                if (pista < 0) {
                    result = AudioFingerprint.Fingerprint(FloatArray(0), song.durationMs)
                } else {
                    extractor.selectTrack(pista)
                    val decoder = MediaCodec.createDecoderByType(mime)
                    codec = decoder
                    decoder.configure(extractor.getTrackFormat(pista), null, null, 0)
                    decoder.start()

                    val info = MediaCodec.BufferInfo()
                    val pcm = mutableListOf<Short>()
                    var encoding = C.ENCODING_PCM_16BIT
                    var entradaFim = false
                    var pronto = false
                    val tetoMs = 30_000L
                    val prazo = System.nanoTime() + 20_000_000_000L
                    while (!pronto && System.nanoTime() < prazo) {
                        if (!entradaFim) {
                            val bi = decoder.dequeueInputBuffer(10_000)
                            if (bi >= 0) {
                                val buf = decoder.getInputBuffer(bi)
                                val tam = if (buf == null) -1 else extractor.readSampleData(buf, 0)
                                if (tam < 0) {
                                    decoder.queueInputBuffer(bi, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    entradaFim = true
                                } else {
                                    decoder.queueInputBuffer(bi, 0, tam, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        val bi = decoder.dequeueOutputBuffer(info, 10_000)
                        when {
                            bi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val saida = decoder.outputFormat
                                encoding = if (saida.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                    saida.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                } else {
                                    C.ENCODING_PCM_16BIT
                                }
                            }
                            bi >= 0 -> {
                                if (info.size > 0) {
                                    val out = decoder.getOutputBuffer(bi)
                                    if (out != null) {
                                        out.position(info.offset)
                                        out.limit(info.offset + info.size)
                                        val bytesPorAmostra = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
                                        val view = out.duplicate().order(ByteOrder.nativeOrder())
                                        val totalFrames = view.remaining() / (1 * bytesPorAmostra)
                                        for (f in 0 until totalFrames) {
                                            val s = if (encoding == C.ENCODING_PCM_FLOAT) {
                                                view.float.toInt().toShort()
                                            } else {
                                                view.short
                                            }
                                            pcm.add(s)
                                        }
                                    }
                                }
                                decoder.releaseOutputBuffer(bi, false)
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) pronto = true
                                val msSoFar = (pcm.size * 1000L / 44100L).coerceAtMost(tetoMs)
                                if (msSoFar >= tetoMs) pronto = true
                            }
                        }
                    }
                    val pcmArray = pcm.toShortArray()
                    result = AudioFingerprint.fingerprint(pcmArray, 44100, song.durationMs)
                }
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor.release() }
            }
            result
        }.getOrDefault(AudioFingerprint.Fingerprint(FloatArray(0), song.durationMs))
    }

    fun deleteDuplicates(
        context: Context,
        songsCopies: List<Song>,
        videoCopiesList: List<Video>
    ): Boolean {
        val resolver = context.contentResolver
        return runCatching {
            songsCopies.all { s ->
                resolver.delete(
                    ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, s.id
                    ),
                    null, null
                ) > 0
            } && videoCopiesList.all { v ->
                resolver.delete(VideoLibrary.contentUri(v.id), null, null) > 0
            }
        }.getOrDefault(false)
    }

    fun deleteSong(context: Context, song: Song): Boolean =
        runCatching {
            context.contentResolver.delete(
                ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id
                ),
                null, null
            ) > 0
        }.getOrDefault(false)

    fun removeFromPlaylists(context: Context, song: Song) {
        runCatching {
            val db = PlaylistDb.get(context)
            db.removeSongFromAll(song.id)
            db.removeFavorite(song.id)
        }
    }

    fun librarySongKeys(context: Context): SongKeys {
        val names = hashSetOf<String>()
        val tags = hashSetOf<String>()
        runCatching {
            Library.allSongs(context)
        }.getOrDefault(emptyList()).forEach { s ->
            val pathName = s.path.substringAfterLast('/').substringBeforeLast('.').lowercase().trim()
            if (pathName.isNotEmpty()) names.add(pathName)
            if (s.title.isNotBlank()) tags.add("${s.artist.lowercase()}|${s.title.lowercase()}")
        }
        return SongKeys(names, tags)
    }

    fun readAudioTags(context: Context, uri: Uri): Pair<String?, String?> {
        if (Build.VERSION.SDK_INT < 23) return null to null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            title to artist
        } catch (t: Throwable) {
            null to null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun scanPendrive(context: Context, rootUri: Uri): PendriveScan {
        val extras = librarySongKeys(context)
        val files = mutableListOf<PendriveFile>()
        val seen = hashSetOf<String>()
        fun walk(doc: DocumentFile?, depth: Int) {
            if (doc == null || depth > 4 || files.size >= 4000) return
            val children = runCatching { doc.listFiles() }.getOrNull() ?: return
            for (f in children) {
                if (files.size >= 4000) return
                if (f.isDirectory) {
                    walk(f, depth + 1)
                } else {
                    val name = f.name ?: continue
                    if (exts.contains(name.substringAfterLast('.', "").lowercase())) {
                        if (seen.add(f.uri.toString())) {
                            val (title, artist) = readAudioTags(context, f.uri)
                            files.add(PendriveFile(f.uri, name, title, artist))
                        }
                    }
                }
            }
        }
        walk(DocumentFile.fromTreeUri(context, rootUri), 0)

        val newFiles = mutableListOf<PendriveFile>()
        var skipped = 0
        val pendriveSeen = hashSetOf<String>()
        val pendriveKeys = hashSetOf<String>()
        for (f in files) {
            val fname = f.name.substringBeforeLast('.').lowercase().trim()
            if (fname.isEmpty()) {
                skipped++
                continue
            }
            val title = f.title?.trim().orEmpty()
            val artist = f.artist?.trim().orEmpty()
            val tagKey = if (title.isNotEmpty()) "${artist.lowercase()}|${title.lowercase()}" else ""
            val isDup =
                extras.names.contains(fname) ||
                    (tagKey.isNotEmpty() && (extras.tags.contains(tagKey) || !pendriveKeys.add(tagKey))) ||
                    !pendriveSeen.add(fname)
            if (isDup) {
                skipped++
            } else {
                newFiles.add(f)
            }
        }
        return PendriveScan(files, newFiles, skipped)
    }

    fun copyToMusic(context: Context, f: PendriveFile): Boolean {
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(f.name.substringAfterLast('.', "").lowercase())
            ?: "audio/mpeg"
        val input = runCatching {
            context.contentResolver.openInputStream(f.uri)
        }.getOrNull() ?: return false
        return try {
            input.use { stream ->
                if (Build.VERSION.SDK_INT >= 29) {
                    val resolver = context.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/")
                        put(MediaStore.Audio.Media.IS_MUSIC, 1)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                        if (!f.title.isNullOrBlank()) put(MediaStore.Audio.Media.TITLE, f.title)
                        if (!f.artist.isNullOrBlank()) put(MediaStore.Audio.Media.ARTIST, f.artist)
                    }
                    val uri = resolver.insert(
                        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        values
                    ) ?: return false
                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            stream.copyTo(out)
                        } ?: return false
                        resolver.update(uri, ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }, null, null)
                        true
                    } catch (t: Throwable) {
                        runCatching { resolver.delete(uri, null, null) }
                        false
                    }
                } else {
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                    if (!dir.exists() && !dir.mkdirs()) return false
                    val target = java.io.File(dir, uniqueName(context, f.name))
                    target.outputStream().use { out -> stream.copyTo(out) }
                    val ok = target.exists() && target.length() > 0
                    if (ok) {
                        MediaScannerConnection.scanFile(
                            context, arrayOf(target.absolutePath), null
                        ) { _, _ -> }
                    }
                    ok
                }
            }
        } catch (t: Throwable) {
            false
        }
    }

    fun uniqueName(context: Context, name: String): String {
        if (!java.io.File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), name
            ).exists()
        ) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "${base}_$i$ext"
            if (!java.io.File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), candidate
                ).exists()
            ) return candidate
            i++
        }
    }
}