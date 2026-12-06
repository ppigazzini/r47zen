package io.github.ppigazzini.r47zen.render

import android.graphics.Canvas
import android.graphics.Paint
import io.github.ppigazzini.r47zen.core.geometry.AdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.DotsAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyRenderSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyVisualPolicy
import io.github.ppigazzini.r47zen.core.geometry.LineAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.LineSpec
import io.github.ppigazzini.r47zen.core.geometry.LinesAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.PointSpec
import io.github.ppigazzini.r47zen.core.geometry.RectSpec
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyAdornmentSlot
import io.github.ppigazzini.r47zen.core.geometry.StrokeCap
import io.github.ppigazzini.r47zen.core.geometry.adornment
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.hasSceneFlag
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The strikes and marks upstream draws on a softkey besides its text and its check
 * box, as adornments of the key's spec, and their draw. The tick, hatch, rivets, and
 * divider sit where `showSoftmenuCurrentPart` and its helpers in softmenus.c place them
 * on the LCD, sized in em of the softkey label. The LCD sets softkey text in its
 * standard font, a 20-pixel line (4 rows above the capitals, 12, 4 below), so p LCD
 * pixels are p / 20 em here, and each mark keeps its size against the text on every
 * screen. The strikes keep the keypad's own insets.
 */
internal object SoftkeyMarks {
    private const val LCD_PIXELS_PER_EM = 20f

    // One LCD pixel: the width of each line upstream draws here.
    const val STROKE_EM = 1f / LCD_PIXELS_PER_EM

    // plotline1 draws the tick from 6 pixels in from the key's right edge and 2 down
    // from its top, to 2 in and 8 down.
    const val TICK_START_RIGHT_EM = 6f / LCD_PIXELS_PER_EM
    const val TICK_START_TOP_EM = 2f / LCD_PIXELS_PER_EM
    const val TICK_END_RIGHT_EM = 2f / LCD_PIXELS_PER_EM
    const val TICK_END_TOP_EM = 8f / LCD_PIXELS_PER_EM

    // diagonalsOnTop draws lines down and to the right, 6 pixels apart along a row,
    // 3 pixels in from each edge.
    const val HATCH_INSET_EM = 3f / LCD_PIXELS_PER_EM
    const val HATCH_SPACING_EM = 6f / LCD_PIXELS_PER_EM

    // showPanelledView draws a 3 by 2 pixel rivet in each corner, 4 pixels in from the
    // side and 2 from the top or bottom to its middle.
    const val RIVET_SIDE_EM = 4f / LCD_PIXELS_PER_EM
    const val RIVET_END_EM = 2f / LCD_PIXELS_PER_EM
    const val RIVET_RADIUS_EM = 1.25f / LCD_PIXELS_PER_EM

    // showKey2 draws a configured pair's divider as two lines a pixel either side of
    // the pair's middle, 5 pixels short of the top and the bottom. On two keys each
    // draws its line at the edge it shares; a plain pair's single line is the gap
    // between them.
    const val DIVIDER_SIDE_EM = 1f / LCD_PIXELS_PER_EM
    const val DIVIDER_END_EM = 5f / LCD_PIXELS_PER_EM

    fun tick(bounds: RectSpec, em: Float): LineSpec = LineSpec(
        start = PointSpec(bounds.right - TICK_START_RIGHT_EM * em, bounds.top + TICK_START_TOP_EM * em),
        end = PointSpec(bounds.right - TICK_END_RIGHT_EM * em, bounds.top + TICK_END_TOP_EM * em),
    )

    /**
     * The lines x - y = c, [HATCH_SPACING_EM] apart along a row, one through the inset
     * area's top-left corner, each cut to that area.
     */
    fun hatch(bounds: RectSpec, em: Float): List<LineSpec> {
        val inset = HATCH_INSET_EM * em
        val spacing = HATCH_SPACING_EM * em
        val left = bounds.left + inset
        val top = bounds.top + inset
        val right = bounds.right - inset
        val bottom = bounds.bottom - inset
        if (right <= left || bottom <= top || spacing <= 0f) {
            return emptyList()
        }
        val through = left - top
        val first = through - ceil((through - (left - bottom)) / spacing) * spacing
        val lines = mutableListOf<LineSpec>()
        var c = first
        while (c < right - top) {
            val startX = max(left, top + c)
            val endX = min(right, bottom + c)
            if (endX > startX) {
                lines += LineSpec(PointSpec(startX, startX - c), PointSpec(endX, endX - c))
            }
            c += spacing
        }
        return lines
    }

    fun rivets(bounds: RectSpec, em: Float): List<PointSpec> {
        val side = RIVET_SIDE_EM * em
        val end = RIVET_END_EM * em
        return listOf(
            PointSpec(bounds.left + side, bounds.top + end),
            PointSpec(bounds.right - side, bounds.top + end),
            PointSpec(bounds.left + side, bounds.bottom - end),
            PointSpec(bounds.right - side, bounds.bottom - end),
        )
    }

    /** The divider line of a pair's left key, at its right edge, or of its right key. */
    fun divider(bounds: RectSpec, em: Float, leftKey: Boolean): LineSpec {
        val x = if (leftKey) bounds.right - DIVIDER_SIDE_EM * em else bounds.left + DIVIDER_SIDE_EM * em
        return LineSpec(
            start = PointSpec(x, bounds.top + DIVIDER_END_EM * em),
            end = PointSpec(x, bounds.bottom - DIVIDER_END_EM * em),
        )
    }

