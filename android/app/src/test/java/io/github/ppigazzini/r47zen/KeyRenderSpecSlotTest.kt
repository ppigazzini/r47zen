package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.model.SoftkeyLabelSlot
import io.github.ppigazzini.r47zen.render.AccessibilitySpec
import io.github.ppigazzini.r47zen.render.C47TextRenderer
import io.github.ppigazzini.r47zen.render.KeyRenderSpec
import io.github.ppigazzini.r47zen.render.LabelSpec
import io.github.ppigazzini.r47zen.render.LineAdornmentSpec
import io.github.ppigazzini.r47zen.render.LineSpec
import io.github.ppigazzini.r47zen.render.PointSpec
import io.github.ppigazzini.r47zen.render.RectSpec
import io.github.ppigazzini.r47zen.render.SoftkeyAdornmentSlot
import io.github.ppigazzini.r47zen.render.TextAlign
import io.github.ppigazzini.r47zen.render.adornment
import io.github.ppigazzini.r47zen.render.label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KeyRenderSpecSlotTest {
    @Test
    fun typedSlotAccessorsPreserveStableSerializedIds() {
        val primaryLabel = LabelSpec(
            id = SoftkeyLabelSlot.PRIMARY.id,
            text = "12",
            visible = true,
            anchor = PointSpec(10f, 12f),
            bounds = RectSpec(4f, 6f, 10f, 12f),
            typeface = null,
            textSize = 8f,
            color = 0,
            align = TextAlign.RIGHT,
            verticalAnchor = C47TextRenderer.TEXT_ANCHOR_TOP,
        )
        val previewLine = LineAdornmentSpec(
            id = SoftkeyAdornmentSlot.PREVIEW.id,
            line = LineSpec(PointSpec(0f, 0f), PointSpec(1f, 1f)),
            color = 0,
            strokeWidth = 1f,
        )
        val renderSpec = KeyRenderSpec(
            chrome = null,
            labels = listOf(primaryLabel),
            adornments = listOf(previewLine),
            accessibility = AccessibilitySpec("preview"),
            geometry = null,
        )

        assertEquals("primary", SoftkeyLabelSlot.PRIMARY.id)
        assertEquals("preview-line", SoftkeyAdornmentSlot.PREVIEW.id)
        assertSame(primaryLabel, renderSpec.label(SoftkeyLabelSlot.PRIMARY))
        assertSame(previewLine, renderSpec.adornment(SoftkeyAdornmentSlot.PREVIEW))
    }
}
