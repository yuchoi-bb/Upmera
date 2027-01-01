package com.upmera.camera.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LooksTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun one(look: Look, color: Int, strength: Float = 1f) = intArrayOf(color).also { LookTable(look, strength).apply(it, 1, 50, 1, 101) }[0]
    private fun part(c: Int, shift: Int) = c shr shift and 255

    @Test
    fun seasonsComeFirstAndThePlainOnesLast() {
        val names = Looks.groups.map { it.name }
        assertEquals(listOf("봄", "여름", "가을", "겨울"), names.take(4))
        assertEquals("기본", names.last())
        assertTrue("${Looks.all.size}", Looks.all.size >= 100)
        assertEquals("names are used as keys", Looks.all.size, Looks.all.map { it.name }.toSet().size)
    }

    @Test
    fun noStrengthChangesNothing() {
        for (look in Looks.all) for (c in listOf(rgb(12, 200, 90), rgb(255, 255, 255), rgb(0, 0, 0), rgb(201, 160, 140))) {
            val out = one(look, c, 0f)
            for (s in listOf(0, 8, 16)) assertTrue(look.name, abs(part(out, s) - part(c, s)) <= 1)
        }
    }

    /** No filter may turn a face green, gray-blue or burn it out (black and white ones aside). */
    @Test
    fun skinStaysSkin() {
        for (look in Looks.all.filter { it.mono == null && it.adjust.saturation > -0.9f }) {
            val c = one(look, rgb(214, 170, 148))
            val r = part(c, 16); val g = part(c, 8); val b = part(c, 0)
            assertTrue("${look.name} $r $g $b", r >= g && r > b - 6 && r in 120..255 && g > 90)
        }
    }

    @Test
    fun autumnTurnsLeavesAndMonoIsGray() {
        val leaf = rgb(90, 150, 50)
        val autumn = one(Looks.all.first { it.name == "단풍" }, leaf)
        assertTrue("green became orange", part(autumn, 16) > part(autumn, 8))
        val gray = one(Looks.all.first { it.name == "강한 흑백" }, leaf)
        assertTrue(part(gray, 16) == part(gray, 8) && part(gray, 8) == part(gray, 0))
    }

    @Test
    fun littlePicturesLookLikeTheBigOne() {
        for (look in Looks.all) for (c in listOf(rgb(214, 170, 148), rgb(70, 120, 190), rgb(90, 150, 50), rgb(40, 40, 46))) {
            val big = intArrayOf(c).also { LookTable(look, 1f).apply(it, 1, 50, 1, 101) }[0]
            val little = intArrayOf(c).also { LookTable(look, 1f, 17).apply(it, 1, 50, 1, 101) }[0]
            for (s in listOf(0, 8, 16)) assertTrue("${look.name} ${part(big, s)} ${part(little, s)}", abs(part(big, s) - part(little, s)) <= 8)
        }
    }

    @Test
    fun stripsFitTogetherWithVignetteAndGrain() {
        val look = Looks.all.first { it.name == "토이 카메라" }
        val w = 40; val h = 60
        val p = IntArray(w * h) { rgb(it % 256, it * 7 % 256, it * 3 % 256) }
        val table = LookTable(look, 0.8f)
        val whole = p.copyOf().also { table.apply(it, h, 0, w, h) }
        val strip = p.copyOfRange(w * 20, w * 30).also { table.apply(it, 10, 20, w, h) }
        assertTrue(strip.contentEquals(whole.copyOfRange(w * 20, w * 30)))
        fun light(i: Int) = part(whole[i], 16) + part(whole[i], 8) + part(whole[i], 0)
        assertTrue("corners are darker", light(0) < 90 || light(0) < light(w * h / 2 + w / 2))
    }
}
