package dev.droidoller.core

import kotlin.math.abs
import kotlin.math.exp

/** Angular velocity in degrees per second, before applying screen rotation. */
data class GyroVector(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    val isFinite get() = x.isFinite() && y.isFinite() && z.isFinite()
    internal val peak get() = maxOf(abs(x), abs(y), abs(z))

    internal operator fun plus(other: GyroVector) = GyroVector(x + other.x, y + other.y, z + other.z)
    internal operator fun minus(other: GyroVector) = GyroVector(x - other.x, y - other.y, z - other.z)
    internal operator fun times(gain: Float) = GyroVector(x * gain, y * gain, z * gain)
}

/** Collects at least one uninterrupted second of still gyro data. */
class GyroCalibration {
    private var first: GyroVector? = null
    private var startMicros = 0L
    private var lastMicros = 0L
    private var count = 0
    private var sum = GyroVector()
    private var moved = false

    fun sample(value: GyroVector, micros: Long) {
        if (moved || micros <= lastMicros) return
        val reference = first ?: value.also {
            first = it
            startMicros = micros
        }
        if (!value.isFinite || value.peak > 3f || (value - reference).peak > 1.5f ||
            lastMicros != 0L && micros - lastMicros > 100_000L) {
            moved = true
            return
        }
        sum += value
        count++
        lastMicros = micros
    }

    fun bias(): GyroVector? =
        if (!moved && count >= 25 && lastMicros - startMicros >= 1_000_000L) sum * (1f / count)
        else null
}

class GyroFilter {
    private var bias = GyroVector()
    private var filtered = GyroVector()
    private var lastMicros = 0L

    fun reset(bias: GyroVector) {
        this.bias = bias
        lastMicros = 0L
        filtered = GyroVector()
    }

    fun sample(value: GyroVector, micros: Long, sensitivity: Float, smoothingMillis: Int): GyroVector {
        if (!value.isFinite || micros <= lastMicros) return filtered
        val target = (value - bias) * sensitivity
        val elapsed = micros - lastMicros
        filtered = if (lastMicros == 0L || elapsed > 50_000L || smoothingMillis == 0) target
        else filtered + (target - filtered) * (1f - exp(-elapsed / (smoothingMillis * 1000f)))
        lastMicros = micros
        return filtered
    }
}
