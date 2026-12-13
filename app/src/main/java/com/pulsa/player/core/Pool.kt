package com.pulsa.player.core

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * A concorrência do app, em coroutines.
 *
 * Duas filas, de propósito — a mesma regra de antes, que vem de um sintoma real:
 * [post] é para **trabalho local** (ler o MediaStore, consultar o `PlaylistDb`, montar
 * adapter) e [postNetwork] é para **rede** (sync remoto, mirror, letras, PeerTube,
 * download, telemetria). Rede é lenta por definição, e com o sync segurando as duas
 * filas em I/O sobrava uma thread para a biblioteca — o sintoma era o pior possível:
 * o app vivo, o mini player respondendo, e a lista de músicas permanentemente vazia,
 * porque a linha que carregaria a lista nunca era executada.
 *
 * **O que mudou (5.12.61):** o pool deixou de ser um `ExecutorService` cru e passou a
 * ser um `CoroutineScope` com `SupervisorJob`. O que o app ganha com isso:
 *
 * - **Uma exceção num trabalho não derruba os outros.** Com `SupervisorJob`, uma
 *   coroutine que falha não cancela as irmãs — igual ao pool de threads, em que a
 *   thread morre e o pool a substitui. Antes isso dependia de o `ExecutorService`
 *   continuar vivo depois do `UncaughtExceptionHandler`.
 * - **Cancelamento e escopo.** O `scope` é o lugar onde o trabalho de fundo vive: dá
 *   para cancelar tudo de uma vez, e dá para pendurar trabalho que só vive junto de
 *   quem pediu.
 * - **Funções suspensas.** [withLocal] e [withNetwork] são a forma nova de escrever
 *   código que espera rede ou disco sem trocar de thread na mão.
 *
 * O que **não** mudou, porque era contrato com o resto do app:
 *
 * - Os nomes das threads (`pulsa-local`, `pulsa-net`) e a prioridade (`NORM_PRIORITY - 1`).
 *   O nome aparece no log de crash (`CrashLogger` grava `thread.name`), e sem ele o
 *   diagnóstico de fundo perde a informação de *onde* a coisa quebrou.
 * - [onUi] continua **sempre assíncrono**: `Dispatchers.Main` (não o `.immediate`)
 *   despacha pelo looper, como o `Handler.post` fazia. Se virasse `.immediate`, uma
 *   chamada vinda da própria thread principal rodaria o bloco na hora — reentrância
 *   onde antes havia fila.
 * - Uma exceção num bloco continua indo para o `UncaughtExceptionHandler` global, que
 *   o app instala em `PulsaApp.onCreate` e que grava em `CrashLogger` + telemetria.
 */
object Pool {
    /** Trabalho local: MediaStore, banco, adapters. Curto e previsível. */
    private val localDispatcher = pool("pulsa-local", 8).asCoroutineDispatcher()

    /** Rede: sync, letras, downloads. Não compete com a biblioteca. */
    private val networkDispatcher = pool("pulsa-net", 12).asCoroutineDispatcher()

    /**
     * Encaminha a exceção para o mesmo caminho de antes: o handler global do app.
     * Sem isto, a exceção de uma coroutine morre no `CoroutineExceptionHandler`
     * padrão e o log de crash perde o bloco original.
     */
    private val handler = CoroutineExceptionHandler { _, throwable ->
        val global = Thread.getDefaultUncaughtExceptionHandler()
        if (global != null) {
            global.uncaughtException(Thread.currentThread(), throwable)
        } else {
            throwable.printStackTrace()
        }
    }

    /**
     * `SupervisorJob`: uma falha não cancela as irmãs. `scope` nunca é cancelado —
     * o trabalho de fundo do app vive enquanto o app vive.
     */
    private val scope = CoroutineScope(SupervisorJob() + handler)

    /** Trabalho local. Não bloqueie isto com rede — use [postNetwork]. */
    fun post(block: () -> Unit) {
        scope.launch(localDispatcher) { block() }
    }

    /**
     * Trabalho de rede. Fica num pool separado justamente para não atrasar a
     * biblioteca, que é o que o usuário está esperando ver na tela.
     */
    fun postNetwork(block: () -> Unit) {
        scope.launch(networkDispatcher) { block() }
    }

    /** Volta para a thread principal. Sempre enfileirado, nunca na hora. */
    fun onUi(block: () -> Unit) {
        scope.launch(Dispatchers.Main) { block() }
    }

    /**
     * Trabalho local **esperando** o resultado. Para código novo: em vez de
     * `post { ... }` com callback, a função suspensa deixa o fluxo seguir em ordem.
     */
    suspend fun <T> withLocal(block: suspend () -> T): T =
        withContext(localDispatcher) { block() }

    /** Trabalho de rede **esperando** o resultado. Mesma ideia de [withLocal]. */
    suspend fun <T> withNetwork(block: suspend () -> T): T =
        withContext(networkDispatcher) { block() }

    private fun pool(nome: String, threads: Int): ExecutorService =
        Executors.newFixedThreadPool(threads) { r ->
            Thread(r, nome).apply { priority = Thread.NORM_PRIORITY - 1 }
        }
}
