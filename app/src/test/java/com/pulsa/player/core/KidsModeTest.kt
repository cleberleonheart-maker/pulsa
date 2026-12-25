package com.pulsa.player.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KidsModeTest {

    @Test
    fun hashNovoEPbkdf2ComSaltAleatorio() {
        val hash = KidsMode.hash("1234", 1_000)

        assertTrue(hash.startsWith("pbkdf2-sha256$"))
        // O mesmo PIN gera hashes diferentes: o salt é aleatório por criação.
        assertFalse(hash == KidsMode.hash("1234", 1_000))
    }

    @Test
    fun verifyAceitaPbkdf2CorretoERujeitaErrado() {
        val encoded = KidsMode.hash("4321", 1_000)

        assertTrue(KidsMode.verify("4321", encoded) == true)
        assertFalse(KidsMode.verify("0000", encoded) == true)
    }

    @Test
    fun verifyLegadoQueCasaDevolveNullParaGatilhoDeUpgrade() {
        val legado = KidsMode.legacyHash("7788")

        assertNull(KidsMode.verify("7788", legado))
        assertFalse(KidsMode.verify("1111", legado) == true)
    }

    @Test
    fun verifyVazioNaoCasa() {
        assertFalse(KidsMode.verify("1234", "") == true)
        assertFalse(KidsMode.verify("1234", "   ") == true)
    }

    @Test
    fun hashRealComAsIteracoesDeProducaoRoundTrip() {
        // Único teste que gasta os 600k de verdade: prova que a constante de produção é
        // válida e que a corrente completa (hash → verify) funciona ponta a ponta.
        val hash = KidsMode.hash("9876")

        assertTrue(KidsMode.verify("9876", hash) == true)
    }
}