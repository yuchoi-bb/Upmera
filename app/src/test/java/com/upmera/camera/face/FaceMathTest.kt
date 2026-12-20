package com.upmera.camera.face

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class FaceMathTest {

    private fun apply(m: FloatArray, x: Float, y: Float) =
        floatArrayOf(m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5])

    @Test
    fun recoversAKnownTransform() {
        // Take the template, rotate by 20°, scale by 3 and move it: the fitted transform
        // must map those points straight back onto the template.
        val t = FaceMath.TEMPLATE
        val ang = Math.toRadians(20.0); val s = 3.0
        val src = FloatArray(t.size)
        for (i in 0 until t.size / 2) {
            val x = t[2 * i]; val y = t[2 * i + 1]
            src[2 * i] = (s * (cos(ang) * x - sin(ang) * y) + 400).toFloat()
            src[2 * i + 1] = (s * (sin(ang) * x + cos(ang) * y) + 250).toFloat()
        }
        val m = FaceMath.similarity(src, t)
        for (i in 0 until t.size / 2) {
            val p = apply(m, src[2 * i], src[2 * i + 1])
            assertEquals(t[2 * i], p[0], 1e-3f)
            assertEquals(t[2 * i + 1], p[1], 1e-3f)
        }
    }

    @Test
    fun bestScorePicksTheClosestEnrolledFace() {
        val a = FaceMath.normalize(floatArrayOf(1f, 0f, 0f))
        val b = FaceMath.normalize(floatArrayOf(0f, 1f, 0f))
        val probe = FaceMath.normalize(floatArrayOf(0.1f, 1f, 0f))
        val best = FaceMath.bestScore(probe, listOf(a, b))!!
        assertTrue(best > 0.99f)
        assertEquals(null, FaceMath.bestScore(probe, emptyList()))
    }

    @Test
    fun verdicts() {
        assertEquals(FaceVerdict.NoFace, FaceVerdict.decide(null, null, 0.25f, 0.4f))
        assertTrue(FaceVerdict.decide(0.1f, 0.9f, 0.25f, 0.4f) is FaceVerdict.TooSmall)
        assertTrue(FaceVerdict.decide(0.3f, 0.39f, 0.25f, 0.4f) is FaceVerdict.NotMe)
        assertTrue(FaceVerdict.decide(0.3f, 0.4f, 0.25f, 0.4f) is FaceVerdict.Me)
        // A matching face with someone else next to it is not a solo photo.
        assertEquals(FaceVerdict.NotSolo(1), FaceVerdict.decide(0.3f, 0.9f, 0.25f, 0.4f, others = 1))
    }
}
