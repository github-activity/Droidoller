package dev.droidoller.core

import kotlin.math.roundToInt
import kotlin.math.pow
import kotlin.math.sqrt

/** Switch-style reports carried over Classic Bluetooth HID. Android adds the report ID. */
class SwitchHid(private val serial: ByteArray) {
    private val simple = ByteArray(11)
    private val full = ByteArray(48)
    private val reply = ByteArray(49)
    private var lights = 0
    private var vibration = false
    private var imuEnabled = false
    private var lastImuSample = MotionSample()
    private var neutralImuReports = 0
    var inputId = SIMPLE
        private set
    val streamsMotion get() = inputId == FULL && imuEnabled

    init { require(serial.size == 6) }

    data class HostResult(val rumble: Int? = null, val reply: ByteArray? = null, val mixedRumble: Int? = rumble)

    fun input(
        id: Int, state: PadState, battery: Int, nowMillis: Long, nowMicros: Long = nowMillis * 1_000,
    ): ByteArray? = when (id) {
        SIMPLE -> simple.apply { writeSimple(this, state) }
        FULL -> full.apply {
            writeState(this, state, battery, nowMillis)
            writeMotion(this, state.bluetoothMotion, nowMicros)
        }
        else -> null
    }

    fun receive(id: Int, data: ByteArray, state: PadState, battery: Int, nowMillis: Long): HostResult? {
        if (id != COMMAND && id != RUMBLE || data.size !in (if (id == COMMAND) 10 else 9)..48) return null
        if (id == RUMBLE) return if (vibration) rumbleResult(data) else HostResult()

        val command = data[9].toInt() and 0xff
        val arg = data.getOrNull(10)?.toInt()?.and(0xff)
        reply.fill(0)
        writeState(reply, state, battery, nowMillis)
        reply[13] = command.toByte()
        val ack = when (command) {
            0x00 -> 0x80 // Controller state
            0x02 -> {
                reply[14] = 3 // Firmware major
                reply[15] = 0x48
                reply[16] = 3 // Pro controller layout
                reply[17] = 2
                serial.copyInto(reply, 18)
                reply[24] = 1
                0x82
            }
            0x03 -> if (arg == SIMPLE || arg == FULL) {
                inputId = arg
                0x80
            } else 0
            0x04 -> 0x83 // Trigger elapsed time
            0x08 -> if (arg != null) 0x80 else 0 // Shipment state
            0x10 -> if (readFlash(data)) 0x90 else 0
            0x30 -> if (arg != null) {
                lights = arg
                0x80
            } else 0
            0x31 -> {
                reply[14] = lights.toByte()
                0xb0
            }
            0x38 -> if (arg != null) 0x80 else 0 // Home LED
            0x40 -> if (arg == 0 || arg == 1) {
                imuEnabled = arg == 1
                if (!imuEnabled) neutralImuReports = 0
                0x80
            } else 0
            0x41 -> if (arg != null) 0x80 else 0 // Virtual sensor uses the factory calibration scales.
            0x48 -> if (arg == 0 || arg == 1) {
                vibration = arg == 1
                0x80
            } else 0
            else -> 0
        }
        reply[12] = ack.toByte()
        return when {
            command == 0x48 && arg == 0 -> HostResult(0, reply)
            vibration -> rumbleResult(data, reply)
            else -> HostResult(reply = reply)
        }
    }

    private fun readFlash(data: ByteArray): Boolean {
        if (data.size < 15) return false
        val count = data[14].toInt() and 0xff
        if (count !in 1..29) return false
        var address = 0L
        for (i in 0..3) address = address or ((data[10 + i].toLong() and 0xff) shl (i * 8))
        if (address + count > 0x80000) return false
        data.copyInto(reply, 14, 10, 15)
        for (i in 0 until count) {
            val offset = address.toInt() + i
            reply[19 + i] = when (offset) {
                in 0x6020..0x6037 -> imuCalibration[offset - 0x6020]
                in 0x603d..0x604e -> stickCalibration[offset - 0x603d]
                in 0x6050..0x605b -> colors[(offset - 0x6050) / 3]
                else -> 0xff.toByte()
            }
        }
        return true
    }

    private fun writeSimple(out: ByteArray, state: PadState) {
        out[0] = buttons(state, simpleButtons)
        out[1] = buttons(state, simpleSystem)
        val x = (if (state.pressed(Button.RIGHT)) 1 else 0) - (if (state.pressed(Button.LEFT)) 1 else 0)
        val y = (if (state.pressed(Button.DOWN)) 1 else 0) - (if (state.pressed(Button.UP)) 1 else 0)
        out[2] = hat[(y + 1) * 3 + x + 1]
        axis16(out, 3, state.lx)
        axis16(out, 5, -state.ly)
        axis16(out, 7, state.rx)
        axis16(out, 9, -state.ry)
    }

