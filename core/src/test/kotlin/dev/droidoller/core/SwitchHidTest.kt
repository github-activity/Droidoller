package dev.droidoller.core

import org.junit.Assert.*
import org.junit.Test

class SwitchHidTest {
    private val hid = SwitchHid(bytes(0x02, 0x18, 0xab, 0x10, 0x20, 0x30))
    private val silent = bytes(0x00, 0x01, 0x40, 0x40, 0x00, 0x01, 0x40, 0x40)
    private val state = PadState(Button.EAST.bit or Button.ZL.bit or Button.UP.bit or Button.RIGHT.bit or
        Button.L3.bit or Button.CAPTURE.bit, lx = -.5f, ly = 1f, rx = .25f, ry = -1f)

    @Test fun simpleReportHasProLayoutHatAndUnsignedLittleEndianAxes() {
        assertEquals(0x3f, hid.inputId)
        assertArrayEquals(bytes(0x42, 0x24, 1, 0x00, 0x40, 0, 0, 0xff, 0x9f, 0xff, 0xff),
            hid.input(hid.inputId, state, 5, 0))
        assertArrayEquals(bytes(0, 0, 8, 0, 128, 0, 128, 0, 128, 0, 128),
            hid.input(hid.inputId, PadState(), 5, 0))
    }

    @Test fun fullReportKeepsTheSamePhysicalPositionsAndMatchesFactoryCalibration() {
        val ack = command(0x03, 0x30).reply!!
        assertEquals(0x80, ack[12].toInt() and 0xff)
        assertEquals(0x30, hid.inputId)
        val data = hid.input(hid.inputId, state, 5, 65)!!
        assertEquals(48, data.size)
        assertArrayEquals(bytes(13, 0x80, 8, 0x28, 0x86, 0x80, 0x04, 0xf0, 0xc0, 0x09, 0x10, 0),
            data.copyOfRange(0, 12))
        val flash = command(0x10, 0x3d, 0x60, 0, 0, 18).reply!!
        assertEquals(0x90, flash[12].toInt() and 0xff)
        assertArrayEquals(bytes(0x3d, 0x60, 0, 0, 18, 0, 7, 0x70, 0, 8, 0x80, 0, 7, 0x70),
            flash.copyOfRange(14, 28))
    }

    @Test fun deviceInfoAndFactoryFlashRepliesAllowDriverInitialization() {
        val info = command(0x02).reply!!
        assertEquals(49, info.size)
        assertArrayEquals(bytes(0x82, 2, 3, 0x48, 3, 2, 2, 0x18, 0xab, 0x10, 0x20, 0x30, 1, 0),
            info.copyOfRange(12, 26))
        val user = command(0x10, 0x10, 0x80, 0, 0, 22).reply!!
        assertTrue(user.copyOfRange(19, 41).all { it == 0xff.toByte() })
        assertEquals(0x80, command(0x30, 6).reply!![12].toInt() and 0xff)
        assertEquals(6, command(0x31).reply!![14].toInt())
    }

    @Test fun fullReportsCarryThreeSignedImuSamplesInProControllerCoordinates() {
        command(0x03, 0x30)
        val newest = MotionSample(25_000, ax = .25f, ay = -1f, az = .5f, pitch = 936f, yaw = -936f, roll = 936f)
        val previous = MotionSample(20_000, ax = 1f, ay = 0f)
        val oldest = MotionSample(15_000, ay = 0f, az = -1f)
        val active = state.copy(bluetoothMotion = MotionHistory(newest, previous, oldest))
        assertTrue(hid.input(0x30, active, 5, 26)!!.drop(12).all { it == 0.toByte() })
        assertEquals(0x80, command(0x40, 1).reply!![12].toInt() and 0xff)
        assertTrue(hid.streamsMotion)
        // Factory calibration produces 4096 counts/g and 13371 counts per 936 degrees/s.
        val expected = bytes(
            0, 0xf8, 0, 0xfc, 0, 0x10, 0x3b, 0x34, 0xc5, 0xcb, 0xc5, 0xcb,
            0, 0, 0, 0xf0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0x10, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        )
        assertArrayEquals(expected, hid.input(0x30, active, 5, 26)!!.copyOfRange(12, 48))
        assertArrayEquals(hid.input(0x3f, state, 5, 26)!!.copyOf(), hid.input(0x3f, active, 5, 26))
        assertArrayEquals(expected, hid.input(0x30, active, 5, 30)!!.copyOfRange(12, 48))
        assertEquals(0, command(0x40, 9).reply!![12].toInt())
        assertTrue(hid.streamsMotion)
        command(0x40, 0)
        assertFalse(hid.streamsMotion)
        assertTrue(hid.input(0x30, active, 5, 30)!!.drop(12).all { it == 0.toByte() })
    }

