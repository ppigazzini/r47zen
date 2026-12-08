package io.github.ppigazzini.r47zen.shell

import android.app.PictureInPictureParams
import android.os.Build
import android.util.Log
import android.util.Rational
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal class WindowModeController(
    private val activity: AppCompatActivity,
    private val onPiPModeChanged: (Boolean) -> Unit,
    private val enterPipMode: (PictureInPictureParams) -> Boolean = { params ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activity.enterPictureInPictureMode(params)
        } else {
            false
        }
    },
) {
    companion object {
        private const val TAG = "R47WindowMode"
        internal val PIP_ASPECT_RATIO = Rational(400, 240)
    }

    private var isMovingToPiP = false
    private var isFullscreen = true
    private var content: View? = null

    /**
     * Draws the activity edge to edge and pads [root] by the safe area while
     * fullscreen mode is off. Fullscreen hides the bars and keeps the whole
     * window, display cutout included.
     */
    fun fitContentToSafeArea(root: View) {
        SystemBarInsets.drawEdgeToEdge(activity)
        content = root
        SystemBarInsets.padToSafeArea(root) { !isFullscreen }
    }

    fun applyFullscreenMode(isFullscreen: Boolean) {
        this.isFullscreen = isFullscreen
        val window = activity.window ?: return
        try {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                if (isFullscreen) {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                    window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                } else {
                    show(WindowInsetsCompat.Type.systemBars())
                    window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                }
            }
            content?.let(ViewCompat::requestApplyInsets)
        } catch (error: Exception) {
            Log.e(TAG, "Failed to apply fullscreen mode", error)
        }
    }

    fun enterPictureInPicture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            isMovingToPiP = true
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(PIP_ASPECT_RATIO)
                .build()
            // enterPictureInPictureMode returns false when PiP is unavailable
            // (user-disabled in system settings, device/policy restriction) and
            // can throw IllegalStateException. On either path the PiP callback
            // never fires, so clear the transient flag here or onPause would skip
            // auto-save for the rest of the process lifetime.
            val entered = try {
                enterPipMode(params)
            } catch (error: IllegalStateException) {
                Log.e(TAG, "Picture-in-picture entry failed; staying in normal mode", error)
                false
            }
            if (!entered) {
                isMovingToPiP = false
            }
        }
    }

    fun handlePictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        Log.i(TAG, "onPictureInPictureModeChanged: isInPictureInPictureMode=$isInPictureInPictureMode")
        isMovingToPiP = false
        // Switch the overlay in the callback itself: a traversal the window's
        // resize has already scheduled holds plain messages behind its sync
        // barrier, so a posted switch would let it lay the whole keypad out,
        // and draw it, at the PiP size first.
        onPiPModeChanged(isInPictureInPictureMode)
    }

    fun isEnteringPictureInPicture(): Boolean {
        return isMovingToPiP || activity.isInPictureInPictureMode
    }
}
