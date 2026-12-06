package io.github.ppigazzini.r47zen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.render.C47TextRenderer
import io.github.ppigazzini.r47zen.render.KeypadFonts
import io.github.ppigazzini.r47zen.render.LabelSpec
import io.github.ppigazzini.r47zen.render.PointSpec
import io.github.ppigazzini.r47zen.render.ScaledPixelText
import io.github.ppigazzini.r47zen.render.TextAlign
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

// Every glyph the standard font maps, enumerated from the font's own cmap, so a
// glyph upstream adds is held the day it lands, with no list here to update. At
// each label scale a scaled glyph must keep every design pixel at half coverage
// or more, put no ink more than one font pixel from its pixels, keep a
// one-pixel gap between two of them under half ink, and keep its weight within
// WEIGHT_TOLERANCE.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScaledPixelFontTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val standard: Typeface = Typeface.createFromAsset(context.assets, FONT)

    @Test
    fun everyMappedGlyph_keepsItsPixelsItsGapsAndItsWeight() {
        val codePoints = context.assets.open(FONT).use { FontCmap.codePoints(it.readBytes()) }
            .filter { it > LAST_CONTROL }
        assertTrue("the cmap maps only ${codePoints.size} code points", codePoints.size >= MIN_MAPPED)
        val failures = mutableListOf<String>()
        for (scale in SCALES) {
            val weight = Weight()
            codePoints.forEach { failures += check(it, scale, weight) }
            failures += weight.verdict(scale)
        }
        val counts = failures.groupingBy { "${it.substringBefore(": ").substringAfter(" at ")}: ${kindOf(it)}" }
            .eachCount()
        val report = counts.entries.joinToString("\n") { "${it.value} x ${it.key}" }
        val examples = failures.take(REPORTED).joinToString("\n")
        assertTrue("${failures.size} failures:\n$report\n$examples", failures.isEmpty())
    }

    private fun kindOf(failure: String): String = KINDS.firstOrNull { it in failure } ?: "weight"

    private fun check(codePoint: Int, scale: Float, weight: Weight): List<String> {
        val text = String(Character.toChars(codePoint))
        val spec = label(text, scale)
        val glyph = Grid.of(ScaledPixelText.raster(spec, standard, EM).bitmap, opaqueOnly = true)
        if (glyph.inkCount == 0) {
            return emptyList()
        }
        val drawn = Grid.of(ScaledPixelText.scaled(spec, standard, EM), opaqueOnly = false)
        val name = "U+%04X at %.1fx".format(Locale.ROOT, codePoint, scale)
        weight.add(glyph.inkCount * scale * scale, drawn.alphaSum / FULL.toDouble())
        return lostPixels(glyph, drawn, scale).map { "$name: design pixel $it fades" } +
            strayInk(glyph, drawn, scale).map { "$name: ink at device $it, far from the glyph" } +
            closedGaps(glyph, drawn, scale).map { "$name: the gap at $it closes" }
    }

    // A design pixel whose footprint, the device pixels whose centers fall in it,
    // peaks under half coverage.
    private fun lostPixels(glyph: Grid, drawn: Grid, scale: Float): List<Pair<Int, Int>> =
        glyph.points().filter { (x, y) -> glyph.isInk(x, y) }.filter { (x, y) ->
            footprint(x, scale, drawn.width).maxOf { dx ->
                footprint(y, scale, drawn.height).maxOfOrNull { dy -> drawn.alpha(dx, dy) } ?: 0
            } < HALF
        }

    // A device pixel with any ink that overlaps no design pixel within one font
    // pixel of the glyph's ink.
    private fun strayInk(glyph: Grid, drawn: Grid, scale: Float): List<Pair<Int, Int>> =
        drawn.points().filter { (x, y) -> drawn.alpha(x, y) > 0 }.filterNot { (x, y) ->
            overlapped(x, scale).any { sx -> overlapped(y, scale).any { sy -> glyph.nearInk(sx, sy) } }
        }

    // A paper pixel between two ink pixels, in its row or its column, whose
    // footprint has no device pixel under half ink.
    private fun closedGaps(glyph: Grid, drawn: Grid, scale: Float): List<Pair<Int, Int>> =
        glyph.points().filter { (x, y) -> glyph.isGap(x, y) }.filter { (x, y) ->
            footprint(x, scale, drawn.width).minOf { dx ->
                footprint(y, scale, drawn.height).minOfOrNull { dy -> drawn.alpha(dx, dy) } ?: 0
            } >= HALF
        }

    private fun label(text: String, scale: Float) = LabelSpec(
        id = "font",
        text = text,
        visible = true,
        anchor = PointSpec(0f, 0f),
        bounds = null,
        typeface = standard,
        textSize = EM * scale,
        color = INK,
        align = TextAlign.CENTER,
        verticalAnchor = C47TextRenderer.TEXT_ANCHOR_CENTER,
        textScaleX = 1f,
    )

    // The device pixels, along one axis, whose centers fall inside design pixel
    // `index`; the scaled bitmap's pixel 0 starts at the raster's pixel 0.
    private fun footprint(index: Int, scale: Float, size: Int): IntRange {
        val first = ceil(index * scale - CENTER).toInt().coerceAtLeast(0)
        val last = (ceil((index + 1) * scale - CENTER).toInt() - 1).coerceAtMost(size - 1)
        return first..last
    }

    // The design pixels, along one axis, that device pixel `index` overlaps.
    private fun overlapped(index: Int, scale: Float): IntRange =
        floor(index / scale).toInt()..(ceil((index + 1) / scale).toInt() - 1)

    private class Grid(val width: Int, val height: Int, private val alphas: IntArray) {
        val inkCount = alphas.count { it == FULL }
        val alphaSum = alphas.sumOf { it.toLong() }

        fun alpha(x: Int, y: Int): Int = alphas[y * width + x]

        fun isInk(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height && alpha(x, y) == FULL

        fun nearInk(x: Int, y: Int): Boolean = (-1..1).any { dy -> (-1..1).any { dx -> isInk(x + dx, y + dy) } }

        fun isGap(x: Int, y: Int): Boolean =
            !isInk(x, y) && ((isInk(x - 1, y) && isInk(x + 1, y)) || (isInk(x, y - 1) && isInk(x, y + 1)))

        fun points(): List<Pair<Int, Int>> = (0 until height).flatMap { y -> (0 until width).map { x -> x to y } }

        companion object {
            fun of(bitmap: Bitmap, opaqueOnly: Boolean): Grid {
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val alphas = pixels.map { it ushr ALPHA_SHIFT }.map { if (opaqueOnly && it != FULL) 0 else it }
                return Grid(bitmap.width, bitmap.height, alphas.toIntArray())
            }
        }
    }

    // The font's ink at one scale, drawn over designed.
    private class Weight {
        private var designed = 0.0
        private var drawn = 0.0

        fun add(designedInk: Float, drawnInk: Double) {
            designed += designedInk
            drawn += drawnInk
        }

        fun verdict(scale: Float): List<String> {
            val ratio = drawn / designed
            val verdict = "weight %.3f at %.1fx".format(Locale.ROOT, ratio, scale)
            return if (abs(ratio - 1.0) <= WEIGHT_TOLERANCE) emptyList() else listOf(verdict)
        }
    }

    private companion object {
        const val FONT = "fonts/C47__StandardFont.ttf"
        const val EM = KeypadFonts.STANDARD_NATIVE_EM_PX
        val SCALES = listOf(1.9f, 2.4f, 3.4f)
        const val LAST_CONTROL = 0x20
        const val MIN_MAPPED = 500
        const val WEIGHT_TOLERANCE = 0.03
        const val REPORTED = 30
        val KINDS = listOf("fades", "far from the glyph", "closes")
        const val CENTER = 0.5f
        const val ALPHA_SHIFT = 24
        const val FULL = 255
        const val HALF = 128
        const val INK = 0xFF000000.toInt()
    }
}

