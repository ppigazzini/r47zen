package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.geometry.R47TopLabelSolverPolicy
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLaneGroupInput
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLaneLayout
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLanePlacement
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// The lane solver's invariants, as properties over random rows of keys, before
// any rewrite of its search. TopLabelLaneLayoutTest pins chosen rows; these
// hold on any row of the shapes the keypad lays out: keys at an even pitch,
// label pairs from none to wider than two keys. Every key gets one placement;
// every scale lies in [0, 1] on the solver's ladder, whole steps down from 1
// or a floor, even on a row no layout satisfies; a row whose labels already
// fit comes back untouched; and on a row it can lay out, neighbors keep the
// required gap. The shift budget is not
// a law: once the budget phase fails, the solver may shift past it. Kotest
// runs each from a fixed seed and shrinks a failure to its smallest row.
//
// `mutation_spot_check.sh` holds a mutant to the first two: one placement per key, and every scale
// in [0, 1].
class TopLabelLaneLayoutPropertyTest {
    @Test
    fun solve_placesEveryKeyOnce() {
        runBlocking {
            checkAll(CONFIG, ROWS) { row ->
                assertEquals(row.map { it.code }.toSet(), TopLabelLaneLayout.solve(row).keys)
            }
        }
    }

    @Test
    fun solve_keepsEveryScaleOnTheLadder() {
        runBlocking {
            checkAll(CONFIG, Arb.choice(ROWS, CRAMPED_ROWS)) { row ->
                for ((code, placement) in TopLabelLaneLayout.solve(row)) {
                    for (scale in listOf(placement.fScale, placement.gScale)) {
                        assertTrue("key $code scale $scale outside [0, 1]", scale in 0f..1f)
                        assertTrue("key $code scale $scale is off the ladder", onLadder(scale))
                    }
                }
            }
        }
    }

    @Test
    fun solve_leavesARowThatFitsUntouched() {
        runBlocking {
            checkAll(CONFIG, FITTING_ROWS) { row ->
                for ((code, placement) in TopLabelLaneLayout.solve(row)) {
                    assertEquals("key $code moved or shrank", TopLabelLanePlacement.DEFAULT, placement)
                }
            }
        }
    }

    @Test
    fun solve_keepsTheRequiredGapBetweenNeighbors() {
        runBlocking {
            checkAll(CONFIG, ROWS) { row ->
                val placements = TopLabelLaneLayout.solve(row)
                for ((left, right) in row.zipWithNext()) {
                    val leftRight = extent(left, placements.getValue(left.code)).endInclusive
                    val rightLeft = extent(right, placements.getValue(right.code)).start
                    val required = max(left.gapWidth, right.gapWidth) * 2f
                    assertTrue(
                        "keys ${left.code} and ${right.code} are ${rightLeft - leftRight} apart, need $required",
                        rightLeft - leftRight >= required - TOLERANCE,
                    )
                }
            }
        }
    }

    // A label pair's span at its placement: the f label, the gap, and the g
    // label, centered on the key's shifted center.
    private fun extent(
        group: TopLabelLaneGroupInput,
        placement: TopLabelLanePlacement,
    ): ClosedFloatingPointRange<Float> {
        val g = if (group.hasGLabel) group.gWidth(placement.gScale) + group.gFixedWidth else 0f
        val width = group.fWidth(placement.fScale) + group.fFixedWidth + group.gapWidth + g
        val center = group.centerX + placement.centerShift
        return (center - width / 2f)..(center + width / 2f)
    }

    // Whole steps down from 1, or one of the floors the search stops at.
    private fun onLadder(scale: Float): Boolean {
        val steps = (1f - scale) / R47TopLabelSolverPolicy.TOP_F_G_LABEL_SCALE_STEP
        return abs(steps - steps.roundToInt()) < LADDER_TOLERANCE ||
            abs(scale - R47TopLabelSolverPolicy.TOP_F_G_LABEL_MIN_SCALE) < TOLERANCE ||
            scale == 0f
    }

    private companion object {
        const val TOLERANCE = 0.01f
        const val LADDER_TOLERANCE = 0.001f
        val CONFIG = PropTestConfig(seed = 47L, iterations = 400)

        // A row of 1 to 7 keys at an even pitch, each with an f label and, in
        // most, a g label, from none to wider than two keys.
        val ROWS = row(maxLabelOfPitch = 160)

        // The same rows with every label pair narrower than half its key.
        val FITTING_ROWS = row(maxLabelOfPitch = 18)

        // Rows no layout can satisfy: labels up to three keys wide, a marker
        // outline that never scales, and screen edges at the row's ends, so
        // the search reaches its last floor.
        val CRAMPED_ROWS = Arb.bind(
            Arb.int(40..80),
            Arb.int(2..12),
            Arb.list(
                Arb.bind(Arb.int(0..300), Arb.int(0..300), Arb.int(0..60)) { f, g, fixed -> Triple(f, g, fixed) },
                2..7,
            ),
        ) { pitch, gap, labels ->
            labels.mapIndexed { index, (f, g, fixed) ->
                TopLabelLaneGroupInput(
                    code = index + 1,
                    centerX = 100f + index * pitch,
                    bodyWidth = pitch * BODY_OF_PITCH,
                    fTextWidth = pitch * f / PERCENT,
                    gTextWidth = pitch * g / PERCENT,
                    gapWidth = gap.toFloat(),
                    maxShift = 0f,
                    minLeftEdge = 100f - pitch / 2f,
                    maxRightEdge = 100f + (labels.size - 1) * pitch + pitch / 2f,
                    fFixedWidth = pitch * fixed / PERCENT,
                )
            }
        }

        fun row(maxLabelOfPitch: Int) = Arb.bind(
            Arb.int(60..140),
            Arb.int(2..12),
            Arb.int(0..30),
            Arb.list(Arb.bind(Arb.int(0..maxLabelOfPitch), Arb.int(0..maxLabelOfPitch)) { f, g -> f to g }, 1..7),
        ) { pitch, gap, shiftPercent, labels ->
            labels.mapIndexed { index, (f, g) ->
                TopLabelLaneGroupInput(
                    code = index + 1,
                    centerX = 100f + index * pitch,
                    bodyWidth = pitch * BODY_OF_PITCH,
                    fTextWidth = pitch * f / PERCENT,
                    gTextWidth = pitch * g / PERCENT,
                    gapWidth = gap.toFloat(),
                    maxShift = pitch * shiftPercent / PERCENT,
                )
            }
        }

        const val BODY_OF_PITCH = 0.8f
        const val PERCENT = 100f
    }
}
