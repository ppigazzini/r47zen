package io.github.ppigazzini.r47zen.core.geometry

import kotlin.math.abs
import kotlin.math.floor

// Magnify design pixels four times by two doublings by data-dependent
// triangulation. Each square of four samples splits into two triangles, and a
// point takes the linear interpolation of its triangle's corners, so a doubling
// keeps every sample's value and invents no new level. The split follows the
// diagonal whose ends differ least, the ink one on a tie: on a two-level
// staircase that is the stair's own slope, so the 4x image straightens 1:1
// stairs and bevels the steps of steeper ones, and where two ink pixels touch
// only at a corner the surface stays full ink between them, so a one-pixel
// diagonal stroke stays whole. Yu, Morse, and Sederberg (IEEE CG&A 21(3), 2001)
// optimize the split over a whole image; the per-square rule is this repo's.
//
// The doublings carry the surface's values, never a cut: a cut to ink and paper
// at 2x lands every sample on the midline of a ramp, where the tie rule alone
// would decide, and either way of breaking it skews the weight.
// PixelLabelScaler cuts the 4x image.
internal object TriangulationMagnifier {
    private enum class Split { MAIN, ANTI }

    private const val HALF = 0.5f

    // Two doublings make MagnifiedImage.MAGNIFICATION.
    fun magnify(pixels: DesignPixels): MagnifiedImage {
        val levels = FloatArray(pixels.ink.size) { if (pixels.ink[it]) 1f else 0f }
        return double(double(MagnifiedImage(levels, pixels.width, pixels.height)))
    }

    // Sample the triangulated surface at the centers of a grid twice as fine:
    // fine pixels 2i and 2i + 1 lie a quarter sample either side of sample i.
    private fun double(source: MagnifiedImage): MagnifiedImage {
        val width = source.width * 2
        val height = source.height * 2
        val values = FloatArray(width * height)
        for (row in 0 until height) {
            val y = (row + HALF) / 2f - HALF
            val top = floor(y).toInt()
            for (column in 0 until width) {
                val x = (column + HALF) / 2f - HALF
                val left = floor(x).toInt()
                values[row * width + column] = surface(source, left, top, x - left, y - top)
            }
        }
        return MagnifiedImage(values, width, height)
    }

    // The surface at (fx, fy) inside the square whose top-left sample is
    // (left, top): a top-left, b top-right, c bottom-left, d bottom-right.
    private fun surface(source: MagnifiedImage, left: Int, top: Int, fx: Float, fy: Float): Float {
        val a = source.at(left, top)
        val b = source.at(left + 1, top)
        val c = source.at(left, top + 1)
        val d = source.at(left + 1, top + 1)
        return when (split(a, b, c, d)) {
            Split.MAIN -> if (fx >= fy) a + fx * (b - a) + fy * (d - b) else a + fy * (c - a) + fx * (d - c)
            Split.ANTI -> if (fx + fy <= 1f) {
                a + fx * (b - a) + fy * (c - a)
            } else {
                d + (1f - fx) * (c - d) + (1f - fy) * (b - d)
            }
        }
    }

    // The diagonal whose ends differ least, main from a to d, anti from b to c;
    // on a tie, the one carrying more ink.
    private fun split(a: Float, b: Float, c: Float, d: Float): Split {
        val mainStep = abs(a - d)
        val antiStep = abs(b - c)
        return when {
            mainStep < antiStep -> Split.MAIN
            antiStep < mainStep -> Split.ANTI
            a + d >= b + c -> Split.MAIN
            else -> Split.ANTI
        }
    }
}