// The code points a TrueType font maps to a glyph, from the format 4 and format
// 12 subtables of its cmap table.
private object FontCmap {
    private const val TABLE_RECORDS = 12
    private const val TABLE_RECORD_SIZE = 16
    private const val TAG_SIZE = 4
    private const val FORMAT_4 = 4
    private const val FORMAT_12 = 12
    private const val GROUP_SIZE = 12
    private const val NOT_A_CHARACTER = 0xFFFF
    private const val SHORT_MASK = 0xFFFF

    fun codePoints(font: ByteArray): List<Int> {
        val data = ByteBuffer.wrap(font)
        val cmap = tableOffset(data, "cmap")
        val result = sortedSetOf<Int>()
        for (index in 0 until data.u16(cmap + 2)) {
            val offset = cmap + data.getInt(cmap + 4 + 8 * index + 4)
            when (data.u16(offset)) {
                FORMAT_4 -> result += format4(data, offset)
                FORMAT_12 -> result += format12(data, offset)
            }
        }
        return result.toList()
    }

    private fun tableOffset(data: ByteBuffer, tag: String): Int {
        for (index in 0 until data.u16(4)) {
            val record = TABLE_RECORDS + TABLE_RECORD_SIZE * index
            val name = (0 until TAG_SIZE).map { data.get(record + it).toInt().toChar() }.joinToString("")
            if (name == tag) {
                return data.getInt(record + 8)
            }
        }
        error("the font has no $tag table")
    }

    // Parallel arrays of end codes, a pad, start codes, deltas, and range
    // offsets; a range offset points into the glyph ids from its own slot.
    private fun format4(data: ByteBuffer, offset: Int): List<Int> {
        val segments = data.u16(offset + 6) / 2
        val ends = offset + 14
        val starts = ends + 2 * segments + 2
        val deltas = starts + 2 * segments
        val ranges = deltas + 2 * segments
        return (0 until segments).flatMap { segment ->
            val start = data.u16(starts + 2 * segment)
            val delta = data.u16(deltas + 2 * segment)
            val rangeSlot = ranges + 2 * segment
            val range = data.u16(rangeSlot)
            (start..data.u16(ends + 2 * segment)).filter { code ->
                val glyph = if (range == 0) code else data.u16(rangeSlot + range + 2 * (code - start))
                code != NOT_A_CHARACTER && glyph != 0 && (glyph + delta) and SHORT_MASK != 0
            }
        }
    }

    private fun format12(data: ByteBuffer, offset: Int): List<Int> =
        (0 until data.getInt(offset + 12)).flatMap { group ->
            val record = offset + 16 + GROUP_SIZE * group
            val start = data.getInt(record)
            val firstGlyph = data.getInt(record + 8)
            (start..data.getInt(record + 4)).filter { code -> firstGlyph + (code - start) != 0 }
        }

    private fun ByteBuffer.u16(at: Int): Int = getShort(at).toInt() and SHORT_MASK
}
