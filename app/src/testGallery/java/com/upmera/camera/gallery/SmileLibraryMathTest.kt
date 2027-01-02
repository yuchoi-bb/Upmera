package com.upmera.camera.gallery

import com.upmera.camera.edit.FaceIn
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmileLibraryMathTest {
    private val a = floatArrayOf(1f, 0f, 0f)
    private val b = floatArrayOf(0f, 1f, 0f)
    private val sister = floatArrayOf(0.8f, 0.6f, 0f)
    private fun smile(id: String, yaw: Float = 0f, pitch: Float = 0f, light: Float = 120f, detail: Float = 1f, used: Int = 0, print: FloatArray = a) =
        SavedSmile(id, id, print, FaceIn(FloatArray(8), 1), FaceView(yaw, pitch, light, detail), 0.9f, used)
    private fun person(name: String, vararg s: SavedSmile) = SmilePerson(name, name, s.toList())

    @Test
    fun theSameAngleComesFirstThenLightAndSharpness() {
        val target = FaceView(20f, 0f, 120f, 1f)
        val list = listOf(smile("front"), smile("right", yaw = 19f), smile("left", yaw = -20f), smile("dark", yaw = 19f, light = 40f), smile("blurry", yaw = 19f, detail = 0.1f))
        assertEquals(listOf("right", "dark", "blurry", "front", "left"), SmileLibraryMath.ranked(target, list).map { it.id })
        assertEquals("각도 잘 맞음", SmileLibraryMath.fit(target, list[1]))
        assertEquals("각도 다름", SmileLibraryMath.fit(target, list[2]))
    }

    @Test
    fun useOnlyDecidesBetweenSimilarOnes() {
        val target = FaceView(0f, 0f, 120f, 1f)
        assertEquals("liked", SmileLibraryMath.ranked(target, listOf(smile("new", yaw = 1f), smile("liked", yaw = 2f, used = 9)))[0].id)
        assertEquals("fits", SmileLibraryMath.ranked(target, listOf(smile("liked", yaw = 15f, used = 99), smile("fits")))[0].id)
    }

    @Test
    fun tellsSimilarPeopleApart() {
        val people = listOf(person("a", smile("1")), person("sister", smile("2", print = sister)), person("empty"))
        assertEquals("a", SmileLibraryMath.who(a, people)?.name)
        assertEquals("sister", SmileLibraryMath.who(sister, people)?.name)
        assertNull(SmileLibraryMath.who(floatArrayOf(0f, 0f, 1f), people))
        // The sister is alike, but closer to herself.
        assertNull(SmileLibraryMath.find(listOf(a), listOf(people[1]), listOf(sister, null)))
        assertEquals(1, SmileLibraryMath.find(listOf(a), listOf(people[1]), listOf(sister, a)))
    }

    @Test
    fun facesSaidToBeSomebodyElseStayOut() {
        val alike = floatArrayOf(0.78f, 0.62f, 0f) // the sister again, in another photo
        val me = SmilePerson("a", "a", listOf(smile("mine"), smile("hers", print = alike)), known = listOf(a))
        assertEquals("hers", SmileLibraryMath.doubtful(me)[0].id)
        assertEquals(emptyList<String>(), SmileLibraryMath.suspects(me).map { it.id })
        assertEquals(0, SmileLibraryMath.find(me.prints, emptyList(), listOf(alike)))
        val told = me.copy(smiles = listOf(smile("mine"), smile("hers", print = alike)), strangers = listOf(sister))
        assertEquals(listOf("hers"), SmileLibraryMath.suspects(told).map { it.id })
        assertNull(SmileLibraryMath.find(listOf(a), emptyList(), listOf(alike), strangers = told.strangers))
        assertEquals("still found", 0, SmileLibraryMath.find(listOf(a), emptyList(), listOf(a), strangers = told.strangers))
        assertNull(SmileLibraryMath.who(alike, listOf(told.copy(smiles = emptyList()))))
    }

    @Test
    fun aNewPersonIsWhoeverIsInMostPhotos() {
        assertArrayEquals(a, SmileLibraryMath.newcomer(listOf(listOf(b), listOf(a), listOf(a, b), listOf(a))), 0f)
        assertNull("nobody alone", SmileLibraryMath.newcomer(listOf(listOf(a, b), emptyList())))
    }
}
