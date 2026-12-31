package com.upmera.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlareDetectorTest {

    private val w = 90
    private val h = 120

    private fun frame(color: Int) = IntArray(w * h) { color }

    private fun IntArray.fill(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) = apply {
        for (y in y0 until y1) for (x in x0 until x1) this[y * w + x] = color
    }

    @Test
    fun whitePaperIsNotGlare() {
        // Bright white paper exposed normally (~235) is not clipped.
        assertFalse(GlareDetector.analyze(frame(0xFFEBEBEB.toInt()), w, h).found)
    }

    @Test
    fun clippedSpotIsGlare() {
        val pixels = frame(0xFFE6E6E6.toInt()).fill(20, 10, 40, 30, 0xFFFFFFFF.toInt())
        val result = GlareDetector.analyze(pixels, w, h)
        assertTrue(result.found)
        // Cells are 10x10: the spot covers columns 2-3, rows 1-2.
        assertEquals(setOf(2 to 1, 3 to 1, 2 to 2, 3 to 2), result.cells.toSet())
    }

    @Test
    fun brightColouredAreaIsNotGlare() {
        // Saturated yellow: red and green clipped, blue not.
        val pixels = frame(0xFF808080.toInt()).fill(0, 0, 45, 60, 0xFFFFFF20.toInt())
        assertFalse(GlareDetector.analyze(pixels, w, h).found)
    }

    @Test
    fun wholeFrameOverexposedIsNotReportedAsGlare() {
        assertFalse(GlareDetector.analyze(frame(0xFFFFFFFF.toInt()), w, h).found)
    }
}
