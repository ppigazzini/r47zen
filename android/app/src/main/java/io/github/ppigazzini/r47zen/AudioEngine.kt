package io.github.ppigazzini.r47zen

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import io.github.ppigazzini.r47zen.core.model.ShellSettings
import java.util.concurrent.LinkedBlockingQueue

object AudioEngine {
    private const val TAG = "R47Audio"

    // beeperVolume runs 0 to 100, and a full-volume beep peaks at 16384, half
    // of Short's range, so the square wave never clips.
    private const val MAX_BEEPER_VOLUME = ShellSettings.MAX_BEEPER_VOLUME
    private const val FULL_VOLUME_AMPLITUDE = 16384
    private const val MILLIS_PER_SECOND = 1000

    // A note holds the calculator thread for its length, so the queue stays near empty and the cap
    // is only a bound on what a stalled audio device can hold back.
    internal const val MAX_QUEUED_TONES = 64

    private val audioQueue = LinkedBlockingQueue<Long>(MAX_QUEUED_TONES)

    @Volatile
    private var audioThread: Thread? = null

    // The settings' defaults until syncAudioSettings brings the stored ones.
    @Volatile
    private var isBeeperEnabled = ShellSettings.DEFAULT_BEEPER_ENABLED

    @Volatile
    private var beeperVolume = ShellSettings.DEFAULT_BEEPER_VOLUME

    @Volatile
    private var runningCheck: () -> Boolean = { false }

    fun updateSettings(enabled: Boolean, volume: Int) {
        isBeeperEnabled = enabled
        beeperVolume = volume.coerceIn(0, MAX_BEEPER_VOLUME)
    }

    @Synchronized
    fun start(shouldKeepRunning: () -> Boolean) {
        runningCheck = shouldKeepRunning
        if (audioThread?.isAlive == true) {
            return
        }
        // What queued while no thread played, a program that ran on behind a stopped
        // Activity, belongs to a moment past: a new thread starts with none of it.
        audioQueue.clear()

        audioThread = Thread {
            Log.i(TAG, "Starting Audio Thread (Zero-GC)...")
            val sampleRate = 44100
            // Build the AudioTrack inside a guard: on a device where the config
            // is unsupported, build() throws, and outside a try/catch that would
            // propagate to the thread's uncaught handler and crash the process.
            // A failed beeper must not take the app down.
            val audioTrack = try {
                val minBufSize = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBufSize, 4096))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (error: Exception) {
                Log.e(TAG, "Failed to create AudioTrack; beeper disabled for this session", error)
                clearThreadHandleIfCurrent()
                return@Thread
            }

            val bufferSize = 48000
            val buffer = ShortArray(bufferSize)

            try {
                while (runningCheck()) {
                    val packed = audioQueue.take()
                    if (!runningCheck()) {
                        break
                    }

                    val frequency = (packed shr 32).toInt()
                    val durationMs = (packed and 0xFFFFFFFF).toInt()
                    val amplitude: Short =
                        (beeperVolume * FULL_VOLUME_AMPLITUDE / MAX_BEEPER_VOLUME).toShort()
                    val noteSamples = noteSampleCount(durationMs, sampleRate)
                    val actualSamples = minOf(noteSamples, bufferSize)
                    val period = if (frequency > 0) sampleRate / frequency else 0

                    if (period > 0) {
                        for (index in 0 until actualSamples) {
                            var sample = if ((index % period) < (period / 2)) {
                                amplitude
                            } else {
                                (-amplitude).toShort()
                            }

                            val rampSamples = 88
                            if (index < rampSamples) {
                                sample = (sample * index / rampSamples).toShort()
                            } else if (index > noteSamples - rampSamples) {
                                sample = (sample * (noteSamples - index) / rampSamples).toShort()
                            }
                            buffer[index] = sample
                        }
                    } else {
                        for (index in 0 until actualSamples) {
                            buffer[index] = 0
                        }
                    }

                    playNote(audioTrack, buffer, actualSamples)
                }
            } catch (_: InterruptedException) {
            } catch (error: Exception) {
                Log.e(TAG, "Audio thread error", error)
            } finally {
                try {
                    audioTrack.stop()
                    audioTrack.release()
                } catch (_: Exception) {
                }
                Log.i(TAG, "Audio Thread stopped.")
                clearThreadHandleIfCurrent()
            }
        }.apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    /**
     * Play one note whole, whatever its length and the output's buffer. A playing track is silent
     * until its buffer is full, so a note shorter than the buffer sounds only because stop() plays
     * out what was written. The stopped track takes what fits before play(), so that the note does
     * not start from an empty buffer; the rest waits for room.
     */
    private fun playNote(track: AudioTrack, samples: ShortArray, count: Int) {
        val primed = maxOf(0, track.write(samples, 0, count))
        track.play()
        if (primed < count) {
            track.write(samples, primed, count - primed)
        }
        track.stop()
    }

    // Clear the handle only if it still points at the calling thread, so a thread
    // finishing its teardown never clobbers a replacement start() already
    // installed. Not @Synchronized: it runs on the audio thread while stop()/
    // start() hold the object monitor, and the identity check keeps it safe.
    private fun clearThreadHandleIfCurrent() {
        if (audioThread === Thread.currentThread()) {
            audioThread = null
        }
    }

    @Synchronized
    fun stop() {
        audioQueue.clear()
        // Drop the handle as well as interrupting: a subsequent start() then sees
        // no thread and spawns a fresh one, instead of observing the still-alive
        // dying thread and skipping the spawn (which left the beeper dead for the
        // session). The dying thread's identity-checked self-clear will not touch
        // the replacement.
        audioThread?.interrupt()
        audioThread = null
    }

    /** A run ended: what it queued and has not started playing would outlast it. */
    fun clearQueuedTones() {
        audioQueue.clear()
    }

    internal fun queuedToneCount(): Int = audioQueue.size

    internal fun noteSampleCount(durationMs: Int, sampleRate: Int): Int =
        durationMs * sampleRate / MILLIS_PER_SECOND

    fun playTone(milliHz: Int, durationMs: Int) {
        if (!isBeeperEnabled || milliHz <= 0) {
            return
        }

        val frequency = maxOf(1, milliHz / 1000)
        val packed = (frequency.toLong() shl 32) or (durationMs.toLong() and 0xFFFFFFFF)
        audioQueue.offer(packed)
    }
}
