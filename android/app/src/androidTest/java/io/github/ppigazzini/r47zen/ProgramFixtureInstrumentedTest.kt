package io.github.ppigazzini.r47zen

import android.content.res.AssetManager
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ppigazzini.r47zen.shell.MainActivity
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Stages canonical `PROGRAMS` fixtures and exposes one Android test method per required fixture so
 * the hosted emulator lane can batch the host workload set, the fixtures
 * `REQUIRED_PROGRAM_FIXTURE_SPECS` in `run_workload_regressions.sh` lists, inside the grouped
 * `ProgramFixtureInstrumentation` selection while still reporting fixture-local progress through
 * the instrumentation stream. It seeds `NQueens` with `host_workload_regression.c`'s `N = 8` and
 * holds the integers in X to that harness's answer, `8 4 1 3 6 2 7 5`, a valid 8-queens solution,
 * and holds `MANSLV2`'s root in Y to the 999 digits of the Dottie number that harness holds it to.
 * `MANSLV2.p47:stop` runs the same program and stops it mid-solve with `R/S`. The others show only
 * that they ran: `BinetV4` and `GudrmPL` end on a plot, which only the host harness pins, and
 * `SPIRALk` leaves in X its own loop limit, not a result.
 */
@RunWith(AndroidJUnit4::class)
class ProgramFixtureInstrumentedTest {
    @Test
    fun loadAndRunBinetV4ThroughAndroidRuntime() {
        runRequestedProgramFixture("BinetV4.p47")
    }

    @Test
    fun loadAndRunGudrmPLThroughAndroidRuntime() {
        runRequestedProgramFixture("GudrmPL.p47")
    }

    @Test
    fun loadAndRunMANSLV2ThroughAndroidRuntime() {
        runRequestedProgramFixture("MANSLV2.p47")
    }

    @Test
    fun loadAndStopMANSLV2ThroughAndroidRuntime() {
        runRequestedProgramFixture("MANSLV2.p47:stop")
    }

    @Test
    fun loadAndRunNQueensThroughAndroidRuntime() {
        runRequestedProgramFixture("NQueens.p47")
    }

    @Test
    fun loadAndRunSPIRALkThroughAndroidRuntime() {
        runRequestedProgramFixture("SPIRALk.p47")
    }

