package io.github.ppigazzini.r47zen

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import io.github.ppigazzini.r47zen.core.model.MainKeyLabelSlot
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.render.C47TextRenderer
import io.github.ppigazzini.r47zen.core.geometry.KeyRenderSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyVisualPolicy
import io.github.ppigazzini.r47zen.render.KeypadFonts
import io.github.ppigazzini.r47zen.core.geometry.LabelSpec
import io.github.ppigazzini.r47zen.core.geometry.MainKeyAdornmentSlot
import io.github.ppigazzini.r47zen.core.geometry.MainKeyGeometrySpec
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerShape
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerSpec
import io.github.ppigazzini.r47zen.core.geometry.PointSpec
import io.github.ppigazzini.r47zen.core.geometry.RectSpec
import io.github.ppigazzini.r47zen.render.ScaledPixelText
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyOverlayAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.TextAlign
import io.github.ppigazzini.r47zen.core.geometry.adornment
import io.github.ppigazzini.r47zen.render.toTextAlign
import io.github.ppigazzini.r47zen.shell.WindowModeController
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import io.github.ppigazzini.r47zen.ui.ReplicaKeypadLayout
import io.github.ppigazzini.r47zen.ui.ReplicaOverlay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

// Both Smooth Labels options on the assembled keypad: every scene the fixtures
// export, on FHD+, HD+, and QHD+ phones, and every marker style on FHD+. Each
// key is drawn as it is laid out, and every label it draws is recorded: with
// Smooth Labels off as a text call with its paint, and with it on as what the
// same label becomes, in the same order, a bitmap or the same text call.
//
// A label is aligned on its anchor by its ink span, as upstream aligns a
// string: its advance less the first glyph's leading blank and the last
// glyph's trailing blank. Each text call and each bitmap is matched to the
// label of its key's render spec that draws it, for that anchor and the span
// the layout measured.
//
// A label's design is its native raster, which ScaledPixelTextTest holds to the
// font. Its strokes are the runs of ink whose two ends are the same on the two
// lines either side, so the run's edges are straight there. A stroke's center
// is measured where coverage crosses one half on each edge: a change of weight,
// such as the platform's contrast, moves both crossings, not the center.
//
// On, every label in the standard face is a bitmap and any other label the same text call,
// softkeys' included. Every text call's paint is linear, and its outline, laid out from its pen,
// spans the label's measured ink span to 0.001 px. Every label's ink, drawn, is centered on that
// span, a primary label's on its key, and a boxed f or g label's in its box, the same room either
// side: as text, within 0.4 px; as a bitmap, within the half pixel its snap costs, plus half the
// difference between its design width and its measured span, itself under 0.1 px. Text is measured
// only where a design pixel is two device pixels or more. Without the pen offset, or with a
// smoothed label aligned by its advance, the test fails. On, every stroke of every smoothed label
// lies within 0.1 px of the design scaled by the label's size, and the bitmap within half a pixel
// of where the design's ink, aligned on the label's anchor, puts it. Off, every stroke lies within
// half a pixel of where the platform's own advances put it, and of where the design puts it: every
// key paint is linear, so the advances are the font's own. In every window of the PiP shape from 60
// to 480 px high, as a PiP window lays the keypad out until the overlay switches to the LCD alone,
// either option draws every key, and a labeled softkey is laid out with no room for its label. It
// runs on the host's renderer, whose advances can differ from a device's.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SmoothLabelsKeypadTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    // On, a label in the standard face is a bitmap and every other label the
    // text call it makes when off; off, every label is text.
    @Test
    fun eachOption_drawsEveryLabelOfTheKeypad_itsOwnWay() {
        val failures = mutableListOf<String>()
        var labels = 0
        KeypadLayouts(activity).forEach { where, overlay, fixture ->
            val off = KeyRecorder.record(activity, overlay, fixture, smoothLabels = false)
            val on = KeyRecorder.record(activity, overlay, fixture, smoothLabels = true)
            off.zip(on).forEach { (a, b) ->
                labels += a.drawn.size
                failures += Routing.check("$where ${a.key}", a, b)
            }
        }
        assertTrue("only $labels labels drawn", labels >= MIN_LABELS)
        assertTrue(report(failures), failures.isEmpty())
    }

    // Smooth Labels off or on, every label's ink is centered on the span its
    // spec measured: a primary label on its key, and a boxed f or g label in its
    // box, with the same room on either side. As text, the ink spans the
    // measured span, and the paint is linear.
    @Test
    fun eachOption_centersEveryLabelsInk() {
        val failures = mutableListOf<String>()
        var measured = 0
        KeypadLayouts(activity).forEach { where, overlay, fixture ->
            SMOOTH_LABELS.flatMap { KeyRecorder.record(activity, overlay, fixture, it) }.forEach { key ->
                val checked = InkCheck.check("$where ${key.key}", key)
                measured += checked.measured
                failures += checked.failures
            }
        }
        assertTrue("only $measured labels measured", measured >= MIN_MEASURED)
        assertTrue(report(failures), failures.isEmpty())
    }

    // On: every stroke of every smoothed label lies where the design puts it,
    // scaled by the label's size, within the half crossing's own error, and its
    // bitmap lands within half a pixel of the design's origin. The letter
    // spacing, the size, and the place are the design's.
    @Test
    fun withSmoothLabels_everyLabelIsItsDesignScaled() {
        val failures = mutableListOf<String>()
        val tally = Tally()
        KeypadLayouts(activity).forEach { where, overlay, fixture ->
            KeyRecorder.record(activity, overlay, fixture, smoothLabels = true).forEach { key ->
                key.drawn.filterIsInstance<DrawnBitmap>().forEach {
                    failures += SmoothCheck.check("$where ${key.key}", it, requireNotNull(key.standard), tally)
                }
            }
        }
        assertTrue("only ${tally.strokes} strokes measured", tally.strokes >= MIN_STROKES)
        assertTrue(report(failures), failures.isEmpty())
    }

    // Off: the platform spaces the letters by the font's own advances,
    // unrounded, and every stroke lies where those advances put it, so within
    // half a pixel of where the design, which Smooth Labels keeps, puts it.
    // Hinted advances round to whole pixels, and where the design's advance is
    // not a whole number of pixels the rounding adds up along a label and
    // fails the last assertion.
    @Test
    fun withoutSmoothLabels_theLettersFollowTheDesign() {
        val failures = mutableListOf<String>()
        val tally = Tally()
        KeypadLayouts(activity).forEach { where, overlay, fixture ->
            KeyRecorder.record(activity, overlay, fixture, smoothLabels = false).forEach { key ->
                key.drawn.filterIsInstance<DrawnText>().filter { it.paint.typeface === key.standard }.forEach {
                    val label = "$where ${key.key} '${it.text}'"
                    failures += VectorCheck.check(label, it, requireNotNull(key.standard), tally)
                }
            }
        }
        assertTrue("only ${tally.strokes} strokes measured", tally.strokes >= MIN_STROKES)
        assertTrue(report(failures), failures.isEmpty())
        assertTrue(
            "the text leaves the design by ${tally.farthest} px at ${tally.farthestAt}",
            tally.farthest <= HALF_PIXEL,
        )
    }

    // A PiP window lays the whole keypad out at its size until the overlay
    // switches to the LCD alone, and fitted to a window that low, a softkey is
    // a few pixels wide. In every window of the PiP shape, either option draws
    // every key, a softkey with no room for its label among them.
    @Test
    fun eachOption_drawsEveryKey_inEveryWindowOfThePipShape() {
        val fixture = KeypadFixtureResources.loadAll().first { it.name == PIP_SCENE }
        val overlay = ReplicaOverlay(activity)
        overlay.onGeometryLaidOut = { ReplicaKeypadLayout.applyTopLabelPlacementsAfterLayout(overlay) }
        ReplicaKeypadLayout.rebuild(activity, overlay, {}, {}, fixture::snapshot)
        val shape = WindowModeController.PIP_ASPECT_RATIO
        val noRoom = 2 * (KeyVisualPolicy.SOFTKEY_OUTER_INSET + KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET)
        val failures = mutableListOf<String>()
        var labeledWithNoRoom = 0
        for (smoothLabels in SMOOTH_LABELS) {
            ReplicaKeypadLayout.applyFonts(activity, overlay, smoothLabels)
            ReplicaKeypadLayout.updateDynamicKeys(overlay, fixture.snapshot())
            for (height in PIP_HEIGHTS) {
                val width = height * shape.numerator / shape.denominator
                overlay.layOut(width, height)
                (0 until overlay.childCount).map(overlay::getChildAt).filterIsInstance<CalculatorKeyView>()
                    .filter { it.width > 0 && it.height > 0 }
                    .forEach { key ->
                        val labeled = fixture.snapshot().keyStateFor(key.keyCode).primaryLabel.isNotBlank()
                        if (key.currentSoftkeyRenderSpecForTest() != null && labeled && key.width.toFloat() == noRoom) {
                            labeledWithNoRoom++
                        }
                        try {
                            key.draw(Canvas(Bitmap.createBitmap(key.width, key.height, Bitmap.Config.ARGB_8888)))
                        } catch (error: RuntimeException) {
                            failures += "Smooth Labels $smoothLabels, ${width}x$height, key ${key.keyCode} " +
                                "${key.width} px wide: $error"
                        }
                    }
            }
        }
        assertTrue("no labeled softkey laid out $noRoom px wide", labeledWithNoRoom > 0)
        assertTrue(report(failures), failures.isEmpty())
    }

    private fun report(failures: List<String>): String =
        "${failures.size} failures:\n" + failures.take(REPORTED).joinToString("\n")

    private companion object {
        val SMOOTH_LABELS = listOf(false, true)
        const val PIP_SCENE = "default-keypad"

        // From 60 px high to 480, the softkeys run from a few pixels wide to as
        // wide as a key whose mark leaves its label no room.
        val PIP_HEIGHTS = 60..480

        // Floors that catch a sweep which lost its scenes or its strokes: it
        // draws some 4,500 labels and measures over 5,000 strokes per option.
        const val MIN_LABELS = 4000
        const val MIN_STROKES = 5000
        const val MIN_MEASURED = 6000
        const val REPORTED = 40
        const val HALF_PIXEL = 0.5f
    }
}

