package com.upmera.camera.ui

import com.upmera.camera.ui.DragSelectMath.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DragSelectMathTest {
    private val all = ('a'..'l').toList()

    @Test
    fun slidingSelectsTheRangeAndGoingBackUndoesIt() {
        val before = setOf('k')
        assertEquals(setOf('k', 'c'), DragSelectMath.range(before, all, 2, 2))
        assertEquals(setOf('k', 'c', 'd', 'e', 'f'), DragSelectMath.range(before, all, 2, 5))
        assertEquals(setOf('k', 'c', 'd'), DragSelectMath.range(before, all, 2, 3))
        assertEquals(setOf('k', 'a', 'b', 'c'), DragSelectMath.range(before, all, 2, 0))
    }

    @Test
    fun startingOnASelectedPhotoUnselects() {
        assertEquals(setOf('a'), DragSelectMath.range(setOf('a', 'b', 'c'), all, 1, 3))
    }

    /** Two photos of one day, a title from y 100 to 140, then three of the next day. */
    @Test
    fun findsThePhotoUnderTheFinger() {
        val cells = listOf(Cell(0, 0, 0, 100, 100), Cell(1, 102, 0, 100, 100), Cell(2, 0, 140, 100, 100), Cell(3, 102, 140, 100, 100), Cell(4, 204, 140, 100, 100))
        assertEquals(1, DragSelectMath.at(cells, 150f, 50f))
        assertEquals(3, DragSelectMath.at(cells, 150f, 200f))
        assertEquals("on the title", 1, DragSelectMath.at(cells, 10f, 120f))
        assertEquals("right of the last photo of a day", 1, DragSelectMath.at(cells, 290f, 50f))
        assertEquals("below everything", 4, DragSelectMath.at(cells, 50f, 900f))
        assertEquals("above everything", 0, DragSelectMath.at(cells, 50f, -30f))
        assertEquals(null, DragSelectMath.at(emptyList(), 0f, 0f))
    }

    @Test
    fun scrollsOnlyNearTheEdges() {
        assertEquals(0f, DragSelectMath.scroll(500f, 1000, 100f), 0f)
        assertTrue(DragSelectMath.scroll(10f, 1000, 100f) < DragSelectMath.scroll(90f, 1000, 100f))
        assertTrue(DragSelectMath.scroll(1200f, 1000, 100f) == 20f)
    }
}
