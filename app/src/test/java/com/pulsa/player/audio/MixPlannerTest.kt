package com.pulsa.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixPlannerTest {

    @Test
    fun sameBpmKeepsWholeBeatsAndRespectsBeatDelay() {
        val plan = MixPlanner.plan(120f, 120f, baseFadeMs = 4000L, restMs = 9000L, beatDelayMs = 300L)
        assertTrue(plan.aligned)
        assertEquals(300L, plan.delayMs)
        assertEquals(4000L, plan.fadeMs)
    }

    @Test
    fun differentBpmsFindsNearestSharedBeatLength() {
        val plan = MixPlanner.plan(120f, 100f, baseFadeMs = 4000L, restMs = 10000L)
        assertTrue(plan.aligned)
        assertEquals(0L, plan.delayMs)
        assertEquals(3000L, plan.fadeMs)
    }

    @Test
    fun missingBpmFallsBackToBaseFade() {
        val plan = MixPlanner.plan(0f, 128f, baseFadeMs = 3500L, restMs = 9000L)
        assertFalse(plan.aligned)
        assertEquals(3500L, plan.fadeMs)
        assertFalse(MixPlanner.plan(240f, 120f, 3000L, 9000L).aligned)
    }

    @Test
    fun shortRemainingTimeNeverExceedsTrack() {
        val plan = MixPlanner.plan(128f, 128f, baseFadeMs = 6000L, restMs = 700L)
        assertEquals(700L, plan.fadeMs)
        assertEquals(0L, plan.delayMs)
        assertFalse(plan.aligned)
    }
}
