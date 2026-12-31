package com.upmera.camera.edit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PhotoMathTest {

    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun enhancerPlan() {
        assertEquals(Triple(600, 800, 4), EnhanceMath.plan(600, 800))
        assertEquals(Triple(1500, 2000, 2), EnhanceMath.plan(1500, 2000))
        assertEquals(Triple(1536, 2048, 2), EnhanceMath.plan(3072, 4096)) // keeps its size
    }

    @Test
    fun enhancerTintIsRemovedAndDetailKept() {
        val t = EnhanceMath.TILE; val big = t * EnhanceMath.UP
        val input = FloatArray(t * t * 3) { 0.5f }
        // The network darkened everything by 0.1 and added fine 2×2 detail of ±0.2.
        val output = FloatArray(big * big * 3) { i -> val p = i / 3; 0.4f + if ((p % big / 2 + p / big / 2) % 2 == 0) 0.2f else -0.2f }
        for (scale in listOf(2, 4)) {
            val side = EnhanceMath.STEP * scale
            val out = EnhanceMath.compose(input, output, IntArray(side * side) { gray(128) }, scale, 0f)
            val mean = out.map { it and 255 }.average()
            assertEquals(127.5, mean, 1.0)
            assertTrue(out.maxOf { it and 255 } > 170 && out.minOf { it and 255 } < 85)
        }
        val side = EnhanceMath.STEP * 2
        val onlyOriginal = EnhanceMath.compose(input, output, IntArray(side * side) { gray(77) }, 2, 1f)
        assertTrue(onlyOriginal.all { it == gray(77) })
    }

    @Test
    fun sharpenBoostsEdgesAndLeavesNoiseAndFlatAreas() {
        val w = 40; val h = 20
        val flat = IntArray(w * h) { gray(100 + it % 2) }
        assertArrayEquals(flat, SharpenMath.sharpen(flat, w, h, 0, h, 1, 2f))
        val edge = IntArray(w * h) { gray(if (it % w < 20) 80 else 160) }
        val out = SharpenMath.sharpen(edge, w, h, 0, h, 1, 1f)
        assertTrue(out[5 * w + 19] and 255 < 80 && out[5 * w + 20] and 255 > 160)
        assertEquals(gray(80), out[5 * w + 5])
        // In strips the result is the same.
        val r = 2
        val whole = SharpenMath.sharpen(edge, w, h, 0, h, r, 1f)
        val part = SharpenMath.sharpen(edge.copyOfRange(w * (8 - r), w * (14 + r)), w, 6 + 2 * r, r, r + 6, r, 1f)
        assertArrayEquals(whole.copyOfRange(w * 8, w * 14), part)
    }

    @Test
    fun neutralAdjustChangesNothingAndMonoIsGray() {
        assertArrayEquals(ColorMath.IDENTITY, ColorMath.of(Adjust()), 1e-5f)
        val m = PhotoFilter.MONO.matrix
        for (c in 0..2) { assertEquals(m[c], m[5 + c], 1e-5f); assertEquals(m[c], m[10 + c], 1e-5f) }
    }

    @Test
    fun autoBrightensADarkDullPhoto() {
        val a = ColorMath.auto(IntArray(1000) { gray(20 + it % 120) })
        assertTrue("$a", a.brightness > 0.1f && a.contrast > 0.1f)
        val fine = ColorMath.auto(IntArray(2560) { gray(it % 256) })
        assertTrue("$fine", abs(fine.brightness) < 0.05f && fine.contrast < 0.05f)
    }

    @Test
    fun cropStaysInsideAndKeepsTheShape() {
        val w = 400f; val h = 300f
        var r = CropMath.centered(w, h, 1f)
        assertEquals(CropRect(50f, 0f, 350f, 300f), r)
        r = CropMath.dragCorner(r, isLeft = true, isTop = true, x = 150f, y = 40f, w = w, h = h, ratio = 1f, minSide = 40f)
        assertEquals(r.width, r.height, 0.01f)
        assertEquals(350f, r.right, 0f); assertEquals(300f, r.bottom, 0f)
        r = CropMath.dragCorner(r, false, false, 9999f, 9999f, w, h, 1f, 40f)
        assertTrue(r.right <= w && r.bottom <= h)
        assertEquals(r.width, r.height, 0.01f)
        r = CropMath.dragCorner(CropMath.centered(w, h, null), true, false, 390f, 5f, w, h, null, 40f)
        assertEquals(40f, r.width, 0.01f); assertEquals(40f, r.height, 0.01f)
        val m = CropMath.move(r, -9999f, 9999f, w, h)
        assertEquals(0f, m.left, 0f); assertEquals(h, m.bottom, 0f)
    }

    @Test
    fun straighteningCoversTheFrame() {
        assertEquals(1f, CropMath.coverScale(400f, 300f, 0f), 1e-6f)
        assertTrue(CropMath.coverScale(400f, 300f, 10f) > 1.1f)
        assertEquals(CropMath.coverScale(400f, 300f, 10f), CropMath.coverScale(400f, 300f, -10f), 0f)
    }
}
