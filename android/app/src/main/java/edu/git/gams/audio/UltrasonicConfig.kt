package edu.git.gams.audio

object UltrasonicConfig {
    const val SAMPLE_RATE = 48000

    // Near-ultrasonic frequency band (18.0 to 19.5 kHz) + 17.0 kHz ambient guard band
    const val FREQ_GUARD = 17000.0
    const val FREQ_PREAMBLE = 18000.0
    const val FREQ_BIT_0 = 18500.0
    const val FREQ_BIT_1 = 19000.0
    const val FREQ_STOP = 19500.0

    const val BIT_DURATION_MS = 25          // 1200 samples per bit
    const val PREAMBLE_DURATION_MS = 60     // 2880 samples sync pulse
    const val STEP_MS = 5                   // 240 samples sliding step (5x oversampling)
    const val PAUSE_BETWEEN_BURSTS_MS = 400L
}
