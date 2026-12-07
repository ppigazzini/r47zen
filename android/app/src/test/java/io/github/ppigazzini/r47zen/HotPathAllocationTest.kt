package io.github.ppigazzini.r47zen

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.core.model.NativeKeypadSnapshotRefreshResult
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import io.github.ppigazzini.r47zen.ui.ReplicaKeypadLayout
import io.github.ppigazzini.r47zen.ui.ReplicaOverlay
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

// The hot-paths page's rule: a hot path allocates nothing it does not measure. The unit
// tests' JVM runs without escape analysis (app/build.gradle), so the count is
// what the bytecode allocates, as on ART, which cannot be counted on to remove
// an allocation. A path is measured in batches after a warm-up has filled its
// caches, and the cleanest batch must allocate nothing: an allocation on every
// call shows in every batch, and the host's rare stray one in only one. The
// run's first draws also pay the JVM's one-time costs, class loading and
// Robolectric's method-handle linking, for dozens of draws while the JIT
// compiles them, longer on a slower host: one overlay settles them first.
//
// The paths: every key of every exported keypad fixture draws, and the overlay redraws, with Smooth
// Labels off and on, and a refresh frame whose LCD changed. The cleanest of three batches counts,
// and the settling overlay draws until three batches in a row allocate nothing.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HotPathAllocationTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    @Test
    fun everyKeyAndTheOverlayDrawWithoutAllocating() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val keyCanvas = Canvas(Bitmap.createBitmap(KEY_CANVAS, KEY_CANVAS, Bitmap.Config.ARGB_8888))
        val screenCanvas = Canvas(Bitmap.createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, Bitmap.Config.ARGB_8888))
        val failures = mutableListOf<String>()
        val first = laidOut(activity, KeypadFixtureResources.load("default-keypad"), smoothLabels = false)
        settle { first.draw(screenCanvas) }
        for (fixture in KeypadFixtureResources.loadAll()) {
            for (smoothLabels in listOf(false, true)) {
                val overlay = laidOut(activity, fixture, smoothLabels)
                val where = "${fixture.name}, Smooth Labels ${if (smoothLabels) "on" else "off"}"
                for (key in keysOf(overlay)) {
                    bytesPerCall { key.draw(keyCanvas) }.takeIf { it > 0L }?.let {
                        failures += "$where: key ${key.keyCode} allocates $it bytes a draw"
                    }
                }
                bytesPerCall { overlay.draw(screenCanvas) }.takeIf { it > 0L }?.let {
                    failures += "$where: the overlay allocates $it bytes a redraw"
                }
            }
        }
        assertEquals(failures.joinToString("\n"), emptyList<String>(), failures)
    }

    @Test
    fun aRefreshFrameAllocatesNothing_whileTheLcdChangesEveryFrame() {
        val snapshot = KeypadFixtureResources.load("default-keypad").snapshot()
        // Past the small-integer and small-long caches, where a boxed value
        // would allocate.
        var displayGeneration = 1_000
        var nanos = 1_000_000_000L
        val loop = NativeDisplayRefreshLoop(
            isAppRunning = { true },
            isNativeInitialized = { true },
            isPerformanceSnapshotEnabled = { true },
            getPackedDisplayGeneration = { displayGeneration++ },
            getPackedDisplayBuffer = { true },
            getKeypadSnapshotGeneration = { 1_000 },
            getMainKeyDynamicModeCode = { MainKeyDynamicMode.DEFAULT.nativeCode },
            refreshKeypadSnapshot = {
                NativeKeypadSnapshotRefreshResult(observedGeneration = 1_000, snapshot = snapshot, isUpToDate = true)
            },
            onPackedLcd = { true },
            onDynamicRefresh = {},
            measureNanos = { nanos++ },
        )

        // The window never closes at one instant, so no snapshot is published:
        // that allocation is the measured one, once a window.
        assertEquals(0L, bytesPerCall { loop.refreshFrame(nowMillis = 1_000L) })
    }

    // Call in batches until SETTLED in a row allocate nothing, or SETTLE_LIMIT
    // have run: a path that allocates on every call never settles, and its
    // measurement then fails.
    private fun settle(call: () -> Unit) {
        var clean = 0
        repeat(SETTLE_LIMIT) {
            val before = threads.currentThreadAllocatedBytes
            repeat(BATCH) { call() }
            clean = if (threads.currentThreadAllocatedBytes == before) clean + 1 else 0
            if (clean == SETTLED) return
        }
    }

    private fun bytesPerCall(call: () -> Unit): Long {
        repeat(WARM_UP) { call() }
        var cleanest = Long.MAX_VALUE
        repeat(BATCHES) {
            val before = threads.currentThreadAllocatedBytes
            repeat(BATCH) { call() }
            cleanest = minOf(cleanest, threads.currentThreadAllocatedBytes - before)
        }
        return cleanest / BATCH
    }

    private fun laidOut(activity: Activity, fixture: ExportedKeypadFixture, smoothLabels: Boolean): ReplicaOverlay {
        val overlay = ReplicaOverlay(activity)
        overlay.onGeometryLaidOut = { ReplicaKeypadLayout.applyTopLabelPlacementsAfterLayout(overlay) }
        ReplicaKeypadLayout.rebuild(activity, overlay, {}, {}, fixture::snapshot)
        ReplicaKeypadLayout.applyMenuLabelMarkerStyle(
            overlay,
            MenuLabelMarkerStyle.UNDERLINE,
            MenuLabelMarkerStyle.DEFAULT,
        )
        ReplicaKeypadLayout.applyFonts(activity, overlay, smoothLabels)
        overlay.layOut(SCREEN_WIDTH, SCREEN_HEIGHT)
        return overlay
    }

    private fun keysOf(overlay: ReplicaOverlay): List<CalculatorKeyView> =
        (0 until overlay.childCount).map(overlay::getChildAt).filterIsInstance<CalculatorKeyView>()

    private companion object {
        const val SCREEN_WIDTH = 1080
        const val SCREEN_HEIGHT = 2340
        const val KEY_CANVAS = 400
        const val WARM_UP = 20
        const val BATCHES = 3
        const val BATCH = 10
        const val SETTLED = 3
        const val SETTLE_LIMIT = 100
    }
}
