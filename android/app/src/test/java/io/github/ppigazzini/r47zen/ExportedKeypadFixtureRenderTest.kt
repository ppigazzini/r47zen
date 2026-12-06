package io.github.ppigazzini.r47zen

import android.app.Activity
import android.graphics.Color
import android.os.Looper
import android.view.View
import io.github.ppigazzini.r47zen.core.model.KeySpeech
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.KeypadTopology
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import io.github.ppigazzini.r47zen.ui.ReplicaKeypadLayout
import io.github.ppigazzini.r47zen.ui.ReplicaOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ExportedKeypadFixtureRenderTest {
    @Test
    fun replicaKeypadLayoutAppliesExportedFixturesToMainAndSoftkeys() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val overlay = ReplicaOverlay(activity)
        activity.setContentView(overlay)

        val mainKeyView = createMainKeyView(activity, 12)
        val softkeyView = createMainKeyView(activity, 38)
        overlay.addReplicaView(mainKeyView, 0f, 0f, 272f, 260f)
        overlay.addReplicaView(softkeyView, 300f, 0f, 272f, 140f)
        overlay.measure(exactly(1200), exactly(800))
        overlay.layout(0, 0, 1200, 800)

        KeypadFixtureResources.loadAll().forEach { fixture ->
            val snapshot = fixture.snapshot()
            val mainState = snapshot.keyStateFor(12)
            val softkeyState = snapshot.keyStateFor(38)

            ReplicaKeypadLayout.updateDynamicKeys(overlay, snapshot)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(mainState.primaryLabel, mainKeyView.primaryLabel.text.toString())
            assertEquals(mainState.fLabel, mainKeyView.fLabel.text.toString())
            assertEquals(mainState.gLabel, mainKeyView.gLabel.text.toString())
            assertEquals(mainState.letterLabel, mainKeyView.letterLabel.text.toString())
            assertEquals(expectedSoftkeyContentDescription(softkeyState), softkeyView.contentDescription.toString())
        }
    }

    @Test
    fun exportedFixturesDriveStaticSingleAndAlphaLayoutRules() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        val staticSnapshot = KeypadFixtureResources.load("static-single-scene").snapshot()
        val staticKeyCode = (1..37).first {
            staticSnapshot.keyStateFor(it).layoutClass == KeypadSceneContract.LAYOUT_CLASS_STATIC_SINGLE
        }
        val staticView = createMainKeyView(activity, staticKeyCode)
        staticView.updateLabels(staticSnapshot)
        assertEquals(View.GONE, staticView.gLabel.visibility)
        assertTrue(staticView.fLabel.text.isNotBlank())

        val alphaSnapshot = KeypadFixtureResources.load("alpha-prog-transition").snapshot()
        val alphaKeyCode = (1..37).first {
            alphaSnapshot.keyStateFor(it).layoutClass == KeypadSceneContract.LAYOUT_CLASS_ALPHA
        }
        val alphaView = createMainKeyView(activity, alphaKeyCode)
        alphaView.updateLabels(alphaSnapshot)
        assertEquals(View.INVISIBLE, alphaView.letterLabel.visibility)
    }

    @Test
    fun staticSingleShiftPairUsesTheSameCUSTBadgeGray() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val snapshot = KeypadFixtureResources.load("static-single-scene").snapshot()

        val homeView = createMainKeyView(activity, 11)
        val myMenuView = createMainKeyView(activity, 12)
        homeView.updateLabels(snapshot)
        myMenuView.updateLabels(snapshot)

        assertEquals("HOME", homeView.fLabel.text.toString())
        assertEquals(Color.parseColor("#A5A5A5"), homeView.fLabel.currentTextColor)
        assertEquals(View.GONE, homeView.gLabel.visibility)

        assertEquals("MyM", myMenuView.fLabel.text.toString())
        assertEquals(Color.parseColor("#A5A5A5"), myMenuView.fLabel.currentTextColor)
        assertEquals(View.GONE, myMenuView.gLabel.visibility)
    }

    private fun createMainKeyView(activity: Activity, code: Int): CalculatorKeyView {
        return CalculatorKeyView(activity).apply {
            setKey(
                KeypadTopology.slotFor(code),
                KeypadFontSet(standard = null, numeric = null, tiny = null),
            )
        }
    }

    private fun expectedSoftkeyContentDescription(keyState: KeypadKeySnapshot): String {
        // The label as a screen reader says it; KeySpeechTest holds the words.
        return KeySpeech.softkey(keyState.primaryLabel)
    }

    private fun exactly(size: Int): Int {
        return View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    }
}
