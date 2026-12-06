package io.github.ppigazzini.r47zen

import android.os.SystemClock
import android.view.Choreographer
import io.github.ppigazzini.r47zen.core.geometry.R47LcdContract
import io.github.ppigazzini.r47zen.core.model.DeveloperPerformanceSnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSnapshot
import io.github.ppigazzini.r47zen.core.model.NativeKeypadSnapshotRefreshResult
import java.util.function.IntSupplier
import java.util.function.LongSupplier

internal interface DisplayRefreshLoop {
    fun start()
    fun stop()
}

// The Int and Long sources are IntSupplier and LongSupplier, not function types:
// a () -> Int or () -> Long returns its value boxed, which allocates on every
// frame once a generation passes the small-integer cache.
internal class NativeDisplayRefreshLoop(
    // detekt 2.0.0-alpha.7 calls this unused; frameCallback's doFrame reads it.
    @Suppress("UnusedPrivateProperty")
    private val isAppRunning: () -> Boolean,
    private val isNativeInitialized: () -> Boolean,
    private val isPerformanceSnapshotEnabled: () -> Boolean = { true },
    private val getPerformanceWindowMillis: LongSupplier = LongSupplier { DEFAULT_PERFORMANCE_WINDOW_MILLIS },
    private val getPackedDisplayGeneration: IntSupplier,
    private val getPackedDisplayBuffer: (ByteArray) -> Boolean,
    private val getKeypadSnapshotGeneration: IntSupplier,
    private val getMainKeyDynamicModeCode: IntSupplier,
    private val refreshKeypadSnapshot: (Int) -> NativeKeypadSnapshotRefreshResult,
    private val onPackedLcd: (ByteArray) -> Boolean,
    private val onDynamicRefresh: (KeypadSnapshot) -> Unit,
    private val onPerformanceSnapshot: (DeveloperPerformanceSnapshot) -> Unit = {},
    private val measureNanos: LongSupplier = LongSupplier(System::nanoTime),
) : DisplayRefreshLoop {
    companion object {
        internal const val DEFAULT_PERFORMANCE_WINDOW_MILLIS = 500L
    }

    private val packedLcdBuffer = ByteArray(R47LcdContract.PACKED_BUFFER_SIZE)
    private var lastDisplayGeneration = Int.MIN_VALUE
    private var lastKeypadGeneration = Int.MIN_VALUE
    private var performanceWindowStartMillis = 0L
    private var performanceFrameCount = 0
    private var performanceLcdUpdateCount = 0
    private var performanceLcdUpdateNanos = 0L
    private var performanceDirtyRowsTotal = 0
    private var lastPerformanceWindowMillis = DEFAULT_PERFORMANCE_WINDOW_MILLIS
    private var isActive = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isActive || !isAppRunning()) {
                return
            }

            // Monotonic: a wall-clock step backward would stall the performance
            // HUD's window until the clock caught up again.
            refreshFrame(SystemClock.uptimeMillis())

            if (isActive && isAppRunning()) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    internal fun refreshFrame(nowMillis: Long) {
        if (!isNativeInitialized()) {
            return
        }

        val performanceWindowMillis = getPerformanceWindowMillis.asLong.coerceAtLeast(1L)
        if (performanceWindowMillis != lastPerformanceWindowMillis) {
            lastPerformanceWindowMillis = performanceWindowMillis
            resetPerformanceWindow()
        }

        val isPerformanceSnapshotEnabled = isPerformanceSnapshotEnabled()
        if (isPerformanceSnapshotEnabled) {
            if (performanceWindowStartMillis == 0L) {
                performanceWindowStartMillis = nowMillis
            }
            performanceFrameCount += 1
        } else if (performanceWindowStartMillis != 0L) {
            resetPerformanceWindow()
        }

        val currentDisplayGeneration = getPackedDisplayGeneration.asInt
        if (currentDisplayGeneration != lastDisplayGeneration) {
            val updateStartNanos = if (isPerformanceSnapshotEnabled) {
                measureNanos.asLong
            } else {
                0L
            }
            if (getPackedDisplayBuffer(packedLcdBuffer)) {
                val dirtyRowsInFrame = if (isPerformanceSnapshotEnabled) {
                    countDirtyRows(packedLcdBuffer)
                } else {
                    0
                }
                val changedRows = onPackedLcd(packedLcdBuffer)
                lastDisplayGeneration = currentDisplayGeneration
                // A copy can carry no changed row: the previous copy may already
                // have taken a change that bumped this generation. Count only the
                // copies that repainted the LCD, so "LCD Hz" stays repaints.
                if (changedRows && isPerformanceSnapshotEnabled) {
                    performanceLcdUpdateCount += 1
                    performanceLcdUpdateNanos +=
                        (measureNanos.asLong - updateStartNanos).coerceAtLeast(0L)
                    performanceDirtyRowsTotal += dirtyRowsInFrame
                }
            }
        }

        val currentKeypadGeneration = getKeypadSnapshotGeneration.asInt
        if (currentKeypadGeneration != lastKeypadGeneration) {
            val refreshResult = refreshKeypadSnapshot(getMainKeyDynamicModeCode.asInt)
            val snapshot = refreshResult.snapshot
            if (snapshot != null) {
                onDynamicRefresh(snapshot)
            }
            if (refreshResult.isUpToDate) {
                lastKeypadGeneration = refreshResult.observedGeneration
            }
        }

        if (isPerformanceSnapshotEnabled) {
            publishPerformanceSnapshotIfReady(nowMillis, performanceWindowMillis)
        }
    }

    private fun publishPerformanceSnapshotIfReady(nowMillis: Long, performanceWindowMillis: Long) {
        val elapsedMillis = nowMillis - performanceWindowStartMillis
        if (elapsedMillis < performanceWindowMillis) {
            return
        }

        val elapsedSeconds = elapsedMillis / 1000f
        onPerformanceSnapshot(
            DeveloperPerformanceSnapshot(
                uiFramesPerSecond = performanceFrameCount / elapsedSeconds,
                lcdUpdatesPerSecond = performanceLcdUpdateCount / elapsedSeconds,
                averageLcdUpdateMillis = if (performanceLcdUpdateCount > 0) {
                    performanceLcdUpdateNanos.toFloat() /
                        performanceLcdUpdateCount.toFloat() /
                        1_000_000f
                } else {
                    0f
                },
                lcdUpdateSamples = performanceLcdUpdateCount,
                averageDirtyRowsPercent = if (performanceLcdUpdateCount > 0) {
                    performanceDirtyRowsTotal.toFloat() * 100f /
                        (performanceLcdUpdateCount.toFloat() * R47LcdContract.PIXEL_HEIGHT.toFloat())
                } else {
                    0f
                },
            )
        )

        performanceWindowStartMillis = nowMillis
        performanceFrameCount = 0
        performanceLcdUpdateCount = 0
        performanceLcdUpdateNanos = 0L
        performanceDirtyRowsTotal = 0
    }

    private fun resetPerformanceWindow() {
        performanceWindowStartMillis = 0L
        performanceFrameCount = 0
        performanceLcdUpdateCount = 0
        performanceLcdUpdateNanos = 0L
        performanceDirtyRowsTotal = 0
    }

    private fun countDirtyRows(buffer: ByteArray): Int {
        var dirtyRows = 0
        for (bufferRow in 0 until R47LcdContract.PIXEL_HEIGHT) {
            val rowOffset = bufferRow * R47LcdContract.PACKED_ROW_SIZE_BYTES
            if ((buffer[rowOffset].toInt() and 0xFF) != 0) {
                dirtyRows += 1
            }
        }
        return dirtyRows
    }

    override fun start() {
        if (isActive) {
            return
        }

        isActive = true
        lastDisplayGeneration = Int.MIN_VALUE
        lastKeypadGeneration = Int.MIN_VALUE
        lastPerformanceWindowMillis = getPerformanceWindowMillis.asLong.coerceAtLeast(1L)
        resetPerformanceWindow()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun stop() {
        if (!isActive) {
            return
        }

        isActive = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }
}
