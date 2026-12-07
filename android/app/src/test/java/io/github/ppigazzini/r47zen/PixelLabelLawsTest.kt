package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.geometry.AreaReducer
import io.github.ppigazzini.r47zen.core.geometry.DesignPixels
import io.github.ppigazzini.r47zen.core.geometry.MagnifiedImage
import io.github.ppigazzini.r47zen.core.geometry.TriangulationMagnifier
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.of
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// The laws TriangulationMagnifier and AreaReducer state in their headers, as
// properties over random glyphs and scales. PixelLabelScalerTest pins the
// pipeline's look on chosen shapes; these hold each step to its own law on any
// input: the magnifier interpolates, so it invents no level and commutes with
// the square's symmetries, and the reducer averages area, so it keeps a glyph's
// total ink and treats what lies past the edge as paper. Kotest runs each from
// a fixed seed and shrinks a failure to its smallest input. Pure Kotlin, so
// this runs on the plain JVM.
//
// `mutation_spot_check.sh` holds a mutant to the mirror law and one to byte rounding.
class PixelLabelLawsTest {
    @Test
    fun magnify_isFourTimesEachSide_andInventsNoLevel() {
        runBlocking {
            checkAll(CONFIG, GLYPHS) { glyph ->
                val image = TriangulationMagnifier.magnify(glyph)
                assertEquals(glyph.width * MAGNIFICATION, image.width)
                assertEquals(glyph.height * MAGNIFICATION, image.height)
                // Two doublings of an ink-or-paper image sample linear
                // interpolations at quarter offsets, so every value is a
                // sixteenth between paper and ink, exactly.
                for (value in image.values) {
                    val sixteenths = value * SIXTEENTHS
                    assertTrue("value $value outside paper..ink", value in 0f..1f)
                    assertEquals("value $value is not a sixteenth", sixteenths.toInt().toFloat(), sixteenths, 0f)
                }
            }
        }
    }

    @Test
    fun magnify_keepsABlankGlyphPaper_andAFullGlyphInkInside() {
        val blank = TriangulationMagnifier.magnify(DesignPixels(BooleanArray(12), 4, 3))
        assertTrue("a blank glyph gained ink", blank.values.all { it == 0f })
        // Outside a glyph is paper, so the surface ramps down over the last
        // sample: on the 4x grid the outer three pixels of each side, and only
        // they, fall below full ink.
        val full = TriangulationMagnifier.magnify(DesignPixels(BooleanArray(12) { true }, 4, 3))
        for (row in 0 until full.height) {
            for (column in 0 until full.width) {
                val inside = row in BORDER until full.height - BORDER && column in BORDER until full.width - BORDER
                assertEquals("($column, $row) inside=$inside", inside, full.at(column, row) == 1f)
            }
        }
    }

    @Test
    fun magnify_commutesWithTransposition() {
        runBlocking {
            checkAll(CONFIG, GLYPHS) { glyph ->
                assertSameImage(
                    transposed(TriangulationMagnifier.magnify(glyph)),
                    TriangulationMagnifier.magnify(transposed(glyph)),
                )
            }
        }
    }

    @Test
    fun magnify_commutesWithAHalfTurn() {
        runBlocking {
            checkAll(CONFIG, GLYPHS) { glyph ->
                assertSameImage(
                    halfTurned(TriangulationMagnifier.magnify(glyph)),
                    TriangulationMagnifier.magnify(halfTurned(glyph)),
                )
            }
        }
    }

    // A mirror swaps the two diagonals, and the split picks the ink-carrying
    // one on a step tie, so a stroke and its mirror image magnify alike. Where
    // both steps and both diagonal sums tie, the corners form a ramp, which
    // either split interpolates the same.
    @Test
    fun magnify_commutesWithAMirror() {
        runBlocking {
            checkAll(CONFIG, GLYPHS) { glyph ->
                assertSameImage(
                    mirrored(TriangulationMagnifier.magnify(glyph)),
                    TriangulationMagnifier.magnify(mirrored(glyph)),
                )
            }
        }
    }

    @Test
    fun reduce_isTheScaledSize_andKeepsTheTotalInk() {
        runBlocking {
            checkAll(CONFIG, GLYPHS, FACTORS, FACTORS) { glyph, factorX, factorY ->
                val image = TriangulationMagnifier.magnify(glyph)
                val coverage = AreaReducer.reduce(image, factorX, factorY)
                assertEquals(ceilInt(image.width * factorX), coverage.width)
                assertEquals(ceilInt(image.height * factorY), coverage.height)
                // Each device pixel averages the 4x area it covers, so the ink
                // it holds, scaled back by that area, sums to the 4x total;
                // rounding to a byte loses at most half a step a pixel.
                val inkIn = image.values.sum()
                val inkOut = (0 until coverage.width * coverage.height)
                    .sumOf { coverage.alpha[it].toInt() and FULL }
                    .toFloat() / FULL / (factorX * factorY)
                val rounding = coverage.width * coverage.height * HALF_STEP / (factorX * factorY)
                assertTrue(
                    "ink $inkIn became $inkOut at $factorX x $factorY",
                    abs(inkOut - inkIn) <= rounding + TOLERANCE,
                )
            }
        }
    }

