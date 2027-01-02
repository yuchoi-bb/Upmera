package com.upmera.camera.edit

import org.junit.Assert.assertEquals
import org.junit.Test

class SideBySideTest {
    private fun place(m: FloatArray, x: Float, y: Float) = m[0] * x + m[1] * y + m[2] to m[3] * x + m[4] * y + m[5]

    @Test
    fun eyesMeetWhateverTheMouthDoes() {
        // A tilted face, found in a smaller copy of the photo; the second one smiles wider.
        val plain = FaceIn(floatArrayOf(100f, 120f, 160f, 130f, 110f, 180f, 145f, 185f), 800)
        val smile = FaceIn(floatArrayOf(300f, 200f, 420f, 200f, 300f, 320f, 420f, 320f), 1600)
        val a = SideBySide.placement(plain, 1600)
        val b = SideBySide.placement(smile, 1600)
        for ((p, q) in listOf(place(a, 200f, 240f) to place(b, 300f, 200f), place(a, 320f, 260f) to place(b, 420f, 200f))) {
            assertEquals(p.first, q.first, 0.5f)
            assertEquals(p.second, q.second, 0.5f)
        }
    }
}