    private fun writeState(out: ByteArray, state: PadState, battery: Int, time: Long) {
        out[0] = (time / 5L).toByte()
        val level = when (battery) {
            0xef, 5 -> 8
            0xee -> 7
            in 1..4 -> (battery - 1) * 2
            else -> 0
        }
        out[1] = (level shl 4).toByte()
        out[2] = buttons(state, rightButtons)
        out[3] = buttons(state, sharedButtons)
        out[4] = buttons(state, leftButtons)
        pair12(out, 5, axis12(state.lx), axis12(state.ly))
        pair12(out, 8, axis12(state.rx), axis12(state.ry))
        out[11] = if (vibration) 0x70 else 0
    }

    private fun axis16(out: ByteArray, at: Int, axis: Float) {
        val value = ((axis.coerceIn(-1f, 1f) + 1f) * 32767.5f).roundToInt()
        put16(out, at, value)
    }

    private fun writeMotion(out: ByteArray, motion: MotionHistory?, nowMicros: Long) {
        if (imuEnabled && motion != null && nowMicros - motion.newest.micros in 0L..50_000L) {
            writeImu(out, 12, motion.newest)
            writeImu(out, 24, motion.previous)
            writeImu(out, 36, motion.oldest)
            lastImuSample = motion.newest
            neutralImuReports = 4
        } else if (imuEnabled && neutralImuReports > 0) {
            // SDL ignores reports with all-zero acceleration. Send real zero-rate
            // samples so a game that holds the last rate can stop its camera.
            writeImu(out, 12, lastImuSample, stationary = true)
            out.copyInto(out, 24, 12, 24)
            out.copyInto(out, 36, 12, 24)
            neutralImuReports--
        } else {
            out.fill(0, fromIndex = 12)
        }
    }

    private fun writeImu(out: ByteArray, at: Int, sample: MotionSample, stationary: Boolean = false) {
        // Convert DSU screen coordinates to Pro Controller X toward the triggers,
        // Y toward the left, and Z out of the face.
        val x = imuValue(-sample.az, ACCEL_COUNTS_PER_G)
        val y = imuValue(-sample.ax, ACCEL_COUNTS_PER_G)
        val z = imuValue(-sample.ay, ACCEL_COUNTS_PER_G)
        put16(out, at, x)
        put16(out, at + 2, y)
        put16(out, at + 4, if (stationary && (x or y or z) == 0) ACCEL_COUNTS_PER_G.toInt() else z)
        put16(out, at + 6, if (stationary) 0 else imuValue(sample.roll, GYRO_COUNTS_PER_DPS))
        put16(out, at + 8, if (stationary) 0 else imuValue(-sample.pitch, GYRO_COUNTS_PER_DPS))
        put16(out, at + 10, if (stationary) 0 else imuValue(sample.yaw, GYRO_COUNTS_PER_DPS))
    }

    private fun imuValue(value: Float, scale: Float) =
        if (value.isFinite()) (value * scale).coerceIn(-32768f, 32767f).roundToInt() else 0

    private fun axis12(value: Float) = CENTER + (value.coerceIn(-1f, 1f) * THROW).roundToInt()

