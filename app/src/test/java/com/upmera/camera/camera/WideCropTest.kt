package com.upmera.camera.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WideCropTest {
    private val r43 = 4f / 3f
    private val r169 = 16f / 9f

    @Test
    fun uprightPhotoKeepsItsFullWidth() {
        assertEquals(3000 to 2250, WideCrop.size(3000, 4000, r43))
        assertEquals(3000 to 1688, WideCrop.size(3000, 4000, r169))
    }

    @Test
    fun photoAlreadyTakenSideways() {
        assertEquals(4000 to 3000, WideCrop.size(4000, 3000, r43)) // nothing to cut
        assertEquals(4000 to 2250, WideCrop.size(4000, 3000, r169))
    }

    @Test
    fun rectIsCenteredAndFollowsTheStoredRotation() {
        // Upright photo as phones store it: 4000×3000 pixels plus a 90° tag.
        assertArrayEquals(intArrayOf(875, 0, 3125, 3000), WideCrop.rawRect(4000, 3000, true, r43))
        assertArrayEquals(intArrayOf(0, 875, 3000, 3125), WideCrop.rawRect(3000, 4000, false, r43))
        assertArrayEquals(intArrayOf(0, 0, 4000, 3000), WideCrop.rawRect(4000, 3000, false, r43))
    }
}