// The strokes a check measured, and the one the text drew farthest from the
// design.
private class Tally {
    var strokes = 0
    var farthest = 0f
    var farthestAt = ""

    fun departure(where: String, distance: Float) {
        if (distance > farthest) {
            farthest = distance
            farthestAt = where
        }
    }
}

// A label as a key view drew it: a text call with a copy of its paint, or a
// label bitmap at its place.
private sealed interface Drawn {
    // The label of the key's render spec this call draws.
    val spec: LabelSpec?
}

private class DrawnText(
    val text: String,
    val x: Float,
    val y: Float,
    val paint: Paint,
    override val spec: LabelSpec? = null,
) : Drawn {
    fun drawing(spec: LabelSpec?) = DrawnText(text, x, y, paint, spec)
}

private class DrawnBitmap(
    val bitmap: Bitmap,
    val left: Float,
    val top: Float,
    override val spec: LabelSpec? = null,
) : Drawn {
    fun drawing(spec: LabelSpec?) = DrawnBitmap(bitmap, left, top, spec)
}

// Every label one key drew, each text call with the label of the key's render
// spec that draws it; its font set's standard face; a main key's body; and the
// box around each boxed f or g label, by the label's id.
private class KeyDraws(
    val key: String,
    val standard: Typeface?,
    val drawn: List<Drawn>,
    val body: RectSpec?,
    val boxes: Map<String, RectSpec>,
) {
    companion object {
        private val MARKED = listOf(
            MainKeyLabelSlot.F to MainKeyAdornmentSlot.F_MENU_MARKER,
            MainKeyLabelSlot.G to MainKeyAdornmentSlot.G_MENU_MARKER,
        )

        // A label's text call puts its pen at the anchor plus the pen offset; a
        // smoothed label draws the bitmap ScaledPixelText caches for its text
        // and size, which two labels may share. Each call takes the first label,
        // in the spec's order, that no earlier call took.
        fun of(key: String, standard: Typeface?, drawn: List<Drawn>, spec: KeyRenderSpec?): KeyDraws {
            val overlays = spec?.adornments.orEmpty().filterIsInstance<SoftkeyOverlayAdornmentSpec>()
            val labels = (spec?.labels.orEmpty() + overlays.mapNotNull { it.label }).filter { it.visible }
            val untaken = labels.toMutableList()
            fun take(draws: (LabelSpec) -> Boolean): LabelSpec? =
                untaken.firstOrNull(draws)?.also { untaken.remove(it) }
            val matched = drawn.map { call ->
                when (call) {
                    is DrawnText -> call.drawing(
                        take { it.text == call.text && it.anchor.x + it.penOffsetX == call.x },
                    )
                    is DrawnBitmap -> call.drawing(
                        take {
                            standard != null &&
                                ScaledPixelText.scaled(it, standard, LabelOf.EM) === call.bitmap
                        },
                    )
                }
            }
            val boxes = MARKED.mapNotNull { (label, marker) ->
                val shape = spec?.adornment(marker) as? MenuLabelMarkerSpec
                shape?.takeIf { it.shape != MenuLabelMarkerShape.BAR }?.let { label.id to it.bounds }
            }.toMap()
            return KeyDraws(key, standard, matched, (spec?.geometry as? MainKeyGeometrySpec)?.bodyBounds, boxes)
        }
    }
}

