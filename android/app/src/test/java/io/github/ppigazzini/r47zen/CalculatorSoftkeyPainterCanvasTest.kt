package io.github.ppigazzini.r47zen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import io.github.ppigazzini.r47zen.core.geometry.R47LabelLayoutPolicy
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.SoftkeyLabelSlot
import io.github.ppigazzini.r47zen.core.model.SoftkeyMark
import io.github.ppigazzini.r47zen.render.CalculatorSoftkeyPainter
import io.github.ppigazzini.r47zen.core.geometry.DotsAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyVisualPolicy
import io.github.ppigazzini.r47zen.core.geometry.KeyRenderSpec
import io.github.ppigazzini.r47zen.core.geometry.LineAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.LinesAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.PointSpec
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyAdornmentSlot
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyGeometrySpec
import io.github.ppigazzini.r47zen.core.geometry.TextAlign
import io.github.ppigazzini.r47zen.core.geometry.adornment
import io.github.ppigazzini.r47zen.core.geometry.label
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Locks the softkey render spec and the pixels it draws: the spec cache and its overlay center; a
 * primary label only on a key that leaves it room, at every width from one pixel to the full key's,
 * with and without a mark, and at a positive horizontal scale of at most one; the gray-32
 * empty-slot versus gray-64 populated-slot fill split, with the dotted-row and preview-target
 * decorations on a native empty slot, and an empty slot that shows its press and keeps its fill
 * under ASSIGN's rivets; the reverse-fill preview, the check box, radio, and menu-badge overlays,
 * and the strike-out slash from lower left to upper right; upstream's tick, hatch, rivets, and pair
 * divider at their LCD places in em of the label, scaling with the key and absent without their
 * flag; and a mark in the key's background ink drawn in its fill.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xxhdpi")
class CalculatorSoftkeyPainterCanvasTest {
    @Test
    fun buildRenderSpecReusesCachedSpecForStableInputsAndInvalidatesOnChange() {
        val painter = softkeyPainter()
        val keyState = KeypadKeySnapshot.EMPTY.copy(
            primaryLabel = "FILE",
            sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY,
        )
        val fontSet = NO_FONTS

        val first = painter.buildRenderSpec(
            keyState = keyState,
            fontSet = fontSet,
            width = WIDTH,
            height = HEIGHT,
            isPressed = false,
        )
        val second = painter.buildRenderSpec(
            keyState = keyState,
            fontSet = fontSet,
            width = WIDTH,
            height = HEIGHT,
            isPressed = false,
        )
        val pressed = painter.buildRenderSpec(
            keyState = keyState,
            fontSet = fontSet,
            width = WIDTH,
            height = HEIGHT,
            isPressed = true,
        )

        assertSame(first, second)
        assertNotSame(first, pressed)
    }

    @Test
    fun buildRenderSpecExposesOverlayCenter() {
        val renderSpec = softkeyPainter().buildRenderSpec(
            keyState = KeypadKeySnapshot.EMPTY.copy(
                primaryLabel = "FILE",
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SHOW_CB,
                mark = SoftkeyMark.CHECK_TRUE,
            ),
            fontSet = NO_FONTS,
            width = WIDTH,
            height = HEIGHT,
            isPressed = false,
        )

        val geometry = renderSpec.geometry as SoftkeyGeometrySpec
        val overlayCenter = requireNotNull(geometry.overlayCenter)

        assertEquals(180f, overlayCenter.x, 0.01f)
        assertEquals(130f, overlayCenter.y, 0.01f)
    }

