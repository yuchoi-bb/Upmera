package com.upmera.camera.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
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

    /** Settings that spread the picture's tones over the full range. [pixels] = a small copy. */
    fun auto(pixels: IntArray): Adjust {
        val histogram = IntArray(256)
        for (p in pixels) histogram[luma(p)]++
        fun percentile(share: Float): Int {
            var left = (pixels.size * share).toInt()
            for (i in 0..255) { left -= histogram[i]; if (left < 0) return i }
            return 255
        }
        val low = percentile(0.005f)
        val high = percentile(0.995f)
        if (high - low < 10) return Adjust()
        val gain = (245f / (high - low)).coerceIn(1f, 1.4f)
        // of(): out = gain * v + 128 * (1 - gain) + brightness * 90; put the middle of the range at 128.
        val brightness = (gain * (128 - (low + high) / 2f) / 90f).coerceIn(-0.4f, 0.4f)
        return Adjust(brightness = brightness, contrast = gain - 1, saturation = 0.08f)
    }

    fun luma(p: Int): Int = ((p shr 16 and 255) * 54 + (p shr 8 and 255) * 183 + (p and 255) * 19) shr 8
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