// The layouts the test sweeps, each laid out once: every scene on every phone
// screen in the default marker style, and every marker style on FHD+.
private class KeypadLayouts(private val activity: Activity) {
    fun forEach(visit: (String, ReplicaOverlay, ExportedKeypadFixture) -> Unit) {
        val fixtures = KeypadFixtureResources.loadAll()
        for (fixture in fixtures) {
            for (screen in PHONE_SCREENS) {
                visit("${fixture.name} at ${screen.first}x${screen.second}", laidOut(fixture, screen, DEFAULT), fixture)
            }
        }
        val fixture = fixtures.first { it.name == STYLE_SCENE }
        for (style in MenuLabelMarkerStyle.entries.filter { it != DEFAULT }) {
            visit("${fixture.name} in $style", laidOut(fixture, PHONE_SCREENS.first(), style), fixture)
        }
    }

    private fun laidOut(
        fixture: ExportedKeypadFixture,
        screen: Pair<Int, Int>,
        style: MenuLabelMarkerStyle,
    ): ReplicaOverlay {
        val overlay = ReplicaOverlay(activity)
        overlay.onGeometryLaidOut = { ReplicaKeypadLayout.applyTopLabelPlacementsAfterLayout(overlay) }
        ReplicaKeypadLayout.rebuild(activity, overlay, {}, {}, fixture::snapshot)
        ReplicaKeypadLayout.applyMenuLabelMarkerStyle(overlay, style, DEFAULT)
        KeyRecorder.layOut(overlay, screen)
        return overlay
    }

