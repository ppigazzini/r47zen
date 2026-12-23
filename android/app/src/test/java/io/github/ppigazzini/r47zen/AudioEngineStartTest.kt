package io.github.ppigazzini.r47zen

import android.media.AudioTrack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * An `AudioTrack` that sounds by the rule its reference gives a streaming track: a playing one
 * sounds nothing until its buffer is full, and a stopped one plays out what it holds. A write to a
 * stopped track takes what fits and does not block; a write to a playing one takes everything,
 * since a full buffer drains.
 */
@Implements(AudioTrack::class)
class StreamingAudioTrackShadow : ShadowAudioTrack() {
    private val held = ArrayDeque<Short>()
    private var isPlaying = false

    @Implementation(methodName = "native_start")
    fun startTrack() {
        heldAtStart.add(held.size)
        isPlaying = true
        soundIfFull()
    }

    @Implementation(methodName = "native_stop")
    fun stopTrack() {
        isPlaying = false
        sound()
    }

    // The parameters of AudioTrack's own native method, in its order.
    @Suppress("UnusedParameter")
    @Implementation(methodName = "native_write_short")
    fun writeSamples(samples: ShortArray, offset: Int, count: Int, format: Int, isBlocking: Boolean): Int {
        val taken = if (isPlaying) count else minOf(count, bufferSamples - held.size)
        held.addAll(samples.slice(offset until offset + taken))
        if (isPlaying) {
            soundIfFull()
        }
        return taken
    }

    private fun soundIfFull() {
        if (held.size >= bufferSamples) {
            sound()
        }
    }

    private fun sound() {
        heard.addAll(held)
        held.clear()
    }

    companion object {
        private const val WAIT_SECONDS = 5L

        @Volatile
        var bufferSamples = 0
        val heard = LinkedBlockingQueue<Short>()
        val heldAtStart = LinkedBlockingQueue<Int>()

        /** The next [count] samples heard, or fewer when the track stays silent. */
        fun awaitHeard(count: Int): List<Short> =
            generateSequence { heard.poll(WAIT_SECONDS, TimeUnit.SECONDS) }.take(count).toList()
    }
}

// The audio thread, which builds an AudioTrack: Robolectric stands in for it.
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [StreamingAudioTrackShadow::class])
class AudioEngineStartTest {
    @Before
    fun enableTheBeeper() {
        AudioEngine.stop()
        AudioEngine.updateSettings(true, 100)
        StreamingAudioTrackShadow.heard.clear()
        StreamingAudioTrackShadow.heldAtStart.clear()
    }

    @After
    fun stopTheThread() {
        AudioEngine.stop()
    }

    // With no audio thread, a program's tones only queue: the Activity was stopped, and a
    // running program goes on. They belong to a moment past, so a new thread plays none.
    @Test
    fun aNewAudioThread_playsNoToneQueuedBeforeIt() {
        repeat(5) { AudioEngine.playTone(440_000, 250) }

        AudioEngine.start { false }

        assertEquals(0, AudioEngine.queuedToneCount())
    }

    // 300 ms, as a Bluetooth output can ask for: longer than the note, so nothing fills it.
    @Test
    fun aNoteShorterThanTheBuffer_isHeardWhole() {
        StreamingAudioTrackShadow.bufferSamples = 13230
        AudioEngine.start { true }

        AudioEngine.playTone(440_000, 250)

        assertEquals(11025, StreamingAudioTrackShadow.awaitHeard(11025).size)
    }

    @Test
    fun aNoteLongerThanTheBuffer_isTheSameNote() {
        StreamingAudioTrackShadow.bufferSamples = 13230
        AudioEngine.start { true }
        AudioEngine.playTone(440_000, 250)
        val whole = StreamingAudioTrackShadow.awaitHeard(11025)

        StreamingAudioTrackShadow.bufferSamples = 4000
        AudioEngine.playTone(440_000, 250)

        assertEquals(whole, StreamingAudioTrackShadow.awaitHeard(11025))
    }

    // play() on an empty track leaves it waiting for data, and a note still playing out with it.
    @Test
    fun aNote_isInTheTrackBeforeItStarts() {
        StreamingAudioTrackShadow.bufferSamples = 4000
        AudioEngine.start { true }

        AudioEngine.playTone(440_000, 250)

        assertEquals(11025, StreamingAudioTrackShadow.awaitHeard(11025).size)
        assertEquals(listOf(4000), StreamingAudioTrackShadow.heldAtStart.toList())
    }
}
