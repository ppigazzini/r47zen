package io.github.ppigazzini.r47zen

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import io.github.ppigazzini.r47zen.core.geometry.KeyRenderSpec
import io.github.ppigazzini.r47zen.core.geometry.LabelSpec
import io.github.ppigazzini.r47zen.core.geometry.MainKeyAdornmentSlot
import io.github.ppigazzini.r47zen.core.geometry.MainKeyGeometrySpec
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerShape
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerSpec
import io.github.ppigazzini.r47zen.core.geometry.PointSpec
import io.github.ppigazzini.r47zen.core.geometry.RectSpec
import io.github.ppigazzini.r47zen.core.geometry.TextAlign
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLanePlacement
import io.github.ppigazzini.r47zen.core.geometry.adornment
import io.github.ppigazzini.r47zen.core.geometry.label
import io.github.ppigazzini.r47zen.core.model.KeypadLane
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.KeypadTopology
import io.github.ppigazzini.r47zen.core.model.MainKeyLabelSlot
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.core.model.labelRole
import io.github.ppigazzini.r47zen.render.C47TextRenderer
import io.github.ppigazzini.r47zen.render.KeyRenderPainter
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.render.MarkedLabel
import io.github.ppigazzini.r47zen.render.MenuLabelMarkerGeometry
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import io.github.ppigazzini.r47zen.ui.ReplicaKeypadLayout
import io.github.ppigazzini.r47zen.ui.ReplicaOverlay
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.ShrinkingMode
import io.kotest.property.arbitrary.numericFloat
import io.kotest.property.checkAll
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

