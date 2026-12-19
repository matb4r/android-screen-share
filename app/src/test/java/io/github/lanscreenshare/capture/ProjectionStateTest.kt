package io.github.lanscreenshare.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectionStateTest {
    @Test
    fun preservesNativeTabletResolutionInBothOrientations() {
        assertEquals(CaptureSize(2304, 1440), CaptureSize.from(2304, 1440))
        assertEquals(CaptureSize(1440, 2304), CaptureSize.from(1440, 2304))
    }

    @Test
    fun fitsLargerCapturesAndRoundsOddDimensionsDown() {
        assertEquals(CaptureSize(2304, 1440), CaptureSize.from(2560, 1600))
        assertEquals(CaptureSize(1440, 2304), CaptureSize.from(1600, 2560))
        assertEquals(CaptureSize(800, 600), CaptureSize.from(801, 601))
    }
}
