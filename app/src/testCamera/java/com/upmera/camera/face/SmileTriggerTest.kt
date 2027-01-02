package com.upmera.camera.face

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmileTriggerTest {
    private val trigger = SmileTrigger()
    private var now = 10_000L
    private val smile = WatchedFace(100, 0.95f, 0.9f)
    private val plain = WatchedFace(100, 0.05f, 0.9f)
    private fun see(vararg f: WatchedFace, times: Int = 1): SmileStatus {
        lateinit var s: SmileStatus
        repeat(times) { now += 200; s = trigger.see(f.toList(), now) }
        return s
    }

    @Test
    fun aSteadySmileTakesOnePhoto() {
        assertFalse(see(plain, times = 5).fire)
        assertFalse("a flicker is not enough", see(smile).fire)
        assertTrue(see(smile).fire)
        repeat(50) { assertFalse("still the same smile", see(smile).fire) }
        assertTrue(see(smile).waiting)
        see(plain, times = 3)
        assertFalse(see(smile).fire)
        assertTrue("a new smile", see(smile).fire)
    }

    @Test
    fun everybodyHasToSmileWithOpenEyes() {
        assertEquals(1, see(smile, plain, times = 5).ready)
        assertFalse(see(smile, plain).fire)
        assertFalse("eyes closed", see(smile, WatchedFace(90, 0.9f, 0.1f), times = 5).fire)
        assertFalse("turned away", see(smile, WatchedFace(90, null, null), times = 5).fire)
        see(smile, smile)
        assertTrue(see(smile, smile).fire)
    }

    @Test
    fun somebodyMissedForAMomentStillCounts() {
        see(smile, plain, times = 3)
        assertFalse(see(smile, times = 3).fire)
        assertEquals(2, see(smile).people)
        // Really gone after a while.
        assertTrue((1..10).any { see(smile).fire })
    }

    @Test
    fun peopleFarAwayDontMatter() {
        see(smile, WatchedFace(30, 0f, 1f))
        assertTrue(see(smile, WatchedFace(30, 0f, 1f)).fire)
    }

    @Test
    fun nobodyNeverFiresAndLeavingAllowsTheNext() {
        assertFalse(see(times = 20).fire)
        see(smile); assertTrue(see(smile).fire)
        see(times = 12)
        see(smile)
        assertTrue("someone new", (1..3).any { see(smile).fire })
    }
}
