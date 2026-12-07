package io.github.ppigazzini.r47zen

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.geometry.KeyVisualPolicy
import io.github.ppigazzini.r47zen.core.geometry.R47ReferenceGeometry
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.SoftkeyLabelSlot
import io.github.ppigazzini.r47zen.render.CalculatorSoftkeyPainter
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyGeometrySpec
import io.github.ppigazzini.r47zen.core.geometry.label
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every softkey label upstream draws ([SoftkeyLabelCorpus]), drawn as the keypad draws it.
 *
 * It requires that the standard font holds every glyph, and that every label, at the reference key
 * size, stays inside the key's side insets, give or take the pixel a condensed label can still
 * measure over.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xxhdpi")
class SoftkeyLabelCorpusTest {
    private val labels = SoftkeyLabelCorpus.labels

    private val standard: Typeface by lazy {
        standardTypeface(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun theCorpusHoldsUpstreamsLabels() {
        assertTrue("${labels.size} labels", labels.size > 2000)
        assertEquals(labels.distinct(), labels)
    }

    @Test
    fun everyGlyphUpstreamDrawsIsInTheStandardFont() {
        val paint = Paint().apply { typeface = standard }
        val missing = labels.flatMap { label ->
            label.codePoints().toArray()
                .filterNot { paint.hasGlyph(String(Character.toChars(it))) }
                .map { "U+%04X in '%s'".format(Locale.ROOT, it, label) }
        }
        assertEquals(emptyList<String>(), missing)
    }

    @Test
    fun everyLabelFitsItsSoftkey_atTheSmallestScaleThePainterAllows() {
        val painter = CalculatorSoftkeyPainter(
            defaultPrimaryColor = Color.WHITE,
            mainKeyFillColor = Color.DKGRAY,
            mainKeyPressedColor = Color.DKGRAY,
            softkeyEmptyColor = Color.BLACK,
            softkeyReverseColor = Color.GRAY,
            softkeyReversePressedColor = Color.GRAY,
            softkeyLightTextColor = Color.WHITE,
            softkeyValueLightColor = Color.YELLOW,
            softkeyPreviewColor = Color.YELLOW,
        )
        val fonts = KeypadFontSet(standard = standard, numeric = null, tiny = null)
        val width = R47ReferenceGeometry.STANDARD_KEY_WIDTH.toInt()
        val height = R47ReferenceGeometry.ROW_HEIGHT.toInt()
        val overflowing = labels.mapNotNull { label ->
            val spec = painter.buildRenderSpec(
                keyState = KeypadKeySnapshot.EMPTY.copy(
                    isEnabled = true,
                    primaryLabel = label,
                    sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY,
                ),
                fontSet = fonts,
                width = width,
                height = height,
                isPressed = false,
            )
            val body = (spec.geometry as SoftkeyGeometrySpec).bodyBounds
            val room = body.width - 2 * KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET
            val drawn = requireNotNull(requireNotNull(spec.label(SoftkeyLabelSlot.PRIMARY)).bounds).width
            // A condensed label can still measure up to a pixel wide, inside the side
            // inset the room already leaves out.
            ("'" + label + "' " + "%.1f over %.1f".format(Locale.ROOT, drawn, room)).takeIf { drawn > room + 1f }
        }
        assertEquals(emptyList<String>(), overflowing)
    }
}