    private companion object {
        val DEFAULT = MenuLabelMarkerStyle.DEFAULT
        const val STYLE_SCENE = "default-keypad"
    }
}

private object KeyRecorder {
    // Give the keys one option's font set, replay the scene, lay the keypad out
    // again, and draw each key on its own canvas.
    fun record(
        activity: Activity,
        overlay: ReplicaOverlay,
        fixture: ExportedKeypadFixture,
        smoothLabels: Boolean,
    ): List<KeyDraws> {
        ReplicaKeypadLayout.applyFonts(activity, overlay, smoothLabels)
        ReplicaKeypadLayout.updateDynamicKeys(overlay, fixture.snapshot())
        layOut(overlay, overlay.width to overlay.height)
        return (0 until overlay.childCount).map(overlay::getChildAt).filterIsInstance<CalculatorKeyView>()
            .filter { it.width > 0 && it.height > 0 }
            .map { key ->
                val canvas = LabelRecorder(Bitmap.createBitmap(key.width, key.height, Bitmap.Config.ARGB_8888))
                key.draw(canvas)
                val spec = key.currentMainKeyRenderSpecForTest() ?: key.currentSoftkeyRenderSpecForTest()
                KeyDraws.of("key ${key.keyCode}", key.currentFontSetForTest().standard, canvas.drawn, spec)
            }
    }

    fun layOut(overlay: ReplicaOverlay, screen: Pair<Int, Int>) {
        overlay.layOut(screen.first, screen.second)
    }

    // C47TextRenderer.drawText and ScaledPixelText.draw are the only text and
    // bitmap calls a key's painters make.
    private class LabelRecorder(bitmap: Bitmap) : Canvas(bitmap) {
        val drawn = mutableListOf<Drawn>()

        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
            drawn += DrawnText(text, x, y, Paint(paint))
            super.drawText(text, x, y, paint)
        }

        override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
            drawn += DrawnBitmap(bitmap, left, top)
            super.drawBitmap(bitmap, left, top, paint)
        }
    }
}

private object Routing {
    fun check(where: String, off: KeyDraws, on: KeyDraws): List<String> {
        if (off.drawn.size != on.drawn.size) {
            return listOf("$where: ${off.drawn.size} labels off, ${on.drawn.size} on")
        }
        return off.drawn.zip(on.drawn).mapNotNull { (a, b) -> mismatch(where, off.standard, a, b) }
    }

    private fun mismatch(where: String, standard: Typeface?, off: Drawn, on: Drawn): String? = when {
        off !is DrawnText -> "$where: a bitmap with Smooth Labels off"
        off.paint.typeface === standard && on !is DrawnBitmap -> "$where '${off.text}': standard face, not a bitmap"
        off.paint.typeface !== standard && !(on is DrawnText && sameCall(off, on)) ->
            "$where '${off.text}': another face, not the same text call"
        else -> null
    }

    private fun sameCall(a: DrawnText, b: DrawnText): Boolean =
        a.text == b.text && a.x == b.x && a.y == b.y && a.paint.textSize == b.paint.textSize
}

// A drawn label's ink against the span its spec measured, its key, and its box.
private object InkCheck {
    class Checked(val measured: Int, val failures: List<String>)

    // A text call lays the label's outline out from its pen: the outline's ink
    // is the measured span, but for float rounding.
    private const val OUTLINE = 1e-3f

    // The ink Skia draws from that outline, measured: Skia puts a glyph at a
    // quarter pixel, up to 1/8 px from its pen; the half crossing misses an
    // edge by under 0.09 px; and the text's coverage curve, not linear in the
    // area covered, moves a crossing up to 0.1 px.
    private const val TEXT_CENTER = 0.4f

    // ScaledPixelText puts a bitmap at whole pixels.
    private const val SNAP = 0.5f + 1e-3f

    // The layout measures a smoothed label with the platform's linear
    // advances, which reach the design's to a few thousandths of a pixel a
    // glyph.
    private const val SMOOTH_WIDTH = 0.1f

    private val outline = Path()
    private val outlineBounds = RectF()

