package com.pulsa.player.work

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.pulsa.player.core.Blacklist
import com.pulsa.player.core.Settings
import com.pulsa.player.data.ArtLoader
import com.pulsa.player.data.CoverFetcher
import com.pulsa.player.data.Library
import com.pulsa.player.media.MusicDownloader
import com.pulsa.player.media.OfflineCleanupRunner
import com.pulsa.player.media.OfflineSpace
import com.pulsa.player.podcast.PodcastAutoDownload
import com.pulsa.player.podcast.PodcastCache
import com.pulsa.player.podcast.PodcastDb
import com.pulsa.player.podcast.PodcastSync
import com.pulsa.player.sync.RemoteSync
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * O trabalho de fundo que precisa **sobreviver à morte do processo**.
 *
 * O resto do app usa [com.pulsa.player.core.ThreadPool] e `Handler.postDelayed`: enquanto o
 * processo estiver vivo, roda — e morre com ele. WorkManager é o que troca isso: o SO
 * (JobScheduler/AlarmManager) reassina o job, e ele roda com o app fora da tela e depois de um
 * reinício.
 *
 * **O que NÃO entra aqui, e por quê:** o tick de 3 s do [RemoteSync]. `PeriodicWorkRequest` tem
 * mínimo de 15 min, então colocar o remote control nele faria o web player levar 15 min para
 * responder um play/pause — que é o produto inteiro daquela função. O que foi para cá foi o
 * resto do sync (biblioteca e aprendizado do DJ), que é pesado e não tem latência perceptível.
 * O tick de 3 s continua para estado e comandos, e ficou com metade do trabalho de rede.
 */
object PulsaWork {

    private const val SYNC_PERIODIC = "pulsa_sync_periodic"
    private const val CLEANUP_PERIODIC = "pulsa_offline_cleanup"
    private const val DOWNLOAD = "pulsa_download"
    private const val COVERS = "pulsa_covers"

    /** 15 min é o piso do WorkManager, e é uma janela boa para a lista de bloqueio. */
    private const val SYNC_MINUTES = 15L

    /** A limpeza do offline olha em dias, então uma passada por dia basta. */
    private const val CLEANUP_HOURS = 24L

    private val NETWORK = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    private val TERMINAL_STATES = setOf(
        WorkInfo.State.SUCCEEDED,
        WorkInfo.State.FAILED,
        WorkInfo.State.CANCELLED
    )

    /**
     * Agenda o trabalho de fundo. Idempotente de propósito: [PulsaApp] chama isto a cada
     * arranque do app, e `KEEP` deixa o agendamento existente continuar onde está em vez de
     * recomeçar a contagem — senão o job nunca rodaria em um app aberto o dia todo.
     */
    fun schedule(context: Context) {
        val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
        runCatching {
            wm.enqueueUniquePeriodicWork(
                SYNC_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(SYNC_MINUTES, TimeUnit.MINUTES)
                    .setConstraints(NETWORK)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
                    .build()
            )
        }
        // A limpeza do offline não tem constraint de rede (é disco), mas só apaga de verdade
        // quando a opção está ligada — quem decide é o Worker, não o agendamento. Assim ligar
        // e desligar não precisa mexer no WorkManager.
        runCatching {
            wm.enqueueUniquePeriodicWork(
                CLEANUP_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<OfflineCleanupWorker>(CLEANUP_HOURS, TimeUnit.HOURS)
                    .build()
            )
        }
    }

