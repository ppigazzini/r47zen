package io.github.ppigazzini.r47zen.core.geometry

// The guards PixelLabelScaler lays over the cut 4x image, before the
// reduction, so that smoothing a glyph never destroys it.
//
// The first doubling keeps every design pixel's value at its center, but the
// second samples between the first's samples, so it can join two half-ink
// samples across a one-pixel gap and fill the gap's center, as in m, K, and the
// multiplication sign. Every design pixel's center therefore keeps its value:
// the inner 2x2 of its 4x block is pinned to ink or paper, and the smoothing
// lives in the outer ring, where pixels meet. A paper pixel with ink on both
// sides in its row or its column is a gap, and its whole block stays paper:
// between dense strokes, as in the hourglass or a hatched square, a pinned
// center alone is a dot too small to read at 1.9x. So no design pixel is lost
// and no gap narrows.
//
// A pixel with no ink neighbor comes out of the doublings as a diamond of half
// its area; it is drawn as an octagon instead, its 4x block less the corners,
// so the reduction keeps it a round dot.
internal object DesignPixelGuards {
    private const val SIZE = MagnifiedImage.MAGNIFICATION

    // The inner 2x2 of a 4x block, a design pixel's center, and the whole block.
    private val CENTER_SPAN = 1..2
    private val BLOCK_SPAN = 0 until SIZE

    fun apply(source: DesignPixels, coverage: MagnifiedImage) {
        pinCenters(source, coverage.values)
        drawLonePixelsAsOctagons(source, coverage.values)
    }

    // The inner 2x2 of each design pixel's 4x block takes the pixel's own value,
    // and a gap's whole block is paper.
    private fun pinCenters(source: DesignPixels, coverage: FloatArray) {
        val fineWidth = source.width * SIZE
        for (row in 0 until source.height) {
            for (column in 0 until source.width) {
                val ink = inkAt(source, column, row)
                val span = if (!ink && isGap(source, column, row)) BLOCK_SPAN else CENTER_SPAN
                fill(coverage, fineWidth, row * SIZE * fineWidth + column * SIZE, span, if (ink) 1f else 0f)
            }
        }
    }

    // Fill `span` x `span` of the block whose top-left 4x pixel is `origin`.
    private fun fill(coverage: FloatArray, fineWidth: Int, origin: Int, span: IntRange, value: Float) {
        for (dy in span) {
            for (dx in span) {
                coverage[origin + dy * fineWidth + dx] = value
            }
        }
    }

    private fun isGap(source: DesignPixels, column: Int, row: Int): Boolean =
        between(source, column - 1, row, column + 1, row) || between(source, column, row - 1, column, row + 1)

    private fun between(source: DesignPixels, x1: Int, y1: Int, x2: Int, y2: Int): Boolean =
        inkAt(source, x1, y1) && inkAt(source, x2, y2)

    private fun drawLonePixelsAsOctagons(source: DesignPixels, coverage: FloatArray) {
        val fineWidth = source.width * SIZE
        for (row in 0 until source.height) {
            for (column in 0 until source.width) {
                if (inkAt(source, column, row) && !hasInkNeighbor(source, column, row)) {
                    paintOctagon(coverage, fineWidth, row * SIZE * fineWidth + column * SIZE)
                }
            }
        }
    }

    // The block whose top-left 4x pixel is `origin`, less its four corner pixels.
    private fun paintOctagon(coverage: FloatArray, fineWidth: Int, origin: Int) {
        val last = SIZE - 1
        for (dy in 0 until SIZE) {
            for (dx in 0 until SIZE) {
                val corner = (dx == 0 || dx == last) && (dy == 0 || dy == last)
                if (!corner) {
                    coverage[origin + dy * fineWidth + dx] = 1f
                }
            }
        }
    }

    private fun hasInkNeighbor(source: DesignPixels, column: Int, row: Int): Boolean {
        for (dy in -1..1) {
            for (dx in -1..1) {
                if ((dx != 0 || dy != 0) && inkAt(source, column + dx, row + dy)) {
                    return true
                }
            }
        }
        return false
    }

    private fun inkAt(source: DesignPixels, column: Int, row: Int): Boolean = source.inkAt(column, row)
}
