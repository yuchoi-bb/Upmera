package com.upmera.camera.face

import org.junit.Assert.assertEquals
import org.junit.Test

class PoseGuideTest {
    private fun judge(pitch: Float, yaw: Float = 0f, roll: Float = 0f, target: Float = 0f, wasGood: Boolean = false) =
        PoseGuide.judge(HeadPose(pitch, yaw, roll), target, wasGood)

    @Test
    fun chinTooHighOrTooLow() {
        assertEquals(PoseAdvice.GOOD, judge(0f))
        assertEquals(PoseAdvice.CHIN_DOWN, judge(15f))
        assertEquals(PoseAdvice.CHIN_UP, judge(-15f))
    }

    @Test
    fun turnedOrTilted() {
        assertEquals(PoseAdvice.FACE_FORWARD, judge(0f, yaw = -30f))
        assertEquals(PoseAdvice.STRAIGHTEN, judge(0f, roll = 20f))
    }

    @Test
    fun ownTargetMovesTheGoodRange() {
        assertEquals(PoseAdvice.GOOD, judge(-15f, target = -12f))
        assertEquals(PoseAdvice.CHIN_DOWN, judge(0f, target = -12f))
    }

    @Test
    fun goodIsHeldALittleBeyondTheLimit() {
        assertEquals(PoseAdvice.CHIN_DOWN, judge(10f))
        assertEquals(PoseAdvice.GOOD, judge(10f, wasGood = true))
        assertEquals(PoseAdvice.CHIN_DOWN, judge(12f, wasGood = true))
    }

    @Test
    fun groupPhotos() {
        assertEquals(false, PoseGuide.isGroup(emptyList()))
        assertEquals(false, PoseGuide.isGroup(listOf(200)))
        assertEquals(true, PoseGuide.isGroup(listOf(200, 180)))
        assertEquals(true, PoseGuide.isGroup(listOf(80, 200))) // someone in the back row
        assertEquals(false, PoseGuide.isGroup(listOf(200, 40))) // a passer-by far away
    }
}
