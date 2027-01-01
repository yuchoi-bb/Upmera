package com.upmera.camera.gallery

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import com.upmera.camera.edit.ColorMath
import com.upmera.camera.edit.MlKit
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.PhotoOps
import com.upmera.camera.edit.RecognitionException
import kotlin.math.abs

/** Pure math for finding near-duplicates and judging them. */
object SimilarMath {
    /** Taken this soon after each other, photos only need to be roughly alike. */
    const val BURST_MS = 15_000L
    /** Up to this far apart, they must be nearly the same picture. */
    const val RETAKE_MS = 10 * 60_000L
    private const val BURST_BITS = 14
    private const val RETAKE_BITS = 8

    /** 64 bits telling where a 9×8 copy of the picture gets brighter from left to right. */
    fun hash(pixels: IntArray): Long {
        var h = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            h = h shl 1
            if (ColorMath.luma(pixels[y * 9 + x]) < ColorMath.luma(pixels[y * 9 + x + 1])) h = h or 1
        }
        return h
    }

    fun similar(a: Long, b: Long, apartMs: Long): Boolean {
        val different = (a xor b).countOneBits()
        return (apartMs <= BURST_MS && different <= BURST_BITS) || (apartMs <= RETAKE_MS && different <= RETAKE_BITS)
    }

    /**
     * Indexes of one day's photos with a neighbour close in time; the others can't have a
     * similar one and need not be opened. [times] is sorted, in either direction.
     */
    fun candidates(times: List<Long>): List<Int> = times.indices.filter { i ->
        (i > 0 && abs(times[i] - times[i - 1]) <= RETAKE_MS) ||
            (i < times.lastIndex && abs(times[i] - times[i + 1]) <= RETAKE_MS)
    }

    /** Groups similar photos of one day. [hash] is null for photos that can't be opened. */
    fun groups(indexes: List<Int>, times: List<Long>, hash: (Int) -> Long?): List<List<Int>> {
        class Group(val members: MutableList<Int>, var last: Long)
        val out = mutableListOf<Group>()
        for (i in indexes) {
            val h = hash(i) ?: continue
            val home = out.asReversed().firstOrNull { similar(it.last, h, abs(times[i] - times[it.members.last()])) }
            if (home != null) { home.members += i; home.last = h } else out += Group(mutableListOf(i), h)
        }
        return out.map { it.members }.filter { it.size > 1 }
    }

    /** How crisp a picture is: the spread of its edges (Laplacian variance). */
    fun sharpness(pixels: IntArray, w: Int, h: Int): Float {
        var sum = 0.0
        var squares = 0.0
        var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val v = 4 * ColorMath.luma(pixels[i]) - ColorMath.luma(pixels[i - 1]) - ColorMath.luma(pixels[i + 1]) -
                ColorMath.luma(pixels[i - w]) - ColorMath.luma(pixels[i + w])
            sum += v
            squares += v.toDouble() * v
            n++
        }
        return if (n == 0) 0f else (squares / n - (sum / n) * (sum / n)).toFloat()
    }

    private const val CELL = 40
    private const val MIN_EDGE = 30f

    /** Below this [focus], nothing in the photo is sharp. */
    const val BLURRY = 0.25f

    /**
     * How sharp the sharpest parts of a photo (about 640 pixels long) are: low only when no
     * part is in focus, so portraits with a soft background are fine. A shake smears in one
     * direction, so the worst of four directions counts. null: too plain to tell (sky, wall).
     */
    fun focus(pixels: IntArray, w: Int, h: Int): Float? {
        val y = IntArray(pixels.size) { ColorMath.luma(pixels[it]) }
        val columns = (w - 2) / CELL
        val rows = (h - 2) / CELL
        var worst = Float.MAX_VALUE
        for (step in intArrayOf(1, w, w + 1, w - 1)) {
            val ratios = ArrayList<Float>()
            for (r in 0 until rows) for (c in 0 until columns) {
                var edge = 0L
                var detail = 0L
                for (j in 0 until CELL) for (k in 0 until CELL) {
                    val i = (1 + r * CELL + j) * w + 1 + c * CELL + k
                    val a = y[i + step]
                    val b = y[i - step]
                    val e = a - b
                    val d = a + b - 2 * y[i]
                    edge += e * e
                    detail += d * d
                }
                if (edge >= MIN_EDGE * CELL * CELL) ratios += detail.toFloat() / edge
            }
            if (ratios.size < maxOf(6f, rows * columns * 0.08f)) return null
            ratios.sort()
            val at = 0.9f * (ratios.size - 1)
            val low = ratios[at.toInt()]
            val high = ratios[minOf(at.toInt() + 1, ratios.lastIndex)]
            worst = minOf(worst, low + (high - low) * (at - at.toInt()))
        }
        return worst
    }

    data class Look(val sharpness: Float, val eyesOpen: Float?)

    data class Judged(val best: Int, val notes: List<String?>)

    /** Picks the photo to keep and says what is wrong with the others. */
    fun judge(looks: List<Look>): Judged {
        val top = looks.maxOf { it.sharpness }.coerceAtLeast(1e-3f)
        fun score(l: Look) = (l.sharpness / top) * (0.25f + 0.75f * (l.eyesOpen ?: 1f))
        val best = looks.indices.maxBy { score(looks[it]) }
        return Judged(
            best,
            looks.map { l ->
                val notes = listOfNotNull(
                    "눈 감음".takeIf { (l.eyesOpen ?: 1f) < 0.35f },
                    "흐림".takeIf { l.sharpness < top * 0.45f },
                )
                notes.joinToString("·").ifEmpty { null }
            },
        )
    }
}

