package com.pulsa.player.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import com.pulsa.player.R
import com.pulsa.player.core.Pool
import com.pulsa.player.model.Song
import java.io.File

object ArtLoader {
    private val cache = object : LruCache<Long, Bitmap>(96 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount
    }
    private val namedCache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun artDir(context: Context): File =
        File(context.cacheDir, "art").apply { if (!exists()) mkdirs() }

    private fun artFile(context: Context, albumId: Long): File =
        File(artDir(context), "${ArtKeys.albumFile(albumId)}.jpg")

    /**
     * F2b — arquivo da miniatura de vídeo.
     *
     * O prefixo `v` não é cosmético: os arquivos de capa são `$albumId.jpg`, e o id de um
     * vídeo do MediaStore pode ser igual ao de um álbum. Sem o prefixo, as duas coisas
     * colidiam no mesmo arquivo e a capa de um álbum aparecia como miniatura de vídeo.
     */
    private fun videoArtFile(context: Context, videoId: Long): File =
        File(artDir(context), "${ArtKeys.video(videoId)}.jpg")

    fun load(albumId: Long, path: String, imageView: ImageView) {
        // F2b: vídeo não tem álbum, então `Video.toSong` grava `albumId = 0` e o atalho
        // antigo desenhava a nota musical — era isso que o mini player mostrava ao
        // devolver o vídeo para a música depois de assistir. A miniatura de vídeo sai de
        // um frame, e não de um álbum, então é outro caminho.
        val videoId = path.videoIdOrNull()
        if (videoId != null) {
            loadVideoFrame(videoId, imageView)
            return
        }
        val cached = cache.get(albumId)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            imageView.clearColorFilter()
            return
        }
        if (albumId <= 0) {
            imageView.setImageResource(R.drawable.ic_music_note)
            return
        }
        imageView.tag = albumId.toString()
        val context = imageView.context.applicationContext
        Pool.post {
            val bitmap = decode(context, albumId, path)
            if (bitmap != null) {
                cache.put(albumId, bitmap)
                Pool.onUi {
                    if (imageView.tag == albumId.toString()) {
                        imageView.setImageBitmap(bitmap)
                        imageView.clearColorFilter()
                    }
                }
            }
        }
    }

    /**
     * Chave de cache da miniatura de vídeo.
     *
     * **Negativa de propósito:** a capa de álbum é chaveada pelo `albumId`, que é
     * positivo, e um id de vídeo do MediaStore pode bater com o id de um álbum — as
     * duas bibliotecas usam o mesmo espaço de inteiros. O sinal negativo separa os
     * dois namespaces sem precisar de um `LruCache` novo.
     */
    private fun videoKey(videoId: Long): Long = -videoId

    /** F2b — desenha o primeiro frame do vídeo no lugar da nota musical. */
    private fun loadVideoFrame(videoId: Long, imageView: ImageView) {
        val key = videoKey(videoId)
        val cached = cache.get(key)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            imageView.clearColorFilter()
            return
        }
        // A tag é o que impede o frame de cair numa `ImageView` que já mudou de faixa
        // enquanto o `Pool.post` trabalhava.
        imageView.tag = key.toString()
        val context = imageView.context.applicationContext
        Pool.post {
            val disk = videoArtFile(context, videoId)
            val bitmap = runCatching {
                if (disk.exists()) BitmapFactory.decodeFile(disk.absolutePath) else null
            }.getOrNull() ?: videoFrame(context, videoId)?.also { saveToDisk(disk, it) }
            Pool.onUi {
                // A view pode ter sido reciclada entre o post e a volta: sem esta
                // comparação, o frame do vídeo velho aparece na música nova.
                if (imageView.tag != key.toString()) return@onUi
                if (bitmap != null) {
                    imageView.setImageBitmap(bitmap)
                    imageView.clearColorFilter()
                } else {
                    // Vídeo sem frame legível (apagado do MediaStore, por exemplo):
                    // melhor o ícone do que a arte de outra faixa.
                    imageView.setImageResource(R.drawable.ic_music_note)
                }
            }
            if (bitmap != null) cache.put(key, bitmap)
        }
    }

    /**
     * F2b — a miniatura de um vídeo.
     *
     * `loadThumbnail` (API 29+) é o caminho porque a plataforma gera e guarda o frame
     * sozinha, sem decodificar o arquivo. Antes disso cai no `Thumbnails.getThumbnail`,
     * que é o mesmo gerador via API antiga. E o `MediaMetadataRetriever` no fim é a
     * rede de segurança para quando o provedor não devolve nada: extrair um frame é
     * caro, mas só acontece depois das duas tentativas mais baratas falharem.
     */
    fun videoFrame(context: Context, videoId: Long): Bitmap? {
        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, videoId)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.contentResolver.loadThumbnail(uri, Size(512, 512), null)
            }.getOrNull()?.let { return scaleDown(it, 512) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                MediaStore.Video.Thumbnails.getThumbnail(
                    context.contentResolver, videoId,
                    MediaStore.Video.Thumbnails.MINI_KIND, null
                )
            }.getOrNull()?.let { return it }
        }
        return frameFromPath(context, videoId)
    }

    /** Rede de segurança: pergunta o caminho real do vídeo e extrai um frame dele. */
    private fun frameFromPath(context: Context, videoId: Long): Bitmap? {
        val data = runCatching {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Video.Media.DATA),
                "${MediaStore.Video.Media._ID} = ?",
                arrayOf(videoId.toString()),
                null
            )?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull() ?: return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(data)
            retriever.frameAtTime?.let { scaleDown(it, 512) }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** `Song.path` de um vídeo é `video:<id>`; devolve o id, ou null se não for vídeo. */
    private fun String.videoIdOrNull(): Long? =
        if (startsWith(Song.VIDEO_PREFIX)) {
            removePrefix(Song.VIDEO_PREFIX).toLongOrNull()
        } else null

    fun embedArt(context: Context, path: String): Bitmap? {
        if (path.isBlank()) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val pic = retriever.embeddedPicture
            pic?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun decode(context: Context, albumId: Long, path: String): Bitmap? {
        if (albumId > 0) {
            val disk = artFile(context, albumId)
            if (disk.exists()) {
                try {
                    val b = BitmapFactory.decodeFile(disk.absolutePath)
                    if (b != null) return b
                } catch (_: Exception) {
                }
            }
            val fromMedia = runCatching {
                val uri = ContentUris.withAppendedId(
                    Uri.parse("content://media/external/audio/albumart"),
                    albumId
                )
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val b = BitmapFactory.decodeStream(stream)
                    if (b != null) scaleDown(b, 512) else null
                }
            }.getOrNull()
            if (fromMedia != null) {
                saveToDisk(disk, fromMedia)
                return fromMedia
            }
        }
        return embedArt(context, path)?.let {
            val b = scaleDown(it, 512)
            if (albumId > 0) saveToDisk(artFile(context, albumId), b)
            b
        }
    }

    /**
     * Grava uma capa **baixada** no cache de arte (disco + memória) e diz se deu certo.
     *
     * Diferente do [saveToDisk] privado (assíncrono, do caminho de leitura), a escrita aqui é
     * síncrona: quem chama é o job de baixar capas, já numa thread de IO, e precisa saber que
     * gravou antes de contar o álbum como pronto e seguir. Como o `decode` lê o disco primeiro,
     * a capa baixada passa a ganhar de qualquer arte antiga nas telas seguintes.
     */
    fun put(context: Context, albumId: Long, bitmap: Bitmap): Boolean {
        if (albumId <= 0L) return false
        val scaled = scaleDown(bitmap, 512)
        val ok = runCatching {
            val file = artFile(context, albumId)
            file.parentFile?.mkdirs()
            file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        }.isSuccess
        if (ok) cache.put(albumId, scaled)
        return ok
    }

    /** Já existe capa em disco para este álbum? (o job de capas pula esses e economiza rede) */
    fun hasArt(context: Context, albumId: Long): Boolean =
        albumId > 0L && artFile(context, albumId).exists()

    fun trackKey(songId: Long): String = ArtKeys.track(songId)

    fun artistKey(name: String): String = ArtKeys.artist(name)

    /**
     * Capa manual (escolhida pelo usuário no editor de música): `m<id>`. O arquivo
     * mora na mesma pasta `art/`, com prefixo próprio ([ArtKeys] explica por que cinco
     * namespaces dividem a mesma pasta de ids).
     */
    fun manualKey(songId: Long): String = ArtKeys.manual(songId)

    private fun namedArtFile(context: Context, key: String): File =
        File(artDir(context), "$key.jpg")

    fun hasTrackArt(context: Context, songId: Long): Boolean =
        namedArtFile(context, trackKey(songId)).exists()

    fun hasManualArt(context: Context, songId: Long): Boolean =
        namedArtFile(context, manualKey(songId)).exists()

    /**
     * Grava a capa que o usuário escolheu para a faixa (`m<id>.jpg`). O caminho de
     * leitura ([decodeForSong]/[loadSong]) passa a dar a ela precedência sobre `t<id>`,
     * o álbum e a arte embutida — então todas as telas (listas, mini player, tela
     * cheia, notificação, Cast, cartão de compartilhar) pegam a capa nova sem trocar
     * nenhum call site, o mesmo mecanismo que já faz o `CoverWorker` funcionar.
     */
    fun putManualArt(context: Context, songId: Long, bitmap: Bitmap): Boolean =
        putNamed(context, manualKey(songId), bitmap)

    /**
     * Tira a capa manual. Também descarta o bitmap da faixa da memória: conforme a
     * corrida, o [loadSong] pode ter guardado na chave da faixa o que o
     * [decodeForSong] devolveu — e deixar isso aí manteria a capa manual na tela
     * depois de apagá-la, até o processo reiniciar.
     */
    fun clearManualArt(context: Context, songId: Long) {
        val key = manualKey(songId)
        runCatching { namedArtFile(context, key).delete() }
        namedCache.remove(key)
        namedCache.remove(trackKey(songId))
    }

    fun hasArtistArt(context: Context, name: String): Boolean =
        name.isNotBlank() && namedArtFile(context, artistKey(name)).exists()

    fun putTrack(context: Context, songId: Long, bitmap: Bitmap): Boolean =
        putNamed(context, trackKey(songId), bitmap)

    fun putArtist(context: Context, name: String, bitmap: Bitmap): Boolean =
        putNamed(context, artistKey(name), bitmap)

    private fun putNamed(context: Context, key: String, bitmap: Bitmap): Boolean {
        if (key.isBlank()) return false
        val scaled = scaleDown(bitmap, 512)
        val ok = runCatching {
            val file = namedArtFile(context, key)
            file.parentFile?.mkdirs()
            file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        }.isSuccess
        if (ok) namedCache.put(key, scaled)
        return ok
    }

    fun decodeForSong(context: Context, song: Song): Bitmap? {
        // Manual primeiro: o que o usuário escolheu vence o que foi baixado, o álbum
        // e a arte embutida no arquivo.
        val manual = namedArtFile(context, manualKey(song.id))
        if (manual.exists()) {
            runCatching { BitmapFactory.decodeFile(manual.absolutePath) }.getOrNull()?.let { return it }
        }
        val file = namedArtFile(context, trackKey(song.id))
        if (file.exists()) {
            runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()?.let { return it }
        }
        return decode(context, song.albumId, song.path)
    }

    fun decodeArtist(context: Context, name: String): Bitmap? {
        if (name.isBlank()) return null
        val file = namedArtFile(context, artistKey(name))
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    fun loadSong(song: Song, imageView: ImageView) {
        val videoId = song.path.videoIdOrNull()
        if (videoId != null) {
            loadVideoFrame(videoId, imageView)
            return
        }
        // Capa manual também em memória antes do disco: o que o usuário escolheu
        // vence o que foi baixado, sem esperar a thread de IO.
        val manual = manualKey(song.id)
        namedCache.get(manual)?.let {
            imageView.setImageBitmap(it)
            imageView.clearColorFilter()
            return
        }
        val key = trackKey(song.id)
        namedCache.get(key)?.let { cached ->
            imageView.setImageBitmap(cached)
            imageView.clearColorFilter()
            return
        }
        imageView.tag = key
        val context = imageView.context.applicationContext
        Pool.post {
            val bitmap = decodeForSong(context, song)
            val isManual = hasManualArt(context, song.id)
            val fallback = if (bitmap == null) cache.get(song.albumId) else null
            Pool.onUi {
                if (imageView.tag != key) return@onUi
                if (bitmap != null) {
                    // O resultado manual NÃO é gravado na chave da faixa: senão, apagar
                    // a capa manual depois deixaria o bitmap dela preso na memória.
                    if (!isManual) namedCache.put(key, bitmap)
                    imageView.setImageBitmap(bitmap)
                    imageView.clearColorFilter()
                } else if (fallback != null) {
                    imageView.setImageBitmap(fallback)
                    imageView.clearColorFilter()
                } else {
                    imageView.setImageResource(R.drawable.ic_music_note)
                }
            }
        }
    }

    fun loadArtist(name: String, imageView: ImageView) {
        val key = artistKey(name)
        namedCache.get(key)?.let { cached ->
            imageView.setImageBitmap(cached)
            imageView.clearColorFilter()
            return
        }
        imageView.tag = key
        val context = imageView.context.applicationContext
        Pool.post {
            val bitmap = decodeArtist(context, name)
            Pool.onUi {
                if (imageView.tag != key) return@onUi
                if (bitmap != null) {
                    namedCache.put(key, bitmap)
                    imageView.setImageBitmap(bitmap)
                    imageView.clearColorFilter()
                } else {
                    imageView.setImageResource(R.drawable.ic_person)
                }
            }
        }
    }

    private fun saveToDisk(file: File, bitmap: Bitmap) {
        Pool.post {
            runCatching {
                file.parentFile?.mkdirs()
                file.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
                }
            }
        }
    }

    private fun scaleDown(bitmap: Bitmap, maxSize: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxSize && h <= maxSize) return bitmap
        val scale = maxSize.toFloat() / maxOf(w, h)
        val nw = (w * scale).toInt()
        val nh = (h * scale).toInt()
        val scaled = Bitmap.createScaledBitmap(bitmap, nw, nh, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}