    companion object {
        const val SIMPLE = 0x3f
        const val FULL = 0x30
        const val REPLY = 0x21
        const val COMMAND = 0x01
        const val RUMBLE = 0x10
        private const val CENTER = 2048
        private const val THROW = 1792
        private const val ACCEL_CALIBRATION = 16384
        private const val GYRO_CALIBRATION = 13371
        private const val ACCEL_COUNTS_PER_G = ACCEL_CALIBRATION / 4f
        private const val GYRO_COUNTS_PER_DPS = GYRO_CALIBRATION / 936f
        private val hat = byteArrayOf(7, 0, 1, 6, 8, 2, 5, 4, 3)
        private val simpleButtons = arrayOf(Button.SOUTH, Button.EAST, Button.WEST, Button.NORTH,
            Button.L, Button.R, Button.ZL, Button.ZR)
        private val simpleSystem = arrayOf(Button.MINUS, Button.PLUS, Button.L3, Button.R3, Button.HOME, Button.CAPTURE)
        private val rightButtons = arrayOf(Button.WEST, Button.NORTH, Button.SOUTH, Button.EAST,
            null, null, Button.R, Button.ZR)
        private val sharedButtons = arrayOf(Button.MINUS, Button.PLUS, Button.R3, Button.L3,
            Button.HOME, Button.CAPTURE)
        private val leftButtons = arrayOf(Button.DOWN, Button.UP, Button.RIGHT, Button.LEFT,
            null, null, Button.L, Button.ZL)

        private val stickCalibration = ByteArray(18).apply {
            pair12(this, 0, THROW, THROW)
            pair12(this, 3, CENTER, CENTER)
            pair12(this, 6, THROW, THROW)
            pair12(this, 9, CENTER, CENTER)
            pair12(this, 12, THROW, THROW)
            pair12(this, 15, THROW, THROW)
        }
        private val colors = byteArrayOf(0x29, 0x12, 0x29, 0x29)
        private val imuCalibration = ByteArray(24).apply {
            for (axis in 0..2) {
                put16(this, 6 + axis * 2, ACCEL_CALIBRATION)
                put16(this, 18 + axis * 2, GYRO_CALIBRATION)
            }
        }

        // Standard HID gamepad controls for simple reports; vendor reports for the Switch driver.
        fun descriptor() = intArrayOf(
            0x05, 1, 0x09, 5, 0xa1, 1, 0x85, SIMPLE,
            0x05, 9, 0x19, 1, 0x29, 14, 0x15, 0, 0x25, 1, 0x75, 1, 0x95, 14, 0x81, 2,
            0x75, 1, 0x95, 2, 0x81, 3,
            0x05, 1, 0x09, 0x39, 0x15, 0, 0x25, 7, 0x35, 0, 0x46, 0x3b, 1,
            0x65, 0x14, 0x75, 4, 0x95, 1, 0x81, 0x42, 0x65, 0, 0x75, 4, 0x95, 1, 0x81, 3,
            0x09, 0x30, 0x09, 0x31, 0x09, 0x33, 0x09, 0x34, 0x15, 0, 0x27, 0xff, 0xff, 0, 0,
            0x35, 0, 0x47, 0, 0, 0, 0, 0x75, 16, 0x95, 4, 0x81, 2,
            0x06, 0, 0xff, 0x15, 0, 0x26, 0xff, 0, 0x75, 8,
            0x85, FULL, 0x09, 1, 0x95, 48, 0x81, 2,
            0x85, REPLY, 0x09, 2, 0x95, 49, 0x81, 2,
            0x85, COMMAND, 0x09, 3, 0x95, 48, 0x91, 2,
            0x85, RUMBLE, 0x09, 4, 0x95, 48, 0x91, 2,
            0xc0,
        ).map(Int::toByte).toByteArray()

        private fun buttons(state: PadState, buttons: Array<out Button?>): Byte {
            var mask = 0
            for (i in buttons.indices) {
                val button = buttons[i]
                if (button != null && state.pressed(button)) mask = mask or (1 shl i)
            }
            return mask.toByte()
        }

        private fun pair12(out: ByteArray, at: Int, x: Int, y: Int) {
            out[at] = x.toByte()
            out[at + 1] = ((x shr 8) or (y shl 4)).toByte()
            out[at + 2] = (y shr 4).toByte()
        }

        private fun put16(out: ByteArray, at: Int, value: Int) {
            out[at] = value.toByte()
            out[at + 1] = (value shr 8).toByte()
        }

        private val amplitudes = IntArray(128) { code ->
            val value = when (code) {
                0 -> 0.0
                1 -> .007843
                in 2..15 -> .011823 * 2.0.pow((code - 2) / 4.0)
                in 16..31 -> 2.0.pow(code / 16.0) / 17
                else -> 2.0.pow(code / 32.0) / 8.7
            }
            (value * 255).roundToInt().coerceIn(0, 255)
        }

        private fun rumbleResult(data: ByteArray, reply: ByteArray? = null): HostResult {
            var strongest = 0
            var power = 0
            for (start in 1..5 step 4) {
                // Some hosts pad unused actuator data with zeroes.
                if ((data[start].toInt() or data[start + 1].toInt() or
                    data[start + 2].toInt() or data[start + 3].toInt()) == 0) continue
                val high = (data[start + 1].toInt() and 0xff) shr 1
                val low = (((data[start + 3].toInt() and 0xff) - 0x40) * 2 +
                    ((data[start + 2].toInt() and 0x80) shr 7)).coerceIn(0, 127)
                val highLevel = amplitudes[high]
                val lowLevel = amplitudes[low]
                strongest = maxOf(strongest, highLevel, lowLevel)
                power += highLevel * highLevel + lowLevel * lowLevel
            }
            val mixed = sqrt(power.toDouble()).roundToInt().coerceAtMost(255)
            return HostResult(strongest, reply, mixed)
        }
    }
}
