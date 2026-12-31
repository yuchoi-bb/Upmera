package com.upmera.camera.video

import com.upmera.camera.face.FaceMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceVideoMathTest {
    @Test
    fun eyesAreLevelishAndCentered() {
        val t = FaceVideoMath.TARGET
        assertEquals(FaceVideoMath.WIDTH / 2f, (t[0] + t[2]) / 2, 0.01f)
        assertEquals(FaceVideoMath.WIDTH * 0.21f, t[2] - t[0], 0.01f)
        assertTrue(t[5] > t[1] && t[5] < FaceVideoMath.HEIGHT)
        // Any face, however big or turned, lands on the same points.
        val face = floatArrayOf(300f, 420f, 420f, 380f, 340f, 560f, 440f, 527f)
        val m = FaceMath.similarity(face, t)
        val x = m[0] * 360 + m[1] * 400 + m[2]
        assertEquals(FaceVideoMath.WIDTH / 2f, x, 25f)
    }

    @Test
    fun timing() {
        assertEquals(15 to 6, FaceVideoMath.frames(2f))
        assertEquals(30 to 10, FaceVideoMath.frames(1f))
        assertEquals(3 to 1, FaceVideoMath.frames(10f))
    }

    @Test
    fun videoColors() {
        val black = 0xFF000000.toInt(); val white = -1; val red = 0xFFFF0000.toInt()
        assertEquals(16, FaceVideoMath.luma(black)); assertEquals(235, FaceVideoMath.luma(white))
        assertEquals(128, FaceVideoMath.cb(white)); assertEquals(128, FaceVideoMath.cr(white))
        assertEquals(240, FaceVideoMath.cr(red))
    }

    @Test
    fun oneFacePerDay() = assertEquals(listOf("a1", "b1"), FaceVideoMath.onePerDay(listOf("a1", "a2", "b1")) { it[0] })
}
