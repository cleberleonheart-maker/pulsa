package com.pulsa.player.dj

import com.pulsa.player.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DjMixAntiRepeatTest {

    private fun song(id: Long, artist: String = "Artista$id") = Song(
        id = id, title = "Faixa $id", artist = artist, album = "", albumId = 0,
        durationMs = 200_000L, path = "/m/$id.mp3", year = 0
    )

    @Test
    fun recentFilterOnlyKeepsSongsInsideGap() {
        val now = 1_000_000_000L
        val played = mapOf(1L to now - 60_000L, 2L to now - DjMixAntiRepeat.GAP_MS - 1L)
        assertEquals(mapOf(1L to now - 60_000L), DjMixAntiRepeat.recent(played, now))
    }

    @Test
    fun buildSkipsRecentlyPlayedSongAndSpreadsArtists() {
        val songs = (1..12).map { song(it.toLong(), if (it == 1 || it == 2) "Mesmo" else "Artista$it") }
        val now = 1_000_000_000L
        val set = DjEngine.build(
            songs, emptySet(), DjEngine.Source.ALL, DjEngine.Intensity.BALANCED,
            maxSize = 12,
            lastPlayed = mapOf(1L to now - 120_000L),
            minGapMs = DjMixAntiRepeat.GAP_MS,
            nowMs = now
        )
        assertEquals(11, set.size)
        assertFalse(set.any { it.id == 1L })
        assertTrue(set.any { it.id == 2L })
    }

    @Test
    fun smallLibraryStillProducesMix() {
        val songs = (1..4).map { song(it.toLong()) }
        val now = 1_000_000_000L
        val set = DjEngine.build(
            songs, emptySet(), DjEngine.Source.ALL, DjEngine.Intensity.BALANCED,
            lastPlayed = songs.associate { it.id to now - 1000L },
            minGapMs = DjMixAntiRepeat.GAP_MS,
            nowMs = now
        )
        assertEquals(4, set.size)
    }
}
