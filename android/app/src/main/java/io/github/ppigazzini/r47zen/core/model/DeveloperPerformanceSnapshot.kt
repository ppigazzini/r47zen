package io.github.ppigazzini.r47zen.core.model

import java.util.Locale

internal data class DeveloperPerformanceSnapshot(
    val uiFramesPerSecond: Float,
    val lcdUpdatesPerSecond: Float,
    val averageLcdUpdateMillis: Float,
    val lcdUpdateSamples: Int,
    val averageDirtyRowsPercent: Float = 0f,
) {
    fun overlayLabel(): String {
        if (uiFramesPerSecond <= 0f && lcdUpdateSamples == 0) {
            return "UI -- Hz | LCD -- Hz | DR -- | Upd --"
        }

        val updateLabel = if (lcdUpdateSamples > 0) {
            String.format(Locale.US, "%.1f ms", averageLcdUpdateMillis)
        } else {
            "--"
        }
        val dirtyRowsLabel = if (lcdUpdateSamples > 0) {
            String.format(Locale.US, "%.0f%%", averageDirtyRowsPercent)
        } else {
            "--"
        }
        return String.format(
            Locale.US,
            "UI %.1f Hz | LCD %.1f Hz | DR %s | Upd %s",
            uiFramesPerSecond,
            lcdUpdatesPerSecond,
            dirtyRowsLabel,
            updateLabel,
        )
    }

    companion object {
        val EMPTY = DeveloperPerformanceSnapshot(
            uiFramesPerSecond = 0f,
            lcdUpdatesPerSecond = 0f,
            averageLcdUpdateMillis = 0f,
            lcdUpdateSamples = 0,
            averageDirtyRowsPercent = 0f,
        )
    }
}
