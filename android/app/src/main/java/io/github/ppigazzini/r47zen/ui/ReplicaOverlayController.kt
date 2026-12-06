package io.github.ppigazzini.r47zen.ui

import android.content.Context
import android.view.View
import androidx.core.view.isEmpty
import io.github.ppigazzini.r47zen.core.model.KeyInput
import io.github.ppigazzini.r47zen.core.model.KeypadSnapshot
import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.core.model.SoftkeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.applyMainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.applySoftkeyDynamicMode

internal class KeypadSnapshotRefreshGate {
    private var lastAppliedSnapshot: KeypadSnapshot? = null

    fun reset() {
        lastAppliedSnapshot = null
    }

    fun shouldApply(snapshot: KeypadSnapshot): Boolean {
        if (lastAppliedSnapshot == snapshot) {
            return false
        }
        lastAppliedSnapshot = snapshot
        return true
    }
}

internal class ReplicaOverlayController(
    private val context: Context,
    private val overlay: ReplicaOverlay,
    private val performHapticClick: (View) -> Unit,
    private val dispatchLiveKey: (KeyInput) -> Unit,
    private val getKeypadSnapshot: (Int) -> KeypadSnapshot?,
    private val isRuntimeReady: () -> Boolean,
    private val refreshGate: KeypadSnapshotRefreshGate = KeypadSnapshotRefreshGate(),
) {
    private var mainKeyDynamicMode = MainKeyDynamicMode.DEFAULT
    private var softkeyDynamicMode = SoftkeyDynamicMode.DEFAULT
    private var menuLabelMarkerStyle = MenuLabelMarkerStyle.DEFAULT
    private var pendingGeometrySceneReplay = false
    private var geometrySceneReplayPosted = false
    private var lastResolvedSnapshot = KeypadSnapshot.EMPTY
    private var smoothLabels = false

    fun bindOverlay() {
        overlay.onGeometryLaidOut = {
            ReplicaKeypadLayout.applyTopLabelPlacementsAfterLayout(overlay)
            schedulePendingGeometrySceneReplay()
        }
        rebuildInteractiveZones()
        markGeometryChange()
    }

    fun handlePictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        overlay.setPiPMode(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) {
            markGeometryChange()
        }
    }

    // Swap the key-label font set in place and replay the scene, so every label
    // takes it without a keypad rebuild. Before the runtime is ready there is no
    // scene to replay: the first one applies the new set, since updateLabels
    // reapplies every label's role.
    fun applySmoothLabels(enabled: Boolean) {
        if (enabled == smoothLabels) {
            return
        }
        smoothLabels = enabled
        ReplicaKeypadLayout.applyFonts(context, overlay, smoothLabels)
        refreshGate.reset()

        if (!isRuntimeReady() || overlay.isEmpty()) {
            return
        }

        refreshDynamicKeys(forceApply = true)
    }

    fun currentMainKeyDynamicModeCode(): Int {
        return mainKeyDynamicMode.nativeCode
    }

    fun applyMenuLabelMarkerStyle(style: MenuLabelMarkerStyle) {
        if (menuLabelMarkerStyle == style) {
            return
        }
        val previous = menuLabelMarkerStyle
        menuLabelMarkerStyle = style
        ReplicaKeypadLayout.applyMenuLabelMarkerStyle(overlay, style, previous)
    }

    fun applyKeypadLabelModes(
        mainKeyDynamicMode: MainKeyDynamicMode,
        softkeyDynamicMode: SoftkeyDynamicMode,
    ) {
        val changed =
            this.mainKeyDynamicMode != mainKeyDynamicMode ||
                this.softkeyDynamicMode != softkeyDynamicMode
        if (!changed) {
            return
        }

        this.mainKeyDynamicMode = mainKeyDynamicMode
        this.softkeyDynamicMode = softkeyDynamicMode
        refreshGate.reset()

        if (!isRuntimeReady() || overlay.isEmpty()) {
            return
        }

        refreshDynamicKeys(forceApply = true)
    }

    fun currentKeypadSnapshot(): KeypadSnapshot {
        val resolvedSnapshot = snapshotForMode(mainKeyDynamicMode)
            .applySoftkeyDynamicMode(softkeyDynamicMode)
        if (resolvedSnapshot.hasScene) {
            lastResolvedSnapshot = resolvedSnapshot
            return resolvedSnapshot
        }
        return if (lastResolvedSnapshot.hasScene) {
            lastResolvedSnapshot
        } else {
            resolvedSnapshot
        }
    }

    fun refreshDynamicKeys(snapshot: KeypadSnapshot? = null) {
        refreshDynamicKeys(snapshot = snapshot, forceApply = false)
    }

    fun refreshDynamicKeys(snapshot: KeypadSnapshot? = null, forceApply: Boolean = false) {
        val resolvedSnapshot = if (snapshot == null) {
            currentKeypadSnapshot()
        } else {
            snapshot
                .applyMainKeyDynamicMode(mainKeyDynamicMode)
                .applySoftkeyDynamicMode(softkeyDynamicMode)
        }
        if (!forceApply && !refreshGate.shouldApply(resolvedSnapshot)) {
            return
        }
        if (forceApply) {
            refreshGate.reset()
        }
        ReplicaKeypadLayout.updateDynamicKeys(overlay, resolvedSnapshot)
    }

    fun onHostResumed() {
        if (!pendingGeometrySceneReplay) {
            return
        }

        overlay.requestLayout()
        overlay.invalidate()
    }

    private fun rebuildInteractiveZones() {
        refreshGate.reset()
        ReplicaKeypadLayout.rebuild(
            context = context,
            overlay = overlay,
            performHapticClick = performHapticClick,
            dispatchKey = ::dispatchKey,
            initialSnapshotProvider = { currentKeypadSnapshot() },
        )
        // A rebuild makes new keys, which start at the default style.
        ReplicaKeypadLayout.applyMenuLabelMarkerStyle(overlay, menuLabelMarkerStyle, MenuLabelMarkerStyle.DEFAULT)
        // A rebuild gives every key vector labels; smooth ones go on after.
        if (smoothLabels) {
            ReplicaKeypadLayout.applyFonts(context, overlay, smoothLabels = true)
        }
    }

    private fun snapshotForMode(mode: MainKeyDynamicMode): KeypadSnapshot {
        return (getKeypadSnapshot(mode.nativeCode) ?: KeypadSnapshot.EMPTY)
            .applyMainKeyDynamicMode(mode)
    }

    private fun markGeometryChange() {
        pendingGeometrySceneReplay = true
        refreshGate.reset()
    }

    private fun schedulePendingGeometrySceneReplay() {
        if (!pendingGeometrySceneReplay || geometrySceneReplayPosted) {
            return
        }

        geometrySceneReplayPosted = true
        overlay.post {
            geometrySceneReplayPosted = false
            if (!pendingGeometrySceneReplay || !isRuntimeReady()) {
                return@post
            }

            val snapshot = currentKeypadSnapshot()
            if (!snapshot.hasScene) {
                return@post
            }

            pendingGeometrySceneReplay = false
            refreshDynamicKeys(snapshot = snapshot, forceApply = true)
        }
    }

    private fun dispatchKey(input: KeyInput) {
        dispatchLiveKey(input)
    }
}
