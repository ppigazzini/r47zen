package io.github.ppigazzini.r47zen

import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.KeypadSnapshot
import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.SoftkeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.SoftkeyMark
import io.github.ppigazzini.r47zen.core.model.hasSceneFlag
import io.github.ppigazzini.r47zen.core.model.labelRole
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import io.github.ppigazzini.r47zen.ui.ReplicaOverlay
import io.github.ppigazzini.r47zen.ui.ReplicaOverlayController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Locks main-key mode routing into the app-facing whole-snapshot export, the single-snapshot
 * USER-mode contract that keeps printed main-key legends, the Virtuoso blank-keycap composition and
 * the main-key names it keeps through a layout pass and a press, and the Kotlin-side softkey
 * `graphic` and `off` scene masks, `off` dropping upstream's tick, hatch, rivets, pair, and
 * strike-ink flags and `graphic` keeping them, including the requirement that those masks keep
 * enabled blank capsules distinct from native empty-slot scenes, plus runtime non-null snapshot
 * refresh normalization so selected softkey mode does not regress back to dynamic full labels; and
 * a keypad rebuild gives the new keys Smooth Labels.
 */
@RunWith(RobolectricTestRunner::class)
class ReplicaOverlayControllerLabelModeTest {
    @Test
    fun dynamicModeStorageFallsBackToDefaults() {
        assertEquals(MainKeyDynamicMode.DEFAULT, MainKeyDynamicMode.fromStorageValue("bogus"))
        assertEquals(MainKeyDynamicMode.DEFAULT, MainKeyDynamicMode.fromStorageValue(null))
        assertEquals(SoftkeyDynamicMode.DEFAULT, SoftkeyDynamicMode.fromStorageValue("bogus"))
        assertEquals(SoftkeyDynamicMode.DEFAULT, SoftkeyDynamicMode.fromStorageValue(null))
    }

    @Test
    fun currentKeypadSnapshotRequestsExpectedNativeModes() {
        MainKeyDynamicMode.entries.forEach { mode ->
            val snapshotModes = mutableListOf<Int>()
            val controller = createController(
                getSnapshot = { requestedMode ->
                    snapshotModes += requestedMode
                    KeypadSnapshot.fromNative(baseMeta(), emptyLabels())
                },
            )

            controller.applyKeypadLabelModes(mode, SoftkeyDynamicMode.ON)
            controller.currentKeypadSnapshot()

            assertEquals(listOf(mode.nativeCode), snapshotModes)
        }
    }

    @Test
    fun userModeKeepsStaticPrimaryAndOverlaysTopLabels() {
        val keyCode = 12
        val offLabels = emptyLabels().apply {
            this[labelIndex(keyCode, KeypadSceneContract.LABEL_PRIMARY)] = "7"
            this[labelIndex(keyCode, KeypadSceneContract.LABEL_F)] = "LASTx"
            this[labelIndex(keyCode, KeypadSceneContract.LABEL_G)] = "STK"
        }
        val offMeta = baseMeta(userModeEnabled = true).apply {
            setLabelRoles(
                keyCode = keyCode,
                primaryRole = KeypadSceneContract.TEXT_ROLE_PRIMARY,
                fRole = KeypadSceneContract.TEXT_ROLE_F,
                gRole = KeypadSceneContract.TEXT_ROLE_G,
            )
        }
        val controller = createController(
            getSnapshot = { mode ->
                when (mode) {
                    MainKeyDynamicMode.USER.nativeCode -> {
                        val composedLabels = offLabels.copyOf().apply {
                            this[labelIndex(keyCode, KeypadSceneContract.LABEL_F)] = "ASSIGN"
                            this[labelIndex(keyCode, KeypadSceneContract.LABEL_G)] = "MYALPHA"
                        }
                        val composedMeta = offMeta.copyOf().apply {
                            setLabelRoles(
                                keyCode = keyCode,
                                primaryRole = KeypadSceneContract.TEXT_ROLE_PRIMARY,
                                fRole = KeypadSceneContract.TEXT_ROLE_F_UNDERLINE,
                                gRole = KeypadSceneContract.TEXT_ROLE_G_UNDERLINE,
                            )
                        }
                        KeypadSnapshot.fromNative(composedMeta, composedLabels)
                    }

                    MainKeyDynamicMode.OFF.nativeCode -> KeypadSnapshot.fromNative(offMeta, offLabels)
                    else -> KeypadSnapshot.fromNative(baseMeta(), emptyLabels())
                }
            },
        )

        controller.applyKeypadLabelModes(MainKeyDynamicMode.USER, SoftkeyDynamicMode.ON)

        val keyState = controller.currentKeypadSnapshot().keyStateFor(keyCode)

        assertEquals("7", keyState.primaryLabel)
        assertEquals("ASSIGN", keyState.fLabel)
        assertEquals("MYALPHA", keyState.gLabel)
        assertEquals(
            KeypadSceneContract.TEXT_ROLE_PRIMARY,
            keyState.labelRole(KeypadSceneContract.LABEL_PRIMARY),
        )
        assertEquals(
            KeypadSceneContract.TEXT_ROLE_F_UNDERLINE,
            keyState.labelRole(KeypadSceneContract.LABEL_F),
        )
        assertEquals(
            KeypadSceneContract.TEXT_ROLE_G_UNDERLINE,
            keyState.labelRole(KeypadSceneContract.LABEL_G),
        )
    }