// The menu-label marker is a shape of its own, not a text decoration. The
// platform's own underline is the oracle: Paint reads it from the standard
// font's post table, and drawText draws it, so a marker that matches it pixel
// for pixel draws what the font defines, wherever the solver put and scaled
// the label.
//
// It holds the menu-label marker to the platform's own underline. `BAR_TOP_EM` and
// `BAR_THICKNESS_EM` equal the standard font's underline metrics as `Paint` reads them at the
// target SDK; every unscaled marked label of every exported scene, laid out at FHD+, draws pixel
// for pixel what one `drawText` with the paint's underline draws across the label's ink span, the
// platform's underline running on under the trailing letter gap; a Kotest sweep over label scales
// 0.3 to 1.0 holds the bar to the unscaled weight and distance under the line-box bottom, and on
// the USER scene at three phone sizes every bar of a lane has one top and one weight, within the
// third-decimal rounding of whole-pixel key views; a marker exists exactly where the scene's f or g
// role says the label opens a menu, read from the roles and not through the code under test; a key
// draws its marker as a rect at the spec's bounds and draws no bitmap; and with Smooth Labels on, a
// key draws its labels as bitmaps and every style's marker as a vector shape.
//
// For the two boxes: `CAP_HEIGHT_EM` equals the ink height of "H" as `Paint.getTextBounds` measures
// it; on the default and USER scenes every box holds its label's ink above the baseline and its ink
// span, centers on the caps as the ink of "H" at the label's size places them, stays above its key
// body, and carries the same stroke at every label scale; at FHD+, HD+, and QHD+ the boxes keep the
// intragap between f and g and twice it between keys, measured on the drawn boxes; the outline and
// the filled box reach 3:1 on the shell's black and reverse video's black text 4.5:1 on its box, by
// `WcagContrast`; reverse video draws its box before its label; and a change to a box lays the
// keypad out again, moving labels, while a change back restores every placement.
//
// For the tab: a Kotest sweep over scales, sizes, and label widths, shrinking off so a failure
// reports the in-range case, keeps it on the bar's center line, centered under the label, and
// `TAB_WIDTH_EM` of the unscaled size; on every exported scene at FHD+, HD+, and QHD+ every tab
// fits inside its label and all tabs share one length, within what one pixel of key width carries,
// solver-shrunk USER labels included; it moves no label and asks for no layout on the USER scene;
// and every style's marker reaches 3:1 on the shell's black.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuLabelMarkerTest {
    @Test
    fun barEmConstantsAreTheStandardFontsUnderlineMetrics() {
        // getUnderlinePosition and getUnderlineThickness are API 29; Robolectric
        // runs this class at the target SDK. The app reads the constants, so it
        // marks labels the same way on API 24 to 28.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val paint = Paint().apply { typeface = standardTypeface(activity) }

        for (size in listOf(20f, 48f, 64f)) {
            paint.textSize = size
            assertEquals(
                "top at $size",
                MenuLabelMarkerGeometry.BAR_TOP_EM * size,
                paint.underlinePosition,
                EM_TOLERANCE * size,
            )
            assertEquals(
                "thickness at $size",
                MenuLabelMarkerGeometry.BAR_THICKNESS_EM * size,
                paint.underlineThickness,
                EM_TOLERANCE * size,
            )
        }
    }

    @Test
    fun everyUnscaledMarkedLabelDrawsWhatThePlatformUnderlineDraws() {
        // A label the solver shrank keeps a full-weight bar, which is no longer
        // its own underline; barKeepsTheUnscaledWeightUnderTheLineBox holds those.
        // The platform underlines the whole advance, the trailing letter gap
        // included, and the bar only the ink span, so the two are compared over
        // the columns wholly inside the span.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var compared = 0
        for (fixture in KeypadFixtureResources.loadAll()) {
            for (key in laidOutKeys(activity, fixture)) {
                val placement = key.currentTopLabelPlacementForTest()
                val unscaled = markedLabels(key).filter { (slot, _, _) ->
                    (if (slot == MainKeyLabelSlot.F) placement.fScale else placement.gScale) == 1f
                }
                for ((labelSlot, label, marker) in unscaled) {
                    val where = "${fixture.name} key ${key.keyCode} ${labelSlot.name} '${label.text}'"
                    val columns = insideInk(label)
                    val fonts = key.currentFontSetForTest()
                    assertEquals(
                        where,
                        platformUnderlined(label, fonts).pixels(columns),
                        labelWithMarker(label, marker, fonts).pixels(columns),
                    )
                    compared++
                }
            }
        }
        assertTrue("no marked label was compared", compared > 0)
    }

    @Test
    fun barKeepsTheUnscaledWeightUnderTheLineBox() {
        // A label at scale s and unscaled size u has its line-box bottom where
        // the lane puts every label's, and its baseline 0.2 s u above it (the
        // standard font's descent). The bar keeps u's weight and distance.
        runBlocking {
            checkAll(
                sweep(seed = 20261123L),
                Arb.numericFloat(0.3f, 1f),
                Arb.numericFloat(20f, 80f),
            ) { scale, unscaled ->
                val size = unscaled * scale
                val bottom = BOTTOM
                val label = barLabel(size, bottom)
                val marked = MarkedLabel(label, bottom - FONT_DESCENT_EM * size, Color.WHITE, unscaled)
                val bar = requireNotNull(MenuLabelMarkerGeometry.marker(UNDERLINE, "bar", marked)).bounds

                assertEquals(
                    (MenuLabelMarkerGeometry.BAR_TOP_EM - FONT_DESCENT_EM) * unscaled,
                    bar.top - bottom,
                    GEOMETRY_TOLERANCE,
                )
                assertEquals(MenuLabelMarkerGeometry.BAR_THICKNESS_EM * unscaled, bar.height, GEOMETRY_TOLERANCE)
                assertEquals(requireNotNull(label.bounds).left, bar.left, 0f)
                assertEquals(requireNotNull(label.bounds).right, bar.right, 0f)
            }
        }
    }

    @Test
    fun theTabSitsOnTheBarsLineCenteredAtOneLength() {
        runBlocking {
            checkAll(
                sweep(seed = 20261124L),
                Arb.numericFloat(0.3f, 1f),
                Arb.numericFloat(20f, 80f),
                Arb.numericFloat(1.5f, 8f),
            ) { scale, unscaled, widthEm ->
                val size = unscaled * scale
                val short = barLabel(size, BOTTOM)
                val label = short.copy(bounds = requireNotNull(short.bounds).copy(right = 10f + widthEm * size))
                val marked = MarkedLabel(label, BOTTOM - FONT_DESCENT_EM * size, Color.WHITE, unscaled)
                val bar = requireNotNull(MenuLabelMarkerGeometry.marker(UNDERLINE, "bar", marked)).bounds
                val tab = requireNotNull(MenuLabelMarkerGeometry.marker(TAB, "tab", marked)).bounds
                // The tab is one length at the unscaled size, which a label of the
                // sweep can be too short to hold; everyTabIsOneLengthAndFitsItsLabel
                // holds it inside every exported label.
                val length = MenuLabelMarkerGeometry.TAB_WIDTH_EM * unscaled
                assertEquals("line", bar.centerY, tab.centerY, GEOMETRY_TOLERANCE)
                assertEquals("center", requireNotNull(label.bounds).centerX, tab.centerX, GEOMETRY_TOLERANCE)
                assertEquals("length", length, tab.width, GEOMETRY_TOLERANCE)
            }
        }
    }

    @Test
    fun everyTabIsOneLengthAndFitsItsLabel() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var underAShrunkLabel = false
        for (fixture in KeypadFixtureResources.loadAll()) {
            for (screen in PHONE_SCREENS) {
                val where = "${fixture.name} at ${screen.first}x${screen.second}"
                val tabs = keysOf(laidOut(activity, fixture, TAB, screen)).flatMap { key ->
                    val placement = key.currentTopLabelPlacementForTest()
                    markedLabels(key).map { (slot, label, marker) ->
                        val scale = if (slot == MainKeyLabelSlot.F) placement.fScale else placement.gScale
                        underAShrunkLabel = underAShrunkLabel || scale < 1f
                        val labelBounds = requireNotNull(label.bounds)
                        val tab = marker.bounds
                        val at = "$where key ${key.keyCode} ${slot.name} '${label.text}'"
                        assertTrue("$at: tab ${tab.left} left of ${labelBounds.left}", tab.left >= labelBounds.left)
                        assertTrue("$at: tab ${tab.right} past ${labelBounds.right}", tab.right <= labelBounds.right)
                        assertEquals("$at: centered", labelBounds.centerX, tab.centerX, GEOMETRY_TOLERANCE)
                        tab.width to key.width
                    }
                }
                // Each key sizes its labels from its own whole-pixel width, so two
                // tabs may differ by what one pixel of key width carries.
                val onePixel = (tabs.maxOfOrNull { it.first } ?: 0f) / (tabs.minOfOrNull { it.second } ?: 1)
                tabs.forEach { assertEquals("$where: one tab length", tabs.first().first, it.first, onePixel) }
            }
        }
        assertTrue("no tab sat under a label the solver shrank", underAShrunkLabel)
    }

    @Test
    fun theTabMovesNoLabelAndAsksForNoLayout() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val scene = KeypadFixtureResources.load("user-menus-scene")
        val underlined = placements(laidOut(activity, scene, UNDERLINE))
        val overlay = laidOut(activity, scene, UNDERLINE)
        ReplicaKeypadLayout.applyMenuLabelMarkerStyle(overlay, TAB, UNDERLINE)
        assertTrue("TAB asked for a layout", !overlay.isLayoutRequested)
        layOut(overlay)
        assertEquals(underlined, placements(overlay))
    }

    @Test
    fun everyMarkerReachesTheNonTextBarOnTheShell() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (style in MenuLabelMarkerStyle.entries) {
            for (key in keysOf(laidOut(activity, KeypadFixtureResources.load("default-keypad"), style))) {
                markedLabels(key).forEach { (slot, _, marker) ->
                    val ratio = WcagContrast.ratio(marker.color, Color.BLACK)
                    assertTrue("$style key ${key.keyCode} $slot: $ratio", ratio >= WcagContrast.NON_TEXT_MINIMUM)
                }
            }
        }
    }

    @Test
    fun everyBarOfALaneSitsOnOneLineAtOneWeight() {
        // The USER scene's lanes mix unscaled and solver-scaled labels.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val scene = KeypadFixtureResources.load("user-menus-scene")
        for (screen in PHONE_SCREENS) {
            val keysByCode = keysOf(laidOut(activity, scene, UNDERLINE, screen)).associateBy { it.keyCode }
            KeypadLane.entries.filter { it != KeypadLane.SOFTKEY_ROW }.forEach { lane ->
                // Each bar's top in the overlay's coordinates, and its weight.
                val bars = KeypadTopology.slotsForLane(lane).mapNotNull { keysByCode[it.code] }.flatMap { key ->
                    markedLabels(key).map { (_, _, marker) ->
                        Triple(key.keyCode, key.top + marker.bounds.top, marker.bounds.height)
                    }
                }
                val where = "$lane at ${screen.first}x${screen.second}"
                bars.forEach { (code, top, weight) ->
                    assertEquals("$where key $code top", bars.first().second, top, VIEW_ROUNDING_TOLERANCE)
                    assertEquals("$where key $code weight", bars.first().third, weight, VIEW_ROUNDING_TOLERANCE)
                }
            }
        }
    }

    @Test
    fun markerFollowsTheMenuRolesOnly() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (fixture in KeypadFixtureResources.loadAll()) {
            val snapshot = fixture.snapshot()
            for (key in laidOutKeys(activity, fixture)) {
                val spec = key.currentMainKeyRenderSpecForTest() ?: continue
                val keyState = snapshot.keyStateFor(key.keyCode)
                for ((labelSlot, markerSlot) in MARKED_SLOTS) {
                    // The roles straight from the scene, not through the code under test.
                    val menuRole = when (labelSlot) {
                        MainKeyLabelSlot.F ->
                            keyState.labelRole(KeypadSceneContract.LABEL_F) == KeypadSceneContract.TEXT_ROLE_F_UNDERLINE
                        else ->
                            keyState.labelRole(KeypadSceneContract.LABEL_G) == KeypadSceneContract.TEXT_ROLE_G_UNDERLINE
                    }
                    val expected = spec.label(labelSlot) != null && menuRole
                    assertEquals(
                        "${fixture.name} key ${key.keyCode} ${labelSlot.name}",
                        expected,
                        spec.adornment(markerSlot) != null,
                    )
                }
            }
        }
    }

    @Test
    fun keyDrawsItsMarkerAsAVectorRectAndNoBitmap() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val keys = laidOutKeys(activity, KeypadFixtureResources.load("default-keypad"))
        val key = keys.first { markedLabels(it).any { (slot, _, _) -> slot == MainKeyLabelSlot.G } }
        val marker = markedLabels(key).first { (slot, _, _) -> slot == MainKeyLabelSlot.G }.third
        val canvas = RecordingCanvas(Bitmap.createBitmap(key.width, key.height, Bitmap.Config.ARGB_8888))

        key.draw(canvas)

        assertEquals("bitmaps drawn by key ${key.keyCode}", 0, canvas.bitmaps)
        assertTrue(
            "key ${key.keyCode} drew no rect at its marker ${marker.bounds}",
            canvas.rects.any { it.first == marker.bounds && it.second == marker.color },
        )
    }

    // Smooth Labels draws a label in the standard face as a bitmap of the
    // font's pixels; the marker stays a vector shape beside it, in every style.
    @Test
    fun withSmoothLabels_aKeyDrawsItsLabelsAsBitmapsAndItsMarkerAsAVector() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val fixture = KeypadFixtureResources.load("default-keypad")
        for (style in MenuLabelMarkerStyle.entries) {
            val overlay = laidOut(activity, fixture, style)
            ReplicaKeypadLayout.applyFonts(activity, overlay, smoothLabels = true)
            ReplicaKeypadLayout.updateDynamicKeys(overlay, fixture.snapshot())
            layOut(overlay)
            val key = keysOf(overlay).first { markedLabels(it).isNotEmpty() }
            val canvas = RecordingCanvas(Bitmap.createBitmap(key.width, key.height, Bitmap.Config.ARGB_8888))

            key.draw(canvas)

            assertTrue("$style key ${key.keyCode} drew no label bitmap", canvas.bitmaps > 0)
            markedLabels(key).forEach { (slot, _, marker) ->
                assertTrue("$style key ${key.keyCode} $slot: no vector ${marker.shape}", canvas.drewVector(marker))
            }
        }
    }

    @Test
    fun capHeightEmIsTheStandardFontsCapitalHeight() {
        // The ink of "H" runs from the baseline to the capital height.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val paint = Paint().apply { typeface = standardTypeface(activity) }
        val ink = Rect()

        for (size in listOf(20f, 50f, 100f)) {
            paint.textSize = size
            paint.getTextBounds("H", 0, 1, ink)
            assertEquals(
                "cap at $size",
                MenuLabelMarkerGeometry.CAP_HEIGHT_EM * size,
                -ink.top.toFloat(),
                INK_TOLERANCE,
            )
        }
    }

    @Test
    fun everyBoxHoldsItsLabelsInkAndStaysAboveItsKey() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ink = LabelInk()
        for (layout in boxedLayouts(activity, listOf(SCREEN_WIDTH to SCREEN_HEIGHT))) {
            for (key in layout.keys) {
                markedLabels(key).forEach { marked -> assertBoxHoldsItsInk(layout, key, marked, ink) }
            }
        }
    }

    @Test
    fun boxesKeepTheIntragapAndTheLaneGap() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (layout in boxedLayouts(activity, PHONE_SCREENS)) {
            val keysByCode = layout.keys.associateBy { it.keyCode }
            KeypadLane.entries.filter { it != KeypadLane.SOFTKEY_ROW }.forEach { lane ->
                assertLaneKeepsItsGaps(layout, KeypadTopology.slotsForLane(lane).mapNotNull { keysByCode[it.code] })
            }
        }
    }

    @Test
    fun boxedMarkersMeetTheContrastBars() {
        // The keypad's background is the shell's black; a box carries meaning,
        // so it needs 3:1 to it, and reverse video's text 4.5:1 to its box.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (style in BOXED_STYLES) {
            var checked = 0
            for (key in keysOf(laidOut(activity, KeypadFixtureResources.load("default-keypad"), style))) {
                for ((slot, label, marker) in markedLabels(key)) {
                    val where = "$style key ${key.keyCode} ${slot.name}"
                    assertTrue(where, WcagContrast.ratio(marker.color, Color.BLACK) >= WcagContrast.NON_TEXT_MINIMUM)
                    if (style == MenuLabelMarkerStyle.REVERSE) {
                        assertEquals(where, MenuLabelMarkerGeometry.REVERSE_TEXT_COLOR, label.color)
                        val textRatio = WcagContrast.ratio(label.color, marker.color)
                        assertTrue(where, textRatio >= WcagContrast.SMALL_TEXT_MINIMUM)
                    }
                    checked++
                }
            }
            assertTrue("$style checked no marker", checked > 0)
        }
    }

    @Test
    fun reverseVideoDrawsItsBoxBeforeItsLabel() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val scene = KeypadFixtureResources.load("default-keypad")
        val keys = keysOf(laidOut(activity, scene, MenuLabelMarkerStyle.REVERSE))
        val key = keys.first { markedLabels(it).any { (slot, _, _) -> slot == MainKeyLabelSlot.G } }
        val (_, label, marker) = markedLabels(key).first { (slot, _, _) -> slot == MainKeyLabelSlot.G }
        val canvas = RecordingCanvas(Bitmap.createBitmap(key.width, key.height, Bitmap.Config.ARGB_8888))

        key.draw(canvas)

        val box = canvas.events.indexOf("roundRect ${marker.bounds}")
        val text = canvas.events.indexOf("text ${label.text}")
        assertTrue("key ${key.keyCode} drew no box", box >= 0)
        assertTrue("key ${key.keyCode} drew its box at $box, after its label at $text", box in 0 until text)
    }

    @Test
    fun aBoxedStyleLaysTheKeypadOutAgainAndUnderlineRestoresIt() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val overlay = laidOut(activity, KeypadFixtureResources.load("user-menus-scene"), MenuLabelMarkerStyle.UNDERLINE)
        val underlined = keysOf(overlay).associate { it.keyCode to it.currentTopLabelPlacementForTest() }

        ReplicaKeypadLayout.applyMenuLabelMarkerStyle(overlay, BOX, UNDERLINE)
        assertTrue(overlay.isLayoutRequested)
        layOut(overlay)
        val boxed = keysOf(overlay).associate { it.keyCode to it.currentTopLabelPlacementForTest() }
        ReplicaKeypadLayout.applyMenuLabelMarkerStyle(overlay, UNDERLINE, BOX)
        layOut(overlay)

        assertTrue("the boxes moved no label", boxed != underlined)
        assertEquals(underlined, keysOf(overlay).associate { it.keyCode to it.currentTopLabelPlacementForTest() })
    }

    // One keypad laid out with a boxed style, and where, for messages.
    private class BoxedLayout(
        val where: String,
        val style: MenuLabelMarkerStyle,
        val keys: List<CalculatorKeyView>,
    )

    private fun boxedLayouts(activity: Activity, screens: List<Pair<Int, Int>>): List<BoxedLayout> {
        return BOXED_STYLES.flatMap { style ->
            BOX_SCENES.flatMap { scene ->
                screens.map { screen ->
                    val overlay = laidOut(activity, KeypadFixtureResources.load(scene), style, screen)
                    BoxedLayout("$style $scene at ${screen.first}x${screen.second}", style, keysOf(overlay))
                }
            }
        }
    }

    // The ink of a label as the platform measures it, around its baseline.
    private class LabelInk {
        val paint: Paint = C47TextRenderer.newTextPaint()
        val bounds = Rect()

        fun measure(label: LabelSpec, face: Typeface?): Rect {
            C47TextRenderer.configureTextPaint(
                paint,
                face,
                label.textSize,
                label.align,
                label.color,
                label.alpha,
                label.textScaleX,
            )
            paint.getTextBounds(label.text, 0, label.text.length, bounds)
            return bounds
        }
    }

    private fun assertBoxHoldsItsInk(
        layout: BoxedLayout,
        key: CalculatorKeyView,
        marked: Triple<MainKeyLabelSlot, LabelSpec, MenuLabelMarkerSpec>,
        ink: LabelInk,
    ) {
        val (slot, label, marker) = marked
        val where = "${layout.where} key ${key.keyCode} ${slot.name} '${label.text}'"
        val face = key.currentFontSetForTest().labelFace
        val glyphs = Rect(ink.measure(label, face))
        // The measured span starts at the ink, the text's origin its leading
        // blank before it.
        val left = requireNotNull(label.bounds).left - C47TextRenderer.inkSpan(label.text, ink.paint).lead
        val capTop = ink.measure(label.copy(text = "H"), face).top
        val baseline = C47TextRenderer.baselineY(label, face, ink.paint)
        val box = marker.bounds
        val body = (key.currentMainKeyRenderSpecForTest()?.geometry as MainKeyGeometrySpec).bodyBounds
        assertTrue("$where: ink left", box.left <= left + glyphs.left)
        assertTrue("$where: ink right", box.right >= left + glyphs.right)
        assertTrue("$where: ink top", box.top <= baseline + glyphs.top)
        // The caps stand on the baseline inside the box, centered between its
        // edges: the platform's ink of "H" gives the caps' center.
        assertTrue("$where: baseline", box.bottom > baseline)
        assertEquals("$where: centered on the caps", baseline + capTop / 2f, box.centerY, INK_TOLERANCE)
        assertTrue("$where: over the key body", box.bottom + marker.strokeWidth / 2f < body.top)
        val placement = key.currentTopLabelPlacementForTest()
        val unscaled = label.textSize / if (slot == MainKeyLabelSlot.F) placement.fScale else placement.gScale
        val expectedStroke = if (layout.style == MenuLabelMarkerStyle.ROUNDRECT) {
            MenuLabelMarkerGeometry.BOX_STROKE_EM * unscaled
        } else {
            0f
        }
        assertEquals("$where: stroke", expectedStroke, marker.strokeWidth, STROKE_TOLERANCE)
    }

    // Within each key, the boxes keep the intragap; between keys, twice it.
    private fun assertLaneKeepsItsGaps(layout: BoxedLayout, laneKeys: List<CalculatorKeyView>) {
        val groups = laneKeys.mapNotNull { key -> groupExtent(key)?.let { key to it } }
        for ((key, extent) in groups) {
            val gap = requireNotNull(key.buildTopLabelLaneInput()).gapWidth
            extent.intragap?.let { intragap ->
                assertTrue("${layout.where} key ${key.keyCode}: intragap $intragap", intragap >= gap - GAP_TOLERANCE)
            }
        }
        groups.zipWithNext().forEach { (leftGroup, rightGroup) ->
            val (left, leftExtent) = leftGroup
            val (right, rightExtent) = rightGroup
            val gap = maxOf(
                requireNotNull(left.buildTopLabelLaneInput()).gapWidth,
                requireNotNull(right.buildTopLabelLaneInput()).gapWidth,
            )
            val between = rightExtent.left - leftExtent.right
            assertTrue(
                "${layout.where} keys ${left.keyCode}-${right.keyCode}: $between apart",
                between >= 2f * gap - GAP_TOLERANCE,
            )
        }
    }

    // The outer left and right of a key's f and g group, boxes and their
    // stroke included, in the overlay's coordinates, and the space between
    // its f and g.
    private data class GroupExtent(val left: Float, val right: Float, val intragap: Float?)

    private fun groupExtent(key: CalculatorKeyView): GroupExtent? {
        val spec = key.currentMainKeyRenderSpecForTest()
        val f = spec?.let { outerExtent(it, MainKeyLabelSlot.F, MainKeyAdornmentSlot.F_MENU_MARKER) } ?: return null
        val g = outerExtent(spec, MainKeyLabelSlot.G, MainKeyAdornmentSlot.G_MENU_MARKER)
        return GroupExtent(
            left = key.left + f.first,
            right = key.left + (g ?: f).second,
            intragap = g?.let { it.first - f.second },
        )
    }

    // A label's left and right, or its marker's with the stroke, if it has one.
    private fun outerExtent(
        spec: KeyRenderSpec,
        labelSlot: MainKeyLabelSlot,
        markerSlot: MainKeyAdornmentSlot,
    ): Pair<Float, Float>? {
        val label = spec.label(labelSlot)?.bounds
        val marker = spec.adornment(markerSlot) as? MenuLabelMarkerSpec
        return when {
            marker != null -> {
                val halfStroke = marker.strokeWidth / 2f
                (marker.bounds.left - halfStroke) to (marker.bounds.right + halfStroke)
            }
            label != null -> label.left to label.right
            else -> null
        }
    }

    // Kotest's float shrinker leaves an Arb's range: it shrank a scale drawn
    // from 0.3 to 1 down to 0 and reported that in place of the case that
    // failed. Without shrinking, a failure reports the in-range case that failed.
    private fun sweep(seed: Long): PropTestConfig {
        return PropTestConfig(seed = seed, iterations = SWEEP_ITERATIONS, shrinkingMode = ShrinkingMode.Off)
    }

    // A label laid out as the keypad lays an f label: left-aligned, its line
    // box ending at bottom.
    private fun barLabel(size: Float, bottom: Float): LabelSpec {
        return LabelSpec(
            id = MainKeyLabelSlot.F.id,
            text = "MENU",
            visible = true,
            anchor = PointSpec(10f, bottom),
            bounds = RectSpec(10f, bottom - size, 10f + 2f * size, bottom),
            textSize = size,
            color = Color.WHITE,
            align = TextAlign.LEFT,
            verticalAnchor = C47TextRenderer.TEXT_ANCHOR_BOTTOM,
        )
    }

    // The key's labels that carry a marker, with the marker.
    private fun markedLabels(key: CalculatorKeyView): List<Triple<MainKeyLabelSlot, LabelSpec, MenuLabelMarkerSpec>> {
        val spec = key.currentMainKeyRenderSpecForTest() ?: return emptyList()
        return MARKED_SLOTS.mapNotNull { (labelSlot, markerSlot) ->
            val label = spec.label(labelSlot)
            val marker = spec.adornment(markerSlot) as? MenuLabelMarkerSpec
            if (label != null && marker != null) Triple(labelSlot, label, marker) else null
        }
    }

    private fun laidOutKeys(activity: Activity, fixture: ExportedKeypadFixture): List<CalculatorKeyView> {
        return keysOf(laidOut(activity, fixture, MenuLabelMarkerStyle.UNDERLINE))
    }

    private fun laidOut(
        activity: Activity,
        fixture: ExportedKeypadFixture,
        style: MenuLabelMarkerStyle,
        screen: Pair<Int, Int> = SCREEN_WIDTH to SCREEN_HEIGHT,
    ): ReplicaOverlay {
        val overlay = ReplicaOverlay(activity)
        overlay.onGeometryLaidOut = { ReplicaKeypadLayout.applyTopLabelPlacementsAfterLayout(overlay) }
        ReplicaKeypadLayout.rebuild(activity, overlay, {}, {}, fixture::snapshot)
        ReplicaKeypadLayout.applyMenuLabelMarkerStyle(overlay, style, MenuLabelMarkerStyle.DEFAULT)
        layOut(overlay, screen)
        return overlay
    }

    private fun layOut(overlay: ReplicaOverlay, screen: Pair<Int, Int> = SCREEN_WIDTH to SCREEN_HEIGHT) {
        overlay.layOut(screen.first, screen.second)
    }

    private fun placements(overlay: ReplicaOverlay): Map<Int, TopLabelLanePlacement> {
        return keysOf(overlay).associate { it.keyCode to it.currentTopLabelPlacementForTest() }
    }

    private fun keysOf(overlay: ReplicaOverlay): List<CalculatorKeyView> {
        return (0 until overlay.childCount).map(overlay::getChildAt).filterIsInstance<CalculatorKeyView>()
    }

    // Draw the label with the platform's underline: one drawText with the
    // paint's underline on.
    private fun platformUnderlined(label: LabelSpec, fonts: KeypadFontSet): Bitmap {
        return drawn(label) { canvas ->
            val paint = C47TextRenderer.newTextPaint()
            C47TextRenderer.configureTextPaint(
                paint,
                typeface = fonts.labelFace,
                textSize = label.textSize,
                align = label.align,
                color = label.color,
                alpha = label.alpha,
                textScaleX = label.textScaleX,
            )
            paint.isUnderlineText = true
            val penX = label.anchor.x + label.penOffsetX
            canvas.drawText(label.text, penX, C47TextRenderer.baselineY(label, fonts.labelFace, Paint(paint)), paint)
        }
    }

    private fun labelWithMarker(label: LabelSpec, marker: MenuLabelMarkerSpec, fonts: KeypadFontSet): Bitmap {
        return drawn(label) { canvas ->
            KeyRenderPainter.drawLabel(canvas, label, C47TextRenderer.newTextPaint(), fonts, scaledPixels = false)
            KeyRenderPainter.drawMenuLabelMarker(canvas, marker, Paint(Paint.ANTI_ALIAS_FLAG))
        }
    }

    // A bitmap around the label's line box and the space under it, in the key's
    // own coordinates.
    private fun drawn(label: LabelSpec, draw: (Canvas) -> Unit): Bitmap {
        val bounds = requireNotNull(label.bounds)
        val left = floor(bounds.left).toInt() - MARGIN
        val top = floor(bounds.top).toInt() - MARGIN
        val right = ceil(bounds.right).toInt() + MARGIN
        val bottom = ceil(bounds.bottom + label.textSize).toInt()
        val bitmap = Bitmap.createBitmap(right - left, bottom - top, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLACK)
        val canvas = Canvas(bitmap)
        canvas.translate(-left.toFloat(), -top.toFloat())
        draw(canvas)
        return bitmap
    }

    // The bitmap's columns, from drawn(), wholly inside the label's ink span.
    private fun insideInk(label: LabelSpec): IntRange {
        val bounds = requireNotNull(label.bounds)
        val left = floor(bounds.left).toInt() - MARGIN
        return ceil(bounds.left).toInt() - left until floor(bounds.right).toInt() - left
    }

    private fun Bitmap.pixels(columns: IntRange): List<Int> {
        val pixels = IntArray(columns.count() * height)
        getPixels(pixels, 0, columns.count(), columns.first, 0, columns.count(), height)
        return pixels.toList()
    }

    // Record the shapes a key draws, and count any bitmap it draws.
    private class RecordingCanvas(bitmap: Bitmap) : Canvas(bitmap) {
        val rects = mutableListOf<Pair<RectSpec, Int>>()
        val events = mutableListOf<String>()
        var bitmaps = 0

        override fun drawRoundRect(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            rx: Float,
            ry: Float,
            paint: Paint,
        ) {
            events += "roundRect ${RectSpec(left, top, right, bottom)}"
            super.drawRoundRect(left, top, right, bottom, rx, ry, paint)
        }

        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
            events += "text $text"
            super.drawText(text, x, y, paint)
        }

        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            rects += RectSpec(left, top, right, bottom) to paint.color
            super.drawRect(left, top, right, bottom, paint)
        }

        override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
            bitmaps++
            super.drawBitmap(bitmap, left, top, paint)
        }

        override fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: RectF, paint: Paint?) {
            bitmaps++
            super.drawBitmap(bitmap, src, dst, paint)
        }

        override fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: Rect, paint: Paint?) {
            bitmaps++
            super.drawBitmap(bitmap, src, dst, paint)
        }

        override fun drawBitmap(bitmap: Bitmap, matrix: Matrix, paint: Paint?) {
            bitmaps++
            super.drawBitmap(bitmap, matrix, paint)
        }

        fun drewVector(marker: MenuLabelMarkerSpec): Boolean = when (marker.shape) {
            MenuLabelMarkerShape.BAR -> rects.any { it.first == marker.bounds }
            MenuLabelMarkerShape.OUTLINE, MenuLabelMarkerShape.FILL -> "roundRect ${marker.bounds}" in events
        }
    }

    private companion object {
        // Font units are thousandths of an em.
        const val EM_TOLERANCE = 0.001f

        // getTextBounds rounds the ink out to whole pixels.
        const val INK_TOLERANCE = 0.5f
        const val STROKE_TOLERANCE = 0.001f

        // Float slack on positions the solver and the spec compute.
        const val GAP_TOLERANCE = 0.01f
        const val GEOMETRY_TOLERANCE = 0.001f

        // Key views are sized in whole pixels, so the ENTER key's scale to its
        // design width and a standard key's differ in the third decimal.
        const val VIEW_ROUNDING_TOLERANCE = 0.05f

        // The standard font's descent, 200 of 1000 units.
        const val FONT_DESCENT_EM = 0.2f

        // A line-box bottom for the geometry sweeps, anywhere on the canvas.
        const val BOTTOM = 100f
        const val SWEEP_ITERATIONS = 256

        val BOXED_STYLES = MenuLabelMarkerStyle.entries.filter { it.boxed }
        val UNDERLINE = MenuLabelMarkerStyle.UNDERLINE
        val TAB = MenuLabelMarkerStyle.TAB
        val BOX = MenuLabelMarkerStyle.ROUNDRECT

        val BOX_SCENES = listOf("default-keypad", "user-menus-scene")

        // An FHD+ portrait phone, where the USER scene's names are scaled.
        const val SCREEN_WIDTH = 1080
        const val SCREEN_HEIGHT = 2400
        const val MARGIN = 4

        val MARKED_SLOTS = listOf(
            MainKeyLabelSlot.F to MainKeyAdornmentSlot.F_MENU_MARKER,
            MainKeyLabelSlot.G to MainKeyAdornmentSlot.G_MENU_MARKER,
        )
    }
}
