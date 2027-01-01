package com.upmera.camera.gallery

import org.junit.Assert.assertEquals
import org.junit.Test

class OrientationMathTest {
    /** What a perfect network says about a photo lying [turned]·90° clockwise, looked at after k more turns. */
    private fun sure(turned: Int, chance: Float = 0.97f): (Int) -> FloatArray = { k ->
        FloatArray(4) { if (it == (turned + k) % 4) chance else (1 - chance) / 3 }
    }

    @Test
    fun turnsBackByWhatIsMissing() {
        assertEquals(0, OrientationMath.fix(sure(0)))
        assertEquals(270, OrientationMath.fix(sure(1))) // lies 90° clockwise
        assertEquals(180, OrientationMath.fix(sure(2)))
        assertEquals(90, OrientationMath.fix(sure(3)))
    }

    @Test
    fun uprightPhotosAreLookedAtOnce() {
        var looks = 0
        OrientationMath.fix { looks++; sure(0)(it) }
        assertEquals(1, looks)
    }

    @Test
    fun doubtMeansLeavingItAlone() {
        assertEquals(0, OrientationMath.fix(sure(1, 0.7f)))
        // Sure at first, but the other sides disagree.
        assertEquals(0, OrientationMath.fix { k -> if (k == 0) sure(1)(0) else sure(0)(k) })
    }
}
