package com.pulsa.player.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DjLearnTest {

    @Test
    fun databaseVersion_includesSongBpmMigration() {
        assertEquals(5, DjLearn.DATABASE_VERSION)
    }

    @Test
    fun skipProne_needs_at_least_three_skips() {
        assertFalse(DjLearn.skipProne(skips = 2, plays = 0))
        assertTrue(DjLearn.skipProne(skips = 3, plays = 0))
    }

    @Test
    fun skipProne_requires_skips_to_keep_up_with_plays() {
        assertTrue(DjLearn.skipProne(skips = 3, plays = 3))
        assertTrue(DjLearn.skipProne(skips = 5, plays = 2))
        assertFalse(DjLearn.skipProne(skips = 3, plays = 4))
    }

    @Test
    fun momentWeight_same_day_and_hour_wins() {
        // Mesmo dia e mesma hora: 1 (dia) + 2 (hora) = 3.
        assertEquals(3, DjLearn.momentWeight(playDow = 3, playHour = 22, nowDow = 3, nowHour = 22))
        // Mesmo dia, hora vizinha: 1 + 1.
        assertEquals(2, DjLearn.momentWeight(playDow = 3, playHour = 21, nowDow = 3, nowHour = 22))
        // Dia diferente, mesma hora: só a hora conta.
        assertEquals(2, DjLearn.momentWeight(playDow = 5, playHour = 8, nowDow = 3, nowHour = 8))
        // Vizinhança com volta do relógio (23h ↔ 0h).
        assertEquals(1, DjLearn.momentWeight(playDow = 5, playHour = 0, nowDow = 3, nowHour = 23))
        // Nada em comum.
        assertEquals(0, DjLearn.momentWeight(playDow = 5, playHour = 9, nowDow = 3, nowHour = 22))
    }

    @Test
    fun sortedRewindMonths_crosses_year_in_chronological_order() {
        val months = listOf(
            "01/2026" to 7,
            "12/2025" to 9,
            "11/2025" to 4,
            "02/2026" to 3
        )
        assertEquals(
            listOf("11/2025" to 4, "12/2025" to 9, "01/2026" to 7, "02/2026" to 3),
            DjLearn.sortedRewindMonths(months)
        )
    }

    @Test
    fun sortedRewindMonths_keeps_only_last_twelve() {
        val months = (1..14).map {
            if (it <= 12) "%02d/2025".format(it) to it
            else "%02d/2026".format(it - 12) to it
        }
        val result = DjLearn.sortedRewindMonths(months)
        assertEquals(12, result.size)
        assertEquals("03/2025", result.first().first)
        assertEquals("02/2026", result.last().first)
    }

    @Test
    fun rewindQueue_ignores_missing_songs_and_keeps_rank() {
        val top = listOf(10L to 5, 20L to 4, 30L to 3)
        assertEquals(listOf(10L to 5, 30L to 3), DjLearn.rewindQueue(top, setOf(10L, 30L, 40L)))
    }

    @Test
    fun rewindQueueIndex_points_to_clicked_song_after_filtering() {
        val top = listOf(10L to 5, 20L to 4, 30L to 3, 40L to 2)
        val queue = DjLearn.rewindQueue(top, setOf(10L, 30L, 40L))
        assertEquals(0, DjLearn.rewindQueueIndex(top, queue, 0))
        assertEquals(1, DjLearn.rewindQueueIndex(top, queue, 2))
        assertEquals(2, DjLearn.rewindQueueIndex(top, queue, 3))
    }
}
