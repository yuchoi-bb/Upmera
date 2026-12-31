package com.upmera.camera.edit

/** Pure math around the enhancer network, which turns 128×128 pixels into 512×512. */
object EnhanceMath {
    const val TILE = 128
    /** Network output pixels per input pixel. */
    const val UP = 4
    /** Tile border that is thrown away, so neighbouring tiles join without seams. */
    const val PAD = 16
    /** Useful input pixels per tile side. */
    const val STEP = TILE - 2 * PAD
    private const val BLUR = 8

    /**
     * Size the network works on and enlargement of the result (4 or 2): small pictures
     * become up to 4× larger, big ones keep their size and get cleaner.
     */
    fun plan(width: Int, height: Int, maxSide: Int = 4096): Triple<Int, Int, Int> {
        val long = maxOf(width, height)
        if (long * UP <= maxSide) return Triple(width, height, UP)
        val s = minOf(1f, (maxSide / 2).toFloat() / long)
        return Triple((width * s).toInt().coerceAtLeast(1), (height * s).toInt().coerceAtLeast(1), 2)
    }

    /**
     * Final pixels of one tile's useful part. The network's own tint is removed by
     * matching the soft colors of the [input], and [keep] of the original picture
     * ([base], already at the output size) is mixed in for natural texture.
     *
     * [input]: TILE² RGB 0..1, [output]: (TILE·UP)² RGB 0..1, [base]: (STEP·scale)² ARGB.
     */
    fun compose(input: FloatArray, output: FloatArray, base: IntArray, scale: Int, keep: Float): IntArray {
        val big = TILE * UP
        // Difference to the input at input size, blurred: only soft color shifts remain.
        val shift = FloatArray(TILE * TILE * 3)
        for (y in 0 until TILE) for (x in 0 until TILE) for (c in 0..2) {
            var s = 0f
            for (j in 0 until UP) {
                var i = ((y * UP + j) * big + x * UP) * 3 + c
                repeat(UP) { s += output[i]; i += 3 }
            }
            shift[(y * TILE + x) * 3 + c] = input[(y * TILE + x) * 3 + c] - s / (UP * UP)
        }
        blur(shift)

        val block = UP / scale
        val side = STEP * scale
        val out = IntArray(side * side)
        for (y in 0 until side) {
            val fy = PAD + (y + 0.5f) / scale - 0.5f
            val y0 = fy.toInt(); val wy = fy - y0
            for (x in 0 until side) {
                val fx = PAD + (x + 0.5f) / scale - 0.5f
                val x0 = fx.toInt(); val wx = fx - x0
                val b = base[y * side + x]
                var argb = 0xFF shl 24
                for (c in 0..2) {
                    var s = 0f
                    for (j in 0 until block) for (i in 0 until block) {
                        s += output[((PAD * UP + y * block + j) * big + PAD * UP + x * block + i) * 3 + c]
                    }
                    val p = (y0 * TILE + x0) * 3 + c
                    val top = shift[p] * (1 - wx) + shift[p + 3] * wx
                    val bottom = shift[p + TILE * 3] * (1 - wx) + shift[p + TILE * 3 + 3] * wx
                    val net = (s / (block * block) + top * (1 - wy) + bottom * wy) * 255f
                    val bits = 16 - 8 * c
                    val v = net * (1 - keep) + (b shr bits and 255) * keep
                    argb = argb or ((v + 0.5f).toInt().coerceIn(0, 255) shl bits)
                }
                out[y * side + x] = argb
            }
        }
        return out
    }

    /** Box blur of a TILE² RGB plane, in place (running sums; border cells repeat). */
    private fun blur(v: FloatArray) {
        val line = FloatArray(TILE)
        fun pass(start: Int, stride: Int) {
            for (i in 0 until TILE) line[i] = v[start + i * stride]
            var s = 0f
            for (k in -BLUR..BLUR) s += line[k.coerceIn(0, TILE - 1)]
            for (i in 0 until TILE) {
                v[start + i * stride] = s / (2 * BLUR + 1)
                s += line[(i + BLUR + 1).coerceAtMost(TILE - 1)] - line[(i - BLUR).coerceAtLeast(0)]
            }
        }
        for (c in 0..2) {
            for (y in 0 until TILE) pass(y * TILE * 3 + c, 3)
            for (x in 0 until TILE) pass(x * 3 + c, TILE * 3)
        }
    }
}
