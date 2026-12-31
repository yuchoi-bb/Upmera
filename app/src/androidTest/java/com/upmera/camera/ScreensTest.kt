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
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.graphics.asAndroidBitmap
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
        val b = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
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

        for (tool in listOf("선명하게", "자르기·회전", "밝기·색", "필터")) {
            rule.onNodeWithText(tool).performScrollTo().performClick()
            rule.waitForIdle()
            when (tool) {
                "자르기·회전" -> {
                    rule.onNodeWithText("1:1").performScrollTo().performClick()
                    shot("crop")
                }
                "필터" -> rule.onNodeWithText("흑백").performScrollTo().performClick()
                "밝기·색" -> rule.onNodeWithText("밝기").assertExists()
            }
            shot("tool_${tool.take(2)}")
            if (tool == "밝기·색") { rule.onNodeWithText("취소").performClick(); continue }
            rule.onNodeWithText("적용").performClick()
            rule.waitUntil(180_000) { rule.onAllNodes(hasText("적용")).fetchSemanticsNodes().isEmpty() }
        }
        rule.onNodeWithText("저장").assertIsEnabled()
        shot("edited")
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

    @Test
    fun swipingShowsTheNextPhoto() {
        val items = (0..4).map {
            GalleryItem(file("p$it.jpg", scene(ball = it % 2 == 0)), "image/jpeg", false, "p$it.jpg", 1_798_000_000_000 - it * 86_400_000L, "앨범$it")
        }
        val library = MediaLibrary(rule.activity)
        rule.setContent {
            UpmeraTheme {
                PhotoViewer(items, items[1].uri, false, emptyList(), library, GalleryActions(rule.activity, { _, _ -> }, library), {}, {})
            }
        }
        waitForText("앨범1")
        rule.waitForIdle()
        shot("viewer")
        rule.onRoot().performTouchInput { swipeLeft(startX = right * 0.9f, endX = right * 0.1f) }
        waitForText("앨범2")
        rule.onNodeWithContentDescription("더보기").performClick()
        rule.onNodeWithText("상세 정보").performClick()
        waitForText("p2.jpg")
        assertNotNull(rule.onNodeWithText("닫기"))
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
        } finally {
            rule.activity.contentResolver.delete(added.uri, null, null)
        }
    }
}
