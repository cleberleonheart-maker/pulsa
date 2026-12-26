package com.pulsa.player.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMacroCodecTest {

    @Test
    fun roundTripPreservesNamesAndCommands() {
        val macros = listOf(
            VoiceMacro("foco", listOf("pausa", "modo calmo", "volume 40")),
            VoiceMacro("festival", listOf("modo animado"))
        )
        val raw = VoiceMacroCodec.encode(macros)
        assertEquals(macros, VoiceMacroCodec.decode(raw))
    }

    @Test
    fun decodeIgnoresGarbageAndCapsCounts() {
        assertEquals(emptyList<VoiceMacro>(), VoiceMacroCodec.decode(""))
        assertEquals(emptyList<VoiceMacro>(), VoiceMacroCodec.decode("pw1|16000|0.1"))
        val many = (1..20).map { VoiceMacro("cena$it", listOf("pausa")) }
        val raw = VoiceMacroCodec.encode(many)
        assertEquals(VoiceMacroCodec.MAX_MACROS, VoiceMacroCodec.decode(raw).size)
    }

    @Test
    fun matchRequiresExplicitTriggerAndLongestNameWins() {
        val macros = listOf(
            VoiceMacro("foco", listOf("pausa")),
            VoiceMacro("foco total", listOf("modo animado"))
        )
        assertEquals("foco total", VoiceMacroCodec.match("modo foco total agora", macros)?.name)
        assertEquals("foco", VoiceMacroCodec.match("ativa o foco", macros)?.name)
        assertNull(VoiceMacroCodec.match("foco", macros))
        assertNull(VoiceMacroCodec.match("toca foco", macros))
        assertNull(VoiceMacroCodec.match("modo ", macros))
    }

    @Test
    fun addRemoveAndSanitizeKeepCodecStable() {
        var raw = VoiceMacroCodec.encode(VoiceMacroCodec.add("", "  Foco|Total ", "pausa\nmodo calmo\n"))
        assertEquals(1, VoiceMacroCodec.decode(raw).size)
        assertEquals("foco total", VoiceMacroCodec.decode(raw)[0].name)
        val afterAdd = VoiceMacroCodec.add(raw, "foco total", "toca qualquer")
        assertEquals(listOf("toca qualquer"), afterAdd[0].commands)
        val afterRemove = VoiceMacroCodec.remove(VoiceMacroCodec.encode(afterAdd), "FOCO TOTAL")
        assertEquals("", VoiceMacroCodec.encode(afterRemove))
    }

    @Test
    fun shortNamesAreRejected() {
        val raw = VoiceMacroCodec.add("", "ok", "pausa")
        assertEquals("", VoiceMacroCodec.encode(raw))
        assertTrue(VoiceMacroCodec.decode("vm1|ok|pausa").isEmpty())
    }
}
