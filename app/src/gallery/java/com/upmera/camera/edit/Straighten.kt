package com.upmera.camera.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** How the camera would have to be turned, in degrees, to look at the scene straight on. */
data class Tilt(val pitch: Float = 0f, val yaw: Float = 0f, val roll: Float = 0f)

/**
 * Pure math behind straightening: finds straight edges, works out how the camera was
 * tilted so that walls became trapezoids, and turns the view back. The picture is only
 * seen from another angle, so things keep their proportions.
 */
object StraightenMath {
    class Line(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
        val length = hypot(x1 - x0, y1 - y0)
    }

    /** A usual phone main camera sees as wide as a 26 mm lens: focal length / long side. */
    private const val FOCAL = 0.75
    private const val CLIP = 0.03
    const val MAX_TILT = 25f
    const val MAX_ROLL = 12f

    // ---- Straight edges ----

    /** Long straight edges of a gray picture (row by row, 0..255). */
    fun lines(gray: FloatArray, w: Int, h: Int): List<Line> {
        val g = BlurMath.smooth(gray.copyOf(), w, h, 1)
        val n = w * h
        val strength = FloatArray(n)
        val angle = FloatArray(n)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = g[i + 1] - g[i - 1]
            val gy = g[i + w] - g[i - w]
            strength[i] = hypot(gx, gy)
            angle[i] = atan2(gy, gx)
        }
        // Strongest first, in coarse steps: those are surely on an edge.
        val top = strength.max().coerceAtLeast(1f)
        val buckets = Array(64) { IntArray(0) }
        val counts = IntArray(64)
        for (s in strength) if (s >= MIN_EDGE) counts[bucket(s, top)]++
        for (b in buckets.indices) buckets[b] = IntArray(counts[b])
        counts.fill(0)
        for (i in 0 until n) if (strength[i] >= MIN_EDGE) bucket(strength[i], top).let { b -> buckets[b][counts[b]++] = i }