    private fun runRequestedProgramFixture(name: String) {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = loadProgramFixture(testAssets(), requireProgramFixtureScenario(name))
        val targetProgramFile = File(targetContext.filesDir, "PROGRAMS/program.p47")
        var failure: String? = null

        reportStatus("Program fixture: ${fixture.displayName}\n")

        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                assertTrue(
                    "Native runtime did not become ready for PROGRAMS fixture coverage",
                    waitUntil(RUNTIME_READY_TIMEOUT_MS) { ProgramLoadTestBridge.isRuntimeReady() },
                )
                reportStatus("Native runtime ready; loading and running ${fixture.displayName}\n")
                try {
                    failure = exerciseFixture(fixture, targetProgramFile)
                } finally {
                    cleanupFixtureRuntime(fixture)
                }
            }
        } finally {
            ProgramLoadTestBridge.clearLoadProgramFdOverride()
        }

        assertTrue(
            "Program fixture load-and-run failure:\n${failure ?: "unknown failure"}",
            failure == null,
        )
    }

    private fun loadProgramFixture(
        assets: AssetManager,
        scenario: ProgramFixtureScenario,
    ): ProgramFixture {
        val assetPath = "$PROGRAMS_ASSET_ROOT/${scenario.fileName}"
        return ProgramFixture(
            displayName = "PROGRAMS/${scenario.name}",
            content = assets.open(assetPath).use { input -> input.readBytes() },
            scenario = scenario,
        )
    }

    private fun requireProgramFixtureScenario(name: String): ProgramFixtureScenario {
        return REQUIRED_FIXTURE_SCENARIOS_BY_NAME[name]
            ?: error("Missing PROGRAMS fixture scenario for $name")
    }

    private fun exerciseFixture(
        fixture: ProgramFixture,
        targetProgramFile: File,
    ): String? {
        ProgramLoadTestBridge.resetRuntime()
        val resetState = ProgramLoadTestBridge.snapshotState()
        if (resetState.lastErrorCode != ERROR_NONE || resetState.numberOfPrograms != EMPTY_RESET_PROGRAM_COUNT) {
            return buildFailure(
                fixture = fixture,
                phase = "reset",
                state = resetState,
                details = "expected the empty reset baseline before staging the next fixture",
            )
        }

        writeFixtureToProgramFile(fixture, targetProgramFile)
        if (ProgramLoadTestBridge.isSimFunctionRunning()) {
            return buildFailure(
                fixture = fixture,
                phase = "load",
                state = null,
                details = "READP worker was still running before the fixture started",
            )
        }

        val stagedProgramFd = try {
            ParcelFileDescriptor.open(targetProgramFile, ParcelFileDescriptor.MODE_READ_ONLY)?.detachFd()
        } catch (error: Exception) {
            return buildFailure(
                fixture = fixture,
                phase = "load",
                state = null,
                details = "failed to open staged program file: ${error.message ?: error.javaClass.simpleName}",
            )
        }
        if (stagedProgramFd == null) {
            return buildFailure(
                fixture = fixture,
                phase = "load",
                state = null,
                details = "failed to open staged program file",
            )
        }

        var loadState: ProgramLoadState? = null
        var loadFailure: String? = null
        ProgramLoadTestBridge.setNextLoadProgramFd(stagedProgramFd)
        try {
            val started = ProgramLoadTestBridge.beginSimFunction(ITM_READP)
            if (!started) {
                loadFailure = buildFailure(
                    fixture = fixture,
                    phase = "load",
                    state = null,
                    details = "failed to start the asynchronous READP worker",
                )
            } else {
                val loaded = waitUntil(LOAD_TIMEOUT_MS) {
                    if (ProgramLoadTestBridge.isSimFunctionRunning()) {
                        return@waitUntil false
                    }
                    val state = ProgramLoadTestBridge.snapshotState()
                    state.lastErrorCode != ERROR_NONE ||
                        state.numberOfPrograms > resetState.numberOfPrograms ||
                        state.temporaryInformation == TI_PROGRAM_LOADED
                }
                val workerStillRunning = ProgramLoadTestBridge.isSimFunctionRunning()
                loadState = ProgramLoadTestBridge.snapshotState()
                val currentLoadState = loadState
                val programLoaded = currentLoadState.temporaryInformation == TI_PROGRAM_LOADED
                if (workerStillRunning) {
                    loadFailure = buildFailure(
                        fixture = fixture,
                        phase = "load",
                        state = currentLoadState,
                        details = "READP did not return within ${LOAD_TIMEOUT_MS} ms",
                    )
                } else if (!loaded || currentLoadState.lastErrorCode != ERROR_NONE ||
                    (!programLoaded && currentLoadState.numberOfPrograms <= resetState.numberOfPrograms)
                ) {
                    loadFailure = buildFailure(
                        fixture = fixture,
                        phase = "load",
                        state = currentLoadState,
                        details = "loaded=$loaded",
                    )
                }
            }
        } finally {
            ProgramLoadTestBridge.clearLoadProgramFdOverride()
        }

        if (loadFailure != null) {
            return loadFailure
        }

        val loadedFixtureState = loadState
            ?: return buildFailure(
                fixture = fixture,
                phase = "load",
                state = null,
                details = "fixture load did not produce a terminal state snapshot",
            )

        if (!seedFixtureRuntime(fixture)) {
            return buildFailure(
                fixture = fixture,
                phase = "seed",
                state = loadedFixtureState,
                details = fixture.seedFailureMessage,
            )
        }

        return runFixtureScenario(fixture, loadedFixtureState)
    }

    private fun seedFixtureRuntime(fixture: ProgramFixture): Boolean {
        return when (fixture.scenario.seedMode) {
            SeedMode.NONE -> true
            SeedMode.SPIRALK_J_EQUALS_2 -> ProgramLoadTestBridge.seedSpiralkInput()
            SeedMode.NQUEENS_N_EQUALS_8 -> ProgramLoadTestBridge.seedXReal("8")
        }
    }

    // The integers in X as the clipboard copies it, each run of digits one integer,
    // so a change to how upstream writes a vector or a string keeps a right answer.
    private fun checkXIntegers(fixture: ProgramFixture, state: ProgramLoadState): String? {
        val expected = fixture.scenario.expectedXIntegers ?: return null
        val text = ProgramLoadTestBridge.getXRegisterClipboardText()
        val actual = Regex("[0-9]+").findAll(text).map { it.value.toBigInteger() }.toList()
        if (actual == expected.map { it.toBigInteger() }) {
            return null
        }
        return buildFailure(
            fixture = fixture,
            phase = "result",
            state = state,
            details = "X is '$text', integers $actual, not $expected",
        )
    }

    // Y's digits, from the stack as the clipboard copies it: a long integer copies
    // as its digits alone.
    private fun checkYDigits(fixture: ProgramFixture, state: ProgramLoadState): String? {
        val expected = fixture.scenario.expectedYDigits ?: return null
        val text = ProgramLoadTestBridge.getStackClipboardText()
        val actual = text.lineSequence().firstOrNull { it.startsWith("Y = ") }?.removePrefix("Y = ")?.trim()
        return if (actual == expected) {
            null
        } else {
            buildFailure(
                fixture = fixture,
                phase = "result",
                state = state,
                details = "Y is '$actual', not the ${expected.length} verified digits",
            )
        }
    }

    private fun runFixtureScenario(
        fixture: ProgramFixture,
        loadState: ProgramLoadState,
    ): String? {
        val started = ProgramLoadTestBridge.beginMainActivityKeySequence(RS_KEY_CODE)
        if (!started) {
            return buildFailure(
                fixture = fixture,
                phase = "run",
                state = loadState,
                details = "failed to start the asynchronous MainActivity R/S key worker",
            )
        }

        val loadStep = loadState.currentLocalStepNumber
        var maxStep = loadStep
        var sawPause = false
        var sawWaiting = false
        var sawView = false
        var sawLcdRefresh = false
        var activityStartedAtMs = 0L
        var requestedDirectStop = false
        var wasPaused = false
        var directStopRequests = 0
        var resumeAttempts = 0
        var lastDirectStopAttemptAtMs = 0L
        var lastResumeAttemptAtMs = 0L
        val runStartedAtMs = SystemClock.elapsedRealtime()
        var sawAcceptedDirectStop = false

        // An R/S that lands inside the solver raises Solver abort: that is how the
        // calculator answers the stop this test pressed, not a fault of the program.
        fun answersTheStop(errorCode: Int): Boolean =
            requestedDirectStop && errorCode == ERROR_SOLVER_ABORT

        fun maybeRequestDirectStop(now: Long, observedRunStop: Int) {
            if (fixture.scenario.stopPolicy != StopPolicy.DIRECT_STOP_AFTER_ACTIVITY) {
                return
            }

            val directStopAnchorMs = if (activityStartedAtMs != 0L) {
                activityStartedAtMs
            } else {
                runStartedAtMs
            }
            if (now - directStopAnchorMs < fixture.scenario.stopAfterActivityMs ||
                now - lastDirectStopAttemptAtMs < DIRECT_STOP_RETRY_MS
            ) {
                return
            }

            // Stop it the way a user does.
            if (observedRunStop == PGM_RUNNING || observedRunStop == PGM_PAUSED) {
                ProgramLoadTestBridge.pressRunStopKey()
                requestedDirectStop = true
                sawAcceptedDirectStop = true
                directStopRequests += 1
                if (activityStartedAtMs == 0L) {
                    activityStartedAtMs = now
                }
            }
            lastDirectStopAttemptAtMs = now
        }

        val completed = waitUntil(fixture.scenario.timeoutMs) {
            val now = SystemClock.elapsedRealtime()
            val state = ProgramLoadTestBridge.snapshotState()
            if (state.currentLocalStepNumber > maxStep) {
                maxStep = state.currentLocalStepNumber
            }
            val isPaused = state.programRunStop == PGM_PAUSED
            sawPause = sawPause || isPaused
            sawWaiting = sawWaiting || state.programRunStop == PGM_WAITING
            sawView = sawView || state.temporaryInformation == TI_VIEW_REGISTER
            sawLcdRefresh = sawLcdRefresh || state.lcdRefreshCount > 0
            val hasRunActivity =
                maxStep > loadStep || sawPause || sawWaiting || sawView || sawLcdRefresh ||
                    sawAcceptedDirectStop

            if (hasRunActivity && activityStartedAtMs == 0L) {
                activityStartedAtMs = now
            }

            if (
                isPaused &&
                (!wasPaused || now - lastResumeAttemptAtMs >= PAUSE_RESUME_RETRY_MS) &&
                fixture.scenario.pauseResumePolicy == PauseResumePolicy.RESUME_ZERO_ON_PAUSE_EDGE
            ) {
                ProgramLoadTestBridge.sendSimKey("00", isFn = false, isRelease = false)
                SystemClock.sleep(PAUSE_RESUME_SETTLE_MS)
                ProgramLoadTestBridge.sendSimKey("00", isFn = false, isRelease = true)
                resumeAttempts += 1
                lastResumeAttemptAtMs = SystemClock.elapsedRealtime()
            }

            maybeRequestDirectStop(now, observedRunStop = state.programRunStop)

            wasPaused = isPaused

            (state.lastErrorCode != ERROR_NONE && !answersTheStop(state.lastErrorCode)) ||
                !ProgramLoadTestBridge.isSimFunctionRunning()
        }

        val workerStillRunning = ProgramLoadTestBridge.isSimFunctionRunning()
        val finalState = ProgramLoadTestBridge.snapshotState()
        sawPause = sawPause || finalState.programRunStop == PGM_PAUSED
        sawWaiting = sawWaiting || finalState.programRunStop == PGM_WAITING
        sawView = sawView || finalState.temporaryInformation == TI_VIEW_REGISTER
        sawLcdRefresh = sawLcdRefresh || finalState.lcdRefreshCount > 0

        if (!completed || workerStillRunning) {
            return buildFailure(
                fixture = fixture,
                phase = "run",
                state = finalState,
                details = "RUN did not return within ${fixture.scenario.timeoutMs} ms " +
                    "(load_step=$loadStep, max_step=$maxStep, pause=$sawPause, waiting=$sawWaiting, " +
                    "view=$sawView, lcdRefresh=$sawLcdRefresh, directStopAccepted=$sawAcceptedDirectStop, " +
                    "resumeAttempts=$resumeAttempts, finalRunStop=${finalState.programRunStop}, " +
                    "finalStep=${finalState.currentLocalStepNumber})",
            )
        }
        if (finalState.lastErrorCode != ERROR_NONE && !answersTheStop(finalState.lastErrorCode)) {
            return buildFailure(
                fixture = fixture,
                phase = "run",
                state = finalState,
                details = "RUN hit calculator error ${finalState.lastErrorCode}",
            )
        }
        if (
            maxStep <= loadStep &&
            !sawPause &&
            !sawWaiting &&
            !sawView &&
            !sawLcdRefresh &&
            !sawAcceptedDirectStop
        ) {
            return buildFailure(
                fixture = fixture,
                phase = "run",
                state = finalState,
                details = "workload never showed run activity after load (load_step=$loadStep, max_step=$maxStep, pause=$sawPause, waiting=$sawWaiting, view=$sawView, lcdRefresh=$sawLcdRefresh, directStopAccepted=$sawAcceptedDirectStop)",
            )
        }
        if (fixture.scenario.stopPolicy == StopPolicy.DIRECT_STOP_AFTER_ACTIVITY && !requestedDirectStop) {
            return buildFailure(
                fixture = fixture,
                phase = "run",
                state = finalState,
                details = "workload finished before the maintained direct-stop probe ran",
            )
        }
        if (finalState.programRunStop == PGM_RUNNING || finalState.programRunStop == PGM_PAUSED) {
            return buildFailure(
                fixture = fixture,
                phase = "run",
                state = finalState,
                details = "workload finished in unexpected run state ${finalState.programRunStop}",
            )
        }
        checkXIntegers(fixture, finalState)?.let { return it }
        checkYDigits(fixture, finalState)?.let { return it }

        reportStatus(
            "${fixture.displayName} ran (load_step=$loadStep, max_step=$maxStep, " +
                "pause=${yesNo(sawPause)}, waiting=${yesNo(sawWaiting)}, view=${yesNo(sawView)}, " +
                "lcdRefresh=${yesNo(sawLcdRefresh)}, directStop=${yesNo(requestedDirectStop)}, " +
                "directStopAccepted=${yesNo(sawAcceptedDirectStop)}, directStopRequests=$directStopRequests)\n",
        )
        return null
    }

    private fun cleanupFixtureRuntime(fixture: ProgramFixture) {
        // Press R/S, as the keypad does, only while the program runs or pauses,
        // until the calculator is back at rest. A program in any other run state,
        // such as one waiting for input, is left to resetRuntime() below, upstream's
        // doFnReset, which clears it whatever its run state.
        val cleaned = waitUntil(FIXTURE_CLEANUP_TIMEOUT_MS) {
            if (!ProgramLoadTestBridge.isSimFunctionRunning()) {
                return@waitUntil true
            }

            val state = ProgramLoadTestBridge.snapshotState()
            val busy = state.programRunStop == PGM_RUNNING || state.programRunStop == PGM_PAUSED
            if (busy) {
                ProgramLoadTestBridge.pressRunStopKey()
            }

            false
        }

        if (cleaned) {
            ProgramLoadTestBridge.resetRuntime()
            return
        }

        val state = ProgramLoadTestBridge.snapshotState()
        val details =
            "runStop=${state.programRunStop}, localStep=${state.currentLocalStepNumber}, tempInfo=${state.temporaryInformation}, error=${state.lastErrorCode}"
        reportStatus("Cleanup warning for ${fixture.displayName}: $details\n")
    }

    private fun yesNo(value: Boolean): String = if (value) "yes" else "no"

    private fun writeFixtureToProgramFile(
        fixture: ProgramFixture,
        targetProgramFile: File,
    ) {
        targetProgramFile.parentFile?.mkdirs()
        targetProgramFile.delete()

        targetProgramFile.outputStream().use { output ->
            output.write(fixture.content)
        }
    }

    private fun reportStatus(message: String) {
        System.out.print(message)
        System.out.flush()
        val statusBundle = Bundle().apply {
            putString("stream", message)
        }
        InstrumentationRegistry.getInstrumentation().sendStatus(0, statusBundle)
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) {
                return true
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return condition()
    }

    private fun buildFailure(
        fixture: ProgramFixture,
        phase: String,
        state: ProgramLoadState?,
        details: String,
    ): String {
        return buildString {
            append(fixture.displayName)
            append(" [")
            append(phase)
            append("]: ")
            append(details)
            if (state != null) {
                append(", error=")
                append(state.lastErrorCode)
                append(", tempInfo=")
                append(state.temporaryInformation)
                append(", runStop=")
                append(state.programRunStop)
                append(", programs=")
                append(state.numberOfPrograms)
                append(", localStep=")
                append(state.currentLocalStepNumber)
                append(", currentProgram=")
                append(state.currentProgramNumber)
                append(", lcdRefresh=")
                append(state.lcdRefreshCount)
            }
        }
    }

    private data class ProgramFixture(
        val displayName: String,
        val content: ByteArray,
        val scenario: ProgramFixtureScenario,
    ) {
        val seedFailureMessage: String
            get() = when (scenario.seedMode) {
                SeedMode.NONE -> "runtime seeding was not required"
                SeedMode.SPIRALK_J_EQUALS_2 -> "failed to seed SPIRALk register J with 2"
                SeedMode.NQUEENS_N_EQUALS_8 -> "failed to seed NQueens' board size 8 in X"
            }
    }

    // The name is the .p47 file, or the file, a colon, and a variant, for a second
    // scenario on one program. expectedXIntegers and expectedYDigits are null where
    // the run leaves no value to hold.
    private data class ProgramFixtureScenario(
        val name: String,
        val timeoutMs: Long,
        val pauseResumePolicy: PauseResumePolicy,
        val seedMode: SeedMode,
        val stopPolicy: StopPolicy,
        val stopAfterActivityMs: Long,
        val expectedXIntegers: List<Long>?,
        val expectedYDigits: String? = null,
    ) {
        val fileName: String
            get() = name.substringBefore(':')
    }

    private enum class SeedMode {
        NONE,
        SPIRALK_J_EQUALS_2,
        NQUEENS_N_EQUALS_8,
    }

    private enum class PauseResumePolicy {
        NONE,
        RESUME_ZERO_ON_PAUSE_EDGE,
    }

    private enum class StopPolicy {
        NONE,
        DIRECT_STOP_AFTER_ACTIVITY,
    }

    companion object {
        private const val PROGRAMS_ASSET_ROOT = "program-fixtures/PROGRAMS"
        private const val ITM_READP = 1567
        private const val RS_KEY_CODE = 36
        private const val ERROR_NONE = 0
        private const val ERROR_SOLVER_ABORT = 60 // upstream src/c47/defines.h
        private const val EMPTY_RESET_PROGRAM_COUNT = 1
        private const val TI_VIEW_REGISTER = 15
        private const val TI_PROGRAM_LOADED = 86
        private const val PGM_RUNNING = 1
        private const val PGM_WAITING = 2
        private const val PGM_PAUSED = 3
        private const val RUNTIME_READY_TIMEOUT_MS = 15_000L
        private const val LOAD_TIMEOUT_MS = 10_000L
        private const val RUN_TIMEOUT_MS = 20_000L
        private const val DIRECT_STOP_RETRY_MS = 250L
        private const val POLL_INTERVAL_MS = 25L
        private const val PAUSE_RESUME_SETTLE_MS = 50L
        private const val PAUSE_RESUME_RETRY_MS = 1_000L
        private const val FIXTURE_CLEANUP_TIMEOUT_MS = 5_000L
        // NQueens takes host_workload_regression.c's seed, N = 8 in X, and must leave
        // that harness's answer, a valid 8-queens solution checked apart from the
        // program. MANSLV2 must leave in Y the 999 digits of its root that
        // host_workload_regression.c holds, and MANSLV2.p47:stop is stopped
        // mid-solve. The others hold no value: BinetV4 and GudrmPL end on a plot,
        // whose image only the host harness pins; and SPIRALk leaves in X its own
        // loop limit, the 150 it compares the size with, not the size it computed.
        private val REQUIRED_FIXTURE_SCENARIOS = listOf(
            ProgramFixtureScenario(
                name = "BinetV4.p47",
                timeoutMs = RUN_TIMEOUT_MS,
                pauseResumePolicy = PauseResumePolicy.NONE,
                seedMode = SeedMode.NONE,
                stopPolicy = StopPolicy.NONE,
                stopAfterActivityMs = 0L,
                expectedXIntegers = null,
            ),
            ProgramFixtureScenario(
                name = "GudrmPL.p47",
                timeoutMs = RUN_TIMEOUT_MS,
                pauseResumePolicy = PauseResumePolicy.NONE,
                seedMode = SeedMode.NONE,
                stopPolicy = StopPolicy.NONE,
                stopAfterActivityMs = 0L,
                expectedXIntegers = null,
            ),
            ProgramFixtureScenario(
                name = "MANSLV2.p47",
                timeoutMs = 30_000L,
                pauseResumePolicy = PauseResumePolicy.NONE,
                seedMode = SeedMode.NONE,
                stopPolicy = StopPolicy.NONE,
                stopAfterActivityMs = 0L,
                expectedXIntegers = null,
                expectedYDigits = MANSLV2_ROOT_DIGITS,
            ),
            ProgramFixtureScenario(
                name = "MANSLV2.p47:stop",
                timeoutMs = 30_000L,
                pauseResumePolicy = PauseResumePolicy.NONE,
                seedMode = SeedMode.NONE,
                stopPolicy = StopPolicy.DIRECT_STOP_AFTER_ACTIVITY,
                // Stop well before MANSLV2 can end by itself, or a fast device
                // finishes it first and the stop probe never runs. The host
                // harness's MANSLV2.p47:stop scenario holds the same window and
                // the measured run time behind it.
                stopAfterActivityMs = 250L,
                expectedXIntegers = null,
            ),
            ProgramFixtureScenario(
                name = "NQueens.p47",
                timeoutMs = RUN_TIMEOUT_MS,
                pauseResumePolicy = PauseResumePolicy.NONE,
                seedMode = SeedMode.NQUEENS_N_EQUALS_8,
                stopPolicy = StopPolicy.NONE,
                stopAfterActivityMs = 0L,
                expectedXIntegers = listOf(8L, 4L, 1L, 3L, 6L, 2L, 7L, 5L),
            ),
            ProgramFixtureScenario(
                name = "SPIRALk.p47",
                timeoutMs = RUN_TIMEOUT_MS,
                pauseResumePolicy = PauseResumePolicy.RESUME_ZERO_ON_PAUSE_EDGE,
                seedMode = SeedMode.SPIRALK_J_EQUALS_2,
                stopPolicy = StopPolicy.NONE,
                stopAfterActivityMs = 0L,
                expectedXIntegers = null,
            ),
        )
        private val REQUIRED_FIXTURE_SCENARIOS_BY_NAME = REQUIRED_FIXTURE_SCENARIOS.associateBy { it.name }

        // The root of cos x = x MANSLV2 leaves in Y, its first 999 digits after "0.":
        // host_workload_regression.c's kManslv2RootDigits, which
        // test_manslv2_root_contract.py holds both copies to.
        private const val MANSLV2_ROOT_DIGITS =
            "7390851332151606416553120876738734040134117589007574649656806357732846" +
            "5488354759459937610693176653184980124664398716302771490369130842031578" +
            "0440574620778688524903891539289438845095234801335631276772231580956353" +
            "7765724512043734199364335125384097800343406467004794021434780802718018" +
            "8377113613820420663163350372779916967312232300613886582036217708109978" +
            "9706268424058809489868326186060048589895854872573676401507522760818039" +
            "1459518101628159120096461646067544051326415171064466281109360825848783" +
            "7138395555617514149471593900627752756325863493886973014083665152511520" +
            "4267885153025294171803651764201770860718992760160987432715455226756579" +
            "8246297611775539616699549311158566534834953838523159636025274995587252" +
            "5066664013131874013925388880552061869859213925252854154110791002998282" +
            "9298640521690465547366968714387356460065212254689149975920969975850136" +
            "4249508565047324972584248371554836483437275837467525453358006642004788" +
            "3971885848901453115506041781233704777395347171034511958546007265614647" +
            "2141978753738802368"
    }
}
