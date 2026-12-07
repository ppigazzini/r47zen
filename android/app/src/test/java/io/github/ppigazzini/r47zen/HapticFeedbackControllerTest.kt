package io.github.ppigazzini.r47zen

import android.content.Context
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.model.AppPreferences
import io.github.ppigazzini.r47zen.shell.HapticFeedbackController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowVibrator

/**
 * Locks the keypad haptic settings: the `haptic_enabled` gate, the `haptic_use_android_default`
 * toggle, the `haptic_keypress_duration_ms` `0..100` clamp, and the split between them, the
 * view-based `HapticFeedbackConstants.VIRTUAL_KEY` press by default, nothing when the default
 * path's view declines, the app's short one-shot pulse for a custom keypress duration, and none
 * when custom mode is set to `0 ms`.
 */
@RunWith(RobolectricTestRunner::class)
class HapticFeedbackControllerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun clearStateBeforeTest() {
        context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        ShadowVibrator.reset()
    }

    @After
    fun clearStateAfterTest() {
        context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        ShadowVibrator.reset()
    }

    @Test
    fun performClick_enabledDispatchesVirtualKeyHapticFeedbackOnTargetView() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val view = AcceptingHapticView(context)
        val controller = HapticFeedbackController(context)
        controller.syncFromPreferences(preferences)

        assertTrue(controller.performClick(view))

        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, view.lastFeedbackConstant)
        assertEquals(HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING, view.lastFeedbackFlags)
    }

    @Test
    fun performClick_disabledSuppressesViewBasedHapticFeedback() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putBoolean("haptic_enabled", false)
            .commit()
        val view = AcceptingHapticView(context)
        val controller = HapticFeedbackController(context)
        controller.syncFromPreferences(preferences)

        assertFalse(controller.performClick(view))

        assertNull(view.lastFeedbackConstant)
    }

    // On API 32 and below a view declines when the user turned touch feedback off.
    @Test
    fun performClick_defaultPathGivesNothingWhenTheViewDeclines() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val vibratorManager = context.getSystemService(VibratorManager::class.java)
        val shadowVibrator = shadowOf(vibratorManager.defaultVibrator)
        shadowVibrator.setHasVibrator(true)
        val view = RejectingHapticView(context)
        val controller = HapticFeedbackController(context)
        controller.syncFromPreferences(preferences)

        assertFalse(controller.performClick(view))

        assertFalse(shadowVibrator.isVibrating)
    }

    @Test
    fun performClick_customDurationOverridesViewFeedbackAndUsesAppOwnedPulse() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putBoolean(HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT, false)
            .putInt(HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS, 6)
            .commit()
        val vibratorManager = context.getSystemService(VibratorManager::class.java)
        val shadowVibrator = shadowOf(vibratorManager.defaultVibrator)
        shadowVibrator.setHasVibrator(true)
        val view = AcceptingHapticView(context)
        val controller = HapticFeedbackController(context)
        controller.syncFromPreferences(preferences)

        assertTrue(controller.performClick(view))

        assertNull(view.lastFeedbackConstant)
        assertTrue(shadowVibrator.isVibrating)
    }

    @Test
    fun performClick_customModeWithZeroDurationSuppressesFeedback() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putBoolean(HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT, false)
            .putInt(HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS, 0)
            .commit()
        val vibratorManager = context.getSystemService(VibratorManager::class.java)
        val shadowVibrator = shadowOf(vibratorManager.defaultVibrator)
        shadowVibrator.setHasVibrator(true)
        val view = AcceptingHapticView(context)
        val controller = HapticFeedbackController(context)

        controller.syncFromPreferences(preferences)

        assertFalse(controller.performClick(view))
        assertNull(view.lastFeedbackConstant)
        assertFalse(shadowVibrator.isVibrating)
    }

    @Test
    fun performClick_customDurationStillUsesAppOwnedPulseWhenViewFeedbackReturnsFalse() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putBoolean(HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT, false)
            .putInt(HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS, 6)
            .commit()
        val vibratorManager = context.getSystemService(VibratorManager::class.java)
        val shadowVibrator = shadowOf(vibratorManager.defaultVibrator)
        shadowVibrator.setHasVibrator(true)
        val view = RejectingHapticView(context)
        val controller = HapticFeedbackController(context)
        controller.syncFromPreferences(preferences)

        assertTrue(controller.performClick(view))

        assertTrue(shadowVibrator.isVibrating)
    }

    @Test
    fun syncFromPreferences_clampsStoredCustomDurationIntoSupportedRange() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putInt(HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS, 101)
            .commit()
        val controller = HapticFeedbackController(context)

        controller.syncFromPreferences(preferences)

        assertEquals(
            HapticFeedbackController.MAX_HAPTIC_KEYPRESS_DURATION_MS,
            preferences.getInt(HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS, -1),
        )
    }

    @Test
    fun syncFromPreferences_migratesLegacyCustomDurationIntoExplicitCustomMode() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putInt(HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS, 6)
            .commit()
        val vibratorManager = context.getSystemService(VibratorManager::class.java)
        val shadowVibrator = shadowOf(vibratorManager.defaultVibrator)
        shadowVibrator.setHasVibrator(true)
        val view = AcceptingHapticView(context)
        val controller = HapticFeedbackController(context)

        controller.syncFromPreferences(preferences)

        assertFalse(
            preferences.getBoolean(
                HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT,
                true,
            )
        )
        assertTrue(controller.performClick(view))
        assertNull(view.lastFeedbackConstant)
        assertTrue(shadowVibrator.isVibrating)
    }

    @Test
    fun onPreferenceChanged_returnsFalseForUnknownKey() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controller = HapticFeedbackController(context)

        assertFalse(controller.onPreferenceChanged(preferences, "beeper_enabled"))
    }

    @Test
    fun onPreferenceChanged_hapticEnabledUpdatesViewBasedDispatchGate() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val view = AcceptingHapticView(context)
        val controller = HapticFeedbackController(context)

        controller.syncFromPreferences(preferences)
        preferences.edit().putBoolean("haptic_enabled", false).commit()

        assertTrue(controller.onPreferenceChanged(preferences, "haptic_enabled"))
        assertFalse(controller.performClick(view))

        assertNull(view.lastFeedbackConstant)
    }

    @Test
    fun onPreferenceChanged_customDurationUpdatesControllerState() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val vibratorManager = context.getSystemService(VibratorManager::class.java)
        val shadowVibrator = shadowOf(vibratorManager.defaultVibrator)
        shadowVibrator.setHasVibrator(true)
        val view = AcceptingHapticView(context)
        val controller = HapticFeedbackController(context)

        controller.syncFromPreferences(preferences)
        preferences.edit()
            .putBoolean(HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT, false)
            .putInt(HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS, 4)
            .commit()

        assertTrue(
            controller.onPreferenceChanged(
                preferences,
                HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS,
            )
        )
        assertTrue(controller.performClick(view))

        assertNull(view.lastFeedbackConstant)
        assertTrue(shadowVibrator.isVibrating)
    }

    @Test
    fun onPreferenceChanged_androidDefaultToggleRestoresViewBasedDispatch() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putBoolean(HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT, false)
            .putInt(HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS, 4)
            .commit()
        val view = AcceptingHapticView(context)
        val controller = HapticFeedbackController(context)

        controller.syncFromPreferences(preferences)
        preferences.edit()
            .putBoolean(HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT, true)
            .commit()

        assertTrue(
            controller.onPreferenceChanged(
                preferences,
                HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT,
            )
        )
        assertTrue(controller.performClick(view))
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, view.lastFeedbackConstant)
    }

    private class AcceptingHapticView(context: Context) : View(context) {
        var lastFeedbackConstant: Int? = null
            private set
        var lastFeedbackFlags: Int? = null
            private set

        override fun performHapticFeedback(feedbackConstant: Int, flags: Int): Boolean {
            lastFeedbackConstant = feedbackConstant
            lastFeedbackFlags = flags
            return true
        }
    }

    private class RejectingHapticView(context: Context) : View(context) {
        override fun performHapticFeedback(feedbackConstant: Int, flags: Int): Boolean = false
    }
}