    fun check(where: String, key: KeyDraws): Checked {
        val failures = mutableListOf<String>()
        var measured = 0
        key.drawn.forEach { call ->
            val spec = call.spec
            val label = "$where '${spec?.text ?: (call as? DrawnText)?.text}'"
            if (call is DrawnText && !call.paint.isLinearText) {
                failures += "$label: drawn with hinted advances"
            }
            when {
                spec?.bounds == null -> failures += "$label: no label of the key's spec draws it"
                call is DrawnText -> {
                    failures += outlined(label, call, spec)
                    if (Ink.measurable(call)) {
                        measured++
                        failures += Ink.ofText(call)?.let { centered("$label as text", it, spec, key, TEXT_CENTER) }
                            ?: listOf("$label: no ink")
                    }
                }
                call is DrawnBitmap -> {
                    measured++
                    val ink = Ink.ofBitmap(call, spec, requireNotNull(key.standard))
                    failures += smoothed("$label smoothed", ink, spec, key)
                }
            }
        }
        return Checked(measured, failures)
    }

    private fun outlined(where: String, text: DrawnText, spec: LabelSpec): List<String> {
        val bounds = requireNotNull(spec.bounds)
        outline.reset()
        text.paint.getTextPath(text.text, 0, text.text.length, text.x, text.y, outline)
        outline.computeBounds(outlineBounds, true)
        val off = maxOf(abs(outlineBounds.left - bounds.left), abs(outlineBounds.right - bounds.right))
        return if (off > OUTLINE) {
            listOf(
                "$where: outline ${outlineBounds.left.twoPlaces()}..${outlineBounds.right.twoPlaces()}, " +
                    "measured ${bounds.left.twoPlaces()}..${bounds.right.twoPlaces()}",
            )
        } else {
            emptyList()
        }
    }

    // A smoothed label's ink is the design's, scaled; the spec's span is
    // measured. Its center may stray from the span's by half their difference.
    private fun smoothed(where: String, ink: InkEdges, spec: LabelSpec, key: KeyDraws): List<String> {
        val bounds = requireNotNull(spec.bounds)
        val difference = abs(ink.right - ink.left - (bounds.right - bounds.left))
        val failures = mutableListOf<String>()
        if (difference > SMOOTH_WIDTH) {
            failures += "$where: ink ${(ink.right - ink.left).twoPlaces()} px wide, measured " +
                (bounds.right - bounds.left).twoPlaces()
        }
        return failures + centered(where, ink, spec, key, SNAP + difference / 2f)
    }

    // The ink's center against the span's, a primary label's against its
    // key's, and the room either side inside a box.
    private fun centered(where: String, ink: InkEdges, spec: LabelSpec, key: KeyDraws, tolerance: Float): List<String> {
        val bounds = requireNotNull(spec.bounds)
        val failures = mutableListOf<String>()
        if (abs(ink.center - bounds.centerX) > tolerance) {
            failures += "$where: ink centered at ${ink.center.twoPlaces()}, its span at ${bounds.centerX.twoPlaces()}"
        }
        val body = key.body
        if (spec.id == MainKeyLabelSlot.PRIMARY.id && body != null && abs(ink.center - body.centerX) > tolerance) {
            failures += "$where: ink centered at ${ink.center.twoPlaces()}, the key at ${body.centerX.twoPlaces()}"
        }
        val box = key.boxes[spec.id]
        if (box != null && abs((ink.left - box.left) - (box.right - ink.right)) > 2f * tolerance) {
            failures += "$where: ${(ink.left - box.left).twoPlaces()} px inside its box on the left, " +
                "${(box.right - ink.right).twoPlaces()} on the right"
        }
        return failures
    }
}

// The ink a label draws, from the first rising to the last falling half
// crossing of its coverage, each column taking its most over any row.
private class InkEdges(val left: Float, val right: Float) {
    val center: Float get() = (left + right) / 2f
}

private object Ink {
    private const val PAD = 4
    private const val HALF = 0.5f

    // Two device pixels to a design pixel or more: a label's outermost strokes
    // then cover a whole device column, so the half crossing finds their edges.
    // Below that a one-pixel feature may never reach half coverage.
    private const val MIN_SCALE = 2f

    fun measurable(text: DrawnText): Boolean =
        text.paint.textSize * text.paint.textScaleX >= MIN_SCALE * LabelOf.EM

    // The text alone, opaque, with its own paint, where the key drew it.
    fun ofText(text: DrawnText): InkEdges? {
        val paint = Paint(text.paint).apply { color = Color.BLACK }
        val advance = paint.measureText(text.text)
        val metrics = paint.fontMetrics
        val left = floor(text.x - advance).toInt() - PAD
        val top = floor(text.y + metrics.top).toInt() - PAD
        val bitmap = Bitmap.createBitmap(
            ceil(2f * advance).toInt() + 2 * PAD,
            ceil(metrics.bottom - metrics.top).toInt() + 2 * PAD,
            Bitmap.Config.ARGB_8888,
        )
        Canvas(bitmap).drawText(text.text, text.x - left, text.y - top, paint)
        return edges(Coverage.of(bitmap), left.toFloat())
    }

