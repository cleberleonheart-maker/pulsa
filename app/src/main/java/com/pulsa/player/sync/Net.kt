package com.pulsa.player.sync

import android.content.Context
import com.pulsa.player.core.Account
import com.pulsa.player.core.CrashLogger
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap

/**
 * Cabecalhos comuns das chamadas ao servidor.
 *
 * O `X-Pulsa-User` e o rotulo humano escolhido no cadastro (obrigatorio desde a versao
 * que passou a exigir ID). O `X-Pulsa-Account` e o UUID da conta, gerado no cadastro e
 * independente do aparelho -- e a identidade estavel da conta no servidor. O
 * `X-Pulsa-Device` continua sendo o UUID do aparelho (nuvem e controle remoto sao
 * chaveados por ele).
 */
object Net {
    fun user(ctx: Context, conn: HttpURLConnection) {
        val id = Account.userId(ctx)
        if (!id.isNullOrBlank()) conn.setRequestProperty("X-Pulsa-User", id)
        // Visitante nao tem conta: sem hash, o UUID de conta nao existe e nao deve ir.
        if (Account.hasAccount(ctx)) {
            conn.setRequestProperty("X-Pulsa-Account", Account.accountId(ctx))
        }
    }

    /**
     * O servidor recusou o token desta rota?
     *
     * **Por que existe.** As rotas `/session`, `/cmd` e `/cloud` do servidor público
     * respondem `unauthorized` quando o token não bate — e o sintoma era **silencioso**:
     * o comando do controle remoto sumia, o "ouvir juntos" falhava com uma mensagem
     * genérica, e nada no app dizia que a causa era o token. Com a resposta à mão, o app
     * registra o motivo e diz onde resolver.
     */
    fun recusouToken(conn: HttpURLConnection): Boolean {
        val code = runCatching { conn.responseCode }.getOrDefault(0)
        return code == 401 || code == 403
    }

    /**
     * Registra o 401 das rotas protegidas, uma vez por rota.
     *
     * A mensagem diz o que fazer: o token dessas rotas pode ser outro, e ele é colado em
     * **Configurações → Servidor**. Sem esta linha, a pista mais óbvia (token errado)
     * fica enterrada no histórico do app.
     *
     * **Uma vez por hora, por rota.** O tick do controle remoto bate a cada 3 s: sem o
     * limite, um token errado encheu o log de crash de ruído — e o arquivo de log é o
     * lugar onde a pessoa vai procurar a causa.
     */
    fun registraTokenRecusado(ctx: Context, rota: String) {
        val agora = System.currentTimeMillis()
        val anterior = ultimoAviso[rota] ?: 0L
        if (agora - anterior < INTERVALO_AVISO_MS) return
        ultimoAviso[rota] = agora
        CrashLogger.writeLog(
            ctx.applicationContext,
            "SERVIDOR: $rota recusou o token (401) — o servidor protege essa rota com outro " +
                "segredo; cole-o em Configurações → Servidor (token das rotas protegidas)"
        )
    }

    private val ultimoAviso = ConcurrentHashMap<String, Long>()
    private const val INTERVALO_AVISO_MS = 60L * 60L * 1000L

    /**
     * Libera a conexao de forma segura em **qualquer** resposta.
     *
     * O erro classico: chamar so `conn.inputStream.close()` depois de `getInputStream()`
     * funciona para 2xx, mas para 4xx/5xx o proprio `getInputStream()` ja lanca — o stream de
     * resposta nunca e lido, o `errorStream` (e o socket por tras dele) fica aberto e o
     * `catch` engole a excecao. Como o sync bate no servidor a cada 3 s, um endpoint que
     * responda 403/500 de forma continua acumula um descritor por tentativa ate "too many
     * open files". Aqui drenamos o stream certo (response **ou** error) e sempre damos
     * `disconnect()` para devolver o socket ao pool.
     */
    fun close(conn: HttpURLConnection) {
        val stream = runCatching { conn.inputStream }.getOrNull()
            ?: runCatching { conn.errorStream }.getOrNull()
        runCatching { stream?.close() }
        // `bufferedReader`/`close` acima ja consomem; o disconnect garante a devolucao mesmo
        // quando o corpo nao foi lido por completo.
        runCatching { conn.disconnect() }
    }
}
