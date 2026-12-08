package io.github.ppigazzini.r47zen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.render.C47TextRenderer
import io.github.ppigazzini.r47zen.render.KeyRenderPainter
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.render.KeypadFonts
import io.github.ppigazzini.r47zen.core.geometry.LabelSpec
import io.github.ppigazzini.r47zen.core.geometry.PointSpec
import io.github.ppigazzini.r47zen.render.ScaledPixelText
import io.github.ppigazzini.r47zen.core.geometry.TextAlign
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

// The key labels drawn from the font's pixels. The in-memory raster of every printable ASCII
// character and of the key labels with thin strokes (the imaginary units' tails, the roots, the
// arrows) is whole pixels only and equals the oracle below out to ten cells past the raster on
// every side, so no pixel is lost, none to the raster's frame, and none is added; every printable
// ASCII character, and each of those labels, has its baseline on the same raster row; scaled to
// 1.9x, 2.4x, and 3.4x, every source pixel peaks at half coverage or more and the label's ink stays
// within 3% of the source's; the scaled label's ink lands within one source pixel of the vector
// label's for each alignment and a narrowed label; a label is rasterized once and scaled once; only
// a font set with Smooth Labels on and a standard face draws a label as a bitmap; and a label at no
// positive, finite size or horizontal scale draws nothing and throws nothing, as vector text at a
// zero scale leaves no ink. It runs on the host's renderer, not a device's.
//
// The oracle for a native raster is the same font drawn as antialiased vector
// text at eight times the native size and sampled at each cell's center. Every
// outline edge of the pixel font lies on a cell boundary, four pixels from any
// sample, so that sample is plainly ink or paper.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScaledPixelTextTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val standard: Typeface = standardTypeface(context)

    @Test
    fun nativeRaster_isTheFontsDesignPixels_noneLostNoneAdded() {
        CORPUS.forEach(::assertIsTheDesignPixels)
    }

    // The reference reaches MARGIN cells past the raster on every side, so a
    // cell the raster's frame cuts off is a cell the raster lost.
    private fun assertIsTheDesignPixels(text: String) {
        val raster = ScaledPixelText.raster(label(text), standard, EM)
        val reference = oversampledReference(text, raster)
        for (y in -MARGIN until raster.bitmap.height + MARGIN) {
            for (x in -MARGIN until raster.bitmap.width + MARGIN) {
                val center = OVERSAMPLE / 2
                val expected = isInk(reference, (x + MARGIN) * OVERSAMPLE + center, (y + MARGIN) * OVERSAMPLE + center)
                val inFrame = x in 0 until raster.bitmap.width && y in 0 until raster.bitmap.height
                val alpha = if (inFrame) raster.bitmap.getPixel(x, y) ushr ALPHA_SHIFT else 0
                assertTrue("$text ($x, $y) is not a whole pixel: $alpha", alpha == 0 || alpha == FULL)
                assertEquals("$text ($x, $y)", expected, alpha == FULL)
            }
        }
    }

    // A raster whose top followed its ink would put a low label's baseline on
    // a higher row than a tall one's, and two labels on one baseline would snap
    // to different device pixels.
    @Test
    fun everyLabelOfOneFaceAndSize_hasItsBaselineOnOneRow() {
        val labels = (0x21..0x7E).map { it.toChar().toString() } + CORPUS
        val rows = labels.groupBy { ScaledPixelText.raster(label(it), standard, EM).baselineY }

        assertEquals("baseline rows: ${rows.mapValues { it.value.take(SHOWN) }}", 1, rows.size)
    }

    @Test
    fun scaledLabel_keepsEverySourcePixel_andTheWeight() {
        // At the label scales of a 1080-pixel-wide phone. Each source pixel's
        // footprint is the device pixels whose centers fall inside it.
        for (scale in LABEL_SCALES) {
            CORPUS.forEach { text -> assertKeepsPixelsAndWeight(text, scale) }
        }
    }

    private fun assertKeepsPixelsAndWeight(text: String, scale: Float) {
        val spec = label(text).copy(textSize = EM * scale)
        val raster = ScaledPixelText.raster(spec, standard, EM).bitmap
        val scaled = ScaledPixelText.scaled(spec, standard, EM)
        val case = "$text at $scale"
        val sourceInk = (0 until raster.height).flatMap { y ->
            (0 until raster.width).filter { x -> raster.getPixel(x, y) ushr ALPHA_SHIFT == FULL }.map { x -> x to y }
        }
        for ((x, y) in sourceInk) {
            val peak = footprint(x, scale, scaled.width).maxOf { dx ->
                footprint(y, scale, scaled.height).maxOf { dy -> scaled.getPixel(dx, dy) ushr ALPHA_SHIFT }
            }
            assertTrue("$case ($x, $y): $peak", peak >= HALF)
        }
        val drawnInk = (0 until scaled.height).sumOf { y ->
            (0 until scaled.width).sumOf { x -> (scaled.getPixel(x, y) ushr ALPHA_SHIFT).toDouble() / FULL }
        }
        val weight = drawnInk / (sourceInk.size * scale * scale)
        assertTrue("$case weighs $weight", abs(weight - 1.0) <= WEIGHT_TOLERANCE)
    }

    @Test
    fun scaledLabel_landsWhereVectorTextLands() {
        val cases = listOf(
            Triple(TextAlign.CENTER, C47TextRenderer.TEXT_ANCHOR_CENTER, 1f),
            Triple(TextAlign.LEFT, C47TextRenderer.TEXT_ANCHOR_TOP, 1f),
            Triple(TextAlign.RIGHT, C47TextRenderer.TEXT_ANCHOR_BOTTOM, 1f),
            Triple(TextAlign.CENTER, C47TextRenderer.TEXT_ANCHOR_CENTER, NARROWED),
        )
        for ((align, verticalAnchor, scaleX) in cases) {
            // Built and drawn as a key builds and draws it, so the vector text
            // aligns its ink span on the anchor, as the bitmap does.
            val spec = requireNotNull(
                C47TextRenderer.buildLabelSpec(
                    id = "test",
                    text = "ASIN",
                    paint = C47TextRenderer.newTextPaint(),
                    typeface = standard,
                    textSize = TEXT_SIZE,
                    x = CANVAS_WIDTH / 2f,
                    anchorY = CANVAS_HEIGHT / 2f,
                    color = INK,
                    align = align,
                    verticalAnchor = verticalAnchor,
                    textScaleX = scaleX,
                ),
            )
            val pixel = inkBounds { canvas -> ScaledPixelText.draw(canvas, spec, standard, EM) }
            val vector = inkBounds { canvas ->
                KeyRenderPainter.drawLabel(
                    canvas,
                    spec,
                    C47TextRenderer.newTextPaint(),
                    KeypadFontSet(standard = standard, numeric = null, tiny = null),
                    scaledPixels = false,
                )
            }
            // The doublings bevel a corner by up to half a source pixel, and the
            // bitmap snaps to whole device pixels.
            val tolerance = TEXT_SIZE / EM
            val case = "$align $verticalAnchor $scaleX: pixel $pixel vector $vector"
            assertTrue(case, abs(pixel.left - vector.left) <= tolerance)
            assertTrue(case, abs(pixel.right - vector.right) <= tolerance)
            assertTrue(case, abs(pixel.top - vector.top) <= tolerance)
            assertTrue(case, abs(pixel.bottom - vector.bottom) <= tolerance)
        }
    }

    @Test
    fun aLabel_isRasterizedOnce_andScaledOnce() {
        assertSame(
            ScaledPixelText.raster(label("STO"), standard, EM),
            ScaledPixelText.raster(label("STO"), standard, EM),
        )
        assertSame(
            ScaledPixelText.scaled(label("STO"), standard, EM),
            ScaledPixelText.scaled(label("STO"), standard, EM),
        )
    }

    @Test
    fun drawLabel_drawsTheStandardFaceAsAScaledBitmap_whenTheFontSetSmoothsLabels() {
        val spec = label("SIN")
        val tiny = Typeface.MONOSPACE
        val vector = KeypadFontSet(standard = standard, numeric = null, tiny = tiny)
        val smooth = vector.copy(smoothLabels = true)

        assertEquals(listOf("bitmap"), recordedDraws { KeyRenderPainter.drawLabel(it, spec, Paint(), smooth) })
        assertEquals(listOf("text"), recordedDraws { KeyRenderPainter.drawLabel(it, spec, Paint(), vector) })
        assertEquals(
            listOf("text"),
            recordedDraws { KeyRenderPainter.drawLabel(it, spec, Paint(), smooth.copy(standard = null)) },
        )
        assertEquals(
            listOf("text"),
            recordedDraws { KeyRenderPainter.drawLabel(it, spec, Paint(), smooth, scaledPixels = false) },
        )
    }

    @Test
    fun aLabelAtNoPositiveFiniteSizeOrScale_drawsNothing() {
        val vector = KeypadFontSet(standard = standard, numeric = null, tiny = null)
        val smooth = vector.copy(smoothLabels = true)
        val unscalable = listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)
        val labels = unscalable.map { label("SIN", textScaleX = it) } +
            unscalable.map { label("SIN").copy(textSize = it) }
        labels.forEach { spec ->
            assertEquals(
                "size ${spec.textSize}, horizontal scale ${spec.textScaleX}",
                emptyList<String>(),
                recordedDraws { KeyRenderPainter.drawLabel(it, spec, Paint(), smooth) },
            )
        }
        assertTrue(inkedPixels { KeyRenderPainter.drawLabel(it, label("SIN"), Paint(), vector) } > 0)
        assertEquals(0, inkedPixels { KeyRenderPainter.drawLabel(it, label("SIN", textScaleX = 0f), Paint(), vector) })
    }

    private fun inkedPixels(draw: (Canvas) -> Unit): Int {
        val bitmap = createBitmap(CANVAS_WIDTH, CANVAS_HEIGHT, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap))
        val pixels = IntArray(CANVAS_WIDTH * CANVAS_HEIGHT)
        bitmap.getPixels(pixels, 0, CANVAS_WIDTH, 0, 0, CANVAS_WIDTH, CANVAS_HEIGHT)
        return pixels.count { it ushr ALPHA_SHIFT != 0 }
    }

    private fun label(
        text: String,
        align: TextAlign = TextAlign.CENTER,
        verticalAnchor: Int = C47TextRenderer.TEXT_ANCHOR_CENTER,
        textScaleX: Float = 1f,
    ) = LabelSpec(
        id = "test",
        text = text,
        visible = true,
        anchor = PointSpec(CANVAS_WIDTH / 2f, CANVAS_HEIGHT / 2f),
        bounds = null,
        textSize = TEXT_SIZE,
        color = INK,
        align = align,
        verticalAnchor = verticalAnchor,
        textScaleX = textScaleX,
    )

    private fun oversampledReference(text: String, raster: ScaledPixelText.Raster): Bitmap {
        val reference = createBitmap(
            (raster.bitmap.width + 2 * MARGIN) * OVERSAMPLE,
            (raster.bitmap.height + 2 * MARGIN) * OVERSAMPLE,
            Bitmap.Config.ARGB_8888,
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = standard
            textSize = EM * OVERSAMPLE
            hinting = Paint.HINTING_OFF
        }
        Canvas(reference).drawText(
            text,
            ((raster.originX + MARGIN) * OVERSAMPLE).toFloat(),
            ((raster.baselineY + MARGIN) * OVERSAMPLE).toFloat(),
            paint,
        )
        return reference
    }

    private fun inkBounds(draw: (Canvas) -> Unit): RectF {
        val bitmap = createBitmap(CANVAS_WIDTH, CANVAS_HEIGHT, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap))
        val bounds = Rect(CANVAS_WIDTH, CANVAS_HEIGHT, -1, -1)
        for (y in 0 until CANVAS_HEIGHT) {
            for (x in 0 until CANVAS_WIDTH) {
                if (isInk(bitmap, x, y)) {
                    bounds.union(x, y)
                }
            }
        }
        assertTrue("nothing drawn", bounds.right >= 0)
        return RectF(bounds)
    }

    private fun isInk(bitmap: Bitmap, x: Int, y: Int): Boolean = bitmap.getPixel(x, y) ushr ALPHA_SHIFT >= HALF

    private fun recordedDraws(draw: (Canvas) -> Unit): List<String> {
        val calls = mutableListOf<String>()
        val canvas = object : Canvas(createBitmap(CANVAS_WIDTH, CANVAS_HEIGHT, Bitmap.Config.ARGB_8888)) {
            override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
                assertNotNull(paint)
                calls += "bitmap"
            }

            override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
                calls += "text"
            }
        }
        draw(canvas)
        return calls
    }

    private companion object {
        const val EM = KeypadFonts.STANDARD_NATIVE_EM_PX
        const val WEIGHT_TOLERANCE = 0.03
        val LABEL_SCALES = listOf(1.9f, 2.4f, 3.4f)
        const val TEXT_SIZE = 48f
        const val NARROWED = 0.8f
        const val OVERSAMPLE = 8
        const val MARGIN = 10
        const val SHOWN = 5
        const val ALPHA_SHIFT = 24
        const val FULL = 255
        const val HALF = 128
        const val CANVAS_WIDTH = 400
        const val CANVAS_HEIGHT = 200
        const val INK = 0xFF000000.toInt()

        // Every printable ASCII character, and the key labels whose thin
        // strokes a smoothing must keep: the imaginary units' tails, the
        // roots, the arrows, and the superscripts.
        val CORPUS = listOf(
            (0x21..0x7E).map { it.toChar() }.joinToString(""),
            "ⅈⅉⅇ ⊚ √∜ π∡ ⎌ ⇄⇌ ←↑→↓ ± × ÷ Δ α ω ↵",
            "SIN 10ˣ ⅇˣ 1/x x! R↑ ASIN LASTx ∜Ȳ",
        )
    }
}
