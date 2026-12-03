package edu.git.gams.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max

/**
 * Pure-Kotlin oversampled FSK stream decoder (shared between Android AudioRecord and unit tests).
 * Uses 5ms steps over a 25ms Goertzel window and an ambient 17 kHz guard band to adapt to room noise.
 */
internal class FskStreamDecoder {

    private val windowSamples = (UltrasonicConfig.SAMPLE_RATE * (UltrasonicConfig.BIT_DURATION_MS / 1000.0)).toInt()
    private val stepSamples = (UltrasonicConfig.SAMPLE_RATE * (UltrasonicConfig.STEP_MS / 1000.0)).toInt()
    private val stepsPerBit = (UltrasonicConfig.BIT_DURATION_MS / UltrasonicConfig.STEP_MS).coerceAtLeast(1)

    private val ringBuffer = ShortArray(windowSamples)
    private var filled = 0
    private var stepAccumulator = 0

    private enum class State { SEARCHING, IN_PREAMBLE, ALIGN_BIT_0, DECODING }
    private var state = State.SEARCHING
    private var preambleConfirmHits = 0
    private var silentBitStreak = 0
    private var stepsUntilSample = 0
    private val decodedBits = mutableListOf<Int>()

    fun feed(samples: ShortArray, count: Int): String? {
        for (i in 0 until count) {
            if (filled < windowSamples) {
                ringBuffer[filled++] = samples[i]
            } else {
                System.arraycopy(ringBuffer, 1, ringBuffer, 0, windowSamples - 1)
                ringBuffer[windowSamples - 1] = samples[i]
            }
            stepAccumulator++

            if (filled == windowSamples && stepAccumulator >= stepSamples) {
                stepAccumulator = 0
                val token = processWindow()
                if (token != null) return token
            }
        }
        return null
    }

    private fun processWindow(): String? {
        val eGuard = goertzelEnergy(ringBuffer, windowSamples, UltrasonicConfig.FREQ_GUARD)
        val ePreamble = goertzelEnergy(ringBuffer, windowSamples, UltrasonicConfig.FREQ_PREAMBLE)
        val e0 = goertzelEnergy(ringBuffer, windowSamples, UltrasonicConfig.FREQ_BIT_0)
        val e1 = goertzelEnergy(ringBuffer, windowSamples, UltrasonicConfig.FREQ_BIT_1)
        val eStop = goertzelEnergy(ringBuffer, windowSamples, UltrasonicConfig.FREQ_STOP)

        val floor = max(150.0, eGuard * 2.0)

        when (state) {
            State.SEARCHING -> {
                if (ePreamble > floor && ePreamble > e0 * 2.0 && ePreamble > e1 * 2.0) {
                    preambleConfirmHits++
                    if (preambleConfirmHits >= 2) {
                        state = State.IN_PREAMBLE
                        preambleConfirmHits = 0
                    }
                } else {
                    preambleConfirmHits = 0
                }
            }

            State.IN_PREAMBLE -> {
                val bitMax = max(e0, e1)
                if ((e0 > ePreamble || e1 > ePreamble) && bitMax > floor * 0.5) {
                    // Valid falling edge into Bit 0: wait 2 steps (~10ms) to center on Bit 0
                    decodedBits.clear()
                    silentBitStreak = 0
                    stepsUntilSample = 2
                    state = State.ALIGN_BIT_0
                } else if (ePreamble < floor * 0.4 && bitMax < floor * 0.4) {
                    // False trigger or ended burst into silence -> abort immediately so next burst isn't missed
                    reset()
                }
            }

            State.ALIGN_BIT_0 -> {
                stepsUntilSample--
                if (stepsUntilSample <= 0) {
                    decodedBits.add(if (e1 > e0) 1 else 0)
                    stepsUntilSample = stepsPerBit
                    state = State.DECODING
                }
            }

            State.DECODING -> {
                stepsUntilSample--
                if (stepsUntilSample <= 0) {
                    stepsUntilSample = stepsPerBit

                    val bitEnergyMax = max(e0, e1)
                    if (eStop > floor && eStop > bitEnergyMax * 1.8 && decodedBits.size >= 72) {
                        val token = parseBitsToToken(decodedBits)
                        reset()
                        if (token != null) return token
                        return null
                    }

                    if (bitEnergyMax < floor * 0.25) {
                        silentBitStreak++
                        if (silentBitStreak >= 2) {
                            reset()
                            return null
                        }
                    } else {
                        silentBitStreak = 0
                    }

                    decodedBits.add(if (e1 > e0) 1 else 0)
                    if (decodedBits.size == 72) {
                        val token = parseBitsToToken(decodedBits)
                        if (token != null) {
                            reset()
                            return token
                        }
                    } else if (decodedBits.size > 76) {
                        reset()
                    }
                }
            }
        }
        return null
    }