    // A window too small for the keypad lays a softkey out a few pixels wide.
    @Test
    fun primaryLabel_isDrawnOnlyWithRoom_andCondensesOnlyNarrower() {
        val painter = softkeyPainter()
        val failures = mutableListOf<String>()
        for (text in listOf("FILE", "survey ft")) {
            for (mark in listOf(null, SoftkeyMark.CHECK_TRUE)) {
                val reserve = if (mark == null) {
                    KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET
                } else {
                    KeyVisualPolicy.SOFTKEY_PRIMARY_RIGHT_RESERVE_WITH_OVERLAY
                }
                val keyState = KeypadKeySnapshot.EMPTY.copy(
                    primaryLabel = text,
                    sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY or
                        (if (mark == null) 0 else KeypadSceneContract.SCENE_FLAG_SHOW_CB),
                    mark = mark,
                )
                for (width in 1..WIDTH) {
                    val room = width - 2 * KeyVisualPolicy.SOFTKEY_OUTER_INSET -
                        KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET - reserve
                    val label = painter.buildRenderSpec(keyState, NO_FONTS, width, HEIGHT, isPressed = false)
                        .label(SoftkeyLabelSlot.PRIMARY)
                    val where = "'$text' with mark $mark at $width px, room $room px"
                    when {
                        label == null && room > 0f -> failures += "$where: no label"
                        label != null && room <= 0f -> failures += "$where: a label"
                        label != null && !(label.textScaleX > 0f && label.textScaleX <= 1f) ->
                            failures += "$where: horizontal scale ${label.textScaleX}"
                    }
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun buildRenderSpecUsesDarkerFillForNativeEmptySoftkeySlot_untilPressed() {
        val keyState = KeypadKeySnapshot.EMPTY.copy(
            sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY,
        )
        val fontSet = NO_FONTS
        val released = softkeyPainter().buildRenderSpec(keyState, fontSet, WIDTH, HEIGHT, isPressed = false)
        val pressed = softkeyPainter().buildRenderSpec(keyState, fontSet, WIDTH, HEIGHT, isPressed = true)

        assertEquals(Color.rgb(32, 32, 32), released.chrome?.fillColor)
        assertTrue(released.chrome?.pressedAccents?.isEmpty() == true)
        assertEquals(Color.parseColor("#744A2E"), pressed.chrome?.fillColor)
        assertTrue(pressed.chrome?.pressedAccents?.isNotEmpty() == true)
    }

    @Test
    fun buildRenderSpecUsesDarkerFillForDecoratedNativeEmptySoftkeySlot() {
        val renderSpec = softkeyPainter().buildRenderSpec(
            keyState = KeypadKeySnapshot.EMPTY.copy(
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY or
                    KeypadSceneContract.SCENE_FLAG_PREVIEW_TARGET or
                    KeypadSceneContract.SCENE_FLAG_DOTTED_ROW,
            ),
            fontSet = NO_FONTS,
            width = WIDTH,
            height = HEIGHT,
            isPressed = false,
        )

        assertEquals(Color.rgb(32, 32, 32), renderSpec.chrome?.fillColor)
        assertTrue(renderSpec.chrome?.pressedAccents?.isEmpty() == true)
    }

    @Test
    fun buildRenderSpecKeepsDefaultFillForBlankEnabledSoftkey() {
        val renderSpec = softkeyPainter().buildRenderSpec(
            keyState = KeypadKeySnapshot.EMPTY.copy(
                isEnabled = true,
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY,
            ),
            fontSet = NO_FONTS,
            width = WIDTH,
            height = HEIGHT,
            isPressed = false,
        )

        assertEquals(Color.rgb(64, 64, 64), renderSpec.chrome?.fillColor)
    }

    @Test
    fun drawRendersReverseFillPreviewAndStrikePixels() {
        val bitmap = render(
            KeypadKeySnapshot.EMPTY.copy(
                sceneFlags = KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO or
                    KeypadSceneContract.SCENE_FLAG_PREVIEW_TARGET or
                    KeypadSceneContract.SCENE_FLAG_STRIKE_THROUGH or
                    KeypadSceneContract.SCENE_FLAG_STRIKE_OUT or
                    KeypadSceneContract.SCENE_FLAG_STRIKE_LIGHT_INK,
            ),
        )

        // A reverse key's strikes show in the light ink upstream strikes a menu with.
        assertRegionContainsColor(bitmap, 20, 20, Color.rgb(96, 96, 96), tolerance = 4)
        assertRegionContainsColor(bitmap, 96, 138, Color.rgb(229, 171, 90), tolerance = 10)
        assertRegionContainsColor(bitmap, 96, 72, Color.WHITE, tolerance = 28)
        assertRegionContainsColor(bitmap, 30, 117, Color.WHITE, tolerance = 28)
    }

    @Test
    fun drawRendersStrikeOutFromBottomLeftToTopRight() {
        val bitmap = render(
            KeypadKeySnapshot.EMPTY.copy(
                sceneFlags = KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO or
                    KeypadSceneContract.SCENE_FLAG_STRIKE_OUT or
                    KeypadSceneContract.SCENE_FLAG_STRIKE_LIGHT_INK,
            ),
        )

        assertRegionContainsColor(bitmap, 30, 117, Color.WHITE, tolerance = 28)
        assertRegionContainsColor(bitmap, 162, 27, Color.WHITE, tolerance = 28)
        assertRegionLacksColor(bitmap, 30, 27, Color.WHITE, tolerance = 28)
        assertRegionLacksColor(bitmap, 162, 117, Color.WHITE, tolerance = 28)
    }

    @Test
    fun drawRendersCheckboxOverlayPixels() {
        val bitmap = render(
            KeypadKeySnapshot.EMPTY.copy(
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SHOW_CB,
                mark = SoftkeyMark.CHECK_TRUE,
            ),
        )

        assertRegionContainsColor(bitmap, 176, 130, Color.WHITE, tolerance = 28)
        assertRegionContainsColor(bitmap, 183, 128, Color.WHITE, tolerance = 28)
    }

    @Test
    fun drawRendersRadioOverlayPixels() {
        val bitmap = render(
            KeypadKeySnapshot.EMPTY.copy(
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SHOW_CB,
                mark = SoftkeyMark.RADIO_TRUE,
            ),
        )

        assertRegionContainsColor(bitmap, 180, 130, Color.WHITE, tolerance = 12)
        assertRegionContainsColor(bitmap, 180, 125, Color.WHITE, tolerance = 28)
    }

    @Test
    fun drawRendersMenuBadgeOverlayPixels() {
        val bitmap = render(
            KeypadKeySnapshot.EMPTY.copy(
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SHOW_CB,
                mark = SoftkeyMark.MENU_TRUE,
            ),
        )

        assertRegionContainsColor(bitmap, 180, 125, Color.WHITE, tolerance = 28)
        assertRegionContainsColor(bitmap, 183, 134, Color.WHITE, tolerance = 28)
    }

    @Test
    fun upstreamMarksSitWhereTheLcdPutsThem_inEmOfTheLabel() {
        val spec = buildSpec(
            KeypadSceneContract.SCENE_FLAG_TICK or
                KeypadSceneContract.SCENE_FLAG_HATCH or
                KeypadSceneContract.SCENE_FLAG_RIVETS or
                KeypadSceneContract.SCENE_FLAG_PAIR_LEFT or
                KeypadSceneContract.SCENE_FLAG_DOUBLE_DIVIDER,
        )
        val bounds = (spec.geometry as SoftkeyGeometrySpec).bodyBounds
        val em = R47LabelLayoutPolicy.DEFAULT_PRIMARY_LEGEND_TEXT_SIZE
        val pixel = em / 20f

        val tick = spec.adornment(SoftkeyAdornmentSlot.TICK) as LineAdornmentSpec
        assertEquals(PointSpec(bounds.right - 6 * pixel, bounds.top + 2 * pixel), tick.line.start)
        assertEquals(PointSpec(bounds.right - 2 * pixel, bounds.top + 8 * pixel), tick.line.end)
        assertEquals(pixel, tick.strokeWidth, 0.001f)
        assertEquals(Color.WHITE, tick.color)

        val hatch = spec.adornment(SoftkeyAdornmentSlot.HATCH) as LinesAdornmentSpec
        assertTrue(hatch.lines.size > 3)
        for (line in hatch.lines) {
            assertEquals(line.end.x - line.start.x, line.end.y - line.start.y, 0.01f)
            for (point in listOf(line.start, line.end)) {
                assertTrue(point.x >= bounds.left + 3 * pixel - 0.01f && point.x <= bounds.right - 3 * pixel + 0.01f)
                assertTrue(point.y >= bounds.top + 3 * pixel - 0.01f && point.y <= bounds.bottom - 3 * pixel + 0.01f)
            }
        }
        val rowOffsets = hatch.lines.map { it.start.x - it.start.y }.sorted()
        rowOffsets.zipWithNext().forEach { (a, b) -> assertEquals(6 * pixel, b - a, 0.01f) }
        assertEquals(Color.WHITE, hatch.color)

        val rivets = spec.adornment(SoftkeyAdornmentSlot.RIVETS) as DotsAdornmentSpec
        assertEquals(
            listOf(
                PointSpec(bounds.left + 4 * pixel, bounds.top + 2 * pixel),
                PointSpec(bounds.right - 4 * pixel, bounds.top + 2 * pixel),
                PointSpec(bounds.left + 4 * pixel, bounds.bottom - 2 * pixel),
                PointSpec(bounds.right - 4 * pixel, bounds.bottom - 2 * pixel),
            ),
            rivets.centers,
        )
        assertEquals(1.25f * pixel, rivets.radius, 0.001f)

        val divider = spec.adornment(SoftkeyAdornmentSlot.DIVIDER) as LineAdornmentSpec
        assertEquals(bounds.right - pixel, divider.line.start.x, 0.001f)
        assertEquals(bounds.top + 5 * pixel, divider.line.start.y, 0.001f)
        assertEquals(bounds.bottom - 5 * pixel, divider.line.end.y, 0.001f)
    }

    @Test
    fun upstreamMarksScaleWithTheKey() {
        val flags = KeypadSceneContract.SCENE_FLAG_TICK
        val small = buildSpec(flags).adornment(SoftkeyAdornmentSlot.TICK) as LineAdornmentSpec
        val large = buildSpec(flags, width = WIDTH * 2, height = HEIGHT * 2)
            .adornment(SoftkeyAdornmentSlot.TICK) as LineAdornmentSpec

        assertEquals(2 * (small.line.end.y - small.line.start.y), large.line.end.y - large.line.start.y, 0.01f)
        assertEquals(2 * small.strokeWidth, large.strokeWidth, 0.001f)
    }

    @Test
    fun noUpstreamMarkWithoutItsFlag_andAPlainPairDrawsNoDivider() {
        val plain = buildSpec(KeypadSceneContract.SCENE_FLAG_PAIR_LEFT or KeypadSceneContract.SCENE_FLAG_PAIR_RIGHT)
        for (slot in listOf(
            SoftkeyAdornmentSlot.TICK,
            SoftkeyAdornmentSlot.HATCH,
            SoftkeyAdornmentSlot.RIVETS,
            SoftkeyAdornmentSlot.DIVIDER,
        )) {
            assertEquals(slot.id, null, plain.adornment(slot))
        }
        val rightKey = buildSpec(
            KeypadSceneContract.SCENE_FLAG_PAIR_RIGHT or KeypadSceneContract.SCENE_FLAG_DOUBLE_DIVIDER,
        )
        val bounds = (rightKey.geometry as SoftkeyGeometrySpec).bodyBounds
        val divider = rightKey.adornment(SoftkeyAdornmentSlot.DIVIDER) as LineAdornmentSpec
        // One LCD pixel at the reference key: a 20-pixel line is the label's em.
        val lcdPixel = R47LabelLayoutPolicy.DEFAULT_PRIMARY_LEGEND_TEXT_SIZE / 20f
        assertEquals(bounds.left + lcdPixel, divider.line.start.x, 0.001f)
    }

    @Test
    fun aMarkInTheKeysOwnBackgroundInkTakesTheFill() {
        val normalFill = Color.rgb(64, 64, 64)
        val reverseFill = Color.rgb(96, 96, 96)
        val reverseText = Color.parseColor("#F4F7F9")
        val strike = KeypadSceneContract.SCENE_FLAG_STRIKE_THROUGH
        val light = KeypadSceneContract.SCENE_FLAG_STRIKE_LIGHT_INK
        val reverse = KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO

        assertEquals(Color.WHITE, strikeColor(buildSpec(strike)))
        assertEquals(normalFill, strikeColor(buildSpec(strike or light)))
        assertEquals(reverseText, strikeColor(buildSpec(strike or light or reverse)))
        assertEquals(reverseFill, strikeColor(buildSpec(strike or reverse)))
        val reverseTick = buildSpec(KeypadSceneContract.SCENE_FLAG_TICK or reverse)
            .adornment(SoftkeyAdornmentSlot.TICK) as LineAdornmentSpec
        assertEquals(reverseFill, reverseTick.color)
    }

    @Test
    fun aPairsHalvesSitAgainstTheEdgeTheyShare() {
        val left = buildSpec(KeypadSceneContract.SCENE_FLAG_PAIR_LEFT)
        val right = buildSpec(KeypadSceneContract.SCENE_FLAG_PAIR_RIGHT)
        val plain = buildSpec(0)
        val bounds = (plain.geometry as SoftkeyGeometrySpec).bodyBounds

        val leftLabel = requireNotNull(left.label(SoftkeyLabelSlot.PRIMARY))
        val rightLabel = requireNotNull(right.label(SoftkeyLabelSlot.PRIMARY))
        val plainLabel = requireNotNull(plain.label(SoftkeyLabelSlot.PRIMARY))
        assertEquals(TextAlign.RIGHT, leftLabel.align)
        assertEquals(TextAlign.LEFT, rightLabel.align)
        assertEquals(TextAlign.CENTER, plainLabel.align)
        val leftBounds = requireNotNull(leftLabel.bounds)
        val rightBounds = requireNotNull(rightLabel.bounds)
        val plainBounds = requireNotNull(plainLabel.bounds)
        assertTrue(leftBounds.right <= bounds.right && leftBounds.right > plainBounds.right)
        assertTrue(rightBounds.left >= bounds.left && rightBounds.left < plainBounds.left)
    }

    @Test
    fun anEmptySlotKeepsItsFill_underTheRivetsAssignDrawsOnIt() {
        val spec = softkeyPainter().buildRenderSpec(
            keyState = KeypadKeySnapshot.EMPTY.copy(
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY or KeypadSceneContract.SCENE_FLAG_RIVETS,
            ),
            fontSet = NO_FONTS,
            width = WIDTH,
            height = HEIGHT,
            isPressed = false,
        )

        assertEquals(Color.rgb(32, 32, 32), spec.chrome?.fillColor)
        assertEquals(4, (spec.adornment(SoftkeyAdornmentSlot.RIVETS) as DotsAdornmentSpec).centers.size)
    }

    @Test
    fun drawRendersTheHatchAndTheRivets() {
        val keyState = KeypadKeySnapshot.EMPTY.copy(
            isEnabled = true,
            primaryLabel = "",
            sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY or
                KeypadSceneContract.SCENE_FLAG_HATCH or
                KeypadSceneContract.SCENE_FLAG_RIVETS,
        )
        val spec = softkeyPainter().buildRenderSpec(
            keyState,
            NO_FONTS,
            WIDTH,
            HEIGHT,
            isPressed = false,
        )
        val bitmap = render(keyState)
        val line = (spec.adornment(SoftkeyAdornmentSlot.HATCH) as LinesAdornmentSpec).lines[2]
        val middle = PointSpec((line.start.x + line.end.x) / 2, (line.start.y + line.end.y) / 2)
        val rivet = (spec.adornment(SoftkeyAdornmentSlot.RIVETS) as DotsAdornmentSpec).centers[0]

        assertRegionContainsColor(bitmap, middle.x.toInt(), middle.y.toInt(), Color.WHITE, radius = 1, tolerance = 40)
        assertRegionContainsColor(bitmap, rivet.x.toInt(), rivet.y.toInt(), Color.WHITE, radius = 1, tolerance = 40)
    }

    private fun buildSpec(flags: Int, width: Int = WIDTH, height: Int = HEIGHT): KeyRenderSpec {
        return softkeyPainter().buildRenderSpec(
            keyState = KeypadKeySnapshot.EMPTY.copy(
                isEnabled = true,
                primaryLabel = "KEY",
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY or flags,
            ),
            fontSet = NO_FONTS,
            width = width,
            height = height,
            isPressed = false,
        )
    }

    private fun strikeColor(spec: KeyRenderSpec): Int {
        return (spec.adornment(SoftkeyAdornmentSlot.STRIKE_THROUGH) as LineAdornmentSpec).color
    }

    private fun render(keyState: KeypadKeySnapshot): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        softkeyPainter().draw(
            Canvas(bitmap),
            keyState,
            NO_FONTS,
            WIDTH,
            HEIGHT,
            isPressed = false,
        )
        return bitmap
    }

    private fun softkeyPainter(): CalculatorSoftkeyPainter {
        return CalculatorSoftkeyPainter(
            defaultPrimaryColor = Color.WHITE,
            mainKeyFillColor = Color.rgb(64, 64, 64),
            mainKeyPressedColor = Color.parseColor("#744A2E"),
            softkeyEmptyColor = Color.rgb(32, 32, 32),
            softkeyReverseColor = Color.rgb(96, 96, 96),
            softkeyReversePressedColor = Color.parseColor("#744A2E"),
            softkeyLightTextColor = Color.parseColor("#F4F7F9"),
            softkeyValueLightColor = Color.rgb(240, 191, 122),
            softkeyPreviewColor = Color.rgb(229, 171, 90),
        )
    }

    private fun assertRegionContainsColor(
        bitmap: Bitmap,
        centerX: Int,
        centerY: Int,
        expectedColor: Int,
        radius: Int = 3,
        tolerance: Int,
    ) {
        val foundMatch = ((centerX - radius)..(centerX + radius)).any { x ->
            ((centerY - radius)..(centerY + radius)).any { y ->
                x in 0 until bitmap.width &&
                    y in 0 until bitmap.height &&
                    colorsMatch(bitmap.getPixel(x, y), expectedColor, tolerance)
            }
        }

        assertTrue(
            "Expected $expectedColor near ($centerX, $centerY)",
            foundMatch,
        )
    }

    private fun assertRegionLacksColor(
        bitmap: Bitmap,
        centerX: Int,
        centerY: Int,
        unexpectedColor: Int,
        radius: Int = 3,
        tolerance: Int,
    ) {
        val foundMatch = ((centerX - radius)..(centerX + radius)).any { x ->
            ((centerY - radius)..(centerY + radius)).any { y ->
                x in 0 until bitmap.width &&
                    y in 0 until bitmap.height &&
                    colorsMatch(bitmap.getPixel(x, y), unexpectedColor, tolerance)
            }
        }

        assertFalse(
            "Did not expect $unexpectedColor near ($centerX, $centerY)",
            foundMatch,
        )
    }

    private fun colorsMatch(actual: Int, expected: Int, tolerance: Int): Boolean {
        return abs(Color.alpha(actual) - Color.alpha(expected)) <= tolerance &&
            abs(Color.red(actual) - Color.red(expected)) <= tolerance &&
            abs(Color.green(actual) - Color.green(expected)) <= tolerance &&
            abs(Color.blue(actual) - Color.blue(expected)) <= tolerance
    }

    private companion object {
        private const val WIDTH = 192
        private const val HEIGHT = 144
    }
}