    @Test fun staleOrClearedMotionStopsGyroWithAnAccelerometerSample() {
        command(0x03, 0x30)
        command(0x40, 1)
        val upright = MotionSample(25_000, ay = 0f, az = -1f, pitch = 30f)
        val active = state.copy(bluetoothMotion = MotionHistory(upright))
        val rest = bytes(0, 0x10, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        assertTrue(hid.input(0x30, state, 5, 10)!!.drop(12).all { it == 0.toByte() })
        assertNotEquals(0, hid.input(0x30, active, 5, 25)!![20].toInt())
        assertArrayEquals(rest + rest + rest, hid.input(0x30, active, 5, 76)!!.copyOfRange(12, 48))
        repeat(3) { index ->
            val now = 92L + index * 16L
            assertArrayEquals(rest + rest + rest, hid.input(0x30, state, 5, now)!!.copyOfRange(12, 48))
        }
        assertTrue(hid.input(0x30, state, 5, 140)!!.drop(12).all { it == 0.toByte() })
        val resumed = active.copy(bluetoothMotion = MotionHistory(upright.copy(micros = 150_000)))
        assertNotEquals(0, hid.input(0x30, resumed, 5, 150)!![20].toInt())
        assertArrayEquals(rest + rest + rest, hid.input(0x30, state, 5, 166)!!.copyOfRange(12, 48))
    }

    @Test fun imuCalibrationMatchesTheSensorUnits() {
        val factory = command(0x10, 0x20, 0x60, 0, 0, 24).reply!!
        assertEquals(0x90, factory[12].toInt() and 0xff)
        assertArrayEquals(bytes(0, 0, 0, 0, 0, 0, 0, 0x40, 0, 0x40, 0, 0x40,
            0, 0, 0, 0, 0, 0, 0x3b, 0x34, 0x3b, 0x34, 0x3b, 0x34), factory.copyOfRange(19, 43))
        val user = command(0x10, 0x26, 0x80, 0, 0, 2).reply!!
        assertArrayEquals(bytes(0xff, 0xff), user.copyOfRange(19, 21))
    }

    @Test fun rumbleIsDecodedFromEitherMotorBandAndStopsOnNeutralOrDisable() {
        val strongHigh = bytes(0x00, 0xc9, 0x40, 0x40)
        val moderateLow = bytes(0x00, 0x01, 0xc0, 0x52)
        val report = bytes(0) + strongHigh + moderateLow
        assertNull(hid.receive(0x10, report, state, 5, 0)!!.rumble)
        command(0x48, 1)
        assertEquals(255, hid.receive(0x10, report, state, 5, 0)!!.rumble)
        val lowOnly = bytes(0) + silent.copyOfRange(0, 4) + moderateLow
        assertTrue(hid.receive(0x10, lowOnly, state, 5, 0)!!.rumble!! in 60..80)
        assertEquals(255, hid.receive(1, report + bytes(0x30, 1), state, 5, 0)!!.rumble)
        assertEquals(0, hid.receive(0x10, bytes(0) + silent, state, 5, 0)!!.rumble)
        assertEquals(0, hid.receive(0x10, ByteArray(9), state, 5, 0)!!.rumble)
        assertEquals(0, command(0x48, 0).rumble)
        assertNull(hid.receive(0x10, report, state, 5, 0)!!.rumble)
    }

    @Test fun malformedReportsLeaveTheInputModeAndRumbleUnchanged() {
        assertNull(hid.receive(0x10, ByteArray(8), state, 5, 0))
        assertNull(hid.receive(1, ByteArray(49), state, 5, 0))
        assertNull(hid.receive(0xff, ByteArray(30), state, 5, 0))
        assertEquals(0, command(0x03, 0x31).reply!![12].toInt())
        assertEquals(0, command(0x10, 0, 0, 0, 0, 30).reply!![12].toInt())
        assertEquals(0, command(0x10, 0xff, 0xff, 0xff, 0xff, 1).reply!![12].toInt())
        assertEquals(0x3f, hid.inputId)
    }

    @Test fun mixedRumbleCombinesBothMotorBandsAndClipsAtFullScale() {
        command(0x48, 1)
        // Switch table code 0x50 is about 0.273 at either frequency.
        val highOnly = bytes(0x00, 0x51, 0x40, 0x40)
        val lowOnly = bytes(0x00, 0x01, 0x40, 0x54)
        val bothBands = bytes(0x00, 0x51, 0x40, 0x54)
        val split = hid.receive(0x10, bytes(0) + highOnly + lowOnly, state, 5, 0)!!
        assertEquals(70, split.rumble)
        assertEquals(99, split.mixedRumble)
        val bothMotors = hid.receive(0x10, bytes(0) + bothBands + bothBands, state, 5, 0)!!
        assertEquals(70, bothMotors.rumble)
        assertEquals(140, bothMotors.mixedRumble)
        val full = bytes(0x00, 0xc9, 0x40, 0x72)
        assertEquals(255, hid.receive(0x10, bytes(0) + full + full, state, 5, 0)!!.mixedRumble)
        assertEquals(0, hid.receive(0x10, bytes(0) + silent, state, 5, 0)!!.mixedRumble)
        assertEquals(0, command(0x48, 0).mixedRumble)
    }

    @Test fun descriptorAdvertisesExactPayloadSizesForAllFiveReports() {
        val sizes = mutableMapOf<Pair<Int, Int>, Int>()
        val descriptor = SwitchHid.descriptor()
        var id = 0
        var bits = 0
        var count = 0
        var at = 0
        while (at < descriptor.size) {
            val item = descriptor[at++].toInt() and 0xff
            val length = if (item and 3 == 3) 4 else item and 3
            val value = if (length > 0) descriptor[at].toInt() and 0xff else 0
            when (item) {
                0x85 -> id = value
                0x75 -> bits = value
                0x95 -> count = value
                0x81, 0x91 -> sizes.merge(id to item, bits * count, Int::plus)
            }
            at += length
        }
        assertEquals(mapOf((0x3f to 0x81) to 88, (0x30 to 0x81) to 384, (0x21 to 0x81) to 392,
            (1 to 0x91) to 384, (0x10 to 0x91) to 384), sizes)
    }

    private fun command(vararg values: Int) =
        hid.receive(1, bytes(0) + silent + bytes(*values), state, 5, 0)!!

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