    @Test
    fun userTopLabelOverlayStaysOffOutsideUserMode() {
        val keyCode = 12
        val offLabels = emptyLabels().apply {
            this[labelIndex(keyCode, KeypadSceneContract.LABEL_PRIMARY)] = "7"
            this[labelIndex(keyCode, KeypadSceneContract.LABEL_F)] = "LASTx"
            this[labelIndex(keyCode, KeypadSceneContract.LABEL_G)] = "STK"
        }
        val offMeta = baseMeta(userModeEnabled = false)
        val controller = createController(
            getSnapshot = { mode ->
                when (mode) {
                    MainKeyDynamicMode.USER.nativeCode -> KeypadSnapshot.fromNative(offMeta, offLabels)
                    MainKeyDynamicMode.OFF.nativeCode -> KeypadSnapshot.fromNative(offMeta, offLabels)
                    else -> KeypadSnapshot.fromNative(baseMeta(), emptyLabels())
                }
            },
        )

        controller.applyKeypadLabelModes(MainKeyDynamicMode.USER, SoftkeyDynamicMode.ON)

        val keyState = controller.currentKeypadSnapshot().keyStateFor(keyCode)

        assertEquals("7", keyState.primaryLabel)
        assertEquals("LASTx", keyState.fLabel)
        assertEquals("STK", keyState.gLabel)
    }

