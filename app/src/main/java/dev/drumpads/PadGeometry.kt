package dev.drumpads

import kotlin.math.ln
import kotlin.math.min

internal data class PadBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

internal object PadGeometry {
    const val MAX_COUNT = 25

    /**
     * Pick a row count that keeps the pads close to square. Each row uses its
     * full width, with at most one more pad than its neighbour. Even prime
     * counts never leave dead slots or a lone cell in a long final row.
     */
    fun layout(width: Int, height: Int, count: Int, spacing: Int): List<PadBounds> {
        require(count in 1..MAX_COUNT)
        if (width <= 0 || height <= 0) return emptyList()

        var bestScore = Double.POSITIVE_INFINITY
        var rows = 1
        var gap = 0
        for (r in 1..count) {
            val wideRow = (count + r - 1) / r
            val g = min(spacing.coerceAtLeast(0), min(width / wideRow, height / r) / 8)
            val padHeight = (height - g * (r - 1)).toDouble() / r
            // Favour a regular grid when the shapes are close. On taller
            // screens a little vertical space helps fit a glyph over a label.
            val targetRatio = if (height > width) 0.9 else 1.0
            var score = if (count % r == 0) 0.0 else 0.14 * count
            for (row in 0 until r) {
                val columns = columnsInRow(count, r, row)
                val padWidth = (width - g * (columns - 1)).toDouble() / columns
                // Log gives equal weight to reciprocal departures from the target.
                val distortion = ln(padWidth / padHeight / targetRatio)
                score += columns * distortion * distortion
            }
            if (score < bestScore) {
                rows = r
                gap = g
                bestScore = score
            }
        }

        // Divide cumulative distances so rounding never loses the last pixel.
        val result = ArrayList<PadBounds>(count)
        val usableHeight = height - (rows - 1) * gap
        for (row in 0 until rows) {
            val columns = columnsInRow(count, rows, row)
            val usableWidth = width - (columns - 1) * gap
            val top = row * usableHeight / rows + row * gap
            val bottom = (row + 1) * usableHeight / rows + row * gap
            for (col in 0 until columns) {
                val left = col * usableWidth / columns + col * gap
                val right = (col + 1) * usableWidth / columns + col * gap
                result.add(PadBounds(left, top, right, bottom))
            }
        }
        return result
    }

    fun hitTest(pads: List<PadBounds>, x: Float, y: Float): Int {
        for (i in pads.indices) {
            val p = pads[i]
            if (x >= p.left && x < p.right && y >= p.top && y < p.bottom) return i
        }
        return -1
    }

    private fun columnsInRow(count: Int, rows: Int, row: Int) =
        count / rows + if (row < count % rows) 1 else 0
}
