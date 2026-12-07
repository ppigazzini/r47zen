package io.github.ppigazzini.r47zen

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.core.content.edit
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import com.google.android.apps.common.testing.accessibility.framework.checks.SpeakableTextPresentCheck
import com.google.android.apps.common.testing.accessibility.framework.checks.TouchTargetSizeCheck
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import io.github.ppigazzini.r47zen.KeypadTouches.KEY_1
import io.github.ppigazzini.r47zen.KeypadTouches.tap
import io.github.ppigazzini.r47zen.KeypadTouches.waitUntil
import io.github.ppigazzini.r47zen.core.model.AppPreferences
import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.ShellSettings
import io.github.ppigazzini.r47zen.core.model.SoftkeyDynamicMode
import io.github.ppigazzini.r47zen.shell.MainActivity
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Google's Accessibility Test Framework over the whole window, on the device: in
// each of the 15 pairings of the main-key and softkey label modes, written to the
// preferences as the Settings screen writes them, and again after a key press. A
// finding of type ERROR fails, as in Espresso's AccessibilityChecks; a warning or
// an info does not. One finding is excused, with its reason, in excused().
//
// It calls the framework's `AccessibilityValidator` from the root view itself, because Espresso's
// hook runs only on Espresso view actions, which these tests do not use. The excused finding is the
// touch-target size of a key view: the replica draws the R47's keys to scale, and a finger's touch
// goes by the larger zone around each key. A second test seeds a 10 dp button with no label and
// requires both a touch-target and a speakable-text error on it, so the checks are shown to run on
// the device and the excuse to stop at key views.
@RunWith(AndroidJUnit4::class)
class AccessibilityChecksInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val preferences = instrumentation.targetContext
        .getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
    // No type throws: the test collects every state's errors, then fails once.
    private val validator = AccessibilityValidator()
        .setRunChecksFromRootView(true)
        .setThrowExceptionFor(null)
    private var savedModes: Map<String, String?> = emptyMap()

    @Before
    fun saveLabelModes() {
        savedModes = LABEL_MODE_KEYS.associateWith { preferences.getString(it, null) }
    }

    @After
    fun restoreLabelModes() {
        preferences.edit(commit = true) {
            savedModes.forEach { (key, value) -> value?.let { putString(key, it) } ?: remove(key) }
        }
    }

    @Test
    fun everyLabelModePassesAndSoDoesAKeyPress() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertTrue(
                "Native runtime did not become ready",
                waitUntil(TIMEOUT_MS) { ProgramLoadTestBridge.isRuntimeReady() },
            )
            val findings = mutableListOf<String>()
            val pairings = MainKeyDynamicMode.entries.flatMap { main -> SoftkeyDynamicMode.entries.map { main to it } }
            for ((main, softkey) in pairings) {
                preferences.edit(commit = true) {
                    putString(ShellSettings.KEY_MAIN_KEY_DYNAMIC_MODE, main.storageValue)
                    putString(ShellSettings.KEY_SOFTKEY_DYNAMIC_MODE, softkey.storageValue)
                }
                findings += errors(scenario).filterNot(::excused).map { describe("$main, $softkey", it) }
            }
            tap(scenario, KEY_1)
            findings += errors(scenario).filterNot(::excused).map { describe("after 1", it) }
            assertTrue(findings.joinToString(separator = "\n"), findings.isEmpty())
        }
    }

    // The checks run on this device and the excuse holds to key views: a 10 dp
    // button with nothing to say is too small and unnamed, and neither is excused.
    @Test
    fun aSeededBadButtonFails() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var seed: View
            scenario.onActivity { activity ->
                seed = View(activity).apply { setOnClickListener {} }
                val side = (SEED_SIZE_DP * activity.resources.displayMetrics.density).toInt()
                (activity.window.decorView as ViewGroup).addView(seed, side, side)
            }
            val onSeed = errors(scenario).filter { it.view === seed && !excused(it) }
            val checks = onSeed.map { it.sourceCheckClass }.toSet()
            assertTrue(
                "seeded button: ${onSeed.map { it.sourceCheckClass.simpleName }}",
                checks.containsAll(listOf(TouchTargetSizeCheck::class.java, SpeakableTextPresentCheck::class.java)),
            )
        }
    }

    private fun errors(scenario: ActivityScenario<MainActivity>): List<AccessibilityViewCheckResult> {
        instrumentation.waitForIdleSync()
        var results = emptyList<AccessibilityViewCheckResult>()
        scenario.onActivity { activity -> results = validator.checkAndReturnResults(activity.window.decorView) }
        return results.filter { it.type == AccessibilityCheckResultType.ERROR }
    }

    // A key view under 48 dp. The replica draws the R47's keys to scale: a
    // softkey's view is 192 by 144 of the 1820-unit-wide design and an operator
    // key's 192 wide, under 48 dp on a phone. A finger's touch goes by the zone
    // around each key, at least 272 by 260 units, which ReplicaKeypadLayout lays
    // under the views; and on a screen 320 dp wide a softkey is still over the 24
    // by 24 that WCAG 2.2's target-size minimum (SC 2.5.8) asks.
    private fun excused(result: AccessibilityViewCheckResult): Boolean =
        result.sourceCheckClass == TouchTargetSizeCheck::class.java && result.view is CalculatorKeyView

    private fun describe(state: String, result: AccessibilityViewCheckResult): String {
        val view = result.view
        val name = (view as? CalculatorKeyView)?.let { "key ${it.keyCode}" } ?: view?.javaClass?.simpleName
        return "$state: ${result.sourceCheckClass.simpleName} on $name: ${result.message}"
    }

    private companion object {
        val LABEL_MODE_KEYS = listOf(ShellSettings.KEY_MAIN_KEY_DYNAMIC_MODE, ShellSettings.KEY_SOFTKEY_DYNAMIC_MODE)
        const val SEED_SIZE_DP = 10
        const val TIMEOUT_MS = 15_000L
    }
}
