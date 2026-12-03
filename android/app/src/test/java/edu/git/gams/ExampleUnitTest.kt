package edu.git.gams

import edu.git.gams.audio.FskStreamDecoder
import edu.git.gams.audio.UltrasonicTransmitter
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class ExampleUnitTest {
    @Test
    fun ultrasonicRoundTrip_decodesWithOffsetAndNoise() {
        val transmitter = UltrasonicTransmitter()
        val expectedToken = "A7F9C20E"
        val burst = transmitter.synthesizeFskBurst(expectedToken)

        // Simulate realistic classroom attenuation (5% amplitude), asynchronous offset, and background noise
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
}
