package com.pulsa.player.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureRulesTest {

    @Test
    fun `fling horizontal ignora diagonal e exige distancia e velocidade`() {
        assertTrue(GestureRules.isHorizontalFling(-180f, 12f, -900f, 120f, 400f))
        assertFalse(GestureRules.isHorizontalFling(-180f, 200f, -900f, 120f, 400f))
        assertFalse(GestureRules.isHorizontalFling(-90f, 12f, -900f, 120f, 400f))
        assertFalse(GestureRules.isHorizontalFling(-180f, 12f, -200f, 120f, 400f))
    }

    @Test
    fun `fling para cima da capa`() {
        assertTrue(GestureRules.isUpwardFling(10f, -180f, -900f, 120f, 400f))
        assertFalse(GestureRules.isUpwardFling(-180f, -180f, -900f, 120f, 400f))
        assertFalse(GestureRules.isUpwardFling(10f, 180f, 900f, 120f, 400f))
    }

    @Test
    fun `swipe de secao exige rapidez e direcao horizontal`() {
        assertEquals(1, GestureRules.sectionDirection(-200f, 10f, 120L, 100f))
        assertEquals(-1, GestureRules.sectionDirection(200f, 10f, 120L, 100f))
        assertEquals(0, GestureRules.sectionDirection(-200f, 10f, 1_200L, 100f))
        assertEquals(0, GestureRules.sectionDirection(-200f, 190f, 120L, 100f))
        assertEquals(0, GestureRules.sectionDirection(-60f, 10f, 120L, 100f))
    }

    @Test
    fun `passo de seek e o mesmo do relogio e do dpad`() {
        assertEquals(15_000L, GestureRules.SEEK_STEP_MS)
    }
}