    // A smoothed label's ink is its design pixels, scaled, where the bitmap is
    // drawn: its pixel 0 starts at the raster's pixel 0. Coverage would not
    // do, as the smoothing bevels the corners a half crossing meets.
    fun ofBitmap(drawn: DrawnBitmap, spec: LabelSpec, standard: Typeface): InkEdges {
        val raster = ScaledPixelText.raster(spec, standard, LabelOf.EM)
        val scaleX = spec.textSize / LabelOf.EM * spec.textScaleX
        val ink = LabelDesign.of(raster.bitmap).inkColumns()
        return InkEdges(drawn.left + ink.first * scaleX, drawn.left + (ink.last + 1) * scaleX)
    }

    // Pixel i's sample sits at its center, i + 0.5; a crossing is linear
    // between two centers.
    private fun edges(coverage: Coverage, offset: Float): InkEdges? {
        val most = FloatArray(coverage.width) { x -> (0 until coverage.height).maxOf { coverage.at(x, it) } }
        val first = most.indexOfFirst { it >= HALF }
        val last = most.indexOfLast { it >= HALF }
        if (first < 0) {
            return null
        }
        val before = most.getOrElse(first - 1) { 0f }
        val after = most.getOrElse(last + 1) { 0f }
        val left = first - HALF + (HALF - before) / (most[first] - before)
        val right = last + HALF + (most[last] - HALF) / (most[last] - after)
        return InkEdges(offset + left, offset + right)
    }
}

// A label's native raster as design pixels, and its straight strokes.
private class LabelDesign(private val ink: BooleanArray, val width: Int, val height: Int) {
    // A run of ink along one line, `line` a row for a vertical stroke and a
    // column for a horizontal one.
    class Stroke(val line: Int, val first: Int, val last: Int)

    fun inkAt(column: Int, row: Int): Boolean =
        column in 0 until width && row in 0 until height && ink[row * width + column]

    fun verticalStrokes(): List<Stroke> = strokes(height, width) { line, at -> inkAt(at, line) }

    fun horizontalStrokes(): List<Stroke> = strokes(width, height) { line, at -> inkAt(line, at) }

    // The columns from the first that holds ink to the last.
    fun inkColumns(): IntRange {
        val columns = (0 until width).filter { column -> (0 until height).any { inkAt(column, it) } }
        return if (columns.isEmpty()) IntRange.EMPTY else columns.first()..columns.last()
    }

    // Runs along each line whose two ends are the same on the STRAIGHT lines
    // either side.
    private fun strokes(lines: Int, length: Int, inkAt: (Int, Int) -> Boolean): List<Stroke> =
        (STRAIGHT until lines - STRAIGHT).flatMap { line ->
            runs(length) { inkAt(line, it) }
                .filter { run -> (line - STRAIGHT..line + STRAIGHT).all { same(run) { at -> inkAt(it, at) } } }
                .map { Stroke(line, it.first, it.last) }
        }

    private fun runs(length: Int, inkAt: (Int) -> Boolean): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var start = -1
        for (at in 0..length) {
            val ink = at < length && inkAt(at)
            if (ink && start < 0) start = at
            if (!ink && start >= 0) {
                runs += start until at
                start = -1
            }
        }
        return runs
    }

    private fun same(run: IntRange, inkAt: (Int) -> Boolean): Boolean =
        run.all(inkAt) && !inkAt(run.first - 1) && !inkAt(run.last + 1)

    companion object {
        // Two lines either side: a run's edges are then straight wherever a
        // device pixel at the run's own line reaches.
        const val STRAIGHT = 2

        fun of(raster: Bitmap): LabelDesign {
            val pixels = IntArray(raster.width * raster.height)
            raster.getPixels(pixels, 0, raster.width, 0, 0, raster.width, raster.height)
            val ink = BooleanArray(pixels.size) { pixels[it] ushr ALPHA_SHIFT != 0 }
            return LabelDesign(ink, raster.width, raster.height)
        }

        private const val ALPHA_SHIFT = 24
    }
}

// A label's text goes into the messages as it is: it may hold a percent sign.
private fun Float.twoPlaces(): String = String.format(Locale.ROOT, "%.2f", this)

// Coverage, 0 to 1, of a drawn label.
private class Coverage(val width: Int, val height: Int, private val values: FloatArray) {
    fun at(x: Int, y: Int): Float = if (x in 0 until width && y in 0 until height) values[y * width + x] else 0f

    // The center of the stroke along `row` whose edges should lie near `left`
    // and `right`: the half crossings within `window` of each, or null.
    fun rowCenter(row: Int, left: Float, right: Float, window: Float): Float? =
        center({ at(it, row) }, left, right, window)

    fun columnCenter(column: Int, top: Float, bottom: Float, window: Float): Float? =
        center({ at(column, it) }, top, bottom, window)