    /**
     * Um download solto (o botão de URL nas Configurações), esperando a rede.
     *
     * `REPLACE` porque a intenção aqui é "quero isto agora": um segundo pedido do mesmo item
     * toma o lugar do anterior, em vez de formar fila atrás dele.
     *
     * @return o id do job, para quem quiser acompanhar o resultado; null se nem agendar deu.
     */
    fun download(context: Context, url: String, name: String): UUID? {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_URL to url, DownloadWorker.KEY_NAME to name))
            .setConstraints(NETWORK)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        return runCatching {
            WorkManager.getInstance(context)
                .enqueueUniqueWork("$DOWNLOAD/$name", ExistingWorkPolicy.REPLACE, request)
            request.id
        }.getOrNull()
    }

    /**
     * O download automático do próximo episódio (o "prefetch" da fila de podcast).
     *
     * Diferente do [download] do botão: aqui a constraint é [NetworkType.UNMETERED], porque
     * ninguém pediu o arquivo — quem decide é a heurística do [com.pulsa.player.podcast
     * .PodcastPrefetch]. Baixar sozinho no plano de dados seria surpresa caro, então o Wi-Fi é
     * obrigatório; e `KEEP` para a mesma chamada repetida na troca de faixa não recomeçar um
     * download já rodando.
     */
    fun prefetch(context: Context, url: String, name: String, episodeId: Long = 0L): UUID? {
        val data = workDataOf(
            DownloadWorker.KEY_URL to url,
            DownloadWorker.KEY_NAME to name,
            DownloadWorker.KEY_EPISODE_ID to episodeId
        )
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(data)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
            )
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        val uniqueName = "$DOWNLOAD/$name"
        return runCatching {
            val wm = WorkManager.getInstance(context)
            wm.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.KEEP, request)
            val infos = runCatching {
                wm.getWorkInfosForUniqueWork(uniqueName).get(5, TimeUnit.SECONDS)
            }.getOrNull()
            infos?.firstOrNull { it.state !in TERMINAL_STATES }?.id ?: request.id
        }.getOrNull()
    }

    /**
     * Avisa quando o download acabou, para a UI ainda falar com o usuário.
     *
     * A callback é sempre no main thread, mas quem cria o Toast é o chamador — vale passar o
     * contexto de aplicação, porque o job termina depois que a tela dos Configurações já saiu.
     */
    fun watchDownload(context: Context, id: UUID, onFinished: (ok: Boolean, path: String) -> Unit) {
        val app = context.applicationContext
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        val future = runCatching { wm.getWorkInfoById(id) }.getOrNull() ?: return
        future.addListener({
            val info = runCatching { future.get() }.getOrNull() ?: return@addListener
            val finished = info.state == WorkInfo.State.SUCCEEDED ||
                info.state == WorkInfo.State.FAILED ||
                info.state == WorkInfo.State.CANCELLED
            if (!finished) return@addListener
            onFinished(
                info.state == WorkInfo.State.SUCCEEDED,
                info.outputData.getString(DownloadWorker.KEY_OUT_PATH).orEmpty()
            )
        }, ContextCompat.getMainExecutor(app))
    }

    /**
     * Baixa as capas em falta do acervo, uma vez.
     *
     * `REPLACE` porque é um pedido manual: tocar de novo recomeça do zero em vez de enfileirar
     * duas passadas. A constraint é [NetworkType.CONNECTED] de propósito: quem toca no botão
     * está pedindo **agora**, então a trava "baixar só no Wi-Fi" (que é para download
     * automático/de fundo) não se aplica. Antes usava `UNMETERED` quando a opção estava ligada e
     * o job ficava parado na fila com o Wi-Fi desligado — o usuário tocava e nada acontecia.
     *
     * @return o id do job, para acompanhar quantas capas saíram; null se nem agendar deu.
     */
    fun downloadCovers(context: Context): UUID? {
        val constraint = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<CoverWorker>()
            .setConstraints(constraint)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        return runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(COVERS, ExistingWorkPolicy.REPLACE, request)
            request.id
        }.getOrNull()
    }

    /** Avisa quantas capas foram baixadas quando o job termina (ou 0 em falha/cancelamento). */
    fun watchCovers(context: Context, id: UUID, onFinished: (count: Int) -> Unit) {
        val app = context.applicationContext
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        val future = runCatching { wm.getWorkInfoById(id) }.getOrNull() ?: return
        future.addListener({
            val info = runCatching { future.get() }.getOrNull() ?: return@addListener
            val finished = info.state == WorkInfo.State.SUCCEEDED ||
                info.state == WorkInfo.State.FAILED ||
                info.state == WorkInfo.State.CANCELLED
            if (!finished) return@addListener
            val count = if (info.state == WorkInfo.State.SUCCEEDED) {
                info.outputData.getInt(CoverWorker.KEY_OUT_COUNT, 0)
            } else 0
            onFinished(count)
        }, ContextCompat.getMainExecutor(app))
    }

    /**
     * Uma passada de sync: lista de bloqueio, biblioteca, aprendizado do DJ e os feeds de
     * podcast.
     *
     * A blacklist é consultada aqui e não em job separado porque é isto que decide se o resto
     * do sync pode rodar — um job só dela gastaria uma ida à rede a cada 15 min para nada.
     */
    class SyncWorker(context: Context, params: WorkerParameters) :
        CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val ctx = applicationContext
            // Barrido não adianta: o tick para de empurrar estado e de aceitar comandos, mas
            // o playback local continua — e não há como matar o processo de dentro daqui.
            if (Blacklist.isBanned(ctx)) return Result.success()
            // `syncHeavy` faz HTTP bloqueante (3 hosts × endpoints, timeouts de 800-1500 ms) e
            // varredura do MediaStore. O `CoroutineWorker` roda o `doWork` em `Dispatchers.Default`,
            // ou seja, segurava uma thread do pool de CPU do app durante toda a passada — e as
            // coroutines de UI/animação que usam Default congelavam junto. IO porque o caminho
            // é bloqueante de verdade (mesma razão do `refreshPodcasts` logo abaixo).
            val synced = withContext(Dispatchers.IO) { RemoteSync.syncHeavy(ctx) }
            refreshPodcasts(ctx)
            return if (synced) Result.success() else Result.retry()
        }

        /**
         * Atualiza as assinaturas de podcast (F3).
         *
         * **Não entra no `if` do `Result`**: um feed que dá 404 não é erro do job. O
         * [com.pulsa.player.podcast.PodcastSync.refreshAll] grava o erro na própria assinatura e
         * segue para o próximo feed, então o resultado é ignorado de propósito — se falhasse,
         * este `Result.retry()` repetiria a passada inteira a cada minuto por causa de um
         * podcast fora do ar.
         *
         * `Dispatchers.IO` porque aqui o caminho é bloqueante de verdade: HTTP com timeout de
         * 15 s por feed e query do Room, que roda na thread que chamou.
         */
        private suspend fun refreshPodcasts(ctx: Context) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val db = PodcastDb.get(ctx)
                    PodcastAutoDownload.afterRefresh(ctx, PodcastSync.refreshAll(db))
                }
            }
        }
    }

    /**
     * A limpeza automática do offline (F5).
     *
     * Roda com o app fechado, então não tem como avisar por voz na hora: ela apaga, guarda o
     * que fez e a Virgin fala na próxima vez em que estiver ativa. Sempre `success()` — apagar
     * arquivo velho não é uma operação que valha retentar; um erro aqui só deixaria espaço
     * ocupado, não perdido.
     */
    class OfflineCleanupWorker(context: Context, params: WorkerParameters) :
        CoroutineWorker(context, params) {
        override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
            runCatching { OfflineCleanupRunner.run(applicationContext) }
            Result.success()
        }
    }

    /**
     * O download por URL das Configurações.
     *
     * Não é o `DownloadService` (que já é serviço de foreground com fila e notificação) — é o
     * caminho simples, que antes era uma thread solta no pool e morria junto com o processo sem
     * deixar rastro. Aqui vira um job com constraint de rede e retry com backoff.
     */
    class DownloadWorker(context: Context, params: WorkerParameters) :
        CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val url = inputData.getString(KEY_URL).orEmpty()
            val name = inputData.getString(KEY_NAME).orEmpty()
            val episodeId = inputData.getLong(KEY_EPISODE_ID, 0L)
            if (url.isBlank() || name.isBlank()) return Result.failure()
            val ctx = applicationContext
            return withContext(Dispatchers.IO) {
                // A checagem de entrada é o que cobre o podcast e o download por URL: o
                // `DownloadService` já faz o mesmo para vídeo. Sem espaço (ou com o teto
                // estourado) não adianta nem abrir a conexão, e `failure()` evita o retry
                // infinito de um limite que só o usuário pode mudar.
                if (!OfflineSpace.hasRoomFor(ctx, 0L) ||
                    OfflineSpace.limitExceeded(ctx, 0L, fresh = true)
                ) {
                    return@withContext Result.failure()
                }
                try {
                    val path = MusicDownloader.downloadBlockingUri(ctx, url, name)
                    // O endereço vai no `outputData` de propósito: o podcast (F3) precisa saber
                    // **onde** ficou o episódio para tocar offline e para apagar depois. Um
                    // `success()` sem caminho obrigaria a UI a procurar o arquivo pelo nome, e a
                    // extensão é decidida pelo servidor — a busca voltaria vazia na maioria dos
                    // feeds.
                    if (path.isNullOrBlank()) {
                        Result.retry()
                    } else {
                        // O worker grava o caminho, e não só quem chamou: o auto-download
                        // pode terminar com o processo já morto, e um `watchDownload` que
                        // não existe mais deixaria o arquivo baixado sem referência no banco.
                        if (episodeId > 0L) {
                            val db = PodcastDb.get(ctx)
                            db.setFilePath(episodeId, path)
                            PodcastCache.put(episodeId, path)
                        }
                        // Um episódio novo muda a conta do teto; o cache curto do
                        // [OfflineSpace] não pode continuar dizendo o tamanho de antes.
                        OfflineSpace.invalidate()
                        Result.success(workDataOf(DownloadWorker.KEY_OUT_PATH to path))
                    }
                } catch (t: MusicDownloader.SpaceLimitException) {
                    Result.failure()
                } catch (t: MusicDownloader.NoSpaceException) {
                    Result.failure()
                }
            }
        }

        companion object {
            const val KEY_URL = "url"
            const val KEY_NAME = "name"
            const val KEY_EPISODE_ID = "episodeId"
            const val KEY_OUT_PATH = "outPath"
        }
    }

    /**
     * O "Baixar capas" das Configurações: percorre os álbuns sem arte e busca no iTunes.
     *
     * Roda em [Dispatchers.IO] porque cada álbum/faixa/artista é uma ida à rede (busca + imagem). Só conta
     * como baixada quando o [ArtLoader.put] confirma a gravação; item sem resultado, ou que
     * já tinha capa, é pulado em silêncio — o número no fim é o que interessa ao usuário.
     */
    class CoverWorker(context: Context, params: WorkerParameters) :
        CoroutineWorker(context, params) {
        override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
            val ctx = applicationContext
            val country = CoverFetcher.countryFor(
                runCatching { Settings.language(ctx) }.getOrDefault(Settings.LANG_PT)
            )
            var done = 0
            runCatching {
                for (album in Library.albums(ctx)) {
                    if (ArtLoader.hasArt(ctx, album.id)) continue
                    val bmp = CoverFetcher.fetch(album.artist, album.name, country) ?: continue
                    if (ArtLoader.put(ctx, album.id, bmp)) done++
                }
                val tracks = Library.allSongs(ctx)
                    .filter { it.id > 0L && !ArtLoader.hasTrackArt(ctx, it.id) }
                    .distinctBy { it.artist.trim().lowercase() to it.title.trim().lowercase() }
                    .take(50)
                for (song in tracks) {
                    val bmp = CoverFetcher.fetchTrack(song.artist, song.title, country) ?: continue
                    if (ArtLoader.putTrack(ctx, song.id, bmp)) done++
                }
                val artists = Library.artists(ctx)
                    .filter { it.name.isNotBlank() && !ArtLoader.hasArtistArt(ctx, it.name) }
                    .take(25)
                for (artist in artists) {
                    val bmp = CoverFetcher.fetchArtist(artist.name, country) ?: continue
                    if (ArtLoader.putArtist(ctx, artist.name, bmp)) done++
                }
            }
            Result.success(workDataOf(KEY_OUT_COUNT to done))
        }

        companion object {
            const val KEY_OUT_COUNT = "outCount"
        }
    }
}
