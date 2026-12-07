package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.geometry.DesignPixels
import io.github.ppigazzini.r47zen.core.geometry.DeviceCoverage
import io.github.ppigazzini.r47zen.core.geometry.MagnifiedImage
import io.github.ppigazzini.r47zen.core.geometry.PixelLabelScaler
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// The label scaler's four steps together, at scale 4 unless a test says otherwise. A lone pixel
// becomes an octagon, its 4x block less the corners; a one-pixel diagonal stays one edge-connected
// stroke; a 1:1 staircase is the same one pixel along the diagonal, so straight; a
// two-rows-per-step staircase, as in the 7, is beveled while the inner four pixels of every ink
// pixel stay ink; a solid block keeps its weight within 3% at 1.9x, 2.4x, and 3.4x; a one-pixel
// stroke at every phase of the device grid keeps its darkest pixel at 0.9 or more at those scales;
// no ink appears more than one source pixel from the glyph; and a lone pixel and a diagonal keep
// half coverage for every source pixel at those scales. Without the octagon the lone-pixel tests
// fail, and with bilinear doublings the diagonal and staircase tests fail.
//
// Sources are rows of '#' (ink) and '.' (paper). At scale 4 the reduction
// averages one 4x pixel per device pixel, so the result is the 4x image itself:
// source pixel (i, j) owns device pixels [4i, 4i + 4) on each axis.
class PixelLabelScalerTest {
    @Test
    fun aLonePixel_becomesAnOctagon() {
        val coverage = scale(listOf(".....", ".....", "..#..", ".....", "....."), FOUR)

        for (y in 0 until coverage.height) {
            for (x in 0 until coverage.width) {
                val dx = x - 2 * MAGNIFIED
                val dy = y - 2 * MAGNIFIED
                val inBlock = dx in 0 until MAGNIFIED && dy in 0 until MAGNIFIED
                val corner = (dx == 0 || dx == MAGNIFIED - 1) && (dy == 0 || dy == MAGNIFIED - 1)
                assertEquals("($x, $y)", if (inBlock && !corner) FULL else 0, coverage.at(x, y))
            }
        }
    }

    @Test
    fun aOnePixelDiagonal_staysOneConnectedStroke() {
        val rows = listOf("#.....", ".#....", "..#...", "...#..", "....#.", ".....#")

        val coverage = scale(rows, FOUR)

        // Every ink pixel is reachable from the first by edge-adjacent steps.
        val ink = (0 until coverage.height).flatMap { y ->
            (0 until coverage.width).filter { x -> coverage.at(x, y) == FULL }.map { x -> x to y }
        }.toSet()
        val seen = mutableSetOf(ink.first())
        val queue = ArrayDeque(seen)
        while (queue.isNotEmpty()) {
            val (x, y) = queue.removeFirst()
            for (next in listOf(x + 1 to y, x - 1 to y, x to y + 1, x to y - 1)) {
                if (next in ink && seen.add(next)) {
                    queue.addLast(next)
                }
            }
        }
        assertEquals(ink.size, seen.size)
    }

    @Test
    fun aOneToOneStaircase_becomesAStraightEdge() {
        val size = 8
        val rows = (0 until size).map { y -> (0 until size).joinToString("") { x -> if (x <= y) "#" else "." } }

        val coverage = scale(rows, FOUR)

        // A straight 45-degree edge looks the same one pixel along the
        // diagonal; a staircase changes within each step. Away from the border.
        val margin = MAGNIFIED * 2
        for (y in margin until coverage.height - margin) {
            for (x in margin until coverage.width - margin) {
                assertEquals("($x, $y)", coverage.at(x, y), coverage.at(x + 1, y + 1))
            }
        }
    }

    @Test
    fun aSteepStaircase_isBeveled_andKeepsEverySourcePixel() {
        // Two rows per step, as the stem of the standard font's 7.
        val rows = listOf("....##", "....##", "...##.", "...##.", "..##..", "..##..", ".##...", ".##...")

        val coverage = scale(rows, FOUR)

        val pixels = rows.flatMapIndexed { j, row -> row.indices.map { i -> Triple(i, j, row[i] == '#') } }
        // The inner four pixels of every ink pixel's block stay ink.
        for ((i, j) in pixels.filter { it.third }.map { it.first to it.second }) {
            assertTrue("($i, $j) lost its center", block(coverage, i, j, 1..2).all { it == FULL })
        }
        val beveled = pixels.any { (i, j, ink) ->
            block(coverage, i, j, 0 until MAGNIFIED).any { it != if (ink) FULL else 0 }
        }
        assertTrue("the steps came out as plain blocks", beveled)
    }

