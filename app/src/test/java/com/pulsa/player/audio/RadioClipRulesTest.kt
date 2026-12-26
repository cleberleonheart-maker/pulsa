package com.pulsa.player.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioClipRulesTest {

    @Test
    fun ringKeepsChronologicalOrderAndOverwritesOldest() {
        val ring = RadioClipRules.ClipRing(8)
        ring.write("abcde".toByteArray())
        ring.write("fgh".toByteArray())
        assertArrayEquals("abcdefgh".toByteArray(), ring.snapshot())
        ring.write("ij".toByteArray())
        assertArrayEquals("cdefghij".toByteArray(), ring.snapshot())
        ring.write("1234567890".toByteArray())
        assertArrayEquals("34567890".toByteArray(), ring.snapshot())
        ring.clear()
        assertEquals(0, ring.byteSize)
    }

    @Test
    fun ringHandlesWrappedWrites() {
        val ring = RadioClipRules.ClipRing(6)
        ring.write("abcd".toByteArray())
        ring.write("ef".toByteArray())
        ring.write("ghij".toByteArray())
        assertArrayEquals("efghij".toByteArray(), ring.snapshot())
    }

    @Test
    fun pruneDeletesOldestUntilWithinLimits() {
        val files = (1..(RadioClipRules.MAX_CLIPS + 2)).map {
            RadioClipRules.ClipEntry("c$it.mp3", 100, it.toLong())
        }
        assertEquals(listOf("c1.mp3", "c2.mp3"), RadioClipRules.prune(files))
        assertEquals(
            (1..6).map { "c$it.mp3" },
            RadioClipRules.prune(files.map { it.copy(sizeBytes = RadioClipRules.MAX_TOTAL_BYTES / 6) })
        )
    }

    @Test
    fun fileNameIsSafeAndStable() {
        val name = RadioClipRules.fileName("Rádio Rock/Nação!!", 1_700_000_000_000L, ".AAC")
        assertTrue(name.matches(Regex("[a-z0-9-]+-[0-9]{8}-[0-9]{6}\\.aac")))
        assertTrue(name.startsWith("radio-rock-nacao-"))
        assertEquals("radio-19700101-000000.mp3", RadioClipRules.fileName("!!!", 0L))
    }
}