/** Similar photos with the one worth keeping. */
data class SimilarGroup(val items: List<GalleryItem>, val best: Int, val notes: List<String?>)

object SimilarPhotos {
    /** Edited copies, screenshots and scanned pages look alike on purpose; they are left alone. */
    fun counts(item: GalleryItem): Boolean = !item.video && !item.name.endsWith("_edit.jpg") &&
        !item.folder.contains("Screenshots", ignoreCase = true) && !item.folder.startsWith("DCIM/Upmera/Scans")

    /**
     * Blocking. Compares the photos of one day with each other. [keepGoing] is called often
     * and may throw to cancel. [eyes]: how open the least open eyes are, null without faces.
     */
    fun scanDay(
        context: Context,
        items: List<GalleryItem>,
        keepGoing: () -> Unit = {},
        eyes: (Bitmap) -> Float? = ::openEyes,
    ): List<SimilarGroup> {
        val photos = items.filter(::counts).sortedByDescending { it.takenAt }
        val times = photos.map { it.takenAt }
        val groups = SimilarMath.groups(SimilarMath.candidates(times), times) { i ->
            keepGoing()
            runCatching {
                SimilarMath.hash(pixels(Bitmap.createScaledBitmap(context.contentResolver.loadThumbnail(photos[i].uri, Size(128, 128), null), 9, 8, true)))
            }.getOrNull()
        }
        return groups.map { g ->
            val looks = g.map { i ->
                keepGoing()
                val photo = runCatching { PhotoFiles.load(context, photos[i].uri, maxSide = 1280) }.getOrNull()
                if (photo == null) SimilarMath.Look(0f, null) else {
                    val small = PhotoOps.small(photo, 640)
                    SimilarMath.Look(SimilarMath.sharpness(pixels(small), small.width, small.height), eyes(photo))
                }
            }
            val judged = SimilarMath.judge(looks)
            // A favorite is never suggested for removal: prefer it as the one to keep.
            val best = g.indices.firstOrNull { photos[g[it]].favorite } ?: judged.best
            SimilarGroup(g.map { photos[it] }, best, judged.notes)
        }
    }

    /** What is wrong with single photos: nothing sharp, or not upright (degrees clockwise to fix). */
    class Faults(val blurry: List<GalleryItem>, val turned: Map<GalleryItem, Int>)

    /** Blocking. Looks at every photo of a day by itself. */
    fun findFaults(context: Context, items: List<GalleryItem>, fix: (Bitmap) -> Int, keepGoing: () -> Unit = {}): Faults {
        val blurry = mutableListOf<GalleryItem>()
        val turned = mutableMapOf<GalleryItem, Int>()
        for (item in items.filter(::counts)) {
            keepGoing()
            val photo = runCatching { PhotoFiles.load(context, item.uri, maxSide = 640) }.getOrNull() ?: continue
            val big = item.width == 0 || maxOf(item.width, item.height) >= MIN_SIDE
            val focus = if (big) SimilarMath.focus(pixels(photo), photo.width, photo.height) else null
            if (focus != null && focus < SimilarMath.BLURRY) blurry += item
            fix(photo).let { if (it != 0) turned[item] = it }
        }
        return Faults(blurry, turned)
    }

    /** Smaller pictures (previews, stickers) are often soft without being failed photos. */
    private const val MIN_SIDE = 1000

    private fun openEyes(photo: Bitmap): Float? {
        val faces = try {
            MlKit.faces(photo)
        } catch (e: RecognitionException) {
            // A day is only looked at once, so don't settle for a result without faces.
            if (e.moduleMissing) throw e
            return null
        }
        // The people the photo is about, not passers-by.
        return faces.filter { it.box.width() >= faces[0].box.width() * 0.4f }.mapNotNull { it.eyesOpen }.minOrNull()
    }

    private fun pixels(b: Bitmap): IntArray {
        val c = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
        return IntArray(c.width * c.height).also { c.getPixels(it, 0, c.width, 0, 0, c.width, c.height) }
    }
}
