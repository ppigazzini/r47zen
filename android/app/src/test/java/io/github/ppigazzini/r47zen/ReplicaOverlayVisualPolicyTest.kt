package io.github.ppigazzini.r47zen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Bundle
import android.os.Looper
import android.util.TypedValue
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.geometry.ReplicaChromeLayout
import io.github.ppigazzini.r47zen.core.model.DeveloperPerformanceSnapshot
import io.github.ppigazzini.r47zen.render.SettingsMenuGlyph
import io.github.ppigazzini.r47zen.ui.DeveloperPerformanceHudVisualPolicy
import io.github.ppigazzini.r47zen.ui.ReplicaOverlay
import io.github.ppigazzini.r47zen.ui.SettingsDiscoveryHintVisualPolicy
import io.github.ppigazzini.r47zen.ui.TouchZoneDebugVisualPolicy
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Locks shell-owned keyboard focus, including `FOCUS_BLOCK_DESCENDANTS`, so the first DPAD event is
 * routed to the calculator instead of Android focus search.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xxhdpi")
class ReplicaOverlayVisualPolicyTest {
    @Test
    fun settingsDiscoveryHintLayoutCache_usesContractedCardAndGlyphMetrics() {
        val activity = buildThemedActivity()
        val overlay = configuredOverlay(activity).apply {
            setShowSettingsDiscoveryHint(true)
        }

        render(overlay)

        val hintLayoutCache = overlay.settingsHintLayoutCache ?: error("settings hint layout cache missing")
        val infoCardRect = hintLayoutCache.infoCardRect
        val infoCornerRadius = hintLayoutCache.infoCornerRadius
        val infoGlyphTop = hintLayoutCache.infoGlyphTop
        val infoGlyphRight = hintLayoutCache.infoGlyphRight
        val infoGlyphTabHeight = hintLayoutCache.infoGlyphTabHeight
        val infoGlyphGap = hintLayoutCache.infoGlyphGap
        val infoPaddingVertical = hintLayoutCache.infoPaddingVertical
        val infoTextTop = hintLayoutCache.infoTextTop

        val density = activity.resources.displayMetrics.density
        val onboardingGeometry = SettingsMenuGlyph.ONBOARDING_GEOMETRY
        val chromeLayout = ReplicaChromeLayout()
        val spec = chromeLayout.currentChromeSpec()
        val projection = chromeLayout.computeProjection(spec, overlay.width.toFloat(), overlay.height.toFloat())
        val shellRect = RectF(
            projection.offsetX,
            projection.offsetY,
            projection.offsetX + spec.shellWidth * projection.scale,
            projection.offsetY + spec.shellHeight * projection.scale,
        )
        val lcdDestRect = RectF(
            projection.offsetX + spec.lcdWindowLeft * projection.scale,
            projection.offsetY + spec.lcdWindowTop * projection.scale,
            projection.offsetX + (spec.lcdWindowLeft + spec.lcdWindowWidth) * projection.scale,
            projection.offsetY + (spec.lcdWindowTop + spec.lcdWindowHeight) * projection.scale,
        )
        val expectedCardWidth = min(
            shellRect.width() - dp(activity, SettingsDiscoveryHintVisualPolicy.CARD_OUTER_MARGIN_DP),
            max(
                dp(activity, SettingsDiscoveryHintVisualPolicy.CARD_MIN_WIDTH_DP),
                min(
                    dp(activity, SettingsDiscoveryHintVisualPolicy.CARD_MAX_WIDTH_DP),
                    shellRect.width() * SettingsDiscoveryHintVisualPolicy.CARD_WIDTH_RATIO,
                ),
            ),
        )
        val expectedOuterMargin = dp(activity, SettingsDiscoveryHintVisualPolicy.CARD_OUTER_MARGIN_DP)

        assertEquals(expectedCardWidth, infoCardRect.width(), 0.01f)
        assertTrue(
            infoCardRect.top >= max(shellRect.top + expectedOuterMargin, lcdDestRect.bottom + expectedOuterMargin),
        )
        assertEquals(onboardingGeometry.tabHeightPx(density), infoGlyphTabHeight, 0.01f)
        assertEquals(onboardingGeometry.gapPx(density), infoGlyphGap, 0.01f)
        assertEquals(
            dp(activity, SettingsDiscoveryHintVisualPolicy.CARD_CORNER_RADIUS_DP),
            infoCornerRadius,
            0.01f,
        )
        assertEquals(infoCardRect.top + infoPaddingVertical, infoGlyphTop, 0.01f)
        assertEquals(
            infoGlyphTop + infoGlyphTabHeight + dp(activity, SettingsDiscoveryHintVisualPolicy.CARD_GLYPH_TEXT_GAP_DP),
            infoTextTop,
            0.01f,
        )
        assertEquals(
            infoCardRect.centerX() + onboardingGeometry.totalWidthPx(density) / 2f,
            infoGlyphRight,
            0.01f,
        )
    }

