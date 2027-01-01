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
        val m = ColorMath.of(Adjust(contrast = 0.08f, saturation = -1f))
        for (c in 0..2) { assertEquals(m[c], m[5 + c], 1e-5f); assertEquals(m[c], m[10 + c], 1e-5f) }
    }

    private fun toned(w: Int, h: Int, v: (Int, Int) -> Int): Pair<IntArray, IntArray> {
        val before = IntArray(w * h) { gray(v(it % w, it / w)) }
        val after = before.copyOf().also { ToneCurve(before, w, h, 0.7f).apply(it, h, 0, w, h) }
        return before to after
    }

    private fun meanOf(p: IntArray) = p.map { it and 255 }.average()

    @Test
    fun autoCorrectionShowsOnABalancedPhoto() {
        // Full range already: the earlier version left such photos as they were.
        val (before, after) = toned(120, 90) { x, y -> (x * 255 / 119 + (if (y / 6 % 2 == 0) 20 else -20)).coerceIn(0, 255) }
        assertTrue(before.indices.map { abs((before[it] and 255) - (after[it] and 255)) }.average() > 5)
        assertTrue("grays stay gray", after.all { (it and 255) == (it shr 8 and 255) && (it and 255) == (it shr 16 and 255) })
        assertTrue(abs(meanOf(before) - meanOf(after)) < 25)
    }

    @Test
    fun autoCorrectionBrightensADarkPhotoAndDoesNotBurnABrightOne() {
        val (dark, better) = toned(100, 80) { x, y -> 15 + (x + y) % 70 }
        assertTrue(meanOf(better) > meanOf(dark) + 12)
        val (_, bright) = toned(100, 80) { x, y -> 180 + (x + y) % 60 }
        assertTrue(bright.count { it and 255 >= 254 } < bright.size / 5)
    }

    @Test
    fun correctingInStripsGivesTheSamePicture() {
        val w = 60; val h = 50
        val p = IntArray(w * h) { gray((it * 7 + it / w * 3) % 230) }
        val curve = ToneCurve(p, w, h, 0.7f)
        val whole = p.copyOf().also { curve.apply(it, h, 0, w, h) }
        val part = p.copyOfRange(w * 20, w * 35).also { curve.apply(it, 15, 20, w, h) }
        assertArrayEquals(whole.copyOfRange(w * 20, w * 35), part)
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
