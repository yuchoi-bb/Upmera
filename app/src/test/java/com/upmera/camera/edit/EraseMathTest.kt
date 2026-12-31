package com.upmera.camera.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EraseMathTest {

    @Test
    fun cropCoversThePaintInsideThePhotoWithTheNamedShape() {
        val photos = listOf(3000 to 4000, 4000 to 3000, 1080 to 2400, 500 to 500)
        for ((w, h) in photos) {
            val paints = listOf(
                Box(0, 0, w / 10, h / 10), Box(w / 2, h / 2, w / 2 + 5, h / 2 + 5),
                Box(w - 50, 10, w, h - 10), Box(0, h / 2, w, h / 2 + 40), Box(0, 0, w, h),
            )
            for (p in paints) {
                val c = EraseMath.cropFor(p, w, h)
                val b = c.box
                assertTrue("$p $c", b.left >= 0 && b.top >= 0 && b.right <= w && b.bottom <= h)
                assertTrue("$p $c", b.left <= p.left && b.top <= p.top && b.right >= p.right && b.bottom >= p.bottom)
                c.ratio?.let {
                    val (a, d) = it.split(":").map(String::toFloat)
                    assertTrue("$p $c", abs(b.width / b.height.toFloat() - a / d) < 0.02f)
                }
            }
        }
    }

    @Test
    fun circlingAnObjectSelectsItsInside() {
        val w = 7; val h = 7
        val ring = BooleanArray(w * h) { val x = it % w; val y = it / w; x in 1..5 && y in 1..5 && (x == 1 || x == 5 || y == 1 || y == 5) }
        val filled = EraseMath.fillHoles(ring, w, h)
        assertTrue(filled[3 * w + 3])
        assertFalse(filled[0])
        assertEquals(25, filled.count { it })
    }

    @Test
    fun growsOverTheRestOfTheObjectButNotOverOtherChanges() {
        val w = 20; val h = 1
        val mask = BooleanArray(w) { it == 5 }
        // The object spans 3..9; something unrelated changed at 15..17.
        val diff = FloatArray(w) { if (it in 3..9 || it in 15..17) 80f else 2f }
        val area = EraseMath.grow(mask, diff, w, h, reach = 10)
        assertEquals((3..9).toList(), area.indices.filter { area[it] })
        assertEquals((4..6).toList(), EraseMath.grow(mask, diff, w, h, reach = 1).let { a -> a.indices.filter { a[it] } })
    }

    @Test
    fun erasedAreaIsOpaqueAndFadesToTheOriginal() {
        val w = 30; val h = 30
        val area = BooleanArray(w * h) { it % w in 12..17 && it / w in 12..17 }
        val alpha = EraseMath.soften(area, w, h, 2, 2)
        assertTrue(area.indices.all { !area[it] || alpha[it] == 1f })
        assertEquals(0f, alpha[0], 0f)
        assertTrue(alpha.any { it > 0.1f && it < 0.9f })
    }

    @Test
    fun colorShiftIgnoresTheErasedArea() {
        val before = IntArray(4) { 0xFF646464.toInt() }
        val after = intArrayOf(0xFF5A6464.toInt(), 0xFF5A6464.toInt(), 0xFF5A6464.toInt(), 0xFFFFFFFF.toInt())
        val s = EraseMath.colorShift(before, after, booleanArrayOf(false, false, false, true))
        assertEquals(10f, s[0], 0.01f)
        assertEquals(0f, s[1], 0.01f)
    }

    @Test
    fun picksTheNewestFastImageModel() {
        val ranked = GeminiModels.rank(
            listOf(
                "models/gemini-3-flash", "models/gemini-3-pro-image", "models/gemini-2.5-flash-image",
                "models/gemini-3.1-flash-image", "models/gemini-3.2-flash-image-preview", "models/imagen-4",
                "models/gemini-3.1-flash-lite-image", "models/gemini-nano-banana-3",
            ),
        )
        assertEquals("gemini-3.1-flash-image", ranked.first())
        assertFalse("gemini-3-flash" in ranked || "imagen-4" in ranked)
        assertEquals("gemini-3.2-flash-image-preview", ranked.last())
    }
}