    // The coverage of source pixel (i, j)'s 4x block, over `span` on each axis.
    private fun block(coverage: DeviceCoverage, i: Int, j: Int, span: IntRange): List<Int> =
        span.flatMap { dy -> span.map { dx -> coverage.at(i * MAGNIFIED + dx, j * MAGNIFIED + dy) } }

    @Test
    fun aSolidShape_keepsItsWeight() {
        val rows = List(SOLID) { "#".repeat(SOLID) }
        for (scale in SCALES) {
            val coverage = scale(rows, scale)
            val ink = (0 until coverage.height).sumOf { y ->
                (0 until coverage.width).sumOf { x -> coverage.at(x, y) }
            }
            val ratio = ink / (SOLID * SOLID * scale * scale * FULL)
            assertTrue("scale $scale weight $ratio", abs(ratio - 1f) <= WEIGHT_TOLERANCE)
        }
    }

    @Test
    fun aOnePixelStroke_staysDark_atEveryPhase() {
        // A vertical stroke one font pixel wide at every column of a wide grid, so
        // it falls at every phase of the device grid: its darkest pixel keeps 0.9
        // or more, so no step blurs a thin stroke away.
        for (scale in SCALES) {
            for (column in STROKE_COLUMNS) {
                val rows = List(STROKE_HEIGHT) { ".".repeat(column) + "#" + ".".repeat(STROKE_WIDTH - column - 1) }
                val coverage = scale(rows, scale)
                val middle = footprint(STROKE_HEIGHT / 2, scale, coverage.height)
                val darkest = footprint(column, scale, coverage.width).maxOf { x ->
                    middle.maxOf { y -> coverage.at(x, y) }
                }
                assertTrue("column $column at $scale: $darkest", darkest >= DARK)
            }
        }
    }

    @Test
    fun noInk_appearsMoreThanOneSourcePixelFromTheGlyph() {
        val rows = listOf("......", "......", "..##..", "..#...", "......", "......")

        val coverage = scale(rows, FOUR)

        // The ink spans source pixels 2..3 on each axis.
        for (y in 0 until coverage.height) {
            for (x in 0 until coverage.width) {
                if (x / MAGNIFIED !in 1..4 || y / MAGNIFIED !in 1..4) {
                    assertEquals("($x, $y)", 0, coverage.at(x, y))
                }
            }
        }
    }

    @Test
    fun everySourcePixel_keepsHalfCoverage_atEveryScale() {
        val sources = listOf(
            listOf(".....", ".....", "..#..", ".....", "....."),
            listOf("#.....", ".#....", "..#...", "...#..", "....#.", ".....#"),
        )
        for (rows in sources) {
            for (scale in SCALES) {
                val coverage = scale(rows, scale)
                val ink = rows.flatMapIndexed { j, row -> row.indices.filter { row[it] == '#' }.map { i -> i to j } }
                for ((i, j) in ink) {
                    val peak = footprint(i, scale, coverage.width).maxOf { x ->
                        footprint(j, scale, coverage.height).maxOf { y -> coverage.at(x, y) }
                    }
                    assertTrue("$rows ($i, $j) scale $scale: $peak", peak >= HALF)
                }
            }
        }
    }

    private fun scale(rows: List<String>, scale: Float): DeviceCoverage {
        val width = rows.first().length
        val ink = BooleanArray(width * rows.size) { index -> rows[index / width][index % width] == '#' }
        return PixelLabelScaler.scale(DesignPixels(ink, width, rows.size), scale, scale)
    }

    private companion object {
        const val FOUR = 4f
        const val MAGNIFIED = MagnifiedImage.MAGNIFICATION
        const val FULL = 255
        const val HALF = 128
        const val SOLID = 8
        const val WEIGHT_TOLERANCE = 0.03f
        const val STROKE_WIDTH = 20
        const val STROKE_HEIGHT = 7
        val STROKE_COLUMNS = 4..15
        const val DARK = 230
        val SCALES = listOf(1.9f, 2.4f, 3.4f)
    }
}