    @Test
    fun reduce_atScaleOne_isTheImageRounded() {
        runBlocking {
            checkAll(CONFIG, GLYPHS) { glyph ->
                val image = TriangulationMagnifier.magnify(glyph)
                val coverage = AreaReducer.reduce(image, 1f, 1f)
                for (index in image.values.indices) {
                    assertEquals((image.values[index] * FULL + 0.5f).toInt(), coverage.alpha[index].toInt() and FULL)
                }
            }
        }
    }

    @Test
    fun reduce_readsPastTheEdgeAsPaper() {
        // A full-ink 4x image whose last device pixel overhangs the edge: that
        // pixel covers part image and part paper, and no ink from another row
        // or column leaks into it.
        val image = MagnifiedImage(FloatArray(12 * 8) { 1f }, 12, 8)
        val coverage = AreaReducer.reduce(image, OVERHANG, OVERHANG)
        val lastColumn = coverage.width - 1
        val lastRow = coverage.height - 1
        for (row in 0 until lastRow) {
            assertTrue("an inside pixel lost ink", coverage.at(0, row) == FULL)
            assertTrue("the overhanging column took ink from past the edge", coverage.at(lastColumn, row) < FULL)
        }
        assertTrue("the overhanging corner took ink from past the edge", coverage.at(lastColumn, lastRow) < FULL)
    }

    private fun assertSameImage(expected: MagnifiedImage, actual: MagnifiedImage) {
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        for (index in expected.values.indices) {
            assertEquals("pixel $index", expected.values[index], actual.values[index], TOLERANCE)
        }
    }

    // Row r, column c of the transpose is row c, column r of the original.
    private fun transposed(glyph: DesignPixels): DesignPixels =
        DesignPixels(
            BooleanArray(glyph.ink.size) { glyph.inkAt(it / glyph.height, it % glyph.height) },
            glyph.height,
            glyph.width,
        )

    private fun transposed(image: MagnifiedImage): MagnifiedImage =
        MagnifiedImage(
            FloatArray(image.values.size) { image.at(it / image.height, it % image.height) },
            image.height,
            image.width,
        )

    private fun halfTurned(glyph: DesignPixels): DesignPixels =
        DesignPixels(BooleanArray(glyph.ink.size) { glyph.ink[glyph.ink.lastIndex - it] }, glyph.width, glyph.height)

    private fun halfTurned(image: MagnifiedImage): MagnifiedImage =
        MagnifiedImage(
            FloatArray(image.values.size) { image.values[image.values.lastIndex - it] },
            image.width,
            image.height,
        )

    private fun mirrored(glyph: DesignPixels): DesignPixels =
        DesignPixels(
            BooleanArray(glyph.ink.size) { glyph.inkAt(glyph.width - 1 - it % glyph.width, it / glyph.width) },
            glyph.width,
            glyph.height,
        )

    private fun mirrored(image: MagnifiedImage): MagnifiedImage =
        MagnifiedImage(
            FloatArray(image.values.size) { image.at(image.width - 1 - it % image.width, it / image.width) },
            image.width,
            image.height,
        )

    private fun ceilInt(value: Float): Int = kotlin.math.ceil(value).toInt()

    private companion object {
        const val MAGNIFICATION = 4
        const val SIXTEENTHS = 16f
        const val FULL = 0xFF
        const val HALF_STEP = 0.5f / 0xFF
        const val TOLERANCE = 1e-4f
        const val OVERHANG = 0.3f
        const val BORDER = 3
        val CONFIG = PropTestConfig(seed = 47L, iterations = 300)

        // Glyphs up to 7 x 7 design pixels, every pixel ink or paper.
        val GLYPHS = Arb.int(1..7).let { side ->
            Arb.bind(side, side, Arb.list(Arb.boolean(), 49..49)) { width, height, bits ->
                DesignPixels(BooleanArray(width * height) { bits[it] }, width, height)
            }
        }

        // Device sizes the keys use, and odd ones between.
        val FACTORS = Arb.of(0.125f, 0.2f, 0.25f, 0.3f, 0.37f, 0.5f, 0.66f, 0.75f, 1f)
    }
}
