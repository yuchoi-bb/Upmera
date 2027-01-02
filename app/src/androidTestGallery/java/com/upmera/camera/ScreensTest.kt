package com.upmera.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.upmera.camera.edit.PhotoEnhancer
import com.upmera.camera.edit.CropRect
import com.upmera.camera.edit.ObjectEraser
import com.upmera.camera.edit.PhotoOps
import com.upmera.camera.edit.PictureEditor
import com.upmera.camera.edit.Stroke
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.MediaLibrary
import com.upmera.camera.ui.EditorScreen
import com.upmera.camera.ui.GalleryActions
import com.upmera.camera.ui.PhotoViewer
import com.upmera.camera.ui.UpmeraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Green field with a red ball in the middle and a blue one in the corner. */
    private fun scene(w: Int = 800, h: Int = 600, ball: Boolean = true): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply {
                drawColor(Color.rgb(60, 140, 70))
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                if (ball) { p.color = Color.RED; drawCircle(w / 2f, h / 2f, 50f, p) }
                p.color = Color.BLUE; drawCircle(60f, 60f, 40f, p)
            }
        }

    private fun file(name: String, b: Bitmap): Uri {
        val f = File(rule.activity.cacheDir, name)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        return Uri.fromFile(f)
    }

    private fun shot(name: String) {
        val dir = rule.activity.getExternalFilesDir(null)
        // A busy emulator may take longer than the test library waits for a picture.
        val b = generateSequence(1) { it + 1 }.firstNotNullOf { n ->
            runCatching { rule.onRoot().captureToImage().asAndroidBitmap() }.onFailure { if (n == 5) throw it }.getOrNull()
        }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Actions that only note which photos would be thrown away, instead of Android asking. */
    private fun actions(onTrash: (List<GalleryItem>) -> Unit): GalleryActions {
        val library = MediaLibrary(rule.activity)
        return object : GalleryActions(rule.activity, { _, _ -> }, library) {
            override fun trash(items: List<GalleryItem>, on: Boolean, cleaned: Boolean) = onTrash(items)
        }
    }

    private fun waitForText(text: String) =
        rule.waitUntil(180_000) { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun eraserChangesOnlyTheErasedThing() {
        val photo = scene()
        // Stands in for Gemini: the ball is gone, everything is slightly darker, half the size.
        var sent: List<Bitmap> = emptyList()
        val fake = PictureEditor { _, images, _ ->
            sent = images
            Bitmap.createBitmap(images[0].width / 2, images[0].height / 2, Bitmap.Config.ARGB_8888)
                .also { Canvas(it).drawColor(Color.rgb(50, 130, 60)) }
        }
        // Only a dot in the middle of the ball is painted.
        val out = ObjectEraser(fake).erase(photo, listOf(Stroke(listOf(400f, 300f, 402f, 300f), 30f)))
        assertEquals(2, sent.size)
        assertTrue("marked in magenta", Color.green(sent[1].getPixel(sent[1].width / 2, sent[1].height / 2)) < 100)
        for ((x, y) in listOf(400 to 300, 370 to 300, 430 to 320)) {
            val c = out.getPixel(x, y)
            assertTrue("$x,$y ${Color.red(c)}", Color.red(c) < 75 && Color.green(c) in 128..150)
        }
        assertEquals(photo.getPixel(60, 60), out.getPixel(60, 60))
        assertEquals(photo.getPixel(790, 590), out.getPixel(790, 590))
        assertEquals("input untouched", Color.RED, photo.getPixel(400, 300))
    }

    @Test
    fun enhancerKeepsColorsAndEnlarges() {
        val photo = scene(190, 90) // two tiles: this takes many minutes on an emulator
        var last = 0f
        val out = PhotoEnhancer(rule.activity).enhance(photo) { last = it }
        assertEquals(760 to 360, out.width to out.height)
        assertTrue(last > 0f)
        for ((x, y) in listOf(95 to 30, 30 to 45, 130 to 70, 170 to 20)) {
            val a = photo.getPixel(x, y)
            val b = out.getPixel(x * 4 + 2, y * 4 + 2)
            for (c in listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)) {
                assertTrue("$x,$y ${Integer.toHexString(a)} ${Integer.toHexString(b)}", kotlin.math.abs(c(a) - c(b)) < 25)
            }
        }
    }

    @Test
    fun updateWaitsWhileEditing() {
        val updater = com.upmera.camera.update.AppUpdater.get(rule.activity)
        val shown = androidx.compose.runtime.mutableStateOf(true)
        val uri = file("scene.jpg", scene())
        rule.setContent { UpmeraTheme { if (shown.value) EditorScreen(uri, {}, {}) } }
        rule.waitForIdle()
        assertTrue(rule.runOnUiThread<Boolean> { updater.isHeld })
        shown.value = false
        rule.waitForIdle()
        assertTrue(rule.runOnUiThread<Boolean> { !updater.isHeld })
    }

    /** A tiled wall taken from above: the tool straightens it by itself, and the pixels say so. */
    @Test
    fun straightensATiledWall() {
        val w = 900; val h = 1200
        val wall = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).apply {
                drawColor(Color.rgb(120, 110, 105))
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 8f }
                // Uprights that come together towards the bottom, as seen by a phone tilted down.
                for (i in -4..4) { val x = w / 2f + i * 150f; drawLine(x + i * 14f, 0f, x - i * 14f, h.toFloat(), p) }
                for (i in 1..5) drawLine(0f, i * 200f, w.toFloat(), i * 200f, p)
            }
        }
        val uri = file("wall.jpg", wall)
        rule.setContent { UpmeraTheme { EditorScreen(uri, {}, {}) } }
        rule.waitUntil(180_000) { runCatching { rule.onNodeWithText("선명하게").assertIsEnabled() }.isSuccess }
        rule.onNodeWithText("기울기 펴기").performScrollTo().performClick()
        waitForText("줄에 맞춰 폈어요")
        shot("straighten")
        val t = com.upmera.camera.edit.Straighten.find(wall)!!
        assertTrue("$t", t.pitch in -14f..-4f && kotlin.math.abs(t.yaw) < 1f && kotlin.math.abs(t.roll) < 0.5f)
        val out = com.upmera.camera.edit.Straighten.apply(wall, t)
        assertEquals(w to h, out.width to out.height)
        // Every upright crosses the top and the bottom at the same place.
        fun whites(y: Int) = (1 until w).filter { Color.red(out.getPixel(it, y)) > 180 && Color.red(out.getPixel(it - 1, y)) <= 180 }
        val rows = listOf(40, 700, 1160).map { y -> (y..y + 30 step 10).map(::whites).first { it.size in 4..8 } }
        assertEquals("$rows", rows[0].size, rows[2].size)
        rows[0].zip(rows[2]).forEach { (a, b) -> assertTrue("$rows", kotlin.math.abs(a - b) < 9) }
        for ((x, y) in listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1)) assertEquals(255, Color.alpha(out.getPixel(x, y)))
        rule.onNodeWithText("적용").performClick()
        rule.waitUntil(60_000) { rule.onAllNodes(hasText("적용")).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("저장").assertIsEnabled()
    }

    /** The little pictures and the big preview really show the filter, not just its name. */
    @Test
    fun filterPreviewsAppear() {
        val uri = file("scene.jpg", scene())
        rule.setContent { UpmeraTheme { EditorScreen(uri, {}, {}) } }
        rule.waitUntil(180_000) { runCatching { rule.onNodeWithText("선명하게").assertIsEnabled() }.isSuccess }
        for (side in listOf(180, 1280)) {
            val photo = Bitmap.createBitmap(side, side * 3 / 4, Bitmap.Config.ARGB_8888)
            val t = System.currentTimeMillis()
            com.upmera.camera.edit.Looks.apply(photo, com.upmera.camera.edit.Looks.all[16], 1f)
            println("UPMERA $side px in ${System.currentTimeMillis() - t} ms")
        }
        rule.onNodeWithText("필터").performScrollTo().performClick()
        fun thumb(name: String) = rule.onNodeWithText(name).captureToImage().asAndroidBitmap().let { it.getPixel(it.width / 2, it.width / 5) }
        /** Pictures can't be taken inside waitUntil. */
        fun eventually(what: String, check: () -> Boolean) {
            val started = System.currentTimeMillis()
            // A busy emulator may take longer for a picture than the test library waits.
            while (!runCatching(check).getOrDefault(false)) { if (System.currentTimeMillis() - started > 60_000) throw AssertionError(what); Thread.sleep(300) }
            println("UPMERA $what after ${System.currentTimeMillis() - started} ms")
        }
        eventually("thumbs") { Color.green(thumb("벚꽃")) > 90 }
        val rows = rule.onAllNodes(hasScrollToIndexAction())
        rows[rows.fetchSemanticsNodes().size - 1].performScrollToNode(hasText("단풍"))
        rule.onNodeWithText("단풍").performClick()
        eventually("preview") { rule.onRoot().captureToImage().asAndroidBitmap().let { b -> b.getPixel(b.width / 4, b.height / 3).let { Color.red(it) > 80 } } }
        eventually("autumn thumb") { thumb("단풍").let { Color.red(it) > 80 } }
        shot("looks_shown")
    }

    @Test
    fun cropTurnAndFlip() {
        val photo = scene()
        val c = PhotoOps.cropped(photo, CropRect(20f, 20f, 120f, 100f), 0f)
        assertEquals(100 to 80, c.width to c.height)
        assertEquals(Color.BLUE, c.getPixel(40, 40))
        assertEquals(600 to 800, PhotoOps.turned(photo).let { it.width to it.height })
        assertEquals(Color.BLUE, PhotoOps.flipped(photo).getPixel(739, 60))
        val tilted = PhotoOps.cropped(photo, CropRect(0f, 0f, 800f, 600f), 12f)
        for ((x, y) in listOf(0 to 0, 799 to 0, 0 to 599, 799 to 599)) assertEquals("no empty corners", 255, Color.alpha(tilted.getPixel(x, y)))
    }

    @Test
    fun editorToolsRun() {
        val uri = file("scene.jpg", scene())
        rule.setContent { UpmeraTheme { EditorScreen(uri, {}, {}) } }
        rule.waitUntil(180_000) { runCatching { rule.onNodeWithText("선명하게").assertIsEnabled() }.isSuccess }
        rule.onNodeWithText("저장").assertIsNotEnabled()
        shot("editor")
        rule.onNodeWithText("자동 보정").performScrollTo().performClick()
        waitForText("자동 보정했어요") // and shows before and after by itself
        rule.onNodeWithContentDescription("이전과 이후 비교").assertExists()
        shot("auto")
        rule.onNodeWithText("되돌리기").performClick()
        rule.onNodeWithText("저장").assertIsNotEnabled()

        for (tool in listOf("선명하게", "자르기·회전", "밝기·색", "필터")) {
            rule.onNodeWithText(tool).performScrollTo().performClick()
            rule.waitForIdle()
            when (tool) {
                "자르기·회전" -> {
                    rule.onNodeWithText("1:1").performScrollTo().performClick()
                    shot("crop")
                }
                "필터" -> {
                    rule.onNodeWithText("벚꽃").assertExists() // spring comes first
                    shot("looks")
                    val rows = rule.onAllNodes(hasScrollToIndexAction())
                    val n = rows.fetchSemanticsNodes().size
                    rows[n - 2].performScrollToNode(hasText("가을"))
                    rule.onNodeWithText("가을").performClick()
                    rule.waitForIdle()
                    rule.onNodeWithText("단풍").assertIsDisplayed().performClick()
                    rule.waitForIdle()
                    shot("looks_autumn")
                    rows[n - 1].performScrollToNode(hasText("흑백"))
                    rule.onNodeWithText("흑백").performClick()
                    rule.waitForIdle()
                    rule.onNodeWithText("기본").assertIsSelected() // the plain ones are at the far right
                }
                "밝기·색" -> rule.onNodeWithText("밝기").assertExists()
            }
            shot("tool_${tool.take(2)}")
            if (tool == "필터") {
                val buttons = rule.onAllNodes(hasText("전후 비교")) // the editor below has one too
                buttons[buttons.fetchSemanticsNodes().size - 1].performClick()
                rule.onNodeWithContentDescription("이전과 이후 비교").assertExists()
                shot("compare_tool")
            }
            if (tool == "밝기·색") { rule.onNodeWithText("취소").performClick(); continue }
            rule.onNodeWithText("적용").performClick()
            runCatching { rule.waitUntil(30_000) { rule.onAllNodes(hasText("적용")).fetchSemanticsNodes().isEmpty() } }
                .onFailure { shot("stuck"); throw AssertionError("$tool was not applied", it) }
        }
        rule.onNodeWithText("저장").assertIsEnabled()
        shot("edited")
        rule.onNodeWithText("전후 비교").performClick() // cropped since the original: next to each other
        rule.onNodeWithContentDescription("이후").assertExists()
        shot("compare_side")
        rule.onNodeWithText("직전과").performClick() // only the filter: one picture with a line
        val split = rule.onNodeWithContentDescription("이전과 이후 비교")
        fun red(x: Float) = split.captureToImage().asAndroidBitmap().let { b -> b.getPixel((b.width * x).toInt(), b.height * 3 / 5).let { Color.green(it) - Color.red(it) } }
        assertTrue("green before, gray after", red(0.2f) > 40 && red(0.8f) < 10)
        shot("compare_split")
        split.performTouchInput { swipeLeft(startX = centerX, endX = width * 0.1f) }
        assertTrue("the line moved left", red(0.2f) < 10)
        rule.onNodeWithText("전후 비교").performClick()
        repeat(3) { rule.onNodeWithText("되돌리기").performClick() }
        rule.onNodeWithText("저장").assertIsNotEnabled()

        rule.onNodeWithText("지우기").performScrollTo().performClick()
        waitForText("형광펜처럼")
        rule.onRoot().performTouchInput {
            down(center); moveBy(androidx.compose.ui.geometry.Offset(60f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(60f, 40f)); up()
        }
        waitForText("다 칠했으면")
        shot("eraser")
        rule.onNodeWithText("지우고 배경 채우기").performClick()
        waitForText("Gemini API 키") // no key yet
    }

    private fun smileFaces(): Map<String, List<List<Float>>> {
        val f = File("/data/local/tmp/smile/faces.txt")
        org.junit.Assume.assumeTrue(f.canRead())
        return f.readLines().groupBy({ it.substringBefore(' ') }) { l -> l.split(' ').drop(1).map { it.toFloat() } }
    }

    /** Knows the faces in the test photos instead of asking Google Play services and the slow network. */
    private fun fakeSearch(): (android.content.Context) -> com.upmera.camera.gallery.SmileSearch {
        val known = smileFaces()
        val who = mutableListOf<Pair<Bitmap, Int>>()
        com.upmera.camera.face.FacePrint(rule.activity).use { prints ->
            for (f in File("/data/local/tmp/smile").listFiles()!!.filter { it.extension == "jpg" }) {
                val b = com.upmera.camera.edit.PhotoFiles.load(rule.activity, Uri.fromFile(f))
                known["${b.width}x${b.height}"]!!.forEach { who += prints.align(b, it.subList(6, 14).toFloatArray()) to it[14].toInt() }
            }
        }
        val find = { b: Bitmap ->
            known["${b.width}x${b.height}"].orEmpty().map { f ->
                com.upmera.camera.edit.MlKit.FoundFace(
                    android.graphics.Rect(f[0].toInt(), f[1].toInt(), (f[0] + f[2]).toInt(), (f[1] + f[3]).toInt()),
                    f.subList(6, 14).toFloatArray(), f[5], f[4],
                )
            }
        }
        return { c ->
            com.upmera.camera.gallery.SmileSearch(c, find) { l ->
                l.map { face -> who.first { it.first.sameAs(face) }.second.let { p -> FloatArray(3) { i -> if (i == p) 1f else 0f } } }
            }
        }
    }

    private fun testItem(name: String, minutes: Int) =
        GalleryItem(Uri.fromFile(File("/data/local/tmp/smile/$name.jpg")), "image/jpeg", false, name, 1_798_000_000_000 + minutes * 60_000L, "앨범")

    /** A face is named once; its clear smiles are collected from all photos and can be thrown out again. */
    @Test
    fun gathersSmilesFromAllPhotos() {
        val make = fakeSearch()
        val library = com.upmera.camera.gallery.SmileLibrary.get(rule.activity)
        rule.runOnUiThread { library.people.forEach { library.removePerson(it.id) } }
        rule.runOnUiThread { library.addPerson("나") }
        val open = testItem("open", 0)
        // "both" is a faint smile, "closed" (as with sunglasses) and "onlya" are clear ones.
        val all = listOf(testItem("onlya", 20), testItem("both", 10), open, testItem("stranger", -10), testItem("closed", -20))
        val media = MediaLibrary(rule.activity)
        rule.setContent {
            UpmeraTheme {
                com.upmera.camera.ui.SmileScreen(open, all, emptyList(), media, GalleryActions(rule.activity, { _, _ -> }, media), {}, {}, makeSearch = make)
            }
        }
        rule.waitUntil(60_000) { rule.onAllNodes(hasContentDescription("얼굴 2")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("얼굴 1").performClick()
        rule.onNodeWithText("전체 사진에서 모으기").performClick()
        waitForText("누구인가요")
        rule.onNodeWithText("나").performClick()
        waitForText("모든 사진을 봤어요. 웃는 얼굴 2장")
        rule.waitForIdle()
        shot("gather")
        val me = library.people.single()
        assertEquals(setOf("onlya", "closed"), me.smiles.map { it.source.substringAfterLast('/').substringBefore('.') }.toSet())
        assertEquals(1, me.known.size)
        rule.onNodeWithText("완료").performClick()
        // Known now, so nobody asks again; a photo that was thrown out doesn't come back.
        rule.runOnUiThread { library.remove(me.id, listOf(me.smiles[0])) }
        make(rule.activity).use { s ->
            assertEquals(com.upmera.camera.gallery.GatherResult(0, false), library.gather(me.id, all, 4, s) { _, _ -> })
            // Stops after enough and says that more is left.
            library.know(me.id, floatArrayOf(1f, 0f, 0f))
            assertEquals(com.upmera.camera.gallery.GatherResult(1, true), library.gather(me.id, all, 1, s) { _, _ -> })
        }
        rule.onNodeWithText("미소 모음과 비교").performClick()
        rule.waitUntil(60_000) { runCatching { rule.onNodeWithText("새 사진으로 저장").assertIsEnabled() }.isSuccess }
        rule.runOnUiThread { library.people.forEach { library.removePerson(it.id) } }
    }

    /** People, photos, counting, deleting, and that all of it is still there after a restart. */
    @Test
    fun smileLibraryKeepsPeopleAndCounts() {
        val dir = File("/data/local/tmp/smile")
        val make = fakeSearch()
        fun uri(n: String) = Uri.fromFile(File(dir, "$n.jpg"))
        val library = com.upmera.camera.gallery.SmileLibrary.get(rule.activity)
        rule.runOnUiThread { library.people.forEach { library.removePerson(it.id) } }
        val c = library.addPerson("유리")!!
        assertEquals("이미 있는 이름이에요", library.problem("유리 "))
        val a = library.addPerson("나")!!
        make(rule.activity).use { s ->
            assertTrue("never alone", library.add(a.id, listOf(uri("both")), s) {}.unclear)
            assertEquals(1, library.add(c.id, listOf(uri("stranger"), uri("onlya"), uri("stranger")), s) {}.let { it.added - 1 })
            // Solo photos of "나" are missing here, so cut one: the left half of the photo with both.
            val solo = file("solo.jpg", Bitmap.createBitmap(com.upmera.camera.edit.PhotoFiles.load(rule.activity, uri("onlya")), 0, 0, 250, 250))
            val one = com.upmera.camera.gallery.SmileSearch(rule.activity, { b ->
                if (b.width != 250) emptyList() else listOf(smileFaces()["520x270"]!![0]).map { f ->
                    com.upmera.camera.edit.MlKit.FoundFace(android.graphics.Rect(60, 60, 180, 200), f.subList(6, 14).toFloatArray(), 0.9f, 0.9f)
                }
            }) { l -> l.map { floatArrayOf(1f, 0f, 0f) } }
            assertEquals(1, one.use { library.add(a.id, listOf(solo), it) {} }.added)
            val more = library.add(a.id, listOf(uri("both"), uri("open"), uri("closed"), uri("stranger"), solo), s) {}
            assertEquals("$more", com.upmera.camera.gallery.AddResult(added = 2, twice = 1, notSmiling = 1, somebodyElse = 1), more)
        }
        rule.setContent { UpmeraTheme { com.upmera.camera.ui.SmileLibraryScreen(emptyList(), {}, make) } }
        waitForText("사람 추가 (2/10)")
        shot("library")
        rule.runOnUiThread { library.person(a.id)!!.let { p -> library.remove(a.id, listOf(p.smiles[2])) } }
        val used = library.person(a.id)!!.smiles[1]
        rule.runOnUiThread { library.countUse(used.id); library.countUse(used.id) }
        rule.onNodeWithText("나").performClick()
        waitForText("2번 사용")
        shot("library_person")
        rule.onNodeWithText("아직 안 씀").performClick()
        shot("library_wrong")
        rule.onNodeWithText("내가 아님 · 1장 삭제").performClick()
        waitForText("다시 넣지 않아요")
        // The one left has the same face, so it is pointed out; keep it.
        rule.onNodeWithText("선택 해제").assertDoesNotExist()
        val again = com.upmera.camera.gallery.SmileLibrary.reopen(rule.activity)
        assertEquals(listOf("유리" to 2, "나" to 1), again.people.map { it.name to it.smiles.size })
        assertEquals(2, again.person(a.id)!!.smiles[0].used)
        assertEquals(1, again.person(a.id)!!.strangers.size)
        assertEquals("files of removed smiles are gone", 3, File(rule.activity.noBackupFilesDir, "smiles").listFiles()!!.count { it.extension == "jpg" })
        repeat(8) { assertNotNull(library.addPerson("사람$it")) }
        assertEquals("10명까지 넣을 수 있어요", library.problem("열한번째"))
        rule.runOnUiThread { library.people.filter { it.id != a.id }.forEach { library.removePerson(it.id) } }
    }

    /** The best smile of the library next to the open photo; saving counts as use. */
    @Test
    fun libraryOffersTheBestSmile() {
        val dir = File("/data/local/tmp/smile")
        val make = fakeSearch()
        val library = com.upmera.camera.gallery.SmileLibrary.get(rule.activity)
        rule.runOnUiThread { library.people.forEach { library.removePerson(it.id) } }
        val c = library.addPerson("유리")!!
        make(rule.activity).use { library.add(c.id, listOf(Uri.fromFile(File(dir, "stranger.jpg"))), it) {} }
        val open = GalleryItem(Uri.fromFile(File(dir, "onlya.jpg")), "image/jpeg", false, "onlya", 1_798_000_000_000, "앨범")
        val media = MediaLibrary(rule.activity)
        rule.setContent {
            UpmeraTheme {
                com.upmera.camera.ui.SmileScreen(open, listOf(open), emptyList(), media, GalleryActions(rule.activity, { _, _ -> }, media), {}, {}, makeSearch = make)
            }
        }
        rule.waitUntil(60_000) { rule.onAllNodes(hasContentDescription("얼굴 2")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("얼굴 1").performClick()
        rule.onNodeWithText("미소 모음과 비교").performClick()
        waitForText("누구인가요") // a face the library doesn't know
        rule.onNodeWithText("취소").performClick()
        rule.onNodeWithContentDescription("얼굴 1").performClick()
        rule.onNodeWithContentDescription("얼굴 2").performClick()
        rule.onNodeWithText("미소 모음과 비교").performClick()
        rule.waitUntil(60_000) { runCatching { rule.onNodeWithText("새 사진으로 저장").assertIsEnabled() }.isSuccess }
        rule.onNodeWithText("각도 잘 맞음").assertExists()
        shot("library_side")
        rule.onNodeWithText("새 사진으로 저장").performClick()
        waitForText("저장했어요")
        rule.activity.contentResolver.delete(media.load().maxBy { it.modified }.uri, null, null)
        assertEquals(1, library.person(c.id)!!.smiles[0].used)
        rule.runOnUiThread { library.people.forEach { library.removePerson(it.id) } }
    }

    /** The real network on real faces: two photos of one person are alike, another person is not. */
    @Test
    fun facePrintsTellPeopleApart() {
        val known = smileFaces()
        com.upmera.camera.face.FacePrint(rule.activity).use { prints ->
            fun faces(name: String) = com.upmera.camera.edit.PhotoFiles.load(rule.activity, Uri.fromFile(File("/data/local/tmp/smile/$name.jpg"))).let { b ->
                known["${b.width}x${b.height}"]!!.associate { f -> f[14].toInt() to prints.align(b, f.subList(6, 14).toFloatArray()) }
            }
            val open = faces("open")
            val both = faces("both")
            val (a1, a2, b1) = prints.of(listOf(open[0]!!, both[0]!!, open[1]!!))
            val same = com.upmera.camera.face.FaceMath.similarityScore(a1, a2)
            val other = com.upmera.camera.face.FaceMath.similarityScore(a1, b1)
            println("UPMERA same $same other $other")
            assertTrue("same $same other $other", same > 0.4f && other < 0.33f)
        }
    }

    /** The screen on real photos. Finding and telling apart faces is replaced: see [facePrintsTellPeopleApart]. */
    @Test
    fun findsTheBestSmileOfTheSamePeople() {
        val dir = File("/data/local/tmp/smile")
        val make = fakeSearch()
        val day = 1_798_000_000_000
        fun item(name: String, minutes: Int) = GalleryItem(Uri.fromFile(File(dir, "$name.jpg")), "image/jpeg", false, name, day + minutes * 60_000L, "앨범")
        val open = item("open", 0)
        val all = listOf(item("both", 1), item("onlya", 2), open, item("stranger", -3), item("closed", -5), item("far", 50))
        val library = MediaLibrary(rule.activity)
        rule.setContent {
            UpmeraTheme {
                com.upmera.camera.ui.SmileScreen(
                    open, all, emptyList(), library, GalleryActions(rule.activity, { _, _ -> }, library), {}, {},
                    makeSearch = make,
                )
            }
        }
        runCatching { rule.waitUntil(180_000) { rule.onAllNodes(hasContentDescription("얼굴 2")).fetchSemanticsNodes().isNotEmpty() } }
            .onFailure { shot("smile_stuck"); throw it }
        rule.onNodeWithText("찾기").assertIsNotEnabled()
        rule.onNodeWithContentDescription("얼굴 1").performClick()
        rule.onNodeWithText("찾기").performClick()
        waitForText("잘 웃은 순서")
        // One person: the biggest laugh first, the stranger nowhere.
        rule.onNodeWithContentDescription("1번째 onlya").assertExists()
        rule.onNodeWithContentDescription("2번째 both").assertExists()
        assertTrue(rule.onAllNodes(hasContentDescription("stranger", substring = true)).fetchSemanticsNodes().isEmpty())
        shot("smile_one")
        // Two people: only photos with both, and closed eyes come later.
        rule.onNodeWithContentDescription("얼굴 2").performClick()
        rule.onNodeWithText("찾기").performClick()
        waitForText("잘 웃은 순서")
        rule.onNodeWithContentDescription("1번째 both").assertExists()
        rule.onNodeWithContentDescription("2번째 closed").assertExists()
        rule.onNodeWithText("눈 안 보임", substring = true).assertExists()
        assertTrue(rule.onAllNodes(hasContentDescription("onlya", substring = true)).fetchSemanticsNodes().isEmpty())
        shot("smile_two")
        rule.onNodeWithText("나란히 보기").performClick()
        rule.waitUntil(60_000) { rule.onAllNodes(hasContentDescription("지금 사진과 웃는 사진")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        shot("side_two")
        rule.onNodeWithContentDescription("오른쪽 closed").performClick()
        rule.waitUntil(60_000) { runCatching { rule.onNodeWithText("새 사진으로 저장").assertIsEnabled() }.isSuccess }
        rule.onNodeWithText("새 사진으로 저장").performClick()
        waitForText("저장했어요")
        val made = library.load().maxBy { it.modified }
        assertEquals(1812 to 2212, made.width to made.height)
        rule.activity.contentResolver.delete(made.uri, null, null)
        rule.onAllNodes(hasContentDescription("뒤로"))[1].performClick() // the search below has one too
        rule.onNodeWithText("새 사진으로 저장").assertDoesNotExist()
        rule.onNodeWithContentDescription("1번째 both").performClick()
        rule.onNodeWithText("편집").assertExists()
        rule.onNodeWithText("웃는 얼굴").assertDoesNotExist()
        shot("smile_open")
    }

    @Test
    fun swipingShowsTheNextPhoto() {
        val items = (0..4).map {
            GalleryItem(file("p$it.jpg", scene(ball = it % 2 == 0)), "image/jpeg", false, "p$it.jpg", 1_798_000_000_000 - it * 86_400_000L, "앨범$it")
        }
        val library = MediaLibrary(rule.activity)
        rule.setContent {
            UpmeraTheme {
                PhotoViewer(items, items[1].uri, false, emptyList(), library, GalleryActions(rule.activity, { _, _ -> }, library), {}, {}, all = items)
            }
        }
        waitForText("앨범1")
        rule.onNodeWithText("웃는 얼굴").assertExists()
        rule.waitForIdle()
        shot("viewer")
        rule.onRoot().performTouchInput { swipeLeft(startX = right * 0.9f, endX = right * 0.1f) }
        waitForText("앨범2")
        rule.onNodeWithContentDescription("더보기").performClick()
        rule.onNodeWithText("상세 정보").performClick()
        waitForText("p2.jpg")
        assertNotNull(rule.onNodeWithText("닫기"))
    }

    @Test
    fun faceVideoFileIsPlayable() {
        val out = File(rule.activity.cacheDir, "v.mp4")
        com.upmera.camera.video.Mp4Writer(out, 160, 96, 30).use { w ->
            for (c in listOf(Color.RED, Color.GREEN, Color.BLUE)) {
                w.add(Bitmap.createBitmap(160, 96, Bitmap.Config.ARGB_8888).also { it.eraseColor(c) }, repeat = 10)
            }
            w.finish()
        }
        val r = android.media.MediaMetadataRetriever().apply { setDataSource(out.path) }
        val ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("$ms", ms in 900L..1100L)
        for ((at, want) in listOf(100_000L to Color.RED, 500_000L to Color.GREEN, 850_000L to Color.BLUE)) {
            val got = r.getFrameAtTime(at, android.media.MediaMetadataRetriever.OPTION_CLOSEST)!!.getPixel(80, 48)
            for (c in listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)) {
                assertTrue("$at ${Integer.toHexString(got)}", kotlin.math.abs(c(got) - c(want)) < 50)
            }
        }
    }

    @Test
    fun videoFramePutsTheEyesInPlace() {
        // Blue dots where the eyes and mouth corners are, on a turned face.
        val photo = scene(ball = false)
        val face = floatArrayOf(300f, 220f, 400f, 180f, 340f, 330f, 420f, 300f)
        Canvas(photo).apply { for (i in 0 until 8 step 2) drawCircle(face[i], face[i + 1], 12f, Paint().apply { color = Color.WHITE }) }
        val out = com.upmera.camera.video.FaceVideo(rule.activity).render(photo, face, "2026. 12. 31.")
        val t = com.upmera.camera.video.FaceVideoMath.TARGET
        for (i in 0 until 4 step 2) assertTrue(Color.red(out.getPixel(t[i].toInt(), t[i + 1].toInt())) > 200)
        assertEquals(255, Color.alpha(out.getPixel(0, 0)))
    }

    @Test
    fun blurKeepsTheSubjectAndMosaicHidesDetail() {
        val photo = scene()
        val mask = FloatArray(800 * 600) { if (it % 800 in 340..460 && it / 800 in 240..360) 1f else 0f }
        val blurred = com.upmera.camera.edit.BackgroundBlur.blend(photo, photo, mask, 20)
        assertEquals(Color.RED, blurred.getPixel(400, 300))
        assertTrue("blue ball is blurred", Color.blue(blurred.getPixel(60, 60)) < 250)

        val stripes = Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888)
        for (x in 0 until 900) for (y in 0 until 900) stripes.setPixel(x, y, if (x / 3 % 2 == 0) Color.BLACK else Color.WHITE)
        val marked = com.upmera.camera.edit.Markup(stripes).render(
            listOf(
                com.upmera.camera.edit.Mark.MosaicArea(android.graphics.RectF(200f, 200f, 500f, 500f)),
                com.upmera.camera.edit.Mark.Words("안녕", 700f, 700f, 120f, Color.RED),
            ),
        )
        val inside = (300 until 400).map { Color.red(marked.getPixel(it, 350)) }
        assertTrue("$inside", inside.max() - inside.min() < 60)
        assertEquals(stripes.getPixel(100, 100), marked.getPixel(100, 100))
        assertTrue("text drawn", (600 until 800).any { marked.getPixel(it, 700) == Color.RED })
    }

    @Test
    fun markupScreen() {
        val uri = file("scene.jpg", scene())
        rule.setContent { UpmeraTheme { EditorScreen(uri, {}, {}) } }
        rule.waitUntil(180_000) { runCatching { rule.onNodeWithText("선명하게").assertIsEnabled() }.isSuccess }
        rule.onNodeWithText("글씨·모자이크").performScrollTo().performClick()
        waitForText("한 손가락으로")
        fun drag() = rule.onRoot().performTouchInput {
            down(center); moveBy(androidx.compose.ui.geometry.Offset(80f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(80f, 60f)); up()
        }
        drag()
        rule.onNodeWithText("모자이크").performClick()
        rule.onRoot().performTouchInput { down(center - androidx.compose.ui.geometry.Offset(0f, 250f)); moveBy(androidx.compose.ui.geometry.Offset(60f, 10f)); up() }
        shot("markup")
        rule.onNodeWithText("적용").performClick()
        rule.waitUntil(180_000) { rule.onAllNodes(hasText("적용")).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("저장").assertIsEnabled()
        // No Play services here: the tool must say so instead of crashing.
        rule.onNodeWithText("배경 흐리게").performScrollTo().performClick()
        rule.waitUntil(180_000) { rule.onAllNodes(hasText("못했어요", substring = true)).fetchSemanticsNodes().isNotEmpty() || rule.onAllNodes(hasText("받는 중", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        shot("blur")
    }

    @Test
    fun faceVideoAndCleanupScreens() {
        val now = 1_798_000_000_000
        val items = (0..3).map {
            GalleryItem(file("c$it.jpg", scene()), "image/jpeg", false, "c$it.jpg", now - it * 1_000L, "앨범", bytes = 2_000_000)
        }
        val video = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent {
            UpmeraTheme {
                if (video.value) com.upmera.camera.ui.FaceVideoScreen(items, picked = true, {}, {})
                else com.upmera.camera.ui.CleanupScreen(items, actions {}, {})
            }
        }
        waitForText("사진 4장")
        shot("facevideo")
        rule.onNodeWithText("영상 만들기").performScrollTo().performClick()
        waitForText("못했어요") // no Play services here
        video.value = false
        waitForText("날짜 골라 조사")
    }

    @Test
    fun trashShowsDaysLeftAndCanBeEmptied() {
        val library = MediaLibrary(rule.activity)
        assertEquals(0, library.copy(listOf(GalleryItem(file("t.jpg", scene()), "image/jpeg", false, "t.jpg")), "Pictures/UpmeraTrash/"))
        val mine = library.load().first { it.folder == "Pictures/UpmeraTrash/" }
        try {
            // An app may move its own photos to the trash without asking.
            rule.activity.contentResolver.update(mine.uri, android.content.ContentValues().apply { put("is_trashed", 1) }, null, null)
            val gone = library.load(trash = true).first { it.uri == mine.uri }
            assertTrue("${gone.expiresAt}", com.upmera.camera.gallery.GalleryText.daysLeft(gone.expiresAt) in 29..31)
            rule.setContent { UpmeraTheme { com.upmera.camera.ui.UpGalleryScreen({}, {}) } }
            waitForText("즐겨찾기")
            rule.onNodeWithText("휴지통").performClick()
            waitForText("휴지통 비우기")
            waitForText("일 남음")
            Thread.sleep(2_000)
            shot("trash")
        } finally {
            rule.activity.contentResolver.delete(mine.uri, null, null)
        }
    }

    @Test
    fun turningAPhotoKeepsItsDayAndUpdatesItsPicture() {
        val library = MediaLibrary(rule.activity)
        assertEquals(0, library.copy(listOf(GalleryItem(file("r.jpg", scene()), "image/jpeg", false, "r.jpg")), "Pictures/UpmeraTurn/"))
        val before = library.load().first { it.folder == "Pictures/UpmeraTurn/" }
        try {
            Thread.sleep(1_100) // file dates have whole seconds
            assertEquals(emptyList<GalleryItem>(), library.rotate(listOf(before)) { 90 })
            val after = library.load().first { it.uri == before.uri }
            val photo = com.upmera.camera.edit.PhotoFiles.load(rule.activity, after.uri)
            assertEquals(600 to 800, photo.width to photo.height)
            // The blue ball was top left; clockwise it goes to the top right.
            assertTrue(Color.blue(photo.getPixel(540, 60)) > 200)
            assertEquals(before.day, after.day)
            assertTrue(after.modified > before.modified)
            val thumb = rule.activity.contentResolver.loadThumbnail(after.uri, android.util.Size(200, 200), null)
            assertTrue("${thumb.width}x${thumb.height}", thumb.height > thumb.width)
            // Once more by 270: back to how it was, now starting from an existing note.
            assertEquals(emptyList<GalleryItem>(), library.rotate(listOf(after)) { 270 })
            com.upmera.camera.edit.PhotoFiles.load(rule.activity, after.uri).let {
                assertEquals(800 to 600, it.width to it.height)
                assertTrue(Color.blue(it.getPixel(60, 60)) > 200)
            }
            assertEquals(listOf(before.copy(video = true)), library.rotate(listOf(before.copy(video = true))) { 90 })
        } finally {
            rule.activity.contentResolver.delete(before.uri, null, null)
        }
    }

    /** Thrown away while cleaning up: a small line under its day, also when the day has nothing else. */
    @Test
    fun cleanedPhotosShowAsASmallBundle() {
        val library = MediaLibrary(rule.activity)
        val from = (0..2).map { GalleryItem(file("b$it.jpg", scene(ball = it > 0)), "image/jpeg", false, "b$it.jpg") }
        assertEquals(0, library.copy(from, "Pictures/UpmeraBundle/"))
        val mine = library.load().filter { it.folder == "Pictures/UpmeraBundle/" }
        val prefs = com.upmera.camera.ui.GalleryPrefs(rule.activity)
        try {
            mine.take(2).forEach { rule.activity.contentResolver.update(it.uri, android.content.ContentValues().apply { put("is_trashed", 1) }, null, null) }
            prefs.cleaned = mine.take(2).map { it.uri.toString() }.toSet() + "content://gone"
            rule.setContent { UpmeraTheme { com.upmera.camera.ui.UpGalleryScreen({}, {}) } }
            waitForText("정리한 사진 2장")
            Thread.sleep(3_000)
            shot("bundle")
            assertEquals("photos gone for good are forgotten", 2, prefs.cleaned.size)
            rule.onNodeWithText("정리한 사진 2장").performClick()
            waitForText("완전히 삭제")
            waitForText("복원")
        } finally {
            prefs.cleaned = emptySet()
            mine.forEach { rule.activity.contentResolver.delete(it.uri, null, null) }
        }
    }

    /** The real network on a real photo; its file must be in place (pushed before the test). */
    @Test
    fun findsSidewaysPhotos() {
        val photo = android.graphics.BitmapFactory.decodeFile("/data/local/tmp/upright.jpg")
        com.upmera.camera.gallery.OrientationFinder.open(rule.activity).use { finder ->
            assertEquals(0, finder.fix(photo))
            assertEquals(270, finder.fix(PhotoOps.turned(photo)))
        }
    }

    /** Hold one photo and slide over the next ones, then tap one off and slide back. */
    @Test
    fun holdingAndSlidingSelectsMany() {
        val library = MediaLibrary(rule.activity)
        val from = (0 until 8).map { GalleryItem(file("m$it.jpg", scene(ball = it % 2 == 0)), "image/jpeg", false, "m$it.jpg") }
        assertEquals(0, library.copy(from, "Pictures/UpmeraMany/"))
        val mine = library.load().filter { it.folder == "Pictures/UpmeraMany/" }
        com.upmera.camera.ui.GalleryPrefs(rule.activity).columns = 4
        try {
            rule.setContent { UpmeraTheme { com.upmera.camera.ui.UpGalleryScreen({}, {}) } }
            waitForText("오늘")
            Thread.sleep(3_000)
            val cell = rule.activity.window.decorView.width / 4f
            rule.onRoot().performTouchInput {
                val y = 56.dp.toPx() + 41.dp.toPx() + cell / 2
                down(androidx.compose.ui.geometry.Offset(cell / 2, y))
                advanceEventTime(700)
                moveTo(androidx.compose.ui.geometry.Offset(cell * 1.5f, y))
                moveTo(androidx.compose.ui.geometry.Offset(cell * 2.5f, y))
            }
            waitForText("3개 선택")
            shot("dragselect")
            rule.onRoot().performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, cell)) } // the row below
            waitForText("7개 선택")
            rule.onRoot().performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(-cell, -cell)); up() }
            waitForText("2개 선택")
            // A plain tap still adds one photo.
            rule.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(cell * 3.5f, 97.dp.toPx() + cell / 2)) }
            waitForText("3개 선택")
        } finally {
            mine.forEach { rule.activity.contentResolver.delete(it.uri, null, null) }
        }
    }

    /** The real background job: past days only, finds the blurry photo, remembers, notifies and ends. */
    @Test
    fun backgroundScanRemembersPastDaysAndStops() {
        val store = com.upmera.camera.gallery.CleanupStore.get(rule.activity)
        store.clear()
        val library = MediaLibrary(rule.activity)
        val notices = rule.activity.getSystemService(android.app.NotificationManager::class.java)
        notices.cancelAll()
        // Two photos of different days, so faces need not be compared: one sharp, one shaken.
        val sharp = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888).also { b ->
            val r = java.util.Random(1)
            Canvas(b).apply {
                drawColor(Color.GRAY)
                repeat(900) { drawRect(r.nextInt(1200).toFloat(), r.nextInt(900).toFloat(), r.nextInt(1200).toFloat(), r.nextInt(900).toFloat(), Paint().apply { color = r.nextInt() or (0xFF shl 24); strokeWidth = 3f; style = Paint.Style.STROKE }) }
            }
        }
        val shaken = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(sharp, 75, 56, true), 1200, 900, true)
        val days = listOf(40L, 60L).map { java.time.LocalDate.now().minusDays(it) }
        val sources = listOf(sharp, shaken).mapIndexed { i, b ->
            val uri = file("day$i.jpg", b)
            androidx.exifinterface.media.ExifInterface(File(uri.path!!)).apply {
                setAttribute("DateTimeOriginal", "%04d:%02d:%02d 12:00:00".format(days[i].year, days[i].monthValue, days[i].dayOfMonth))
                setAttribute("OffsetTimeOriginal", "+00:00")
                saveAttributes()
            }
            GalleryItem(uri, "image/jpeg", false, "day$i.jpg")
        }
        assertEquals(0, library.copy(sources, "Pictures/UpmeraOld/"))
        val mine = library.load().filter { it.folder == "Pictures/UpmeraOld/" }
        try {
            assertEquals(days, mine.map { it.day })
            com.upmera.camera.gallery.CleanupScan.start(rule.activity, onlyCharging = false)
            rule.waitUntil(500_000) { notices.activeNotifications.isNotEmpty() } // the orientation network is slow on an emulator
            assertTrue(store.records.value.keys.containsAll(days))
            assertTrue(java.time.LocalDate.now() !in store.records.value)
            assertEquals(emptyList<String>(), store.records.value[days[0]]!!.blurry)
            assertEquals(listOf(mine[1].uri.toString()), store.records.value[days[1]]!!.blurry)
            assertTrue(notices.activeNotifications[0].notification.extras.getString("android.text")!!.startsWith("흐린 사진 1장"))
            assertNotNull(store.records.value[days[0]]!!.turned)
            rule.waitUntil(30_000) {
                androidx.work.WorkManager.getInstance(rule.activity).getWorkInfosForUniqueWork("similar-photos").get().all { it.state.isFinished }
            }

            var trashed: List<GalleryItem> = emptyList()
            rule.setContent { UpmeraTheme { com.upmera.camera.ui.CleanupScreen(library.load(), actions { trashed = it }, {}) } }
            waitForText("흔들렸거나")
            rule.onNodeWithText("흔들렸거나", substring = true).performClick()
            waitForText("0장 휴지통으로") // nothing is chosen for the user
            Thread.sleep(2_000)
            shot("blurry")
            rule.onNodeWithContentDescription("버릴 사진으로 고르기").performClick()
            rule.onNodeWithText("1장 휴지통으로").performClick()
            assertEquals(listOf(mine[1].uri), trashed.map { it.uri })
            val big = androidx.compose.ui.test.SemanticsMatcher("opens big") {
                it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "크게 보기"
            }
            rule.onNode(big).performClick()
            waitForText("1 / 1 · 흐림")
            rule.onRoot().performTouchInput {
                swipe(androidx.compose.ui.geometry.Offset(centerX, centerY - 200f), androidx.compose.ui.geometry.Offset(centerX, centerY + 180f), 250)
            }
            waitForText("흐린 사진이 없어요")
        } finally {
            notices.cancelAll()
            store.clear()
            mine.forEach { rule.activity.contentResolver.delete(it.uri, null, null) }
        }
    }

    /** Takes three alike photos and one other from the real storage through scan, store, ranking and screen. */
    @Test
    fun cleanupFindsAndRemembersADay() {
        val store = com.upmera.camera.gallery.CleanupStore.get(rule.activity)
        store.clear()
        val library = MediaLibrary(rule.activity)
        val stripes = scene().also { b -> Canvas(b).apply { for (x in 0 until 800 step 160) drawRect(x.toFloat(), 0f, x + 80f, 600f, Paint().apply { color = Color.WHITE }) } }
        val shots = listOf(stripes, stripes, scene(ball = false), stripes)
        val from = shots.mapIndexed { i, b -> GalleryItem(file("s$i.jpg", b), "image/jpeg", false, "s$i.jpg") }
        assertEquals(0, library.copy(from, "Pictures/UpmeraSimilar/"))
        val noon = java.time.LocalDate.now().minusDays(3).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val mine = library.load().filter { it.folder == "Pictures/UpmeraSimilar/" }.sortedBy { it.name }
            .mapIndexed { i, it -> it.copy(takenAt = noon + i * 2_000L, bytes = 1_000_000) }
        try {
            val groups = com.upmera.camera.gallery.SimilarPhotos.scanDay(rule.activity, mine, eyes = { null })
            assertEquals(listOf(setOf("s0.jpg", "s1.jpg", "s3.jpg")), groups.map { g -> g.items.map { it.name }.toSet() })
            val day = mine[0].day
            val saved = com.upmera.camera.gallery.SavedGroup(groups[0].items.map { it.uri.toString() }, 1, listOf(null, null, "흐림"))
            store.save(listOf(com.upmera.camera.gallery.DayRecord(day, 1L shl 40, listOf(saved), false)))
            assertEquals(listOf(saved), com.upmera.camera.gallery.CleanupStore.decode(com.upmera.camera.gallery.CleanupStore.encode(listOf(saved))))

            var trashed: List<GalleryItem> = emptyList()
            rule.setContent { UpmeraTheme { com.upmera.camera.ui.CleanupScreen(mine, actions { trashed = it }, {}) } }
            waitForText("조사를 마쳤어요") // the only past day is known, so nothing is left to do
            waitForText("먼저 정리하면 좋은 날")
            Thread.sleep(2_000)
            shot("cleanup")
            rule.onNodeWithText("비슷한 사진 1묶음", substring = true).performClick()
            waitForText("추천")
            Thread.sleep(2_000)
            shot("cleanup_day")
            rule.onNodeWithText("흐림").assertExists()
            // Big view: opens on the tapped photo, swipes within the group, decides, closes.
            val big = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("opens big") {
                it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "크게 보기"
            })
            assertEquals(3, big.fetchSemanticsNodes().size)
            big[0].performClick()
            waitForText("1 / 3")
            // Up trashes, down keeps, and the next photo comes without asking.
            fun swipe(up: Boolean) = rule.onRoot().performTouchInput {
                val y = centerY - 200f
                swipe(androidx.compose.ui.geometry.Offset(centerX, y), androidx.compose.ui.geometry.Offset(centerX, if (up) y - 380f else y + 380f), 250)
            }
            swipe(up = true)
            waitForText("2 / 3 · 추천")
            rule.onNodeWithText("버렸어요").assertExists()
            swipe(up = true)
            waitForText("3 / 3")
            rule.onNodeWithText("취소").performClick() // the suggested one was a mistake
            waitForText("2 / 3 · 추천")
            rule.onNodeWithText("✓ 남기기").assertExists()
            // Going back must not bring up the photo thrown away first.
            fun back() = rule.onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(right * 0.1f, centerY - 200f), androidx.compose.ui.geometry.Offset(right * 0.9f, centerY - 200f), 250) }
            back()
            rule.waitForIdle()
            rule.onNodeWithText("2 / 3 · 추천").assertExists()
            Thread.sleep(1_500)
            shot("cleanup_big")
            swipe(up = false)
            waitForText("3 / 3")
            rule.onNodeWithText("남겼어요").assertExists()
            back() // a photo that was kept can be looked at again
            waitForText("2 / 3 · 추천")
            rule.onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(right * 0.9f, centerY - 200f), androidx.compose.ui.geometry.Offset(right * 0.1f, centerY - 200f), 250) }
            waitForText("3 / 3")
            swipe(up = false) // the last one: back to the list
            waitForText("1장 휴지통으로")
            rule.onNodeWithText("1장 휴지통으로", substring = true).performClick()
            assertEquals(1, trashed.size)
            rule.onNodeWithText("모두 남기기").performClick()
            waitForText("정리할 비슷한 사진이 없어요")
        } finally {
            store.clear()
            mine.forEach { rule.activity.contentResolver.delete(it.uri, null, null) }
        }
    }

    /** Uses the real photo storage; needs the photo permission (adb install -g). */
    @Test
    fun galleryShowsAlbumsAndChangesFiles() {
        val library = MediaLibrary(rule.activity)
        val source = file("own.jpg", scene())
        val own = GalleryItem(source, "image/jpeg", false, "upmera_test.jpg")
        val before = library.load().size
        assertEquals(0, library.copy(listOf(own), "Pictures/UpmeraTest/"))
        val added = library.load().first { it.folder == "Pictures/UpmeraTest/" }
        try {
            assertEquals(before + 1, library.load().size)
            assertTrue(library.rename(added, "새 이름"))
            assertEquals(0, library.move(listOf(added), "Pictures/UpmeraTest2/"))
            val now = library.load().first { it.uri == added.uri }
            assertEquals("새 이름.jpg" to "UpmeraTest2", now.name to now.album)
            assertTrue(library.details(now).any { it.second.contains("800×600") })
            assertTrue(library.albums(library.load()).any { it.name == "UpmeraTest2" && it.count == 1 })
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                assertNotNull(library.trash(listOf(now.uri), true))
                assertNotNull(library.favorite(listOf(now.uri), true))
            }

            rule.setContent { UpmeraTheme { com.upmera.camera.ui.UpGalleryScreen({}, {}) } }
            waitForText("오늘")
            Thread.sleep(4_000) // thumbnails
            shot("gallery")
            rule.onNodeWithText("앨범").performClick()
            waitForText("UpmeraTest2")
            Thread.sleep(2_000)
            shot("albums")
            rule.onNodeWithText("UpmeraTest2").performClick()
            waitForText("오늘")
            rule.onNodeWithContentDescription("검색").performClick()
            waitForText("날짜, 앨범, 파일 이름")
            rule.onNodeWithText("휴지통").performClick()
            waitForText("휴지통이 비어")
            rule.onNodeWithContentDescription("더보기").performClick()
            rule.onNodeWithText("설정·업데이트").performClick()
            waitForText("현재 버전 " + BuildConfig.VERSION_NAME)
            rule.onNodeWithText("5장").performScrollTo().performClick()
            rule.onNodeWithText("위로 버리기 · 아래로 남기기").performScrollTo()
            shot("settings")
            rule.onNodeWithText("위로 남기기 · 아래로 버리기").performClick()
            assertEquals(false, com.upmera.camera.ui.GalleryPrefs(rule.activity).swipeUpTrashes)
            com.upmera.camera.ui.GalleryPrefs(rule.activity).swipeUpTrashes = true
            assertEquals(5, rule.activity.getSharedPreferences("gallery", 0).getInt("columns", 0))
            rule.onNodeWithText("키 넣기").performScrollTo().performClick()
            waitForText("키 만들러 가기")
        } finally {
            rule.activity.contentResolver.delete(added.uri, null, null)
        }
    }
}
