package com.upmera.camera.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Light and color settings, each -1..1 with 0 = unchanged. */
data class Adjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
)

enum class PhotoFilter(val label: String, val matrix: FloatArray) {
    NONE("원본", ColorMath.IDENTITY),
    VIVID("생생하게", ColorMath.of(Adjust(contrast = 0.12f, saturation = 0.35f))),
    WARM("따뜻하게", ColorMath.of(Adjust(brightness = 0.03f, saturation = 0.08f, warmth = 0.45f))),
    COOL("시원하게", ColorMath.of(Adjust(brightness = 0.03f, warmth = -0.45f))),
    SOFT("부드럽게", ColorMath.of(Adjust(brightness = 0.1f, contrast = -0.18f, saturation = -0.1f))),
    FILM("필름", ColorMath.of(Adjust(brightness = 0.04f, contrast = -0.1f, saturation = -0.3f, warmth = 0.3f))),
    MONO("흑백", ColorMath.of(Adjust(contrast = 0.08f, saturation = -1f))),
}

/** 4×5 color matrices (row by row, offsets in 0..255) as Android uses them. */
object ColorMath {
    val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

    fun of(a: Adjust): FloatArray {
        val sat = 1 + a.saturation
        val r = 0.213f * (1 - sat); val g = 0.715f * (1 - sat); val b = 0.072f * (1 - sat)
        val con = if (a.contrast >= 0) 1 + a.contrast else 1 + a.contrast * 0.7f
        val offset = 128f * (1 - con) + a.brightness * 90f
        val red = 1 + a.warmth * 0.16f
        val blue = 1 - a.warmth * 0.16f
        return floatArrayOf(
            (r + sat) * con * red, g * con * red, b * con * red, 0f, offset,
            r * con, (g + sat) * con, b * con, 0f, offset,
            r * con * blue, g * con * blue, (b + sat) * con * blue, 0f, offset,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    fun luma(p: Int): Int = ((p shr 16 and 255) * 54 + (p shr 8 and 255) * 183 + (p and 255) * 19) shr 8
}

/**
 * Automatic correction that shows on well exposed photos too: opens up dark areas, calms
 * very bright ones, and gives depth by raising the contrast to the surroundings.
 */
class ToneCurve(smallPixels: IntArray, private val smallWidth: Int, private val smallHeight: Int, private val strength: Float) {
    /** Brightness of the wider surroundings (0..1), on the grid of the small picture. */
    private val around: FloatArray
    private val low: Float
    private val high: Float
    private val curve: FloatArray

    init {
        val luma = IntArray(smallPixels.size) { ColorMath.luma(smallPixels[it]) }
        val sorted = luma.sortedArray()
        // Never stretch a picture that is meant to be flat or dark all the way.
        low = minOf(sorted[(sorted.size * 0.005f).toInt()].toFloat(), 40f)
        high = maxOf(sorted[minOf((sorted.size * 0.995f).toInt(), sorted.lastIndex)].toFloat(), 205f)
        val mean = luma.map { level(it.toFloat()) }.average().toFloat()
        val wanted = (ln(0.48f) / ln(mean.coerceIn(0.05f, 0.95f))).coerceIn(0.72f, 1.15f)
        val gamma = 1 + (wanted - 1) * 0.8f * strength
        curve = FloatArray(256) { level(it.toFloat()).pow(gamma) }
        around = BlurMath.smooth(FloatArray(luma.size) { luma[it].toFloat() }, smallWidth, smallHeight, 6)
        for (i in around.indices) around[i] = level(around[i])
    }

    private fun level(v: Float) = ((v - low) / (high - low)).coerceIn(0f, 1f)

    /** Corrects whole rows, the first being row [top] of a picture of [width]×[height], in place. */
    fun apply(pixels: IntArray, rows: Int, top: Int, width: Int, height: Int) {
        for (r in 0 until rows) {
            val fy = ((top + r + 0.5f) * smallHeight / height - 0.5f).coerceIn(0f, smallHeight - 1f)
            val y0 = fy.toInt(); val y1 = minOf(y0 + 1, smallHeight - 1); val wy = fy - y0
            for (x in 0 until width) {
                val fx = ((x + 0.5f) * smallWidth / width - 0.5f).coerceIn(0f, smallWidth - 1f)
                val x0 = fx.toInt(); val x1 = minOf(x0 + 1, smallWidth - 1); val wx = fx - x0
                val near = (around[y0 * smallWidth + x0] * (1 - wx) + around[y0 * smallWidth + x1] * wx) * (1 - wy) +
                    (around[y1 * smallWidth + x0] * (1 - wx) + around[y1 * smallWidth + x1] * wx) * wy
                val i = r * width + x
                pixels[i] = correct(pixels[i], near)
            }
        }
    }

    private fun correct(p: Int, near: Float): Int {
        val luma = ColorMath.luma(p)
        val lift = 0.32f * strength * (1 - near / 0.45f).coerceIn(0f, 1f) * near / 0.45f
        val drop = 0.07f * strength * ((near - 0.72f) / 0.28f).coerceIn(0f, 1f)
        var t = (curve[luma] + lift - drop + 0.35f * strength * (level(luma.toFloat()) - near)).coerceIn(0f, 1f)
        t = (t + 0.12f * strength * (t - 0.5f) * (1 - (2 * t - 1) * (2 * t - 1))).coerceIn(0f, 1f)
        val ratio = ((t * 255 + 4) / (luma + 4)).coerceIn(0.4f, 2.6f)
        val r = (p shr 16 and 255) * ratio
        val g = (p shr 8 and 255) * ratio
        val b = (p and 255) * ratio
        val gray = r * 0.213f + g * 0.715f + b * 0.072f
        // Pale colors gain more than strong ones, so skin and flowers don't glare.
        val top = maxOf(r, g, b)
        val vivid = 1 + 0.22f * strength * (1 - (top - minOf(r, g, b)) / (top + 1))
        fun channel(v: Float) = (gray + (v - gray) * vivid + 0.5f).toInt().coerceIn(0, 255)
        return (p and (0xFF shl 24)) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }
}

/** Unsharp mask on brightness only, so edges get crisper without colored fringes. */
object SharpenMath {
    /**
     * Sharpens rows [from] until [to] of a [w]×[h] block. The other rows are only looked
     * at, so a big photo can be done in strips. [amount]: 0..2.
     */
    fun sharpen(src: IntArray, w: Int, h: Int, from: Int, to: Int, radius: Int, amount: Float): IntArray {
        val luma = IntArray(w * h) { ColorMath.luma(src[it]) }
        val n = 2 * radius + 1
        val rows = IntArray(w * h)
        for (y in 0 until h) {
            var s = 0
            for (k in -radius..radius) s += luma[y * w + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                rows[y * w + x] = s
                s += luma[y * w + min(x + radius + 1, w - 1)] - luma[y * w + max(x - radius, 0)]
            }
        }
        val out = IntArray(w * (to - from))
        val columns = IntArray(w) { x -> (-radius..radius).sumOf { rows[(from + it).coerceIn(0, h - 1) * w + x] } }
        for (y in from until to) {
            for (x in 0 until w) {
                val i = y * w + x
                val detail = luma[i] - columns[x].toFloat() / (n * n)
                // Leave faint differences alone: that is mostly noise.
                val strength = ((abs(detail) - 2f) / 4f).coerceIn(0f, 1f)
                val d = (detail * amount * strength).coerceIn(-60f, 60f).toInt()
                val p = src[i]
                out[(y - from) * w + x] = (p and (0xFF shl 24)) or
                    (((p shr 16 and 255) + d).coerceIn(0, 255) shl 16) or
                    (((p shr 8 and 255) + d).coerceIn(0, 255) shl 8) or
                    ((p and 255) + d).coerceIn(0, 255)
                columns[x] += rows[min(y + radius + 1, h - 1) * w + x] - rows[max(y - radius, 0) * w + x]
            }
        }
        return out
    }
}

/** A crop area in photo pixels. */
data class CropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

object CropMath {
    /** Largest centered area with [ratio] (width / height), or everything when null. */
    fun centered(w: Float, h: Float, ratio: Float?): CropRect {
        if (ratio == null) return CropRect(0f, 0f, w, h)
        val cw = min(w, h * ratio)
        val ch = cw / ratio
        return CropRect((w - cw) / 2, (h - ch) / 2, (w + cw) / 2, (h + ch) / 2)
    }

    fun move(r: CropRect, dx: Float, dy: Float, w: Float, h: Float): CropRect {
        val x = dx.coerceIn(-r.left, w - r.right)
        val y = dy.coerceIn(-r.top, h - r.bottom)
        return CropRect(r.left + x, r.top + y, r.right + x, r.bottom + y)
    }

    /** Moves one corner to ([x], [y]); the opposite corner stays, the shape follows [ratio]. */
    fun dragCorner(
        r: CropRect, isLeft: Boolean, isTop: Boolean, x: Float, y: Float, w: Float, h: Float, ratio: Float?, minSide: Float,
    ): CropRect {
        val ax = if (isLeft) r.right else r.left
        val ay = if (isTop) r.bottom else r.top
        val maxW = if (isLeft) ax else w - ax
        val maxH = if (isTop) ay else h - ay
        var cw = (if (isLeft) ax - x else x - ax).coerceIn(min(minSide, maxW), maxW)
        var ch = (if (isTop) ay - y else y - ay).coerceIn(min(minSide, maxH), maxH)
        if (ratio != null) {
            cw = min(max(cw, ch * ratio), min(maxW, maxH * ratio))
            ch = cw / ratio
        }
        return CropRect(
            if (isLeft) ax - cw else ax, if (isTop) ay - ch else ay,
            if (isLeft) ax else ax + cw, if (isTop) ay else ay + ch,
        )
    }

    /** Enlargement that leaves no empty corners when a [w]×[h] picture is turned by [degrees]. */
    fun coverScale(w: Float, h: Float, degrees: Float): Float {
        val a = Math.toRadians(abs(degrees).toDouble())
        val s = sin(a).toFloat(); val c = cos(a).toFloat()
        return max((w * c + h * s) / w, (w * s + h * c) / h)
    }
}

/** Applies edits to a photo. Blocking; the input is never changed. */
object PhotoOps {
    fun colored(photo: Bitmap, matrix: FloatArray): Bitmap = copyWith(photo.width, photo.height) {
        drawBitmap(photo, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
    }

    /** Automatic light, depth and color; [strength] about 0.7. */
    fun toned(photo: Bitmap, strength: Float): Bitmap {
        val small = small(photo, 256)
        val curve = ToneCurve(
            IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) },
            small.width, small.height, strength,
        )
        val w = photo.width
        val h = photo.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val strip = 128
        val rows = IntArray(w * strip)
        for (y in 0 until h step strip) {
            val n = min(strip, h - y)
            photo.getPixels(rows, 0, w, 0, y, w, n)
            curve.apply(rows, n, y, w, h)
            out.setPixels(rows, 0, w, 0, y, w, n)
        }
        return out
    }

    fun sharpened(photo: Bitmap, amount: Float): Bitmap {
        val w = photo.width
        val h = photo.height
        val radius = (max(w, h) / 1600f).toInt().coerceIn(1, 3)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val strip = 256
        val buffer = IntArray(w * (strip + 2 * radius))
        for (y in 0 until h step strip) {
            val end = min(h, y + strip)
            val top = max(0, y - radius)
            val bottom = min(h, end + radius)
            photo.getPixels(buffer, 0, w, 0, top, w, bottom - top)
            val done = SharpenMath.sharpen(buffer, w, bottom - top, y - top, end - top, radius, amount)
            out.setPixels(done, 0, w, 0, y, w, end - y)
        }
        return out
    }

    fun turned(photo: Bitmap): Bitmap = transformed(photo, Matrix().apply { postRotate(90f) })

    fun flipped(photo: Bitmap): Bitmap = transformed(photo, Matrix().apply { postScale(-1f, 1f) })

    /** Turns by a few [degrees] around the middle (keeping the size), then cuts out [crop]. */
    fun cropped(photo: Bitmap, crop: CropRect, degrees: Float): Bitmap {
        val left = crop.left.toInt().coerceIn(0, photo.width - 1)
        val top = crop.top.toInt().coerceIn(0, photo.height - 1)
        val w = crop.width.toInt().coerceIn(1, photo.width - left)
        val h = crop.height.toInt().coerceIn(1, photo.height - top)
        return copyWith(w, h) {
            translate(-left.toFloat(), -top.toFloat())
            val s = CropMath.coverScale(photo.width.toFloat(), photo.height.toFloat(), degrees)
            rotate(degrees, photo.width / 2f, photo.height / 2f)
            scale(s, s, photo.width / 2f, photo.height / 2f)
            drawBitmap(photo, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    /** At most [side] pixels on the long side, for quick previews. */
    fun small(photo: Bitmap, side: Int): Bitmap {
        val s = side.toFloat() / max(photo.width, photo.height)
        if (s >= 1f) return photo
        return Bitmap.createScaledBitmap(photo, (photo.width * s).toInt().coerceAtLeast(1), (photo.height * s).toInt().coerceAtLeast(1), true)
    }

    private fun transformed(b: Bitmap, m: Matrix) = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)

    private inline fun copyWith(w: Int, h: Int, draw: Canvas.() -> Unit): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).draw() }
}