    @Test
    fun settingsDiscoveryHintFallbackPalette_usesContractedColorsForUnthemedContexts() {
        val overlay = ReplicaOverlay(ApplicationProvider.getApplicationContext())

        val orangePaint = overlay.settingsHintMenuOrangePaint
        val bluePaint = overlay.settingsHintMenuBluePaint

        assertEquals(
            SettingsDiscoveryHintVisualPolicy.MENU_ORANGE_FALLBACK_COLOR_ARGB,
            orangePaint.color,
        )
        assertEquals(
            SettingsDiscoveryHintVisualPolicy.MENU_BLUE_FALLBACK_COLOR_ARGB,
            bluePaint.color,
        )
    }

    @Test
    fun touchZoneDebugPaint_usesContractedStrokePolicy() {
        val overlay = ReplicaOverlay(ApplicationProvider.getApplicationContext())
        val zonePaint = overlay.zonePaint
        val density = overlay.resources.displayMetrics.density

        assertEquals(
            TouchZoneDebugVisualPolicy.ZONE_STROKE_WIDTH_DP * density,
            zonePaint.strokeWidth,
            0.01f,
        )
        assertEquals(TouchZoneDebugVisualPolicy.STROKE_ALPHA, zonePaint.alpha)
    }

    @Test
    fun shellOverlay_claimsFocusAndBlocksDescendantFocusNavigation() {
        val activity = buildThemedActivity()
        val overlay = ReplicaOverlay(activity)

        activity.setContentView(overlay)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(overlay.isFocusable)
        assertTrue(overlay.isFocusableInTouchMode)
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, overlay.descendantFocusability)
        assertTrue(overlay.hasFocus())
    }

    @Test
    fun developerPerformanceHudDraw_usesContractedTextSizingBounds() {
        val activity = buildThemedActivity()
        val overlay = configuredOverlay(activity).apply {
            setShowDeveloperPerformanceHud(true)
            updateDeveloperPerformanceSnapshot(
                DeveloperPerformanceSnapshot(
                    uiFramesPerSecond = 59.8f,
                    lcdUpdatesPerSecond = 12.4f,
                    averageLcdUpdateMillis = 0.38f,
                    lcdUpdateSamples = 8,
                ),
            )
        }

        render(overlay)

        val hudPaint = overlay.developerPerformanceTextPaint
        val label = overlay.developerPerformanceLabel
        val lcdDestRect = overlay.lcdDestRect
        val shellRect = overlay.shellRect
        val expectedTextSize = (
            (lcdDestRect.top - shellRect.top)
                .coerceAtLeast(dp(activity, DeveloperPerformanceHudVisualPolicy.MIN_AVAILABLE_HEIGHT_DP))
                * DeveloperPerformanceHudVisualPolicy.TEXT_HEIGHT_RATIO
            ).coerceIn(
                dp(activity, DeveloperPerformanceHudVisualPolicy.MIN_TEXT_SIZE_DP),
                dp(activity, DeveloperPerformanceHudVisualPolicy.MAX_TEXT_SIZE_DP),
            )
        val maxLabelWidth = (
            lcdDestRect.width() - dp(activity, DeveloperPerformanceHudVisualPolicy.MAX_LABEL_HORIZONTAL_MARGIN_DP)
            ).coerceAtLeast(dp(activity, DeveloperPerformanceHudVisualPolicy.MIN_LABEL_WIDTH_DP))

        assertEquals(expectedTextSize, hudPaint.textSize, 0.01f)
        assertTrue(hudPaint.measureText(label) <= maxLabelWidth + 0.01f)
    }

    @Test
    fun settingsDiscoveryHint_firstTouchDismissesHintAndInvokesCompletionCallback() {
        val activity = buildThemedActivity()
        val overlay = configuredOverlay(activity).apply {
            setShowSettingsDiscoveryHint(true)
        }
        var completionCount = 0
        overlay.onSettingsDiscoveryCompleted = {
            completionCount += 1
        }
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 540f, 1080f, 0)

        try {
            assertFalse(overlay.onInterceptTouchEvent(down))
        } finally {
            down.recycle()
        }

        assertEquals(1, completionCount)
        assertFalse(overlay.showSettingsDiscoveryHint)
        assertEquals(null, overlay.settingsHintLayoutCache)
    }

    private fun buildThemedActivity(): ThemedOverlayHostActivity {
        return Robolectric.buildActivity(ThemedOverlayHostActivity::class.java)
            .setup()
            .get()
    }

    private fun configuredOverlay(activity: AppCompatActivity): ReplicaOverlay {
        return ReplicaOverlay(activity).apply {
            layOut(1080, 2160)
        }
    }

    private fun render(overlay: ReplicaOverlay) {
        val bitmap = Bitmap.createBitmap(1080, 2160, Bitmap.Config.ARGB_8888)
        overlay.draw(Canvas(bitmap))
    }

    private fun dp(activity: AppCompatActivity, value: Float): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            activity.resources.displayMetrics,
        )
    }


    private class ThemedOverlayHostActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_R47)
            super.onCreate(savedInstanceState)
        }
    }
}
