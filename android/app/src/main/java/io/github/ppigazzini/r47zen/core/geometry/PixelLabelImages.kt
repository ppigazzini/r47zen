package io.github.ppigazzini.r47zen.core.geometry

// The images PixelLabelScaler passes between its steps.

// A label's design pixels, ink or paper, one per font pixel; outside is paper.
internal class DesignPixels(val ink: BooleanArray, val width: Int, val height: Int) {
    fun inkAt(column: Int, row: Int): Boolean =
        column in 0 until width && row in 0 until height && ink[row * width + column]
}

// An image on the 4x grid, 0 paper to 1 ink: TriangulationMagnifier's surface,
// with the outline at 0.5, or the ink PixelLabelScaler cuts from it. Outside is
// paper.
internal class MagnifiedImage(val values: FloatArray, val width: Int, val height: Int) {
    companion object {
        // Each design pixel is cut into this many pixels a side before the reduction.
        const val MAGNIFICATION = 4
    }

    fun at(column: Int, row: Int): Float =
        if (column in 0 until width && row in 0 until height) values[row * width + column] else 0f
}

// The label at its device size: one alpha byte per device pixel.
internal class DeviceCoverage(val width: Int, val height: Int, val alpha: ByteArray) {
    fun at(column: Int, row: Int): Int = alpha[row * width + column].toInt() and FULL

    private companion object {
        const val FULL = 0xFF
    }
}
