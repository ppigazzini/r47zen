package io.github.ppigazzini.r47zen

import android.graphics.Paint
import android.graphics.Typeface
import io.github.ppigazzini.r47zen.core.geometry.R47LabelLayoutPolicy
import io.github.ppigazzini.r47zen.render.C47TextRenderer
import io.github.ppigazzini.r47zen.core.geometry.TextAlign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Locks the shared text-paint flags, fitted-text minimum scale, and the equivalence between the
 * fitted-label path and a direct label-spec build at the resolved final size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class C47TextRendererTest {
    @Test
    fun newTextPaintEnablesAntialiasSubpixelAndLinearText() {
        val paint = C47TextRenderer.newTextPaint(Paint.Align.RIGHT)

        assertTrue(paint.isAntiAlias)
        assertTrue(paint.isSubpixelText)
        assertTrue(paint.isLinearText)
        assertEquals(Paint.Align.RIGHT, paint.textAlign)
    }

    @Test
    fun fittedTextSizeHonorsConfiguredMinimumScale() {
        val paint = C47TextRenderer.newTextPaint()
        C47TextRenderer.configureTextPaint(
            paint,
            typeface = Typeface.MONOSPACE,
            textSize = 100f,
            align = TextAlign.LEFT,
            color = 0xFFFFFFFF.toInt(),
        )

        val fitted = C47TextRenderer.fittedTextSize(
            text = "LONG LABEL",
            paint = paint,
            baseSize = 100f,
            maxWidth = 1f,
            minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
        )

        assertEquals(58f, fitted, 0.01f)
    }

    @Test
    fun buildFittedLabelSpecMatchesDirectBoundsAtResolvedSize() {
        val paint = C47TextRenderer.newTextPaint(Paint.Align.RIGHT)

        val fitted = requireNotNull(
            C47TextRenderer.buildFittedLabelSpec(
                id = "value",
                text = "LONG LABEL",
                paint = paint,
                typeface = Typeface.MONOSPACE,
                baseSize = 100f,
                maxWidth = 90f,
                x = 120f,
                anchorY = 32f,
                color = 0xFFFFFFFF.toInt(),
                minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
                align = TextAlign.RIGHT,
                verticalAnchor = C47TextRenderer.TEXT_ANCHOR_TOP,
            ),
        )
        val direct = requireNotNull(
            C47TextRenderer.buildLabelSpec(
                id = "value",
                text = "LONG LABEL",
                paint = paint,
                typeface = Typeface.MONOSPACE,
                textSize = fitted.textSize,
                x = 120f,
                anchorY = 32f,
                color = 0xFFFFFFFF.toInt(),
                align = TextAlign.RIGHT,
                verticalAnchor = C47TextRenderer.TEXT_ANCHOR_TOP,
            ),
        )

        val fittedBounds = requireNotNull(fitted.bounds)
        val directBounds = requireNotNull(direct.bounds)

        assertEquals(direct.textSize, fitted.textSize, 0.01f)
        assertEquals(directBounds.left, fittedBounds.left, 0.01f)
        assertEquals(directBounds.top, fittedBounds.top, 0.01f)
        assertEquals(directBounds.right, fittedBounds.right, 0.01f)
        assertEquals(directBounds.bottom, fittedBounds.bottom, 0.01f)
    }
}