    private fun center(sample: (Int) -> Float, low: Float, high: Float, window: Float): Float? {
        val rise = crossing(sample, low - window, low + window, rising = true)
        val fall = crossing(sample, high - window, high + window, rising = false)
        return if (rise != null && fall != null) (rise + fall) / 2f else null
    }

    // Pixel i's sample sits at its center, i + 0.5; the crossing is linear
    // between two centers.
    private fun crossing(sample: (Int) -> Float, from: Float, to: Float, rising: Boolean): Float? =
        (floor(from - HALF).toInt()..ceil(to - HALF).toInt()).firstNotNullOfOrNull { i ->
            val a = sample(i)
            val b = sample(i + 1)
            val crosses = if (rising) a < HALF && b >= HALF else a >= HALF && b < HALF
            (i + HALF + (HALF - a) / (b - a)).takeIf { crosses && it in from..to }
        }

    companion object {
        private const val HALF = 0.5f
        private const val ALPHA_SHIFT = 24
        private const val FULL = 255f

        fun of(bitmap: Bitmap): Coverage {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val values = FloatArray(pixels.size) { (pixels[it] ushr ALPHA_SHIFT) / FULL }
            return Coverage(bitmap.width, bitmap.height, values)
        }
    }
}

// The label a text call draws, as LabelSpec, for ScaledPixelText's raster.
private object LabelOf {
    const val EM = KeypadFonts.STANDARD_NATIVE_EM_PX

    fun spec(text: DrawnText) = LabelSpec(
        id = "recorded",
        text = text.text,
        visible = true,
        anchor = PointSpec(text.x, text.y),
        bounds = null,
        textSize = text.paint.textSize,
        color = Color.BLACK,
        align = text.paint.textAlign.toTextAlign(),
        verticalAnchor = C47TextRenderer.TEXT_ANCHOR_CENTER,
        textScaleX = text.paint.textScaleX,
    )

    // How much of the advance lies left of the anchor.
    fun alignShare(align: TextAlign): Float = when (align) {
        TextAlign.LEFT -> 0f
        TextAlign.CENTER -> HALF
        TextAlign.RIGHT -> 1f
    }

    private const val HALF = 0.5f
}

// Where the design puts a label's pen, its raster's origin: the raster's ink
// columns aligned on the label's anchor as the label's alignment says.
private fun designPen(spec: LabelSpec, raster: ScaledPixelText.Raster, design: LabelDesign, scaleX: Float): Float {
    val ink = design.inkColumns()
    val inkLeft = spec.anchor.x - LabelOf.alignShare(spec.align) * ink.count() * scaleX
    return inkLeft - (ink.first - raster.originX) * scaleX
}

// Smooth Labels on: the bitmap against the design.
private object SmoothCheck {
    // The half crossing, linear between two pixel centers, misses an edge that
    // falls inside a pixel by under 0.09 px.
    private const val STROKE_TOLERANCE = 0.1f

    // ScaledPixelText puts a bitmap at whole pixels.
    private const val SNAP = 0.5f + 1e-3f

    fun check(key: String, drawn: DrawnBitmap, standard: Typeface, tally: Tally): List<String> {
        val spec = drawn.spec ?: return listOf("$key: a bitmap no label of the key's spec draws")
        val where = "$key '${spec.text}'"
        val raster = ScaledPixelText.raster(spec, standard, LabelOf.EM)
        val scaleY = spec.textSize / LabelOf.EM
        val scaleX = scaleY * spec.textScaleX
        val design = LabelDesign.of(raster.bitmap)
        val left = designPen(spec, raster, design, scaleX) - raster.originX * scaleX
        // The baseline the vector text would take.
        val top = C47TextRenderer.baselineY(spec, standard, Paint()) - raster.baselineY * scaleY
        val failures = mutableListOf<String>()
        if (abs(drawn.left - left) > SNAP || abs(drawn.top - top) > SNAP) {
            failures += "$where: at (${drawn.left}, ${drawn.top}), " +
                "the design at (${left.twoPlaces()}, ${top.twoPlaces()})"
        }
        val coverage = Coverage.of(drawn.bitmap)
        design.verticalStrokes().forEach { stroke ->
            tally.strokes++
            val row = floor((stroke.line + HALF) * scaleY).toInt()
            val center = coverage.rowCenter(row, stroke.first * scaleX, (stroke.last + 1) * scaleX, scaleX / 2f)
            failures += miss("$where vertical stroke", stroke, center, (stroke.first + stroke.last + 1) / 2f * scaleX)
        }
        design.horizontalStrokes().forEach { stroke ->
            tally.strokes++
            val column = floor((stroke.line + HALF) * scaleX).toInt()
            val center = coverage.columnCenter(column, stroke.first * scaleY, (stroke.last + 1) * scaleY, scaleY / 2f)
            failures += miss("$where horizontal stroke", stroke, center, (stroke.first + stroke.last + 1) / 2f * scaleY)
        }
        return failures
    }