        val used = BooleanArray(n)
        val region = IntArray(n)
        val out = mutableListOf<Line>()
        val minLength = max(w, h) * 0.045f
        for (b in buckets.indices.reversed()) for (seed in buckets[b]) {
            if (used[seed]) continue
            // Neighbours with the same direction belong to the same edge.
            var size = 0
            region[size++] = seed
            used[seed] = true
            var sumX = cos(angle[seed])
            var sumY = sin(angle[seed])
            var head = 0
            while (head < size) {
                val i = region[head++]
                val mean = atan2(sumY, sumX)
                for (dy in -1..1) for (dx in -1..1) {
                    val j = i + dy * w + dx
                    if (j < 0 || j >= n || used[j] || strength[j] < MIN_EDGE) continue
                    var d = abs(angle[j] - mean)
                    if (d > PI) d = (2 * PI - d).toFloat()
                    if (d > TOLERANCE) continue
                    used[j] = true
                    region[size++] = j
                    sumX += cos(angle[j])
                    sumY += sin(angle[j])
                }
            }
            if (size >= minLength) fit(region, size, strength, w, minLength)?.let { out += it }
        }
        return out
    }

    private const val MIN_EDGE = 5f
    private const val TOLERANCE = 0.35f

    private fun bucket(s: Float, top: Float) = (s / top * 63).toInt().coerceIn(0, 63)

    /** The line through an edge region, or null when it is a blob rather than a line. */
    private fun fit(region: IntArray, size: Int, strength: FloatArray, w: Int, minLength: Float): Line? {
        var m = 0.0; var cx = 0.0; var cy = 0.0
        for (k in 0 until size) { val i = region[k]; val s = strength[i].toDouble(); m += s; cx += s * (i % w); cy += s * (i / w) }
        cx /= m; cy /= m
        var xx = 0.0; var yy = 0.0; var xy = 0.0
        for (k in 0 until size) {
            val i = region[k]; val s = strength[i]; val x = i % w - cx; val y = i / w - cy
            xx += s * x * x; yy += s * y * y; xy += s * x * y
        }
        val a = 0.5 * atan2(2 * xy, xx - yy)
        val ux = cos(a); val uy = sin(a)
        var lo = 0.0; var hi = 0.0; var side = 0.0
        for (k in 0 until size) {
            val i = region[k]; val x = i % w - cx; val y = i / w - cy
            val along = x * ux + y * uy
            lo = min(lo, along); hi = max(hi, along)
            side += abs(-x * uy + y * ux)
        }
        if (hi - lo < minLength || side / size > 1.8) return null
        return Line((cx + lo * ux).toFloat(), (cy + lo * uy).toFloat(), (cx + hi * ux).toFloat(), (cy + hi * uy).toFloat())
    }

    // ---- From lines to the tilt ----

    /** The tilt that makes near-vertical lines vertical and near-level ones level; null without enough lines. */
    fun find(lines: List<Line>, w: Int, h: Int): Tilt? {
        fun slant(l: Line): Double { val a = Math.toDegrees(atan2((l.y1 - l.y0).toDouble(), (l.x1 - l.x0).toDouble())); return ((a % 180) + 180) % 180 }
        val upright = lines.filter { abs(slant(it) - 90) < 17 }
        val level = lines.filter { slant(it).let { a -> a < 14 || a > 166 } }
        val long = max(w, h)
        val enough = { l: List<Line> -> l.size >= 2 && l.sumOf { it.length.toDouble() } > long * 0.35 }
        if (!enough(upright) && !enough(level)) return null

        fun share(group: List<Line>, m: DoubleArray, vertical: Boolean): Double {
            if (group.isEmpty()) return 0.0
            var sum = 0.0
            var all = 0.0
            for (l in group) {
                val a = map(m, l.x0.toDouble(), l.y0.toDouble())
                val b = map(m, l.x1.toDouble(), l.y1.toDouble())
                val dx = abs(b.first - a.first)
                val dy = abs(b.second - a.second)
                sum += l.length * min((if (vertical) dx else dy) / hypot(dx, dy), CLIP)
                all += l.length
            }
            return sum / all
        }
        // Lines don't always tell every angle; then the least turning is right.
        fun cost(p: DoubleArray): Double {
            val m = view(Tilt(p[0].toFloat(), p[1].toFloat(), p[2].toFloat()), w, h)
            return share(upright, m, true) + share(level, m, false) + 0.00006 * (abs(p[0]) + abs(p[1]) + abs(p[2]))
        }

        var best = DoubleArray(3)
        var low = cost(best)
        fun attempt(p: DoubleArray) {
            val q = doubleArrayOf(p[0].coerceIn(-22.0, 22.0), p[1].coerceIn(-22.0, 22.0), p[2].coerceIn(-10.0, 10.0))
            val c = cost(q)
            if (c < low) { low = c; best = q }
        }
        val before = low
        for (pitch in -20..20 step 4) for (yaw in -20..20 step 5) for (roll in -8..8 step 2) attempt(doubleArrayOf(pitch.toDouble(), yaw.toDouble(), roll.toDouble()))
        var step = 2.0
        while (step > 0.02) {
            val from = best
            for (a in -1..1) for (b in -1..1) for (c in -1..1) attempt(doubleArrayOf(from[0] + a * step, from[1] + b * step, from[2] + c * step))
            if (best === from) step /= 2
        }
        if (before - low < 0.001) return Tilt()
        return Tilt(best[0].toFloat(), best[1].toFloat(), best[2].toFloat())
    }

    // ---- Turning the view ----

    /** 3×3 matrix (row by row) from the photo to the view of a camera turned by [t]. */
    fun view(t: Tilt, w: Int, h: Int): DoubleArray {
        val f = max(w, h) * FOCAL
        val k = doubleArrayOf(f, 0.0, w / 2.0, 0.0, f, h / 2.0, 0.0, 0.0, 1.0)
        val back = doubleArrayOf(1 / f, 0.0, -w / 2.0 / f, 0.0, 1 / f, -h / 2.0 / f, 0.0, 0.0, 1.0)
        val x = Math.toRadians(t.pitch.toDouble()); val y = Math.toRadians(t.yaw.toDouble()); val z = Math.toRadians(t.roll.toDouble())
        val rx = doubleArrayOf(1.0, 0.0, 0.0, 0.0, cos(x), -sin(x), 0.0, sin(x), cos(x))
        val ry = doubleArrayOf(cos(y), 0.0, sin(y), 0.0, 1.0, 0.0, -sin(y), 0.0, cos(y))
        val rz = doubleArrayOf(cos(z), -sin(z), 0.0, sin(z), cos(z), 0.0, 0.0, 0.0, 1.0)
        return times(k, times(rz, times(rx, times(ry, back))))
    }

    fun map(m: DoubleArray, x: Double, y: Double): Pair<Double, Double> {
        val d = m[6] * x + m[7] * y + m[8]
        return (m[0] * x + m[1] * y + m[2]) / d to (m[3] * x + m[4] * y + m[5]) / d
    }

    /**
     * [view] followed by moving and enlarging, so that the picture keeps its size and shape
     * and no empty corner shows.
     */
    fun framed(t: Tilt, w: Int, h: Int): DoubleArray {
        val m = view(t, w, h)
        val inverse = invert(m)
        fun inside(x: Double, y: Double): Boolean {
            val d = inverse[6] * x + inverse[7] * y + inverse[8]
            if (d <= 0) return false
            val px = (inverse[0] * x + inverse[1] * y + inverse[2]) / d
            val py = (inverse[3] * x + inverse[4] * y + inverse[5]) / d
            // A pixel inside, or the smoothed border would be half transparent.
            return px >= 1 && px <= w - 1 && py >= 1 && py <= h - 1
        }
        /** Largest share of the frame that fits around ([cx], [cy]). */
        fun fits(cx: Double, cy: Double): Double {
            var lo = 0.0
            var hi = 2.0
            repeat(16) {
                val s = (lo + hi) / 2
                val a = w * s / 2
                val b = h * s / 2
                if (inside(cx - a, cy - b) && inside(cx + a, cy - b) && inside(cx - a, cy + b) && inside(cx + a, cy + b)) lo = s else hi = s
            }
            return lo
        }
        var (cx, cy) = map(m, w / 2.0, h / 2.0)
        var size = fits(cx, cy)
        var step = max(w, h) / 6.0
        while (step > 1) {
            var moved = false
            for (dx in -1..1) for (dy in -1..1) {
                val s = fits(cx + dx * step, cy + dy * step)
                if (s > size + 1e-4) { size = s; cx += dx * step; cy += dy * step; moved = true }
            }
            if (!moved) step /= 2
        }
        val z = 1 / size
        return times(doubleArrayOf(z, 0.0, w / 2.0 - cx * z, 0.0, z, h / 2.0 - cy * z, 0.0, 0.0, 1.0), m)
    }

    private fun times(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i -> (0..2).sumOf { a[i / 3 * 3 + it] * b[it * 3 + i % 3] } }

    fun invert(m: DoubleArray): DoubleArray {
        val a = m[4] * m[8] - m[5] * m[7]
        val b = m[5] * m[6] - m[3] * m[8]
        val c = m[3] * m[7] - m[4] * m[6]
        val d = m[0] * a + m[1] * b + m[2] * c
        return doubleArrayOf(
            a, m[2] * m[7] - m[1] * m[8], m[1] * m[5] - m[2] * m[4],
            b, m[0] * m[8] - m[2] * m[6], m[2] * m[3] - m[0] * m[5],
            c, m[1] * m[6] - m[0] * m[7], m[0] * m[4] - m[1] * m[3],
        ).also { for (i in it.indices) it[i] /= d }
    }
}

/** Straightens photos. Blocking. */
object Straighten {
    /** The tilt the photo's own lines show; null when there are too few of them. */
    fun find(photo: Bitmap): Tilt? {
        val small = PhotoOps.small(photo, 1000)
        val w = small.width
        val h = small.height
        val pixels = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        return StraightenMath.find(StraightenMath.lines(FloatArray(w * h) { ColorMath.luma(pixels[it]).toFloat() }, w, h), w, h)
    }

    /** From photo pixels to the straightened picture of the same size. */
    fun matrix(t: Tilt, w: Int, h: Int): Matrix =
        Matrix().apply { setValues(StraightenMath.framed(t, w, h).let { m -> FloatArray(9) { (m[it] / m[8]).toFloat() } }) }

    fun apply(photo: Bitmap, t: Tilt): Bitmap = Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawBitmap(photo, matrix(t, photo.width, photo.height), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    }
}
