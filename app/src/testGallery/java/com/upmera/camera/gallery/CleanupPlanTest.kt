package com.upmera.camera.gallery

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class CleanupPlanTest {
    private val today = LocalDate.of(2026, 12, 31)
    private fun day(ago: Long) = today.minusDays(ago)
    private fun record(ago: Long, newest: Long) = day(ago) to DayRecord(day(ago), newest, emptyList(), false)

    @Test
    fun goesBackFromYesterdayAndSkipsDaysWithoutPhotos() {
        val ids = mapOf(day(0) to 90L, day(5) to 50L, day(1) to 80L, day(400) to 3L)
        assertEquals(listOf(day(1), day(5), day(400)), CleanupPlan.pending(ids, emptyMap(), today))
    }

    @Test
    fun daysFromBeforeTheBlurCheckAreLookedAtOnceMore() {
        val old = day(5) to DayRecord(day(5), 50, emptyList(), false, blurry = null)
        assertEquals(listOf(day(5)), CleanupPlan.pending(mapOf(day(5) to 50L), mapOf(old), today))
        val noTurns = day(5) to DayRecord(day(5), 50, emptyList(), false, turned = null)
        assertEquals(listOf(day(5)), CleanupPlan.pending(mapOf(day(5) to 50L), mapOf(noTurns), today))
    }

    @Test
    fun message() {
        assertEquals("비슷한 사진 12장(3.0MB), 흐린 사진 2장을 정리할 수 있어요", CleanupNotice.text(12, 3_000_000, 2, 0))
        assertEquals("흐린 사진 1장을 정리할 수 있어요", CleanupNotice.text(0, 0, 1, 0))
        assertEquals("흐린 사진 1장, 돌아간 사진 4장을 정리할 수 있어요", CleanupNotice.text(0, 0, 1, 4))
        assertEquals("정리할 사진이 없어요", CleanupNotice.text(0, 0, 0, 0))
    }

    @Test
    fun aDayIsLookedAtOnlyOnce() {
        val ids = mapOf(day(1) to 80L, day(5) to 50L)
        assertEquals(emptyList<LocalDate>(), CleanupPlan.pending(ids, mapOf(record(1, 80), record(5, 50)), today))
        // Deleting photos is no reason to look again, adding one later is.
        assertEquals(emptyList<LocalDate>(), CleanupPlan.pending(mapOf(day(5) to 40L), mapOf(record(5, 50)), today))
        assertEquals(listOf(day(5)), CleanupPlan.pending(mapOf(day(5) to 95L), mapOf(record(5, 50)), today))
    }
}
