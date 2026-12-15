package com.pulsa.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamHistoryTest {

    private class MemoryStore : StreamHistory.Store {
        var value: String? = null

        override fun read(): String? = value

        override fun write(value: String?) {
            this.value = value
        }
    }

    @Test
    fun clear_apaga_o_historico_persistido() {
        val store = MemoryStore()
        StreamHistory.record(
            store,
            StreamHistory.Entry(title = "Vídeo", url = "https://example.org/video.mp4"),
            100L
        )

        assertTrue(StreamHistory.list(store).isNotEmpty())
        StreamHistory.clear(store)

        assertNull(store.value)
        assertTrue(StreamHistory.list(store).isEmpty())
    }

    @Test
    fun record_respeita_o_limite_de_entradas() {
        val store = MemoryStore()
        repeat(35) { index ->
            StreamHistory.record(
                store,
                StreamHistory.Entry(title = "Vídeo $index", url = "https://example.org/$index.mp4"),
                index.toLong()
            )
        }

        val entries = StreamHistory.list(store)

        assertEquals(30, entries.size)
        assertEquals("Vídeo 34", entries.first().title)
    }
}
