package edu.git.gams

import edu.git.gams.audio.FskStreamDecoder
import edu.git.gams.audio.UltrasonicConfig
import edu.git.gams.audio.UltrasonicTransmitter
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class ExampleUnitTest {
    @Test
    fun ultrasonicRoundTrip_decodesWithOffsetAndNoise() {
        val transmitter = UltrasonicTransmitter()
        val expectedToken = "A7F9C20E"
        val burst = transmitter.synthesizeFskBurst(expectedToken)

        val leadSilence = ShortArray(317) { Random(42).nextInt(-80, 80).toShort() }
        val attenuated = ShortArray(burst.size) { i ->
            val noise = Random(i).nextInt(-60, 60)
            ((burst[i] * 0.05).toInt() + noise).toShort()
        }
        val stream = leadSilence + attenuated + ShortArray(1200)

        val decoder = FskStreamDecoder()
        var decoded: String? = null
        val chunkSize = 240
        var offset = 0
        while (offset < stream.size && decoded == null) {
            val end = minOf(offset + chunkSize, stream.size)
            val chunk = stream.copyOfRange(offset, end)
            decoded = decoder.feed(chunk, chunk.size)
            offset = end
        }

        assertEquals(expectedToken, decoded)
    }

    @Test
    fun ultrasonicRecoversInstantlyAfterFalsePreamble() {
        val transmitter = UltrasonicTransmitter()
        val expectedToken = "9C4E12B0"
        val burst = transmitter.synthesizeFskBurst(expectedToken)

        // Short false 18kHz pulse followed immediately by 30ms gap and then real burst
        val falsePulse = ShortArray(960) { i ->
            (sin(2.0 * PI * UltrasonicConfig.FREQ_PREAMBLE * i / UltrasonicConfig.SAMPLE_RATE) * 1500.0).toInt().toShort()
        }
        val gap = ShortArray(1440)
        val attenuated = ShortArray(burst.size) { i -> (burst[i] * 0.05).toInt().toShort() }
        val stream = falsePulse + gap + attenuated + ShortArray(1200)

        val decoder = FskStreamDecoder()
        var decoded: String? = null
        val chunkSize = 240
        var offset = 0
        while (offset < stream.size && decoded == null) {
            val end = minOf(offset + chunkSize, stream.size)
            val chunk = stream.copyOfRange(offset, end)
            decoded = decoder.feed(chunk, chunk.size)
            offset = end
        }

        assertEquals(expectedToken, decoded)
    }
}
