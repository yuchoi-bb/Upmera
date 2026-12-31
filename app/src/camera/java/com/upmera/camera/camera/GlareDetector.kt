package com.upmera.camera.camera

/** Grid cells (column, row) of a frame that are washed out by reflected light. */
data class GlareResult(val cols: Int, val rows: Int, val cells: List<Pair<Int, Int>>) {
    val found: Boolean get() = cells.isNotEmpty()
}

/**
 * Finds specular reflections (glare) in a small preview frame: areas where
 * nearly every pixel is clipped to white in all three channels. Plain white
 * paper is normally exposed below clipping, so it does not count.
 */
object GlareDetector {

    /** A pixel counts as clipped when its darkest channel is at least this. */
    private const val CLIPPED = 250

    /** A cell is glare when at least this share of its pixels is clipped. */
    private const val CELL_SHARE = 0.45f

    /** If more than this share of cells is clipped, the whole shot is just overexposed. */
    private const val MAX_FRAME_SHARE = 0.5f

    fun analyze(pixels: IntArray, width: Int, height: Int, cols: Int = 9, rows: Int = 12): GlareResult {
        val cellW = width / cols
        val cellH = height / rows
        if (cellW == 0 || cellH == 0) return GlareResult(cols, rows, emptyList())

        val hits = mutableListOf<Pair<Int, Int>>()
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                var clipped = 0
                for (y in row * cellH until (row + 1) * cellH) {
                    val base = y * width
                    for (x in col * cellW until (col + 1) * cellW) {
                        val p = pixels[base + x]
                        val r = (p shr 16) and 0xFF
                        val g = (p shr 8) and 0xFF
                        val b = p and 0xFF
                        if (minOf(r, g, b) >= CLIPPED) clipped++
                    }
                }
                if (clipped >= CELL_SHARE * cellW * cellH) hits += col to row
            }
        }
        if (hits.size > MAX_FRAME_SHARE * cols * rows) return GlareResult(cols, rows, emptyList())
        return GlareResult(cols, rows, hits)
    }
}
