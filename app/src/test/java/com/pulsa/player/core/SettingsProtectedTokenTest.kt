package com.pulsa.player.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A regra do token das rotas protegidas (`/session` e `/cmd`): o token próprio manda; em
 * branco (ou só espaços), vale o token normal do servidor.
 *
 * **Por que existe.** Medido no servidor público em 09/12/2026: `/version` e `/state`
 * aceitam o token normal do app, mas `/cmd`, `/session` e `/cloud` respondem
 * `unauthorized` — o servidor guarda essas rotas atrás de outro segredo. Sem um campo
 * para esse segredo, o controle remoto e o "ouvir juntos" não funcionam contra o
 * servidor público, e a falha era silenciosa.
 *
 * "Campo vazio = token normal" é o que mantém o comportamento antigo para quem roda o
 * servidor em casa, sem segredo extra.
 */
class SettingsProtectedTokenTest {

    @Test
    fun tokenProprioManda() {
        assertEquals(
            "segredo-do-servidor",
            Settings.resolveProtectedToken("segredo-do-servidor", "pulsa-local-2026")
        )
    }

    @Test
    fun vazioUsaTokenNormal() {
        assertEquals(
            "pulsa-local-2026",
            Settings.resolveProtectedToken("", "pulsa-local-2026")
        )
    }

    @Test
    fun apenasEspacosUsaTokenNormal() {
        assertEquals(
            "pulsa-local-2026",
            Settings.resolveProtectedToken("   ", "pulsa-local-2026")
        )
    }

    @Test
    fun tokenProprioComEspacosNasExtremidades() {
        assertEquals(
            "segredo",
            Settings.resolveProtectedToken("  segredo  ", "pulsa-local-2026")
        )
    }
}
