package io.github.ppigazzini.r47zen

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.model.KeySpeech
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.KeypadSnapshot
import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.MainKeyLabelSlot
import io.github.ppigazzini.r47zen.core.model.applyMainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.labelRole
import io.github.ppigazzini.r47zen.core.geometry.label
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import io.github.ppigazzini.r47zen.ui.ReplicaKeypadLayout
import io.github.ppigazzini.r47zen.ui.ReplicaOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// A screen reader names every key in words: no label of any exported keypad
// scene leaves a character a speech engine would read by its code point, every key a
// scene enables with labels has a name, every key is a button, and Zen keeps the names.
//
// Words means printable ASCII: the R47 glyphs are named by function (`x\u2162` is "x squared"), and
// so is every softkey label in `upstream-labels.txt`, a glyph with no word of its own by its
// `fonts.h` define (`\u0378` is "x BAR"). A rendered f or g label is named a menu ("f DISP menu")
// exactly when its scene role says it opens one.
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "xxhdpi")
class KeySpeechTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun everyExportedLabel_isSpokenInWordsAlone() {
        val unspoken = KeypadFixtureResources.loadAll()
            .flatMap { fixture -> fixture.labels.filter(String::isNotBlank).map { fixture.name to it } }
            .filter { (_, label) -> !KeySpeech.spoken(label).isPrintableAscii() }

        assertTrue("labels with a character no word names: $unspoken", unspoken.isEmpty())
    }

    @Test
    fun everySoftkeyLabelUpstreamDraws_isSpokenInWordsAlone() {
        val labels = SoftkeyLabelCorpus.labels
        val unspoken = labels.filter { label ->
            val words = KeySpeech.softkey(label)
            !words.isPrintableAscii() || words == "blank"
        }

        assertTrue("${labels.size} labels", labels.size > 2000)
        assertTrue("softkey labels with a character no word names: $unspoken", unspoken.isEmpty())
    }

    @Test
    fun aGlyphWithNoWordOfItsOwn_isSpokenAsItsUpstreamDefine() {
        val expected = mapOf(
            "\u0378" to "x BAR", // STD_x_BAR: the font draws x with a bar at U+0378
            "Binom\u24AB" to "Binom subscript p", // STD_SUB_p
            "\u2399#" to "PRINTER #", // STD_PRINTER
            "FV\u2004\u2080" to "FV subscript 0", // a three-per-em space is a space
            "STO\u24DC N" to "STO subscript M N", // STD_SUB_M
        )
        for ((label, words) in expected) {
            assertEquals(label, words, KeySpeech.spoken(label))
        }
    }

    @Test
    fun theR47GlyphsSpeakTheirFunction() {
        val expected = mapOf(
            "xⅢ" to "x squared",
            "√Ϳ" to "square root of x",
            "∜Ȳ" to "x-th root of y",
            "10ˣ" to "10 to the x",
            "x⇄y" to "x swap y",
            "→R" to "to R",
            "R↑" to "R up",
            "⇌⭡" to "back step",
            "·_·" to "space",
            "←" to "backspace",
            "STO" to "STO",
        )
        for ((label, words) in expected) {
            assertEquals(label, words, KeySpeech.spoken(label))
        }
    }

    @Test
    fun everyRenderedKey_isNamedInWords_andIsAButton() {
        for (fixture in KeypadFixtureResources.loadAll()) {
            val snapshot = fixture.snapshot()
            for (key in keysOf(snapshot)) {
                val state = snapshot.keyStateFor(key.keyCode)
                val description = key.contentDescription?.toString().orEmpty()
                val labeled = listOf(state.primaryLabel, state.fLabel, state.gLabel).any(String::isNotBlank)
                val where = "${fixture.name} key ${key.keyCode}: '$description'"

                assertTrue(where, description.isPrintableAscii())
                assertTrue(where, !(state.isEnabled && labeled) || description.isNotBlank())
                assertEquals(where, android.widget.Button::class.java.name, key.accessibilityClassName)
            }
        }
    }

    @Test
    fun zenHidesTheLabels_butKeepsEveryKeysName() {
        for (fixture in KeypadFixtureResources.loadAll()) {
            val shown = fixture.snapshot()
            val zen = shown.applyMainKeyDynamicMode(MainKeyDynamicMode.VIRTUOSO)
            for (code in 1..MAIN_KEY_COUNT) {
                val before = shown.keyStateFor(code)
                if (listOf(before.primaryLabel, before.fLabel, before.gLabel).all(String::isBlank)) continue
                val after = zen.keyStateFor(code)

                assertEquals("", after.primaryLabel)
                assertEquals(
                    "${fixture.name} key $code",
                    KeySpeech.mainKey(before),
                    after.spokenLabel,
                )
            }
        }
    }

    @Test
    fun aLabelThatOpensAMenuIsNamedAMenu_whateverItsMarker() {
        // The marker says it on screen; the name says it to a screen reader, from
        // the scene's roles, so every marker style speaks alike.
        for (fixture in KeypadFixtureResources.loadAll()) {
            val snapshot = fixture.snapshot()
            for (key in keysOf(snapshot)) {
                val spec = key.currentMainKeyRenderSpecForTest() ?: continue
                val state = snapshot.keyStateFor(key.keyCode)
                val description = key.contentDescription?.toString().orEmpty()
                for (shifted in shiftedLabels) {
                    val label = spec.label(shifted.renderSlot)?.text ?: continue
                    assertEquals(
                        "${fixture.name} key ${key.keyCode}: '$description'",
                        state.labelRole(shifted.sceneSlot) == shifted.menuRole,
                        description.contains("${shifted.name} ${KeySpeech.spoken(label)} menu"),
                    )
                }
            }
        }
    }

    // A shifted label: its spoken name, its render slot, its scene slot, and the
    // role that marks it as opening a menu.
    private class ShiftedLabel(
        val name: String,
        val renderSlot: MainKeyLabelSlot,
        val sceneSlot: Int,
        val menuRole: Int,
    )

    private val shiftedLabels = listOf(
        ShiftedLabel("f", MainKeyLabelSlot.F, KeypadSceneContract.LABEL_F, KeypadSceneContract.TEXT_ROLE_F_UNDERLINE),
        ShiftedLabel("g", MainKeyLabelSlot.G, KeypadSceneContract.LABEL_G, KeypadSceneContract.TEXT_ROLE_G_UNDERLINE),
    )

    private fun keysOf(snapshot: KeypadSnapshot): List<CalculatorKeyView> {
        val overlay = ReplicaOverlay(context)
        ReplicaKeypadLayout.rebuild(
            context = context,
            overlay = overlay,
            performHapticClick = {},
            dispatchKey = {},
            initialSnapshotProvider = { snapshot },
        )
        overlay.layOut(WIDTH, HEIGHT)
        return (0 until overlay.childCount).mapNotNull { overlay.getChildAt(it) as? CalculatorKeyView }
    }

    private fun String.isPrintableAscii() = all { it.code in 0x20..0x7E }

    private companion object {
        const val MAIN_KEY_COUNT = 37
        const val WIDTH = 1080
        const val HEIGHT = 2160
    }
}
