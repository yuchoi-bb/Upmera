package com.upmera.camera.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect

/** Pure math of the background blur. */
object BlurMath {
    /**
     * Blurs only what is behind the subject. Subject pixels ([mask] near 1) don't leak
     * their color into the background, so there is no glow around people.
     */
    fun background(pixels: IntArray, mask: FloatArray, w: Int, h: Int, radius: Int): IntArray {
        val weight = FloatArray(w * h) { (1f - mask[it]).coerceIn(0.002f, 1f) }
        val blurredWeight = smooth(weight.copyOf(), w, h, radius)
        val out = IntArray(w * h) { 0xFF shl 24 }
        for (shift in intArrayOf(16, 8, 0)) {
            val c = smooth(FloatArray(w * h) { (pixels[it] shr shift and 255) * weight[it] }, w, h, radius)
            for (i in out.indices) out[i] = out[i] or ((c[i] / blurredWeight[i] + 0.5f).toInt().coerceIn(0, 255) shl shift)
        }
        return out
    }

    /** Turns unsure mask values into a clear yes or no with a soft step between. */
    fun firm(mask: FloatArray): FloatArray = FloatArray(mask.size) {
        val t = ((mask[it] - 0.3f) / 0.45f).coerceIn(0f, 1f)
        t * t * (3 - 2 * t)
    }

    /** Three box blurs, close to a Gaussian; changes and returns [v]. */
    fun smooth(v: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val line = FloatArray(maxOf(w, h))
        fun pass(start: Int, stride: Int, n: Int) {
            for (i in 0 until n) line[i] = v[start + i * stride]
            var s = 0.0
            for (k in -radius..radius) s += line[k.coerceIn(0, n - 1)]
            for (i in 0 until n) {
                v[start + i * stride] = (s / (2 * radius + 1)).toFloat()
                s += line[(i + radius + 1).coerceAtMost(n - 1)] - line[(i - radius).coerceAtLeast(0)]
            }
        }
        if (radius > 0) repeat(3) {
            for (y in 0 until h) pass(y * w, 1, w)
            for (x in 0 until w) pass(x, w, h)
        }
        return v
    }
}

/** Keeps the subject sharp and blurs the rest. Find the subject once, then try strengths. */
class BackgroundBlur(private val photo: Bitmap) {
    private val small = PhotoOps.small(photo, 1024)
    private val mask = BlurMath.firm(MlKit.subject(small))

    init {
        if (mask.average() < 0.01) throw RecognitionException("앞에 있는 사람이나 물체를 찾지 못했어요")
    }

    fun preview(radius: Int): Bitmap = render(small, radius)

    fun full(radius: Int): Bitmap = render(photo, radius)

    private fun render(target: Bitmap, radius: Int): Bitmap = blend(target, small, mask, radius)

    companion object {
        /** [mask] belongs to [small], a smaller copy of [target]. */
        fun blend(target: Bitmap, small: Bitmap, mask: FloatArray, radius: Int): Bitmap {
            val w = small.width
            val h = small.height
            val pixels = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
            val soft = Bitmap.createBitmap(BlurMath.background(pixels, mask, w, h, radius), w, h, Bitmap.Config.ARGB_8888)
            val alpha = Bitmap.createBitmap(IntArray(w * h) { (mask[it] * 255).toInt() shl 24 }, w, h, Bitmap.Config.ARGB_8888)
            val all = Rect(0, 0, target.width, target.height)
            val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
            return Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888).also { out ->
                Canvas(out).apply {
                    drawBitmap(soft, null, all, smooth)
                    val layer = saveLayer(null, null)
                    drawBitmap(target, 0f, 0f, null)
                    drawBitmap(alpha, null, all, Paint(smooth).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
                    restoreToCount(layer)
                }
            }
        }
    }
}
