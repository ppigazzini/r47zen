package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.model.CalculatorWatchdog
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Locks that a calculator that answers is left alone, one silent past the threshold is offered a
 * restart once, and one that answers again is watched afresh.
 */
class CalculatorWatchdogTest {
    private var unansweredMs = 0L
    private var offers = 0
    private val watchdog = CalculatorWatchdog(
        unansweredMs = { unansweredMs },
        offerRestart = { offers++ },
        thresholdMs = 10_000L,
    )

    @Test
    fun aCalculatorThatAnswers_isLeftAlone() {
        unansweredMs = 9_999L

        watchdog.check()

        assertEquals(0, offers)
    }

    // A program's SOLVE or INT that never converges, or a provider that never answers
    // a running program's read, which no key stops.
    @Test
    fun aCalculatorSilentPastTheThreshold_isOfferedARestartOnce() {
        unansweredMs = 10_000L
        watchdog.check()
        unansweredMs = 25_000L
        watchdog.check()

        assertEquals(1, offers)
    }

    @Test
    fun aCalculatorThatAnswersAgain_isWatchedAfresh() {
        unansweredMs = 12_000L
        watchdog.check()
        unansweredMs = 0L
        watchdog.check()
        unansweredMs = 11_000L
        watchdog.check()

        assertEquals(2, offers)
    }
}
