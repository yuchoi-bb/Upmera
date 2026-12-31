package com.upmera.camera.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GalleryTextTest {
    private val day = LocalDate.of(2026, 12, 25)

    @Test
    fun days() {
        assertEquals("오늘", GalleryText.day(day, day))
        assertEquals("어제", GalleryText.day(day, day.plusDays(1)))
        assertEquals("2026년 12월 25일 (금)", GalleryText.day(day, day.plusDays(9)))
    }

    @Test
    fun search() {
        fun find(q: String) = GalleryText.matches(q, "UPMERA_1.jpg", "카카오톡", day, video = false)
        assertTrue(find("12월 카카오") && find("upmera") && find("2026-12") && find("사진"))
        assertFalse(find("11월") || find("동영상") || find("카카오 캡처"))
    }

    @Test
    fun photosCopiedFromAnOldPhoneKeepTheirDate() {
        assertEquals(5_000L, GalleryText.takenAt(5_000, 900, 800))
        assertEquals(300_000L, GalleryText.takenAt(0, 900, 300))
        assertEquals(900_000L, GalleryText.takenAt(0, 900, 950))
        assertEquals(900_000L, GalleryText.takenAt(0, 900, 0))
    }

    @Test
    fun daysLeftInTheTrash() {
        val day = 86_400_000L
        assertEquals("30일 남음", GalleryText.left(30 * day, 0))
        assertEquals("12일 남음", GalleryText.left(12 * day, 1))
        assertEquals("1일 남음", GalleryText.left(day, day / 2))
        assertEquals("곧 삭제돼요", GalleryText.left(day, day + 5))
    }

    @Test
    fun sizesAndDurations() {
        assertEquals("3.2MB", GalleryText.size(3_200_000))
        assertEquals("1:05", GalleryText.duration(65_000))
        assertEquals("1:01:01", GalleryText.duration(3_661_000))
    }
}