    private fun miss(where: String, stroke: LabelDesign.Stroke, center: Float?, expected: Float): List<String> =
        if (center != null && abs(center - expected) <= STROKE_TOLERANCE) {
            emptyList()
        } else {
            listOf(
                "$where at line ${stroke.line}, ${stroke.first}..${stroke.last}: " +
                    "center $center, design ${expected.twoPlaces()}",
            )
        }

    private const val HALF = 0.5f
}

// Smooth Labels off: the text, drawn alone with its own paint, against the
// platform's advances.
private object VectorCheck {
    // Half a pixel: Skia places a glyph at a quarter pixel, so up to 1/8 px
    // from its pen position, and the platform's contrast boost moves each half
    // crossing by a part of a pixel that depends on where the edge falls in it.
    private const val STROKE_TOLERANCE = 0.5f
    private const val PAD = 4

    private val nativePaint = Paint().apply {
        isAntiAlias = false
        hinting = Paint.HINTING_OFF
        textSize = LabelOf.EM
    }

    fun check(where: String, text: DrawnText, standard: Typeface, tally: Tally): List<String> {
        val raster = ScaledPixelText.raster(LabelOf.spec(text), standard, LabelOf.EM)
        val scaleY = text.paint.textSize / LabelOf.EM
        val scaleX = scaleY * text.paint.textScaleX
        val pens = Pens(text, standard)
        val origin = text.x - LabelOf.alignShare(text.paint.textAlign.toTextAlign()) * pens.total
        val frameLeft = floor(origin - raster.originX * scaleX).toInt() - PAD
        val frameTop = floor(text.y - raster.baselineY * scaleY).toInt() - PAD
        // Room for the design's width and the gap between the two advances.
        val width = ceil(abs(pens.total - raster.advance * scaleX) + raster.bitmap.width * scaleX).toInt() + 2 * PAD
        val height = ceil(raster.bitmap.height * scaleY).toInt() + 2 * PAD
        val coverage = draw(text, frameLeft, frameTop, width, height)
        val failures = mutableListOf<String>()
        val design = LabelDesign.of(raster.bitmap)
        val pen = text.spec?.let { designPen(it, raster, design, scaleX) }
        design.verticalStrokes().forEach { stroke ->
            val from = stroke.first - raster.originX
            val to = stroke.last + 1 - raster.originX
            val glyph = pens.glyphHolding(from, to) ?: return@forEach
            tally.strokes++
            val start = origin - frameLeft + pens.device[glyph] + (from - pens.native[glyph]) * scaleX
            val end = start + (to - from) * scaleX
            val row = floor(text.y - frameTop + (stroke.line + HALF - raster.baselineY) * scaleY).toInt()
            // The window is at least the tolerance: below the native size a font
            // pixel is narrower than the half pixel a stroke may move.
            val center = coverage.rowCenter(row, start, end, maxOf(scaleX / 2f, STROKE_TOLERANCE))
            if (center != null && pen != null) {
                tally.departure("$where glyph $glyph", abs(center - (pen - frameLeft + (from + to) / 2f * scaleX)))
            }
            if (center == null || abs(center - (start + end) / 2f) > STROKE_TOLERANCE) {
                failures += "$where glyph $glyph line ${stroke.line}: center $center, its advances put it at " +
                    ((start + end) / 2f).twoPlaces()
            }
        }
        return failures
    }

    // The text alone, opaque, with its own paint, in a frame whose top left is
    // (frameLeft, frameTop) on the key.
    private fun draw(text: DrawnText, frameLeft: Int, frameTop: Int, width: Int, height: Int): Coverage {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val paint = Paint(text.paint).apply { color = Color.BLACK }
        Canvas(bitmap).drawText(text.text, text.x - frameLeft, text.y - frameTop, paint)
        return Coverage.of(bitmap)
    }

    // Each character's pen position from the text's origin: on the device as the
    // label's paint advances, and in design pixels as the native font does.
    private class Pens(text: DrawnText, standard: Typeface) {
        val device = cumulative(FloatArray(text.text.length).also { text.paint.getTextWidths(text.text, it) })
        val native = cumulative(
            FloatArray(text.text.length).also {
                nativePaint.typeface = standard
                nativePaint.getTextWidths(text.text, it)
            },
        )
        val total = device.last()

        // The character whose advance holds design columns [from, to).
        fun glyphHolding(from: Int, to: Int): Int? = (0 until native.size - 1).firstOrNull {
            native[it] <= from && to <= native[it + 1] && native[it] < native[it + 1]
        }

        private fun cumulative(widths: FloatArray): FloatArray {
            val sums = FloatArray(widths.size + 1)
            widths.forEachIndexed { index, width -> sums[index + 1] = sums[index] + width }
            return sums
        }
    }

    private const val HALF = 0.5f
}
