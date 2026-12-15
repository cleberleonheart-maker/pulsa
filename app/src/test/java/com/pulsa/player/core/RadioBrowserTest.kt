package com.pulsa.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class RadioBrowserTest {

    @Test
    fun chave_do_cache_e_sha256_sem_a_query_crua() {
        val params = "name=Bamboo+Zen&hidebroken=true"

        val key = RadioBrowser.cacheKey(params)

        assertEquals("da13d7f75c9622efe4f9eb1215fcb4023211a114818293465b76864831f6b960", key)
        assertFalse(key.contains("Bamboo"))
        assertFalse(key.contains("Zen"))
    }

    @Test
    fun cache_expira_apos_48_horas() {
        val now = 1_700_000_000_000L
        val ttl = TimeUnit.HOURS.toMillis(48)

        assertTrue(RadioBrowser.isCacheFresh(now - ttl + 1L, now))
        assertFalse(RadioBrowser.isCacheFresh(now - ttl, now))
        assertFalse(RadioBrowser.isCacheFresh(now - ttl - 1L, now))
    }

    @Test
    fun timestamp_do_futuro_nao_e_considerado_valido() {
        val now = 1_700_000_000_000L

        assertFalse(RadioBrowser.isCacheFresh(now + 1L, now))
    }
}
