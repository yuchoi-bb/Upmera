package com.upmera.camera.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.upmera.camera.edit.ColorMath
import com.upmera.camera.edit.FaceIn
import com.upmera.camera.edit.MlKit
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.PhotoOps
import com.upmera.camera.face.FaceMath
import com.upmera.camera.face.FacePrint
import com.upmera.camera.face.MatchLevel
import java.io.Closeable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Which photos to look through, seen from the one that is open. */
enum class SmileScope(val label: String) { AROUND("앞뒤 30분"), DAY("그날 하루") }

/** Pure parts of the smile search. */
object SmileMath {
    const val AROUND_MS = 30 * 60 * 1000L
    /** A day of holiday photos is a lot; the nearest ones are looked at. */
    const val MAX_PHOTOS = 200
    const val SMILING = 0.4f
    /** Sure enough to be collected without asking. */
    const val CLEAR_SMILE = 0.7f
    const val EYES_CLOSED = 0.3f

    /** Photos to look through: [open] first, then the nearest in time. */
    fun candidates(open: GalleryItem, all: List<GalleryItem>, scope: SmileScope): List<GalleryItem> = all
        .filter { !it.video && it.uri != open.uri }
        .filter { if (scope == SmileScope.DAY) it.day == open.day else abs(it.takenAt - open.takenAt) <= AROUND_MS }
        .sortedBy { abs(it.takenAt - open.takenAt) }
        .let { listOf(open) + it.take(MAX_PHOTOS - 1) }

    /** 0..1. Closed eyes count against a smile, but a big laugh narrows the eyes, so only when nearly shut. */
    fun score(smile: Float, eyes: Float?): Float = smile * (if (eyes == null) 1f else 0.4f + 0.6f * min(1f, eyes / 0.5f))

    /**
     * For every wanted person their face among [seen] (positions), the surest pairs first and
     * each face only once. Null when somebody is missing.
     */
    fun match(wanted: List<FloatArray>, seen: List<FloatArray?>, threshold: Float = MatchLevel.NORMAL.threshold): List<Int>? {
        val pairs = wanted.indices.flatMap { w ->
            seen.indices.mapNotNull { s -> seen[s]?.let { Triple(w, s, FaceMath.similarityScore(wanted[w], it)) } }
        }.filter { it.third >= threshold }.sortedByDescending { it.third }
        val found = arrayOfNulls<Int>(wanted.size)
        val used = mutableSetOf<Int>()
        for ((w, s, _) in pairs) if (found[w] == null && used.add(s)) found[w] = s
        return if (found.all { it != null }) found.map { it!! } else null
    }

    fun label(smile: Float): String = when {
        smile >= 0.8f -> "활짝 웃음"
        smile >= SMILING -> "미소"
        else -> "웃지 않음"
    }
}

/** [place] (eyes and mouth) and [view]: known whenever [print] is. */
class SmileFace(val box: Rect, val smile: Float, val eyes: Float?, val print: FloatArray?, val place: FaceIn? = null, val view: FaceView? = null)

/** A photo with everybody who was asked for. With several people the least happy one decides. */
class SmileHit(
    val item: GalleryItem, val score: Float, val smile: Float, val eyesClosed: Boolean, val crop: Bitmap,
    /** The people in the order they were asked for. */
    val people: List<FaceIn>,
)

