package com.upmera.camera.gallery

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import com.upmera.camera.edit.ColorMath
import com.upmera.camera.edit.MlKit
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.PhotoOps

/** Pure math for finding near-duplicates and judging them. */
object SimilarMath {
    /** Taken this soon after each other, similar photos belong together. */
    const val GAP_MS = 15_000L
    private const val MAX_DIFFERENT_BITS = 14

    /** 64 bits telling where a 9×8 copy of the picture gets brighter from left to right. */
    fun hash(pixels: IntArray): Long {
        var h = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            h = h shl 1
            if (ColorMath.luma(pixels[y * 9 + x]) < ColorMath.luma(pixels[y * 9 + x + 1])) h = h or 1
        }
        return h
    }

    fun similar(a: Long, b: Long): Boolean = (a xor b).countOneBits() <= MAX_DIFFERENT_BITS

    /**
     * Indexes of photos with a neighbour close in time. [times] is sorted, in either
     * direction. Only these need to be opened at all.
     */
    fun runs(times: List<Long>): List<List<Int>> {
        val out = mutableListOf<MutableList<Int>>()
        for (i in times.indices) {
            if (i > 0 && kotlin.math.abs(times[i] - times[i - 1]) <= GAP_MS) out.last() += i else out += mutableListOf(i)
        }
        return out.filter { it.size > 1 }
    }

    /** Splits a run where the picture changes. */
    fun groups(run: List<Int>, hash: (Int) -> Long?): List<List<Int>> {
        val out = mutableListOf<MutableList<Int>>()
        var last: Long? = null
        for (i in run) {
            val h = hash(i) ?: continue
            if (last != null && similar(last, h)) out.last() += i else out += mutableListOf(i)
            last = h
        }
        return out.filter { it.size > 1 }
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
    /** Blocking. Looks through [items] (newest first); [onProgress] gets 0..1 and may throw to cancel. */
    fun find(context: Context, items: List<GalleryItem>, onProgress: (Float) -> Unit): List<SimilarGroup> {
        val photos = items.filter { !it.video }
        val runs = SimilarMath.runs(photos.map { it.takenAt })
        val out = mutableListOf<SimilarGroup>()
        runs.forEachIndexed { n, run ->
            onProgress(n.toFloat() / runs.size)
            val groups = SimilarMath.groups(run) { i ->
                runCatching {
                    SimilarMath.hash(pixels(Bitmap.createScaledBitmap(context.contentResolver.loadThumbnail(photos[i].uri, Size(128, 128), null), 9, 8, true)))
                }.getOrNull()
            }
            for (g in groups) {
                val looks = g.map { i ->
                    onProgress(n.toFloat() / runs.size)
                    runCatching { look(PhotoFiles.load(context, photos[i].uri, maxSide = 1280)) }.getOrDefault(SimilarMath.Look(0f, null))
                }
                val judged = SimilarMath.judge(looks)
                // A favorite is never suggested for removal: prefer it as the one to keep.
                val best = g.indices.firstOrNull { photos[g[it]].favorite } ?: judged.best
                out += SimilarGroup(g.map { photos[it] }, best, judged.notes)
            }
        }
        onProgress(1f)
        return out
    }

    private fun look(photo: Bitmap): SimilarMath.Look {
        val small = PhotoOps.small(photo, 640)
        val faces = runCatching { MlKit.faces(photo) }.getOrDefault(emptyList())
        // The people the photo is about, not passers-by.
        val main = faces.filter { it.box.width() >= faces[0].box.width() * 0.4f }.mapNotNull { it.eyesOpen }
        return SimilarMath.Look(SimilarMath.sharpness(pixels(small), small.width, small.height), main.minOrNull())
    }

    private fun pixels(b: Bitmap): IntArray {
        val c = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
        return IntArray(c.width * c.height).also { c.getPixels(it, 0, c.width, 0, 0, c.width, c.height) }
    }
}
