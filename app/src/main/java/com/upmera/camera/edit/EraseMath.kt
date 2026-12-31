package com.upmera.camera.edit

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Part of a picture, in pixels. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

/** Area sent to Gemini. [ratio] is a shape the API knows, or null to let it follow the input. */
data class EraseCrop(val box: Box, val ratio: String?)

/** Pure math behind "erase what I painted". Masks are row by row grids. */
object EraseMath {

    private val RATIOS = listOf(
        "1:1" to 1f, "4:3" to 4f / 3f, "3:4" to 3f / 4f, "3:2" to 1.5f, "2:3" to 2f / 3f,
        "5:4" to 1.25f, "4:5" to 0.8f, "16:9" to 16f / 9f, "9:16" to 9f / 16f,
    )

    /**
     * The painted area plus enough surroundings to rebuild the background, in a shape the
     * API can return exactly (so the answer fits back without distortion).
     */
    fun cropFor(painted: Box, width: Int, height: Int): EraseCrop {
        val margin = max(max(painted.width, painted.height) * 0.6f, max(width, height) * 0.1f).toInt()
        val left = max(0, painted.left - margin)
        val top = max(0, painted.top - margin)
        val right = min(width, painted.right + margin)
        val bottom = min(height, painted.bottom + margin)
        val needW = right - left
        val needH = bottom - top

        val best = RATIOS.mapNotNull { (name, r) ->
            val w = ceil(max(needW.toFloat(), needH * r)).toInt()
            val h = ceil(w / r).toInt()
            if (w <= width && h <= height) Triple(name, w, h) else null
        }.minByOrNull { it.second.toLong() * it.third }
            ?: return EraseCrop(Box(0, 0, width, height), null)

        val (name, w, h) = best
        val x = ((left + right - w) / 2).coerceIn(0, width - w)
        val y = ((top + bottom - h) / 2).coerceIn(0, height - h)
        return EraseCrop(Box(x, y, x + w, y + h), name)
    }

    /** Also marks what is enclosed, so circling an object works like painting it. */
    fun fillHoles(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val outside = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var tail = 0
        fun push(i: Int) {
            if (!mask[i] && !outside[i]) { outside[i] = true; queue[tail++] = i }
        }
        for (x in 0 until w) { push(x); push((h - 1) * w + x) }
        for (y in 0 until h) { push(y * w); push(y * w + w - 1) }
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            if (x > 0) push(i - 1)
            if (x < w - 1) push(i + 1)
            if (i >= w) push(i - w)
            if (i < w * (h - 1)) push(i + w)
        }
        return BooleanArray(w * h) { !outside[it] }
    }

    /** How much each cell changed (0..255), smoothed so sharp edges don't count as changes. */
    fun difference(before: IntArray, after: IntArray, w: Int, h: Int): FloatArray =
        blur(
            FloatArray(w * h) { i ->
                val a = before[i]; val b = after[i]
                (abs((a shr 16 and 255) - (b shr 16 and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255)) +
                    abs((a and 255) - (b and 255))) / 3f
            },
            w, h, 2,
        )

    /**
     * The area to take from the edited picture: what was painted plus changed parts
     * touching it (the rest of the object, its shadow), at most [reach] cells away.
     */
    fun grow(mask: BooleanArray, diff: FloatArray, w: Int, h: Int, reach: Int, threshold: Float = 28f): BooleanArray {
        val depth = IntArray(w * h) { if (mask[it]) 0 else -1 }
        val queue = IntArray(w * h)
        var tail = 0
        for (i in mask.indices) if (mask[i]) queue[tail++] = i
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            val d = depth[i]
            if (d >= reach) continue
            val x = i % w
            fun visit(j: Int) {
                if (depth[j] < 0 && diff[j] >= threshold) { depth[j] = d + 1; queue[tail++] = j }
            }
            if (x > 0) visit(i - 1)
            if (x < w - 1) visit(i + 1)
            if (i >= w) visit(i - w)
            if (i < w * (h - 1)) visit(i + w)
        }
        return BooleanArray(w * h) { depth[it] >= 0 }
    }

    /** Opacity (0..1) of the edited picture: full in [area] and a little around it, then fading out. */
    fun soften(area: BooleanArray, w: Int, h: Int, spread: Int, fade: Int): FloatArray {
        val wide = blur(FloatArray(w * h) { if (area[it]) 1f else 0f }, w, h, spread)
        val solid = FloatArray(w * h) { if (wide[it] > 0.001f) 1f else 0f }
        val soft = blur(solid, w, h, fade)
        return FloatArray(w * h) { if (area[it]) 1f else soft[it] }
    }

    /** Average color shift (r, g, b) of the edited picture where nothing should have changed. */
    fun colorShift(before: IntArray, after: IntArray, area: BooleanArray): FloatArray {
        val sum = LongArray(3)
        var n = 0
        for (i in area.indices) if (!area[i]) {
            for (c in 0..2) {
                val s = 16 - 8 * c
                sum[c] += ((before[i] shr s and 255) - (after[i] shr s and 255)).toLong()
            }
            n++
        }
        return FloatArray(3) { if (n == 0) 0f else (sum[it].toFloat() / n).coerceIn(-25f, 25f) }
    }

    /** Box blur; cells beyond the border count as the border cell. */
    private fun blur(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        if (r <= 0) return src
        val n = 2 * r + 1
        val mid = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (k in -r..r) s += src[y * w + (x + k).coerceIn(0, w - 1)]
            mid[y * w + x] = s / n
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (k in -r..r) s += mid[(y + k).coerceIn(0, h - 1) * w + x]
            out[y * w + x] = s / n
        }
        return out
    }
}
