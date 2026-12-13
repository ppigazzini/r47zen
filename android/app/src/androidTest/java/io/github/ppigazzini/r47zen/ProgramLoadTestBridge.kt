package io.github.ppigazzini.r47zen

/**
 * Exposes the instrumentation-only native bridge for runtime readiness, function and key sequences
 * that return at once, redraw flags, seeding helpers, `pressRunStopKey()`, and state snapshots,
 * including a visible-LCD snapshot hash that ignores transport dirty flags, plus an extreme
 * graph-touch stress hook that proves oversized pan and pinch inputs are rejected without mutating
 * graph bounds under repeated extremes, plus a restore-sanitization hook that injects invalid graph
 * bounds and verifies the restore path repairs them before refresh. Its native half runs everything
 * that touches core state on the calculator thread at rest, through `r47_run_at_rest`.
 */
data class ProgramLoadState(
    val lastErrorCode: Int,
    val temporaryInformation: Int,
    val programRunStop: Int,
    val numberOfPrograms: Int,
    val currentLocalStepNumber: Int,
    val currentProgramNumber: Int,
    val lcdRefreshCount: Int,
)

object ProgramLoadTestBridge {
    private const val STATE_LENGTH = 7

    init {
        System.loadLibrary("r47zen")
    }

    fun isRuntimeReady(): Boolean = isRuntimeReadyNative()

    fun seedXLongInteger(decimal: String): Boolean = seedXNative(decimal, longInteger = true)

    fun seedXReal(decimal: String): Boolean = seedXNative(decimal, longInteger = false)

    fun getXRegisterClipboardText(): String = getXRegisterClipboardTextNative()

    fun getStackClipboardText(): String = getStackClipboardTextNative()

    fun seedSpiralkInput(): Boolean = seedSpiralkInputNative()

    fun forceRefresh() {
        forceRefreshNative()
    }

    fun saveBackgroundStateForTest() {
        saveBackgroundStateForTestNative()
    }

    fun captureDisplayHash(): Long = captureDisplayHashNative()

    fun setRedrawFlagForTest(enabled: Boolean) {
        setRedrawFlagForTestNative(enabled)
    }

    fun isRedrawFlagSetForTest(): Boolean = isRedrawFlagSetForTestNative()

    fun runExtremeGraphTouchStress(iterations: Int = 512): Boolean =
        runExtremeGraphTouchStressNative(iterations)

    fun restoreSanitizesInvalidGraphBounds(): Boolean =
        restoreSanitizesInvalidGraphBoundsNative()

    fun resetRuntime() {
        resetRuntimeNative()
    }

    fun sendSimFunction(funcId: Int) {
        sendSimFunctionNative(funcId)
    }

    fun sendSimKey(
        keyId: String,
        isFn: Boolean,
        isRelease: Boolean,
    ) {
        sendSimKeyNative(keyId, isFn, isRelease)
    }

    fun beginSimFunction(funcId: Int): Boolean = beginSimFunctionNative(funcId)

    fun beginMainActivityKeySequence(keyCode: Int): Boolean = beginMainActivityKeySequenceNative(keyCode)

    /** R/S, as the keypad sends it: a program sees it at its next poll. */
    fun pressRunStopKey() {
        sendSimKey("35", isFn = false, isRelease = false)
        sendSimKey("35", isFn = false, isRelease = true)
    }

    fun backgroundSaveKeepsInjectedDisplayBuffer(): Boolean =
        backgroundSaveKeepsInjectedDisplayBufferForTestNative()

    fun injectDeterministicDisplayBuffer(): Long = injectDeterministicDisplayBufferForTestNative()

    fun setNextLoadProgramFd(fd: Int) {
        setNextLoadProgramFdNative(fd)
    }

    fun clearLoadProgramFdOverride() {
        clearLoadProgramFdOverrideNative()
    }

    fun isSimFunctionRunning(): Boolean = isSimFunctionRunningNative()

    fun getXRegisterType(): Int = getXRegisterTypeNative()

    fun snapshotState(): ProgramLoadState = decodeState(snapshotStateNative())

    private fun decodeState(raw: IntArray): ProgramLoadState {
        require(raw.size == STATE_LENGTH) {
            "Expected $STATE_LENGTH program-load state values, got ${raw.size}"
        }
        return ProgramLoadState(
            lastErrorCode = raw[0],
            temporaryInformation = raw[1],
            programRunStop = raw[2],
            numberOfPrograms = raw[3],
            currentLocalStepNumber = raw[4],
            currentProgramNumber = raw[5],
            lcdRefreshCount = raw[6],
        )
    }

    private external fun isRuntimeReadyNative(): Boolean
    private external fun seedXNative(decimal: String, longInteger: Boolean): Boolean
    private external fun getXRegisterClipboardTextNative(): String
    private external fun getStackClipboardTextNative(): String
    private external fun seedSpiralkInputNative(): Boolean
    private external fun forceRefreshNative()
    private external fun saveBackgroundStateForTestNative()
    private external fun captureDisplayHashNative(): Long
    private external fun setRedrawFlagForTestNative(enabled: Boolean)
    private external fun isRedrawFlagSetForTestNative(): Boolean
    private external fun runExtremeGraphTouchStressNative(iterations: Int): Boolean
    private external fun restoreSanitizesInvalidGraphBoundsNative(): Boolean
    private external fun resetRuntimeNative()
    private external fun sendSimFunctionNative(funcId: Int)
    private external fun sendSimKeyNative(keyId: String, isFn: Boolean, isRelease: Boolean)
    private external fun beginSimFunctionNative(funcId: Int): Boolean
    private external fun beginMainActivityKeySequenceNative(keyCode: Int): Boolean
    private external fun backgroundSaveKeepsInjectedDisplayBufferForTestNative(): Boolean
    private external fun injectDeterministicDisplayBufferForTestNative(): Long
    private external fun setNextLoadProgramFdNative(fd: Int)
    private external fun clearLoadProgramFdOverrideNative()
    private external fun isSimFunctionRunningNative(): Boolean
    private external fun snapshotStateNative(): IntArray
    private external fun getXRegisterTypeNative(): Int
}
