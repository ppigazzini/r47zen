package io.github.ppigazzini.r47zen.core.geometry

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

// Reduce 4x coverage to the device size by averaging the area each device pixel
// covers, so the label's antialiasing is the 4x image's true coverage.
internal object AreaReducer {
    private const val FULL = 0xFF
    private const val HALF = 0.5f

    // Output pixel k covers input [k / factor, (k + 1) / factor) along each axis,
    // and the part of a footprint past the image's edge is paper.
    fun reduce(coverage: MagnifiedImage, factorX: Float, factorY: Float): DeviceCoverage {
        val width = coverage.width
        val height = coverage.height
        val outWidth = ceil(width * factorX).toInt()
        val outHeight = ceil(height * factorY).toInt()
        val rows = Array(height) { row ->
            FloatArray(outWidth) { column -> average(column, factorX, width) { coverage.values[row * width + it] } }
        }
        val alpha = ByteArray(outWidth * outHeight)
        for (row in 0 until outHeight) {
            for (column in 0 until outWidth) {
                val value = average(row, factorY, height) { rows[it][column] }
                alpha[row * outWidth + column] = (value * FULL + HALF).toInt().toByte()
            }
        }
        return DeviceCoverage(outWidth, outHeight, alpha)
    }

    private inline fun average(output: Int, factor: Float, size: Int, value: (Int) -> Float): Float {
        val start = output / factor
        val end = min((output + 1) / factor, size.toFloat())
        var sum = 0f
        var index = floor(start).toInt()
        while (index < end) {
            sum += value(index) * (min(end, index + 1f) - maxOf(start, index.toFloat()))
            index++
        }
        return sum * factor
    }
}
