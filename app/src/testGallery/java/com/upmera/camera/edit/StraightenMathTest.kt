package com.upmera.camera.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StraightenMathTest {
    private val w = 600
    private val h = 800

    /** A tiled wall as a camera tilted by [t] sees it. */
    private fun wall(t: Tilt): FloatArray {
        val toWall = StraightenMath.view(t, w, h)
        return FloatArray(w * h) { i ->
            val (x, y) = StraightenMath.map(toWall, (i % w).toDouble(), (i / w).toDouble())
            val joint = Math.floorMod(x.toInt(), 150) < 5 || Math.floorMod(y.toInt(), 190) < 5
            // Rough stone, so that not every edge is a joint.
            (if (joint) 200f else 110f) + (i * 7919 % 23)
        }
    }

    @Test
    fun findsHowTheCameraWasTilted() {
        for (t in listOf(Tilt(-8f, 0f, 0f), Tilt(10f, 0f, 2f), Tilt(-6f, 5f, -1f))) {
            val found = StraightenMath.find(StraightenMath.lines(wall(t), w, h), w, h)
            assertNotNull("$t", found)
            assertEquals("$t $found", t.pitch, found!!.pitch, 1.2f)
            assertEquals("$t $found", t.yaw, found.yaw, 1.2f)
            assertEquals("$t $found", t.roll, found.roll, 0.6f)
        }
    }

    @Test
    fun aStraightWallIsLeftAlone() {
        val found = StraightenMath.find(StraightenMath.lines(wall(Tilt()), w, h), w, h)!!
        assertTrue("$found", abs(found.pitch) < 0.5f && abs(found.yaw) < 0.5f && abs(found.roll) < 0.3f)
    }

    @Test
    fun withoutLinesItSaysSo() {
        val noise = FloatArray(w * h) { (it * 7919 % 251).toFloat() }
        assertNull(StraightenMath.find(StraightenMath.lines(noise, w, h), w, h))
        assertNull(StraightenMath.find(StraightenMath.lines(FloatArray(w * h) { 90f }, w, h), w, h))
    }

    @Test
    fun noEmptyCornersAndNothingWithoutTilt() {
        for (t in listOf(Tilt(), Tilt(-8f, 3f, 1f), Tilt(25f, -25f, 12f), Tilt(0f, 20f, -5f))) {
            val back = StraightenMath.invert(StraightenMath.framed(t, w, h))
            for ((x, y) in listOf(0 to 0, w to 0, 0 to h, w to h)) {
                val (px, py) = StraightenMath.map(back, x.toDouble(), y.toDouble())
                assertTrue("$t $px $py", px > -1 && px < w + 1 && py > -1 && py < h + 1)
            }
        }
        val (x, y) = StraightenMath.map(StraightenMath.framed(Tilt(), w, h), 120.0, 300.0)
        assertEquals(120.0, x, 1.0); assertEquals(300.0, y, 1.0)
    }
}
