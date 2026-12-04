package io.github.ppigazzini.r47zen

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

// Both Smooth Labels options on the assembled keypad: every scene the fixtures
// export, on FHD+, HD+, and QHD+ phones, and every marker style on FHD+. Each
// key is drawn as it is laid out, and every label it draws is recorded: with
// Smooth Labels off as a text call with its paint, and with it on as what the
// same label becomes, in the same order, a bitmap or the same text call.
//
// A label's design is its native raster, which ScaledPixelTextTest holds to the
// font. Its strokes are the runs of ink whose two ends are the same on the two
// lines either side, so the run's edges are straight there. A stroke's center
// is measured where coverage crosses one half on each edge: a change of weight,
// such as the platform's contrast, moves both crossings, not the center.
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

    // The layout measures a label with the advances it draws it with: every
    // text call's paint is linear, and a main key's label spans, in its spec,
    // the width its text call draws.
    @Test
    fun everyLabel_isMeasuredWithTheAdvancesItIsDrawnWith() {
        val failures = mutableListOf<String>()
        var measured = 0
        KeypadLayouts(activity).forEach { where, overlay, fixture ->
            KeyRecorder.record(activity, overlay, fixture, smoothLabels = false).forEach { key ->
                key.drawn.filterIsInstance<DrawnText>().forEach { text ->
                    if (key.specs != null) measured++
                    failures += Measured.check("$where ${key.key} '${text.text}'", text, key.specs)
                }
            }
        }
        assertTrue("only $measured labels measured", measured >= MIN_LABELS)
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
            val off = KeyRecorder.record(activity, overlay, fixture, smoothLabels = false)
            val on = KeyRecorder.record(activity, overlay, fixture, smoothLabels = true)
            off.zip(on).forEach { (a, b) ->
                a.drawn.zip(b.drawn).forEach { (text, smooth) ->
                    if (text is DrawnText && smooth is DrawnBitmap) {
                        val label = "$where ${a.key} '${text.text}'"
                        failures += SmoothCheck.check(label, text, smooth, requireNotNull(b.standard), tally)
                    }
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

    private fun report(failures: List<String>): String =
        "${failures.size} failures:\n" + failures.take(REPORTED).joinToString("\n")

    private companion object {
        // Floors that catch a sweep which lost its scenes or its strokes: it
        // draws some 4,500 labels and measures over 5,000 strokes per option.
        const val MIN_LABELS = 4000
        const val MIN_STROKES = 5000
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
private sealed interface Drawn

private class DrawnText(val text: String, val x: Float, val y: Float, val paint: Paint) : Drawn

private class DrawnBitmap(val bitmap: Bitmap, val left: Float, val top: Float) : Drawn

// Every label one key drew, its font set's standard face, and, for a main key,
// the labels of its render spec.
private class KeyDraws(val key: String, val standard: Typeface?, val drawn: List<Drawn>, val specs: List<LabelSpec>?)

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

        // FHD+, HD+, and QHD+ portrait phones, as KeypadTopLabelLayoutTest lays out.
        val PHONE_SCREENS = listOf(1080 to 2400, 720 to 1600, 1440 to 3120)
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
                val specs = key.currentMainKeyRenderSpecForTest()?.labels
                KeyDraws("key ${key.keyCode}", key.currentFontSetForTest().standard, canvas.drawn, specs)
            }
    }

    fun layOut(overlay: ReplicaOverlay, screen: Pair<Int, Int>) {
        overlay.measure(exactly(screen.first), exactly(screen.second))
        overlay.layout(0, 0, screen.first, screen.second)
    }

    private fun exactly(size: Int): Int = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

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

// A text call against the label spec the layout measured for it.
private object Measured {
    // Both widths come from measureText on the same text, face, and size.
    private const val WIDTH_TOLERANCE = 1e-3f

    fun check(where: String, text: DrawnText, specs: List<LabelSpec>?): List<String> {
        val failures = mutableListOf<String>()
        if (!text.paint.isLinearText) {
            failures += "$where: drawn with hinted advances"
        }
        // A softkey keeps its spec in its painter; its paints are checked above.
        if (specs == null) {
            return failures
        }
        val bounds = specs.firstOrNull { it.visible && it.text == text.text && it.anchor.x == text.x }?.bounds
        val drawn = text.paint.measureText(text.text)
        if (bounds == null) {
            failures += "$where: no label of the key's spec draws it"
        } else if (abs(bounds.width - drawn) > WIDTH_TOLERANCE) {
            failures += "$where: measured ${bounds.width.twoPlaces()} px, draws ${drawn.twoPlaces()} px"
        }
        return failures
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
private class Coverage(private val width: Int, private val height: Int, private val values: FloatArray) {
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

    fun spec(text: DrawnText, typeface: Typeface) = LabelSpec(
        id = "recorded",
        text = text.text,
        visible = true,
        anchor = PointSpec(text.x, text.y),
        bounds = null,
        typeface = typeface,
        textSize = text.paint.textSize,
        color = Color.BLACK,
        align = text.paint.textAlign,
        verticalAnchor = C47TextRenderer.TEXT_ANCHOR_CENTER,
        textScaleX = text.paint.textScaleX,
    )

    // How much of the advance lies left of the anchor.
    fun alignShare(align: Paint.Align): Float = when (align) {
        Paint.Align.LEFT -> 0f
        Paint.Align.CENTER -> HALF
        Paint.Align.RIGHT -> 1f
    }

    private const val HALF = 0.5f
}

// Smooth Labels on: the bitmap against the design.
private object SmoothCheck {
    // The half crossing, linear between two pixel centers, misses an edge that
    // falls inside a pixel by at most 1/12 px.
    private const val STROKE_TOLERANCE = 0.1f

    // ScaledPixelText puts a bitmap at whole pixels.
    private const val SNAP = 0.5f + 1e-3f

    fun check(where: String, text: DrawnText, drawn: DrawnBitmap, standard: Typeface, tally: Tally): List<String> {
        val raster = ScaledPixelText.raster(LabelOf.spec(text, standard), standard, LabelOf.EM)
        val scaleY = text.paint.textSize / LabelOf.EM
        val scaleX = scaleY * text.paint.textScaleX
        val left = text.x - LabelOf.alignShare(text.paint.textAlign) * raster.advance * scaleX - raster.originX * scaleX
        val top = text.y - raster.baselineY * scaleY
        val failures = mutableListOf<String>()
        if (abs(drawn.left - left) > SNAP || abs(drawn.top - top) > SNAP) {
            failures += "$where: at (${drawn.left}, ${drawn.top}), " +
                "the design at (${left.twoPlaces()}, ${top.twoPlaces()})"
        }
        val design = LabelDesign.of(raster.bitmap)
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
        val raster = ScaledPixelText.raster(LabelOf.spec(text, standard), standard, LabelOf.EM)
        val scaleY = text.paint.textSize / LabelOf.EM
        val scaleX = scaleY * text.paint.textScaleX
        val pens = Pens(text, standard)
        val origin = text.x - LabelOf.alignShare(text.paint.textAlign) * pens.total
        val frameLeft = floor(origin - raster.originX * scaleX).toInt() - PAD
        val frameTop = floor(text.y - raster.baselineY * scaleY).toInt() - PAD
        // Room for the design's width and the gap between the two advances.
        val width = ceil(abs(pens.total - raster.advance * scaleX) + raster.bitmap.width * scaleX).toInt() + 2 * PAD
        val height = ceil(raster.bitmap.height * scaleY).toInt() + 2 * PAD
        val coverage = draw(text, frameLeft, frameTop, width, height)
        val failures = mutableListOf<String>()
        LabelDesign.of(raster.bitmap).verticalStrokes().forEach { stroke ->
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
            // The design's pen is the native advance scaled, from the origin its
            // own advance gives.
            val shift = (pens.total - raster.advance * scaleX) * LabelOf.alignShare(text.paint.textAlign)
            val design = origin - frameLeft + shift + (from + to) / 2f * scaleX
            center?.let { tally.departure("$where glyph $glyph", abs(it - design)) }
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
