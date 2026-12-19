package io.github.lanscreenshare.capture

import io.github.lanscreenshare.transport.ScreenEncodingSample
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StillFrameQualityTest {
    @Test
    fun waitsForConsecutiveSharpFramesThatWereActuallySent() {
        val still = StillFrameQuality()
        assertFalse(still.hasConverged(ScreenEncodingSample(5, 5, 250, 25_000, 15)))
        assertFalse(still.hasConverged(ScreenEncodingSample(6, 5, 265, 25_000, 15)))
        assertFalse(still.hasConverged(ScreenEncodingSample(6, 6, 265, 26_000, 15)))
        assertFalse(still.hasConverged(ScreenEncodingSample(7, 7, 306, 30_000, 15)))
        assertFalse(still.hasConverged(ScreenEncodingSample(8, 8, 321, 31_000, 15)))
        assertTrue(still.hasConverged(ScreenEncodingSample(9, 9, 335, 32_000, 15)))

        still.reset()
        assertFalse(still.hasConverged(ScreenEncodingSample(9, 9, 335, 32_000, 15)))
    }

    @Test
    fun usesSmallSentUpdatesWhenTheEncoderHasNoQualityTarget() {
        val still = StillFrameQuality()
        assertFalse(still.hasConverged(ScreenEncodingSample(10, 10, null, 30_000, null)))
        assertFalse(still.hasConverged(ScreenEncodingSample(11, 11, null, 30_700, null)))
        assertFalse(still.hasConverged(ScreenEncodingSample(11, 11, null, 30_700, null)))
        assertTrue(still.hasConverged(ScreenEncodingSample(12, 12, null, 31_300, null)))
    }
}
