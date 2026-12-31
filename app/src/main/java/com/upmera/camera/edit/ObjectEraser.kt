package com.upmera.camera.edit

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.upmera.camera.camera.WideCrop
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** One highlighter stroke in photo pixels: x0, y0, x1, y1, … */
class Stroke(val points: List<Float>, val width: Float)

/** Removes what was painted from a photo with Gemini. All calls block. */
class ObjectEraser(private val gemini: PictureEditor) {

    /**
     * Only the surroundings of the painted area are sent, and only the erased area is
     * taken from the answer; every other pixel stays as it was.
     */
    fun erase(photo: Bitmap, strokes: List<Stroke>): Bitmap {
        val crop = EraseMath.cropFor(bounds(strokes, photo), photo.width, photo.height)
        val box = crop.box
        val scale = (SEND_SIDE.toFloat() / max(box.width, box.height)).coerceAtMost(1f)
        val sent = scaled(photo, box, (box.width * scale).roundToInt(), (box.height * scale).roundToInt())

        // Everything below works on a coarse grid over the crop.
        val cell = max(box.width, box.height).toFloat() / GRID
        val w = (box.width / cell).roundToInt().coerceAtLeast(1)
        val h = (box.height / cell).roundToInt().coerceAtLeast(1)
        val mask = EraseMath.fillHoles(paintedCells(strokes, box, w, h), w, h)

        val marked = sent.copy(Bitmap.Config.ARGB_8888, true)
        val highlight = Bitmap.createBitmap(IntArray(w * h) { if (mask[it]) MARK else 0 }, w, h, Bitmap.Config.ARGB_8888)
        Canvas(marked).drawBitmap(highlight, null, Rect(0, 0, marked.width, marked.height), Paint(Paint.FILTER_BITMAP_FLAG))

        val answer = gemini.edit(PROMPT, listOf(sent, marked), crop.ratio)

        val before = cells(sent, w, h)
        val after = cells(answer, w, h)
        val diff = EraseMath.difference(before, after, w, h)
        val changed = mask.indices.filter { mask[it] }.map { diff[it] }.average()
        if (changed < 3.0) throw GeminiException("지워지지 않았어요. 지울 부분을 조금 더 넓게 칠해 주세요")

        val area = EraseMath.grow(mask, diff, w, h, reach = GRID / 5)
        val alpha = EraseMath.soften(area, w, h, spread = 2, fade = 2)
        val shift = EraseMath.colorShift(before, after, area)

        val out = photo.copy(Bitmap.Config.ARGB_8888, true)
        val target = RectF(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat())
        val alphaMap = Bitmap.createBitmap(
            IntArray(w * h) { Color.argb((alpha[it] * 255).roundToInt().coerceIn(0, 255), 0, 0, 0) },
            w, h, Bitmap.Config.ARGB_8888,
        )
        Canvas(out).apply {
            val layer = saveLayer(target, null)
            drawBitmap(
                answer, null, target,
                Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(
                        ColorMatrix(
                            floatArrayOf(
                                1f, 0f, 0f, 0f, shift[0],
                                0f, 1f, 0f, 0f, shift[1],
                                0f, 0f, 1f, 0f, shift[2],
                                0f, 0f, 0f, 1f, 0f,
                            ),
                        ),
                    )
                },
            )
            drawBitmap(
                alphaMap, null, target,
                Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) },
            )
            restoreToCount(layer)
        }
        return out
    }

    private fun bounds(strokes: List<Stroke>, photo: Bitmap): Box {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = 0f; var b = 0f
        for (s in strokes) for (i in s.points.indices step 2) {
            l = minOf(l, s.points[i] - s.width / 2); r = maxOf(r, s.points[i] + s.width / 2)
            t = minOf(t, s.points[i + 1] - s.width / 2); b = maxOf(b, s.points[i + 1] + s.width / 2)
        }
        val left = l.toInt().coerceIn(0, photo.width - 1)
        val top = t.toInt().coerceIn(0, photo.height - 1)
        return Box(left, top, r.toInt().coerceIn(left + 1, photo.width), b.toInt().coerceIn(top + 1, photo.height))
    }

    private fun paintedCells(strokes: List<Stroke>, box: Box, w: Int, h: Int): BooleanArray {
        val map = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(map).apply {
            scale(w.toFloat() / box.width, h.toFloat() / box.height)
            translate(-box.left.toFloat(), -box.top.toFloat())
        }
        val paint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        strokes.forEach { s ->
            paint.strokeWidth = s.width
            canvas.drawPath(s.toPath(), paint)
        }
        return pixels(map).let { p -> BooleanArray(p.size) { p[it] ushr 24 > 100 } }
    }

    private fun cells(image: Bitmap, w: Int, h: Int): IntArray {
        // In two steps, so fine detail is averaged instead of skipped.
        val mid = Bitmap.createScaledBitmap(image, w * 2, h * 2, true)
        return pixels(Bitmap.createScaledBitmap(mid, w, h, true))
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private fun scaled(photo: Bitmap, box: Box, w: Int, h: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(
                photo, Rect(box.left, box.top, box.right, box.bottom), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG),
            )
        }

    private companion object {
        const val SEND_SIDE = 1536
        const val GRID = 256
        val MARK = Color.argb(150, 255, 0, 255)

        const val PROMPT =
            "Edit the first image. The second image is the same photo with an area highlighted in magenta; " +
                "it only shows what to remove. Identify the object, person, text or blemish under the magenta " +
                "highlight and remove it completely from the first image, together with its shadow and reflection. " +
                "Fill the place with a natural continuation of the surrounding background, matching its texture, " +
                "lighting, perspective, focus and noise. Do not add any new object. Keep everything else, " +
                "the framing and the colors exactly as in the first image. " +
                "Return only the edited photo, without any magenta."
    }
}

fun Stroke.toPath() = Path().apply {
    if (points.size < 2) return@apply
    moveTo(points[0], points[1])
    if (points.size == 2) lineTo(points[0] + 0.1f, points[1]) // a tap is a dot
    for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
}

/** Opening and saving photos for the editor. Blocking. */
object PhotoFiles {
    /** Upright, at most [maxSide] pixels on the long side. */
    fun load(context: Context, uri: Uri, maxSide: Int = 4096): Bitmap {
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = max(info.size.width, info.size.height)
            if (long > maxSide) {
                val s = maxSide.toFloat() / long
                d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
            }
        }
        return if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** Saves [photo] as a new file next to the camera's photos; the original is not touched. */
    fun saveCopy(context: Context, original: Uri, photo: Bitmap): Uri {
        val resolver = context.contentResolver
        val file = File.createTempFile("edit", ".jpg", context.cacheDir)
        try {
            if (!file.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 95, it) }) throw IOException("cannot encode")
            runCatching {
                val source = resolver.openInputStream(original)!!.use { ExifInterface(it) }
                val exif = ExifInterface(file)
                WideCrop.KEEP.filter { it != ExifInterface.TAG_ORIENTATION } // already upright
                    .forEach { tag -> source.getAttribute(tag)?.let { exif.setAttribute(tag, it) } }
                exif.saveAttributes()
            }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "UPMERA_${stamp}_edit.jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Upmera/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("cannot create file")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("cannot write")).use { o -> file.inputStream().use { it.copyTo(o) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return uri
        } finally {
            file.delete()
        }
    }
}
