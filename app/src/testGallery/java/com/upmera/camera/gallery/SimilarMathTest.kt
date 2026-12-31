package com.upmera.camera.gallery

import com.upmera.camera.gallery.SimilarMath.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarMathTest {
    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun groupsPhotosOfOneDay() {
        val minute = 60_000L
        val times = listOf(100 * minute, 100 * minute - 2_000, 95 * minute, 60 * minute, 10 * minute, 9 * minute)
        assertEquals(listOf(0, 1, 2, 4, 5), SimilarMath.candidates(times)) // the fourth is alone
        val tenBits = 0x3FFL
        // 0 and 1: seconds apart, a little different. 2: five minutes later, the same picture as 1.
        val hashes = mapOf(0 to 0L, 1 to tenBits, 2 to tenBits, 4 to 0L, 5 to tenBits)
        assertEquals(listOf(listOf(0, 1, 2)), SimilarMath.groups(SimilarMath.candidates(times), times) { hashes[it] })
        assertEquals(emptyList<List<Int>>(), SimilarMath.groups(listOf(4, 5), times) { if (it == 4) 5L else null })
    }

    @Test
    fun anotherPictureInBetweenDoesNotSplitAGroup() {
        val times = listOf(3_000L, 2_000L, 1_000L)
        assertEquals(listOf(listOf(0, 2)), SimilarMath.groups(listOf(0, 1, 2), times) { if (it == 1) -1L else 0L })
    }

    @Test
    fun hashIgnoresBrightnessButNotContent() {
        val rising = IntArray(72) { gray(it % 9 * 20) }
        val brighter = IntArray(72) { gray(it % 9 * 20 + 40) }
        val falling = IntArray(72) { gray(200 - it % 9 * 20) }
        assertEquals(SimilarMath.hash(rising), SimilarMath.hash(brighter))
        assertFalse(SimilarMath.similar(SimilarMath.hash(rising), SimilarMath.hash(falling), 0))
    }

    @Test
    fun sharpBeatsBlurred() {
        val w = 20; val h = 20
        val sharp = IntArray(w * h) { gray(if (it % w / 5 % 2 == 0) 30 else 220) }
        val soft = IntArray(w * h) { gray(30 + it % w * 9) }
        assertTrue(SimilarMath.sharpness(sharp, w, h) > 10 * SimilarMath.sharpness(soft, w, h))
    }

    private fun picture(w: Int, h: Int, v: (Int, Int) -> Int) = IntArray(w * h) { gray(v(it % w, it / w)) }

    /** The limit was measured with a Python version of the same formula; both must agree. */
    @Test
    fun focusMatchesTheMeasuredFormula() {
        val busy = picture(170, 130) { x, y -> (x * x / 9 + y * 7 + x * y / 5) % 200 }
        assertEquals(1.184212f, SimilarMath.focus(busy, 170, 130)!!, 1e-3f)
        val soft = picture(170, 130) { x, y -> (128 + 60 * kotlin.math.sin(x / 9.0) * kotlin.math.cos(y / 7.0)).toInt() }
        assertEquals(0.014087f, SimilarMath.focus(soft, 170, 130)!!, 1e-4f)
        assertEquals(null, SimilarMath.focus(picture(170, 130) { x, _ -> 100 + x / 60 }, 170, 130)) // plain wall
    }

    @Test
    fun keepsTheSharpOneWithOpenEyes() {
        val j = SimilarMath.judge(listOf(Look(100f, 0.05f), Look(90f, 0.95f), Look(20f, 0.99f)))
        assertEquals(1, j.best)
        assertEquals(listOf("눈 감음", null, "흐림"), j.notes)
        assertEquals(0, SimilarMath.judge(listOf(Look(50f, null), Look(30f, null))).best)
    }
}
