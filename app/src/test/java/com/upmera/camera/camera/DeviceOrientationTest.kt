package com.upmera.camera.camera

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Gravity in phone coordinates (m/s²): x to the right edge, y to the top edge,
 * z out of the screen. Upright portrait = (0, 9.8, 0); flat face-up = (0, 0, 9.8).
 */
class DeviceOrientationTest {

    private val g = 9.81f
    private fun rad(deg: Double) = Math.toRadians(deg)

    /** Portrait, top edge up, tilted back by [pitch]° from vertical (90 = flat face-up, >90 = screen facing down). */
    private fun portraitPitched(pitch: Double) =
        floatArrayOf(0f, (g * cos(rad(pitch))).toFloat(), (g * sin(rad(pitch))).toFloat())

    /** Landscape (top edge to the left), lying almost flat face-up, tilted by [tilt]° toward the user. */
    private fun landscapeLeftNearlyFlat(tilt: Double) =
        floatArrayOf((g * sin(rad(tilt))).toFloat(), 0f, (g * cos(rad(tilt))).toFloat())

    private fun next(v: FloatArray, current: Int) = DeviceOrientation.nextRotation(v[0], v[1], v[2], current)

    @Test
    fun uprightPortrait() {
        assertEquals(Surface.ROTATION_0, next(portraitPitched(10.0), Surface.ROTATION_90))
    }

    @Test
    fun overheadSelfieWithScreenFacingDownStaysUpright() {
        // The reported bug: just past horizontal with the screen down, y turns negative.
        for (pitch in listOf(95.0, 100.0, 110.0, 115.0)) {
            assertEquals("pitch $pitch", Surface.ROTATION_0, next(portraitPitched(pitch), Surface.ROTATION_0))
        }
    }

    @Test
    fun documentFromAboveInLandscapeIsDetected() {
        // Phone nearly flat, screen up, held in landscape: ~10° tilt is enough.
        assertEquals(Surface.ROTATION_90, next(landscapeLeftNearlyFlat(10.0), Surface.ROTATION_0))
    }

    @Test
    fun nearlyFlatScreenUpNeverFlipsUpsideDown() {
        // Portrait, almost flat face-up, top edge slightly lower than the bottom.
        assertEquals(Surface.ROTATION_0, next(portraitPitched(100.0), Surface.ROTATION_0))
    }

    @Test
    fun landscapeBothWays() {
        // Top edge to the left (turned counter-clockwise) = display ROTATION_90.
        assertEquals(Surface.ROTATION_90, next(floatArrayOf(g, 0f, 0f), Surface.ROTATION_0))
        // Top edge to the right (turned clockwise) = display ROTATION_270.
        assertEquals(Surface.ROTATION_270, next(floatArrayOf(-g, 0f, 0f), Surface.ROTATION_0))
    }

    @Test
    fun reallyUpsideDownIsStillDetected() {
        assertEquals(Surface.ROTATION_180, next(floatArrayOf(0f, -g, 0f), Surface.ROTATION_0))
    }

    @Test
    fun perfectlyFlatKeepsLastValue() {
        assertEquals(Surface.ROTATION_90, next(floatArrayOf(0.2f, 0.1f, g), Surface.ROTATION_90))
    }
}
