package com.upmera.camera.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmileMathTest {
    private val a = floatArrayOf(1f, 0f, 0f)
    private val b = floatArrayOf(0f, 1f, 0f)
    private val likeA = floatArrayOf(0.9f, 0.43f, 0f)
    private val stranger = floatArrayOf(0f, 0f, 1f)

    @Test
    fun findsEverybodyOrNobody() {
        assertEquals(listOf(1), SmileMath.match(listOf(a), listOf(stranger, likeA, null)))
        assertEquals(listOf(2, 0), SmileMath.match(listOf(a, b), listOf(b, stranger, likeA)))
        assertNull("b is missing", SmileMath.match(listOf(a, b), listOf(stranger, a)))
        assertNull("one face is not two people", SmileMath.match(listOf(a, b), listOf(likeA)))
        assertNull(SmileMath.match(listOf(a), listOf(null)))
    }

    @Test
    fun openEyesWinButALaughMayNarrowThem() {
        assertTrue(SmileMath.score(0.9f, 0.9f) > SmileMath.score(0.9f, 0.05f))
        assertTrue(SmileMath.score(0.6f, 0.9f) > SmileMath.score(0.95f, 0f))
        assertEquals(SmileMath.score(0.9f, 1f), SmileMath.score(0.9f, 0.5f), 0.001f)
        assertTrue(SmileMath.score(0.9f, 0.05f) > SmileMath.score(0.1f, 1f))
    }
}
