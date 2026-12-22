package dev.droidoller.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GyroTest {
    @Test fun stationaryCalibrationCapturesDeviceAxisBias() {
        val calibration = GyroCalibration()
        val bias = GyroVector(.5f, -.25f, 1f)
        for (i in 1L..100L) calibration.sample(bias, i * 10_000)
        assertNull(calibration.bias())
        calibration.sample(bias, 1_010_000)
        assertEquals(bias, calibration.bias())
    }

    @Test fun motionAndGapsInvalidateCalibration() {
        val moved = GyroCalibration()
        val interrupted = GyroCalibration()
        for (i in 1L..125L) {
            moved.sample(if (i == 24L) GyroVector(y = 2f) else GyroVector(), i * 10_000)
            if (i !in 25L..40L) interrupted.sample(GyroVector(), i * 10_000)
        }
        assertNull(moved.bias())
        assertNull(interrupted.bias())
    }

    @Test fun sensitivityScalesEachAxisAfterCalibration() {
        val filter = GyroFilter()
        val bias = GyroVector(.5f, -.25f, 1f)
        filter.reset(bias)
        assertEquals(GyroVector(), filter.sample(bias, 1_000, 6f, 0))
        assertEquals(GyroVector(3f, -6f, 9f), filter.sample(GyroVector(1f, -1.25f, 2.5f), 6_000, 6f, 0))
        filter.reset(GyroVector())
        assertEquals(bias, filter.sample(bias, 11_000, 1f, 0))
    }

    @Test fun smoothingDependsOnElapsedTimeAndDoesNotCarryAcrossLongGaps() {
        val filter = GyroFilter()
        filter.sample(GyroVector(), 1_000, 1f, 10)
        val input = GyroVector(x = 20f)
        val halfway = filter.sample(input, 6_000, 1f, 10)
        assertEquals(7.8694f, halfway.x, .0001f)
        assertEquals(12.6424f, filter.sample(input, 11_000, 1f, 10).x, .0001f)
        assertEquals(input, filter.sample(input, 70_000, 1f, 10))
    }
}
