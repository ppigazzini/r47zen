package io.github.ppigazzini.r47zen.shell

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Keeps each screen's content out from under the system bars.
 *
 * From targetSdk 35 the platform lays every window out edge to edge, and from
 * API 36 an app cannot opt out, so a root that ignores window insets draws its
 * top under the status bar and its bottom under the navigation bar, where a
 * three-button bar also takes the touches. Every screen therefore draws edge to
 * edge on every API level, the layout the platform enforces, and pads its own
 * root by the safe area.
 */
internal object SystemBarInsets {
    private val SAFE_AREA = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()

    /**
     * Draws [activity] edge to edge behind transparent bars with light icons.
     * WindowCompat clears the bars and sets the cutout mode, and leaves the
     * icons' appearance to the window's insets controller.
     */
    fun drawEdgeToEdge(activity: Activity) {
        val window = activity.window
        WindowCompat.enableEdgeToEdge(window)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    /** Pads the root of [activity]'s content view by the safe area. */
    fun padContentToSafeArea(activity: Activity) {
        padToSafeArea(activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0))
    }

    /**
     * Pads [root] by the safe area on top of the padding its layout declares,
     * or, while [isEnabled] returns false, by the caption bar alone: a desktop
     * window keeps its caption, the window's controls, when the system bars hide,
     * and a phone has none. The insets are consumed here, so no descendant pads
     * for them a second time. Call [ViewCompat.requestApplyInsets] on [root] when
     * [isEnabled] changes.
     */
    fun padToSafeArea(root: View, isEnabled: () -> Boolean = { true }) {
        val declared = Insets.of(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(if (isEnabled()) SAFE_AREA else WindowInsetsCompat.Type.captionBar())
            view.setPadding(
                declared.left + safe.left,
                declared.top + safe.top,
                declared.right + safe.right,
                declared.bottom + safe.bottom,
            )
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
    }
}
