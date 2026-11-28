package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TemporalFrameChangeAnalyzerTest {

    @Test
    fun identicalFramesHaveZeroChange() {
        val frame = IntArray(64) { (it * 3) % 256 }
        assertEquals(0.0, TemporalFrameChangeAnalyzer.meanAbsoluteDifference(frame, frame.copyOf()), 0.0001)
    }

    @Test
    fun maximumBlackToWhiteChangeIsOne() {
        val black = IntArray(16) { 0 }
        val white = IntArray(16) { 255 }
        assertEquals(1.0, TemporalFrameChangeAnalyzer.meanAbsoluteDifference(black, white), 0.0001)
    }

    @Test
    fun rejectsMismatchedOrOutOfRangeSamples() {
        assertThrows(IllegalArgumentException::class.java) {
            TemporalFrameChangeAnalyzer.meanAbsoluteDifference(intArrayOf(0), intArrayOf())
        }
        assertThrows(IllegalArgumentException::class.java) {
            TemporalFrameChangeAnalyzer.meanAbsoluteDifference(intArrayOf(256), intArrayOf(0))
        }
    }
}