/** Looks for the best smile of the same people in other photos. Nothing leaves the phone. All calls block. */
class SmileSearch(
    private val context: Context,
    private val find: (Bitmap) -> List<MlKit.FoundFace> = MlKit::faces,
    /** Prints of aligned faces; only tests replace it. */
    describe: ((List<Bitmap>) -> List<FloatArray>)? = null,
) : Closeable {
    private val prints = FacePrint(context)
    private val describe = describe ?: prints::of
    /** Faces already looked at, so choosing another person or a longer time doesn't start from zero. */
    private val seenBefore = mutableMapOf<String, List<SmileFace>>()

    fun load(item: GalleryItem): Bitmap = PhotoFiles.load(context, item.uri, maxSide = 1600)

    fun faces(item: GalleryItem, photo: Bitmap): List<SmileFace> = seenBefore.getOrPut("${item.uri} ${item.modified}") { faces(photo) }

    /** Only the clearly smiling, big enough faces. Much quicker, as the others aren't told apart. */
    fun smiling(photo: Bitmap): List<SmileFace> = faces(photo) { (it.smile ?: 0f) >= SmileMath.CLEAR_SMILE && it.box.width() >= GOOD_FACE }.filter { it.print != null }

    /** Faces from left to right; tiny or half hidden ones, and those not [wanted], have no print and can't be told apart. */
    fun faces(photo: Bitmap, wanted: (MlKit.FoundFace) -> Boolean = { true }): List<SmileFace> {
        val found = find(photo).sortedBy { it.box.centerX() }
        val clear = found.filter { it.points != null && it.box.width() >= MIN_FACE && wanted(it) }
        if (clear.isEmpty()) return found.map { SmileFace(it.box, it.smile ?: 0f, it.eyesOpen, null) }
        val aligned = clear.map { prints.align(photo, it.points!!) }
        val print = clear.zip(describe(aligned)).toMap()
        val view = clear.zip(aligned) { f, face -> f to view(f, face) }.toMap()
        return found.map { SmileFace(it.box, it.smile ?: 0f, it.eyesOpen, print[it], it.points?.let { p -> FaceIn(p, photo.width) }, view[it]) }
    }

    private fun view(f: MlKit.FoundFace, aligned: Bitmap): FaceView {
        val n = aligned.width
        val px = IntArray(n * n).also { aligned.getPixels(it, 0, n, 0, 0, n, n) }
        val l = IntArray(n * n) { ColorMath.luma(px[it]) }
        var sum = 0L
        var edges = 0L
        // The middle of the face, without hair and background.
        for (y in 30 until 100) for (x in 25 until 87) {
            val i = y * n + x
            sum += l[i]
            edges += abs(4 * l[i] - l[i - 1] - l[i + 1] - l[i - n] - l[i + n])
        }
        val light = sum / (70f * 62)
        return FaceView(f.yaw, f.pitch, light, edges / (70f * 62) / max(light, 20f))
    }

    /** The wanted people in [item], or null when somebody isn't in it. */
    fun look(item: GalleryItem, wanted: List<FloatArray>): SmileHit? {
        val photo = load(item)
        val seen = faces(item, photo)
        val who = (SmileMath.match(wanted, seen.map { it.print }) ?: return null).map { seen[it] }
        return SmileHit(
            item,
            score = who.minOf { SmileMath.score(it.smile, it.eyes) },
            smile = who.minOf { it.smile },
            eyesClosed = who.any { (it.eyes ?: 1f) < SmileMath.EYES_CLOSED },
            crop = crop(photo, who.map { it.box }),
            people = who.map { it.place!! },
        )
    }

    /** The faces with some room around them. */
    private fun crop(photo: Bitmap, boxes: List<Rect>): Bitmap {
        val all = Rect(boxes[0]).apply { boxes.forEach { union(it) } }
        val side = min(max(all.width(), all.height()) + boxes.maxOf { it.width() } * 6 / 10, min(photo.width, photo.height))
        val w = min(photo.width, max(side, all.width()))
        val x = (all.centerX() - w / 2).coerceIn(0, photo.width - w)
        val y = (all.centerY() - side / 2).coerceIn(0, photo.height - side)
        val cut = Bitmap.createBitmap(photo, x, y, w, side)
        return PhotoOps.small(cut, 480).let { if (it === photo) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    }

    override fun close() = prints.close()

    private companion object {
        const val MIN_FACE = 36
        /** For the library: smaller ones would only be blurry. */
        const val GOOD_FACE = 70
    }
}