    private fun reset() {
        state = State.SEARCHING
        preambleConfirmHits = 0
        silentBitStreak = 0
        decodedBits.clear()
        stepsUntilSample = 0
    }

    private fun parseBitsToToken(bits: List<Int>): String? {
        if (bits.size < 72) return null
        val bytes = IntArray(9)
        for (i in 0 until 9) {
            var b = 0
            for (j in 0 until 8) {
                b = (b shl 1) or bits[i * 8 + j]
            }
            bytes[i] = b
        }

        var calculatedChecksum = 0
        val tokenChars = StringBuilder(8)
        for (i in 0 until 8) {
            val byteVal = bytes[i]
            val ch = byteVal.toChar()
            if (!ch.isLetterOrDigit()) return null
            calculatedChecksum = (calculatedChecksum + byteVal) and 0xFF
            tokenChars.append(ch)
        }

        return if (calculatedChecksum == bytes[8]) tokenChars.toString() else null
    }

    private fun goertzelEnergy(buffer: ShortArray, numSamples: Int, targetFreq: Double): Double {
        val sampleRate = UltrasonicConfig.SAMPLE_RATE.toDouble()
        val k = (0.5 + ((numSamples.toDouble() * targetFreq) / sampleRate)).toInt()
        val omega = (2.0 * PI * k) / numSamples.toDouble()
        val coeff = 2.0 * cos(omega)

        var q0: Double
        var q1 = 0.0
        var q2 = 0.0

        for (i in 0 until numSamples) {
            q0 = coeff * q1 - q2 + buffer[i]
            q2 = q1
            q1 = q0
        }

        return (q1 * q1 + q2 * q2 - q1 * q2 * coeff) / numSamples
    }
}

class UltrasonicReceiver {

    private var audioRecord: AudioRecord? = null
    @Volatile
    private var isListening = false
    private var listenJob: Job? = null

    @SuppressLint("MissingPermission")
    fun startListening(
        scope: CoroutineScope,
        onTokenDecoded: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isListening) return

        val minBufSize = AudioRecord.getMinBufferSize(
            UltrasonicConfig.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.UNPROCESSED,
                UltrasonicConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBufSize * 2
            )
        } catch (_: Exception) {
            AudioRecord(
                MediaRecorder.AudioSource.DEFAULT,
                UltrasonicConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBufSize * 2
            )
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            try { record.release() } catch (_: Exception) {}
            onError("Microphone could not be initialized.")
            return
        }

        audioRecord = record
        record.startRecording()
        isListening = true

        val stepSamples = (UltrasonicConfig.SAMPLE_RATE * (UltrasonicConfig.STEP_MS / 1000.0)).toInt()
        val readBuffer = ShortArray(stepSamples)
        val decoder = FskStreamDecoder()

        listenJob = scope.launch(Dispatchers.Default) {
            try {
                while (isActive && isListening) {
                    val read = record.read(readBuffer, 0, stepSamples)
                    if (read <= 0) continue

                    val token = decoder.feed(readBuffer, read)
                    if (token != null) {
                        isListening = false
                        withContext(Dispatchers.Main) {
                            onTokenDecoded(token)
                        }
                        break
                    }
                }
            } finally {
                try { record.stop() } catch (_: Exception) {}
                try { record.release() } catch (_: Exception) {}
                if (audioRecord === record) {
                    audioRecord = null
                }
            }
        }
    }

    fun stopListening() {
        isListening = false
        try {
            audioRecord?.stop()
        } catch (_: Exception) {}
        listenJob?.cancel()
        listenJob = null
    }
}