    /**
     * The strikes, tick, hatch, rivets, and pair divider upstream drew on the key, each in
     * the LCD ink it drew it in. The LCD's dark ink is a normal key's text and a reverse
     * key's background, its light ink the other way round: an ink takes [textColor] where
     * it is the text's and [fillColor] where it is the background's, so a mark in the
     * background's ink shows only where it crosses the text, here as there.
     */
    fun specs(
        keyState: KeypadKeySnapshot,
        bounds: RectSpec,
        em: Float,
        textColor: Int,
        fillColor: Int,
    ): List<AdornmentSpec> {
        val reverseVideo = keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO)
        fun ink(light: Boolean) = if (light == reverseVideo) textColor else fillColor
        val strikeColor = ink(light = keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_STRIKE_LIGHT_INK))
        return strikes(keyState, bounds, strikeColor) +
            marks(keyState, bounds, em, textColor = textColor, tickColor = ink(light = false))
    }

    /**
     * Draw what [specs] built into [renderSpec]: the strikes with [strikePaint], the
     * others with [markPaint], whose width, cap, and style each draw sets.
     */
    fun draw(canvas: Canvas, renderSpec: KeyRenderSpec, strikePaint: Paint, markPaint: Paint) {
        (renderSpec.adornment(SoftkeyAdornmentSlot.STRIKE_THROUGH) as? LineAdornmentSpec)?.let {
            KeyRenderPainter.drawLine(canvas, it, strikePaint)
        }
        (renderSpec.adornment(SoftkeyAdornmentSlot.STRIKE_OUT) as? LineAdornmentSpec)?.let {
            KeyRenderPainter.drawLine(canvas, it, strikePaint)
        }
        (renderSpec.adornment(SoftkeyAdornmentSlot.HATCH) as? LinesAdornmentSpec)?.let {
            KeyRenderPainter.drawLines(canvas, it, markPaint)
        }
        (renderSpec.adornment(SoftkeyAdornmentSlot.TICK) as? LineAdornmentSpec)?.let {
            KeyRenderPainter.drawLine(canvas, it, markPaint)
        }
        (renderSpec.adornment(SoftkeyAdornmentSlot.DIVIDER) as? LineAdornmentSpec)?.let {
            KeyRenderPainter.drawLine(canvas, it, markPaint)
        }
        (renderSpec.adornment(SoftkeyAdornmentSlot.RIVETS) as? DotsAdornmentSpec)?.let {
            KeyRenderPainter.drawDots(canvas, it, markPaint)
        }
    }

    // The strike-through and strike-out upstream drew across the key, in [color].
    private fun strikes(keyState: KeypadKeySnapshot, bounds: RectSpec, color: Int): List<AdornmentSpec> {
        val strikes = mutableListOf<AdornmentSpec>()
        if (keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_STRIKE_THROUGH)) {
            strikes += LineAdornmentSpec(
                id = SoftkeyAdornmentSlot.STRIKE_THROUGH.id,
                line = LineSpec(
                    start = PointSpec(bounds.left + KeyVisualPolicy.SOFTKEY_STRIKE_SIDE_INSET, bounds.centerY),
                    end = PointSpec(bounds.right - KeyVisualPolicy.SOFTKEY_STRIKE_SIDE_INSET, bounds.centerY),
                ),
                color = color,
                strokeWidth = KeyVisualPolicy.SOFTKEY_DECOR_STROKE_WIDTH,
            )
        }
        if (keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_STRIKE_OUT)) {
            strikes += LineAdornmentSpec(
                id = SoftkeyAdornmentSlot.STRIKE_OUT.id,
                line = LineSpec(
                    start = PointSpec(
                        bounds.left + KeyVisualPolicy.SOFTKEY_STRIKE_OUT_SIDE_INSET,
                        bounds.bottom - KeyVisualPolicy.SOFTKEY_STRIKE_OUT_VERTICAL_INSET,
                    ),
                    end = PointSpec(
                        bounds.right - KeyVisualPolicy.SOFTKEY_STRIKE_OUT_SIDE_INSET,
                        bounds.top + KeyVisualPolicy.SOFTKEY_STRIKE_OUT_VERTICAL_INSET,
                    ),
                ),
                color = color,
                strokeWidth = KeyVisualPolicy.SOFTKEY_DECOR_STROKE_WIDTH,
            )
        }
        return strikes
    }

    // The hatch, the tick in [tickColor], the rivets, and a configured pair's divider;
    // all but the tick in [textColor], the ink of the key's text.
    private fun marks(
        keyState: KeypadKeySnapshot,
        bounds: RectSpec,
        em: Float,
        textColor: Int,
        tickColor: Int,
    ): List<AdornmentSpec> {
        val marks = mutableListOf<AdornmentSpec>()
        val stroke = STROKE_EM * em
        if (keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_HATCH)) {
            marks += LinesAdornmentSpec(
                id = SoftkeyAdornmentSlot.HATCH.id,
                lines = hatch(bounds, em),
                color = textColor,
                strokeWidth = stroke,
            )
        }
        if (keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_TICK)) {
            marks += LineAdornmentSpec(
                id = SoftkeyAdornmentSlot.TICK.id,
                line = tick(bounds, em),
                color = tickColor,
                strokeWidth = stroke,
            )
        }
        if (keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_RIVETS)) {
            marks += DotsAdornmentSpec(
                id = SoftkeyAdornmentSlot.RIVETS.id,
                centers = rivets(bounds, em),
                radius = RIVET_RADIUS_EM * em,
                color = textColor,
            )
        }
        val pairLeft = keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PAIR_LEFT)
        val pairRight = keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PAIR_RIGHT)
        if (keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_DOUBLE_DIVIDER) && (pairLeft || pairRight)) {
            marks += LineAdornmentSpec(
                id = SoftkeyAdornmentSlot.DIVIDER.id,
                line = divider(bounds, em, leftKey = pairLeft),
                color = textColor,
                strokeWidth = stroke,
                strokeCap = StrokeCap.BUTT,
            )
        }
        return marks
    }
}
