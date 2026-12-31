package com.upmera.camera.gallery

import com.upmera.camera.gallery.SimilarMath.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarMathTest {
    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun groupsByTimeThenByPicture() {
        val times = listOf(100_000L, 99_000L, 98_000L, 60_000L, 10_000L, 9_000L)
        assertEquals(listOf(listOf(0, 1, 2), listOf(4, 5)), SimilarMath.runs(times))
        val hashes = mapOf(0 to 0L, 1 to 1L, 2 to -1L, 4 to 5L, 5 to 5L)
        assertEquals(listOf(listOf(0, 1)), SimilarMath.groups(listOf(0, 1, 2)) { hashes[it] })
        assertEquals(emptyList<List<Int>>(), SimilarMath.groups(listOf(4, 5)) { if (it == 4) 5L else null })
    }

    @Test
    fun hashIgnoresBrightnessButNotContent() {
        val rising = IntArray(72) { gray(it % 9 * 20) }
        val brighter = IntArray(72) { gray(it % 9 * 20 + 40) }
        val falling = IntArray(72) { gray(200 - it % 9 * 20) }
        assertEquals(SimilarMath.hash(rising), SimilarMath.hash(brighter))
        assertFalse(SimilarMath.similar(SimilarMath.hash(rising), SimilarMath.hash(falling)))
    }

    @Test
    fun sharpBeatsBlurred() {
        val w = 20; val h = 20
        val sharp = IntArray(w * h) { gray(if (it % w / 5 % 2 == 0) 30 else 220) }
        val soft = IntArray(w * h) { gray(30 + it % w * 9) }
        assertTrue(SimilarMath.sharpness(sharp, w, h) > 10 * SimilarMath.sharpness(soft, w, h))
    }

    @Test
    fun keepsTheSharpOneWithOpenEyes() {
        val j = SimilarMath.judge(listOf(Look(100f, 0.05f), Look(90f, 0.95f), Look(20f, 0.99f)))
        assertEquals(1, j.best)
        assertEquals(listOf("눈 감음", null, "흐림"), j.notes)
        assertEquals(0, SimilarMath.judge(listOf(Look(50f, null), Look(30f, null))).best)
    }
}
