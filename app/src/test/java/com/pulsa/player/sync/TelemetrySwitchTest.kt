package com.pulsa.player.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A regra do interruptor de diagnóstico (5.12.59).
 *
 * O que está em jogo é a coleta de dados: com o interruptor desligado, **nenhum** evento
 * de diagnóstico pode sair do aparelho. Antes do interruptor, a telemetria era obrigatória
 * — e é isso que a ficha de dados do Play tem de declarar. A regra ficou numa função pura
 * para poder ser testada: privacidade sem teste é intenção.
 */
class TelemetrySwitchTest {

    @Test
    fun desligadoNaoEnvia() {
        assertFalse(Telemetry.shouldSend(telemetryEnabled = false, banned = false))
    }

    @Test
    fun ligadoEnvia() {
        assertTrue(Telemetry.shouldSend(telemetryEnabled = true, banned = false))
    }

    @Test
    fun bloqueadoNaoEnviaNemLigado() {
        assertFalse(Telemetry.shouldSend(telemetryEnabled = true, banned = true))
    }

    @Test
    fun desligadoEBloqueadoNaoEnvia() {
        assertFalse(Telemetry.shouldSend(telemetryEnabled = false, banned = true))
    }
}