    @Test
    fun graphicSoftkeyModeDropsTextButKeepsGraphicState() {
        val labels = emptyLabels().apply {
            this[labelIndex(38, KeypadSceneContract.LABEL_PRIMARY)] = "FILE"
        }
        val controller = createController(getMeta = { graphicSoftkeyMeta() }, getLabels = { labels })
        controller.applyKeypadLabelModes(MainKeyDynamicMode.ON, SoftkeyDynamicMode.GRAPHIC)

        val keyState = controller.currentKeypadSnapshot().keyStateFor(38)

        assertEquals("", keyState.primaryLabel)
    assertTrue(keyState.isEnabled)
        assertTrue(keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO))
        assertTrue(keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_SHOW_CB))
        assertTrue(keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_STRIKE_OUT))
        assertEquals(upstreamMarkFlags, keyState.sceneFlags and upstreamMarkFlags)
        assertEquals(SoftkeyMark.CHECK_TRUE, keyState.mark)
    }

    @Test
    fun offSoftkeyModeRemovesDynamicGraphicFlags() {
        val labels = emptyLabels().apply {
            this[labelIndex(38, KeypadSceneContract.LABEL_PRIMARY)] = "FILE"
        }
        val controller = createController(getMeta = { graphicSoftkeyMeta() }, getLabels = { labels })
        controller.applyKeypadLabelModes(MainKeyDynamicMode.ON, SoftkeyDynamicMode.OFF)

        val keyState = controller.currentKeypadSnapshot().keyStateFor(38)

        assertEquals("", keyState.primaryLabel)
    assertTrue(keyState.isEnabled)
        assertFalse(keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO))
        assertFalse(keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_SHOW_CB))
        assertFalse(keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_STRIKE_OUT))
        assertFalse(keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_STRIKE_THROUGH))
        assertFalse(keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PREVIEW_TARGET))
        assertEquals(0, keyState.sceneFlags and upstreamMarkFlags)
        assertEquals(null, keyState.mark)
    }

    @Test
    fun runtimeRefreshSnapshotKeepsSelectedSoftkeyMode() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val overlay = ReplicaOverlay(context)
        val labels = emptyLabels().apply {
            this[labelIndex(38, KeypadSceneContract.LABEL_PRIMARY)] = "FILE"
        }
        val runtimeSnapshot = KeypadSnapshot.fromNative(graphicSoftkeyMeta(), labels)
        val controller = createController(
            overlay = overlay,
            getSnapshot = { runtimeSnapshot },
            runtimeReady = true,
        )

        controller.bindOverlay()
        controller.applyKeypadLabelModes(MainKeyDynamicMode.ON, SoftkeyDynamicMode.OFF)
        controller.refreshDynamicKeys(snapshot = runtimeSnapshot)

        // The labels are hidden, not the key: a screen reader still names it.
        val softkeyView = requireNotNull(findKeyView(overlay, 38))
        assertEquals("FILE", softkeyView.contentDescription.toString())
    }

    @Test
    fun runtimeRefreshSnapshotKeepsSelectedVirtuosoMode() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val overlay = ReplicaOverlay(context)
        val mainKeyCode = 12
        val labels = emptyLabels().apply {
            this[labelIndex(mainKeyCode, KeypadSceneContract.LABEL_PRIMARY)] = "7"
            this[labelIndex(mainKeyCode, KeypadSceneContract.LABEL_F)] = "LASTx"
            this[labelIndex(mainKeyCode, KeypadSceneContract.LABEL_G)] = "STK"
            this[labelIndex(mainKeyCode, KeypadSceneContract.LABEL_LETTER)] = "A"
            this[labelIndex(38, KeypadSceneContract.LABEL_PRIMARY)] = "FILE"
        }
        val runtimeSnapshot = KeypadSnapshot.fromNative(
            graphicSoftkeyMeta().apply {
                this[META_KEY_ENABLED_OFFSET + mainKeyCode - 1] = 1
                this[META_STYLE_ROLE_OFFSET + mainKeyCode - 1] = KeypadSceneContract.STYLE_SHIFT_F
                this[META_LABEL_ROLE_OFFSET + mainKeyCode - 1] =
                    packLabelRole(KeypadSceneContract.LABEL_PRIMARY, KeypadSceneContract.TEXT_ROLE_PRIMARY) or
                        packLabelRole(KeypadSceneContract.LABEL_F, KeypadSceneContract.TEXT_ROLE_F) or
                        packLabelRole(KeypadSceneContract.LABEL_G, KeypadSceneContract.TEXT_ROLE_G) or
                        packLabelRole(KeypadSceneContract.LABEL_LETTER, KeypadSceneContract.TEXT_ROLE_LETTER)
            },
            labels,
        )
        val controller = createController(
            overlay = overlay,
            getSnapshot = { runtimeSnapshot },
            runtimeReady = true,
        )

        controller.bindOverlay()
        controller.applyKeypadLabelModes(MainKeyDynamicMode.VIRTUOSO, SoftkeyDynamicMode.ON)
        controller.refreshDynamicKeys(snapshot = runtimeSnapshot)

        val mainKeyView = requireNotNull(findKeyView(overlay, mainKeyCode))
        val softkeyView = requireNotNull(findKeyView(overlay, 38))

        // Zen hides the drawn labels, not the keys: a screen reader still names them, from
        // the labels before they were hidden.
        assertEquals("7, f LASTx, g STK", mainKeyView.contentDescription.toString())
        assertEquals("FILE", softkeyView.contentDescription.toString())

        // A layout pass and a press rebuild the main key's render spec from the blanked
        // labels; the name must outlive both.
        overlay.layOut(1080, 2160)
        assertEquals("7, f LASTx, g STK", mainKeyView.contentDescription.toString())
        mainKeyView.isPressed = true
        assertEquals("7, f LASTx, g STK", mainKeyView.contentDescription.toString())
    }

    @Test
    fun virtuosoModeKeepsStaticKeycapsAndBlanksRenderedKeyContent() {
        val mainKeyCode = 12
        val labels = emptyLabels().apply {
            this[labelIndex(mainKeyCode, KeypadSceneContract.LABEL_PRIMARY)] = "7"
            this[labelIndex(mainKeyCode, KeypadSceneContract.LABEL_F)] = "LASTx"
            this[labelIndex(mainKeyCode, KeypadSceneContract.LABEL_G)] = "STK"
            this[labelIndex(mainKeyCode, KeypadSceneContract.LABEL_LETTER)] = "A"
            this[labelIndex(38, KeypadSceneContract.LABEL_PRIMARY)] = "FILE"
        }
        val meta = graphicSoftkeyMeta().apply {
            this[META_KEY_ENABLED_OFFSET + mainKeyCode - 1] = 1
            this[META_STYLE_ROLE_OFFSET + mainKeyCode - 1] = KeypadSceneContract.STYLE_SHIFT_F
            this[META_LABEL_ROLE_OFFSET + mainKeyCode - 1] =
                packLabelRole(KeypadSceneContract.LABEL_PRIMARY, KeypadSceneContract.TEXT_ROLE_PRIMARY) or
                    packLabelRole(KeypadSceneContract.LABEL_F, KeypadSceneContract.TEXT_ROLE_F) or
                    packLabelRole(KeypadSceneContract.LABEL_G, KeypadSceneContract.TEXT_ROLE_G) or
                    packLabelRole(KeypadSceneContract.LABEL_LETTER, KeypadSceneContract.TEXT_ROLE_LETTER)
        }
        val controller = createController(
            getMeta = { mode ->
                when (mode) {
                    MainKeyDynamicMode.OFF.nativeCode -> meta
                    else -> baseMeta()
                }
            },
            getLabels = { mode ->
                when (mode) {
                    MainKeyDynamicMode.OFF.nativeCode -> labels
                    else -> emptyLabels()
                }
            },
        )

        controller.applyKeypadLabelModes(MainKeyDynamicMode.VIRTUOSO, SoftkeyDynamicMode.ON)

        val snapshot = controller.currentKeypadSnapshot()
        val mainKeyState = snapshot.keyStateFor(mainKeyCode)
        val softkeyState = snapshot.keyStateFor(38)

        assertTrue(mainKeyState.isEnabled)
        assertEquals(KeypadSceneContract.STYLE_SHIFT_F, mainKeyState.styleRole)
        assertEquals("", mainKeyState.primaryLabel)
        assertEquals("", mainKeyState.fLabel)
        assertEquals("", mainKeyState.gLabel)
        assertEquals("", mainKeyState.letterLabel)
        assertEquals(KeypadSceneContract.TEXT_ROLE_NONE, mainKeyState.labelRole(KeypadSceneContract.LABEL_PRIMARY))
        assertEquals(KeypadSceneContract.TEXT_ROLE_NONE, mainKeyState.labelRole(KeypadSceneContract.LABEL_F))
        assertEquals(KeypadSceneContract.TEXT_ROLE_NONE, mainKeyState.labelRole(KeypadSceneContract.LABEL_G))
        assertEquals(KeypadSceneContract.TEXT_ROLE_NONE, mainKeyState.labelRole(KeypadSceneContract.LABEL_LETTER))

        assertEquals("", softkeyState.primaryLabel)
        assertFalse(softkeyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO))
        assertFalse(softkeyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_SHOW_CB))
        assertFalse(softkeyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_STRIKE_OUT))
        assertFalse(softkeyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_STRIKE_THROUGH))
        assertFalse(softkeyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PREVIEW_TARGET))
        assertEquals(null, softkeyState.mark)
    }

    @Test
    fun aRebuild_keepsSmoothLabels() {
        val overlay = ReplicaOverlay(ApplicationProvider.getApplicationContext())
        val controller = createController(overlay = overlay)

        controller.applySmoothLabels(true)
        controller.bindOverlay()

        assertTrue(requireNotNull(findKeyView(overlay, 12)).currentFontSetForTest().smoothLabels)
    }

    private fun createController(
        overlay: ReplicaOverlay = ReplicaOverlay(ApplicationProvider.getApplicationContext()),
        getMeta: (Int) -> IntArray = { baseMeta() },
        getLabels: (Int) -> Array<String> = { emptyLabels() },
        getSnapshot: ((Int) -> KeypadSnapshot?)? = null,
        runtimeReady: Boolean = false,
    ): ReplicaOverlayController {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return ReplicaOverlayController(
            context = context,
            overlay = overlay,
            performHapticClick = { _ -> },
            dispatchLiveKey = {},
            getKeypadSnapshot = getSnapshot ?: { mode ->
                KeypadSnapshot.fromNative(getMeta(mode), getLabels(mode))
            },
            isRuntimeReady = { runtimeReady },
        )
    }

    private fun findKeyView(overlay: ReplicaOverlay, code: Int): CalculatorKeyView? {
        for (index in 0 until overlay.childCount) {
            val child = overlay.getChildAt(index)
            if (child is CalculatorKeyView && child.keyCode == code) {
                return child
            }
        }
        return null
    }

    private fun baseMeta(userModeEnabled: Boolean = false): IntArray {
        return IntArray(KeypadSnapshot.META_LENGTH).apply {
            this[META_USER_MODE] = if (userModeEnabled) 1 else 0
        }
    }

    private fun graphicSoftkeyMeta(): IntArray {
        return baseMeta().apply {
            this[META_KEY_ENABLED_OFFSET + 37] = 1
            this[META_LAYOUT_CLASS_OFFSET + 37] = KeypadSceneContract.LAYOUT_CLASS_SOFTKEY
            this[META_SCENE_FLAGS_OFFSET + 37] =
                KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO or
                    KeypadSceneContract.SCENE_FLAG_SHOW_CB or
                    KeypadSceneContract.SCENE_FLAG_STRIKE_OUT or
                    KeypadSceneContract.SCENE_FLAG_STRIKE_THROUGH or
                    KeypadSceneContract.SCENE_FLAG_PREVIEW_TARGET or
                    upstreamMarkFlags
            this[META_OVERLAY_STATE_OFFSET + 37] = checkNotNull(SoftkeyMark.CHECK_TRUE.code)
        }
    }

    private fun emptyLabels(): Array<String> {
        return Array(KeypadSnapshot.KEY_COUNT * KeypadSnapshot.LABELS_PER_KEY) { "" }
    }

    private fun labelIndex(code: Int, labelType: Int): Int {
        return (code - 1) * KeypadSnapshot.LABELS_PER_KEY + labelType
    }

    private fun IntArray.setLabelRoles(
        keyCode: Int,
        primaryRole: Int,
        fRole: Int,
        gRole: Int,
    ) {
        this[META_KEY_ENABLED_OFFSET + keyCode - 1] = 1
        this[META_LABEL_ROLE_OFFSET + keyCode - 1] =
            packLabelRole(KeypadSceneContract.LABEL_PRIMARY, primaryRole) or
                packLabelRole(KeypadSceneContract.LABEL_F, fRole) or
                packLabelRole(KeypadSceneContract.LABEL_G, gRole)
    }

    private fun packLabelRole(slot: Int, role: Int): Int {
        return role shl (slot * 4)
    }

    private companion object {
        // Every mark upstream draws on a softkey besides its text and its check box.
        val upstreamMarkFlags = KeypadSceneContract.SCENE_FLAG_TICK or
            KeypadSceneContract.SCENE_FLAG_HATCH or
            KeypadSceneContract.SCENE_FLAG_RIVETS or
            KeypadSceneContract.SCENE_FLAG_PAIR_LEFT or
            KeypadSceneContract.SCENE_FLAG_DOUBLE_DIVIDER or
            KeypadSceneContract.SCENE_FLAG_STRIKE_LIGHT_INK
        private const val META_USER_MODE = 3
        private const val META_KEY_ENABLED_OFFSET = 13
        private const val META_SOFTMENU_DOTTED_ROW = META_KEY_ENABLED_OFFSET + KeypadSnapshot.KEY_COUNT
        private const val META_FN_PREVIEW_ACTIVE = META_SOFTMENU_DOTTED_ROW + 1
        private const val META_FN_PREVIEW_KEY = META_FN_PREVIEW_ACTIVE + 1
        private const val META_FN_PREVIEW_ROW = META_FN_PREVIEW_KEY + 1
        private const val META_FN_PREVIEW_STATE = META_FN_PREVIEW_ROW + 1
        private const val META_FN_PREVIEW_TIMEOUT_ACTIVE = META_FN_PREVIEW_STATE + 1
        private const val META_FN_PREVIEW_RELEASE_EXEC = META_FN_PREVIEW_TIMEOUT_ACTIVE + 1
        private const val META_FN_PREVIEW_NOP_OR_EXECUTED = META_FN_PREVIEW_RELEASE_EXEC + 1
        private const val META_STYLE_ROLE_OFFSET = META_FN_PREVIEW_NOP_OR_EXECUTED + 1
        private const val META_LABEL_ROLE_OFFSET = META_STYLE_ROLE_OFFSET + KeypadSnapshot.KEY_COUNT
        private const val META_LAYOUT_CLASS_OFFSET = META_LABEL_ROLE_OFFSET + KeypadSnapshot.KEY_COUNT
        private const val META_SCENE_FLAGS_OFFSET = META_LAYOUT_CLASS_OFFSET + KeypadSnapshot.KEY_COUNT
        private const val META_OVERLAY_STATE_OFFSET = META_SCENE_FLAGS_OFFSET + KeypadSnapshot.KEY_COUNT
    }
}
