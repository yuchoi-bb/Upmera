package com.upmera.camera.edit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlurMathTest {
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()

    @Test
    fun subjectColorDoesNotLeakIntoTheBackground() {
        val w = 40; val h = 30
        val subject = { i: Int -> i % w in 15..24 && i / w in 10..19 }
        val out = BlurMath.background(IntArray(w * h) { if (subject(it)) red else green }, FloatArray(w * h) { if (subject(it)) 1f else 0f }, w, h, 4)
        val next = out[14 * w + 14] // right beside the subject
        assertTrue(Integer.toHexString(next), (next shr 16 and 255) < 8 && (next shr 8 and 255) > 245)
    }

    @Test
    fun blurSmoothsAndKeepsTheAverage() {
        val w = 32; val h = 32
        val v = FloatArray(w * h) { if ((it % w + it / w) % 2 == 0) 0f else 100f }
        BlurMath.smooth(v, w, h, 3)
        assertEquals(50f, v[16 * w + 16], 3f)
        val same = FloatArray(9) { it.toFloat() }
        assertArrayEquals(same.copyOf(), BlurMath.smooth(same, 3, 3, 0), 0f)
    }

    @Test
    fun maskIsMadeClear() {
        val m = BlurMath.firm(floatArrayOf(0f, 0.2f, 0.5f, 0.8f, 1f))
        assertEquals(0f, m[1], 0f); assertEquals(1f, m[3], 0f); assertTrue(m[2] in 0.2f..0.8f)
    }
}
