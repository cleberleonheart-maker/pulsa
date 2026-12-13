package com.pulsa.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountPasswordHashTest {

    @Test
    fun pbkdf2CorrespondeAoVetorConhecido() {
        val result = AccountPasswordHash.derive("password", "salt".toByteArray(), 1, 32)

        assertEquals(
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
            result.joinToString("") { "%02x".format(it) }
        )
    }

    @Test
    fun hashModernoAceitaSenhaCorretaERejeitaSenhaErrada() {
        val salt = ByteArray(16) { it.toByte() }
        val encoded = AccountPasswordHash.create("senha-secreta", salt, 1_000)

        assertTrue(AccountPasswordHash.matches("senha-secreta", encoded) == true)
        assertFalse(AccountPasswordHash.matches("senha-errada", encoded) == true)
    }

    @Test
    fun formatoLegadoNaoEhInterpretadoComoModerno() {
        assertNull(AccountPasswordHash.matches("senha", "a".repeat(64)))
    }

    @Test
    fun formatoModernoCorrompidoFalhaSemCairNoLegado() {
        assertFalse(AccountPasswordHash.matches("senha", "pbkdf2-sha256\$1000\$00\$00") == true)
    }
}
