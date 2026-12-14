package com.pulsa.player.core

import com.pulsa.player.LoginTaskRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * O `Pool` é a concorrência do app inteiro: uma falha aqui aparece como biblioteca
 * vazia ou tela travada, e a falha costuma ser silenciosa. Estes testes travam as
 * três garantias que o resto do app assume.
 */
class PoolTest {

    @Test
    fun `post roda na fila local, fora da thread que chamou`() {
        val latch = CountDownLatch(1)
        var nome = ""
        Pool.post {
            nome = Thread.currentThread().name
            latch.countDown()
        }
        assertTrue("post nao rodou", latch.await(5, TimeUnit.SECONDS))
        assertTrue("fila local errada: $nome", nome.startsWith("pulsa-local"))
    }

    @Test
    fun `postNetwork roda na fila de rede`() {
        val latch = CountDownLatch(1)
        var nome = ""
        Pool.postNetwork {
            nome = Thread.currentThread().name
            latch.countDown()
        }
        assertTrue("postNetwork nao rodou", latch.await(5, TimeUnit.SECONDS))
        assertTrue("fila de rede errada: $nome", nome.startsWith("pulsa-net"))
    }

    @Test
    fun `excecao em um trabalho nao derruba os outros`() {
        val antigo = Thread.getDefaultUncaughtExceptionHandler()
        val caiu = CountDownLatch(1)
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> caiu.countDown() }
        try {
            Pool.post { throw IllegalStateException("falha de teste") }
            val passou = CountDownLatch(1)
            Pool.post { passou.countDown() }
            assertTrue("o trabalho seguinte nunca rodou", passou.await(5, TimeUnit.SECONDS))
            assertTrue("a excecao nao foireportada", caiu.await(5, TimeUnit.SECONDS))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(antigo)
        }
    }

    @Test
    fun `withLocal e withNetwork devolvem o resultado`() = runBlocking {
        val local = Pool.withLocal { "local" }
        val rede = Pool.withNetwork { "rede" }
        assertEquals("local", local)
        assertEquals("rede", rede)
    }

    @Test
    fun `withLocal roda na fila local`() = runBlocking {
        val nome = Pool.withLocal { Thread.currentThread().name }
        assertTrue("fila local errada: $nome", nome.startsWith("pulsa-local"))
    }

    @Test
    fun `runner de login recria o executor depois de parar`() {
        val runner = LoginTaskRunner()
        val latch = CountDownLatch(1)
        try {
            runner.start()
            runner.stop()
            runner.start()

            assertTrue(runner.submit { latch.countDown() })
            assertTrue(latch.await(5, TimeUnit.SECONDS))
        } finally {
            runner.stop()
        }
    }

    @Test
    fun `runner de login recusa tarefa depois de parar`() {
        val runner = LoginTaskRunner()
        runner.start()
        runner.stop()

        assertFalse(runner.submit { })
    }

    @Test
    fun `runner de login converte rejeicao em falha controlada`() {
        var executor: ExecutorService? = null
        val runner = LoginTaskRunner {
            Executors.newSingleThreadExecutor().also {
                it.shutdown()
                executor = it
            }
        }
        runner.start()
        executor?.shutdownNow()

        assertFalse(runner.submit { })
        runner.stop()
    }
}
