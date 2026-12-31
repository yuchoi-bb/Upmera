package com.upmera.camera.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SwipeMathTest {
    private fun read(dy: Float, speed: Float) = SwipeMath.direction(dy, height = 1000, speed, fast = 1500f)

    @Test
    fun farOrFastDecides() {
        assertEquals(-1, read(-200f, 0f))
        assertEquals(1, read(200f, 100f))
        assertEquals(-1, read(-50f, -2000f)) // a short flick
    }

    @Test
    fun aLittleOrPulledBackDoesNot() {
        assertEquals(0, read(-100f, -200f))
        assertEquals(0, read(10f, 3000f)) // hardly moved
        assertEquals(0, read(-200f, 2000f)) // flicked back down
        assertEquals(0, read(0f, 0f))
    }
}
