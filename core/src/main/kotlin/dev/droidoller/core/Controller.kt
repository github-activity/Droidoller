package dev.droidoller.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sign

enum class Button {
    LEFT, DOWN, RIGHT, UP, PLUS, R3, L3, MINUS,
    WEST, SOUTH, EAST, NORTH, R, L, ZR, ZL, HOME, CAPTURE;
    val bit: Int get() = 1 shl (7 - ordinal % 8 + (ordinal / 8) * 8)

    fun label(style: Labels): String = when (this) {
        EAST -> if (style == Labels.XBOX) "B" else "A"
        SOUTH -> if (style == Labels.XBOX) "A" else "B"
        NORTH -> if (style == Labels.XBOX) "Y" else "X"
        WEST -> if (style == Labels.XBOX) "X" else "Y"
        PLUS -> "+"
        MINUS -> "−"
        LEFT -> "◀"
        RIGHT -> "▶"
        UP -> "▲"
        DOWN -> "▼"
        HOME -> "Home"
        CAPTURE -> "Capture"
        else -> name
    }
}
enum class Labels { NINTENDO, XBOX, CUSTOM }
enum class Axis { LX, LY, RX, RY, NONE }
enum class Curve(val exponent: Float) { LINEAR(1f), SOFT(1.6f), PRECISE(2f) }
enum class Shape { CIRCLE, SQUARE }
enum class ControlKind { BUTTON, STICK, DPAD, THUMB_REST }
enum class MotionMode(val native: Boolean, val tilt: Boolean) {
    DISABLED(false, false), NATIVE(true, false), TILT(false, true), BOTH(true, true)
}

data class Vec(val x: Float = 0f, val y: Float = 0f)

data class StickConfig(
    val xAxis: Axis = Axis.LX,
    val yAxis: Axis = Axis.LY,
    val invertX: Boolean = false,
    val invertY: Boolean = false,
    val sensitivity: Float = 1f,
    val deadzone: Float = .08f,
    val curve: Curve = Curve.LINEAR,
    val floating: Boolean = false,
    val range: Float = .8f,
    val shape: Shape = Shape.CIRCLE,
    val combined: Boolean = false,
) {
    /** Input coordinates use right/up positive, like DSU. */
    fun transform(raw: Vec): Vec {
        val magnitude = when (shape) {
            Shape.CIRCLE -> hypot(raw.x, raw.y)
            Shape.SQUARE -> maxOf(abs(raw.x), abs(raw.y))
        }
        if (magnitude <= deadzone) return Vec()
        val adjusted = ((magnitude.coerceAtMost(1f) - deadzone) / (1f - deadzone))
            .pow(curve.exponent)
        val gain = (adjusted * sensitivity).coerceAtMost(1f) / magnitude
        return Vec(raw.x * gain * if (invertX) -1 else 1, raw.y * gain * if (invertY) -1 else 1)
    }
}

data class MotionConfig(
    val mode: MotionMode = MotionMode.DISABLED,
    val axis: Axis = Axis.LX,
    val degrees: Float = 40f,
    val sensitivity: Float = 1f,
    val deadzone: Float = .08f,
    val smoothing: Float = .25f,
    val inverted: Boolean = false,
    val gyroSensitivity: Float = 1f,
    val gyroSmoothingMillis: Int = 0,
) {
    fun steering(degreesFromCenter: Float): Float {
        val angle = (degreesFromCenter + 540f) % 360f - 180f
        val magnitude = ((abs(angle) / degrees - deadzone) / (1f - deadzone)).coerceAtLeast(0f)
        return (magnitude * sensitivity).coerceAtMost(1f) * sign(angle) * if (inverted) -1 else 1
    }
}

data class MotionSample(
    val micros: Long = 0, val ax: Float = 0f, val ay: Float = -1f, val az: Float = 0f,
    val pitch: Float = 0f, val yaw: Float = 0f, val roll: Float = 0f,
)

data class MotionHistory(
    val newest: MotionSample,
    val previous: MotionSample = newest,
    val oldest: MotionSample = previous,
)

data class PadState(
    val buttons: Int = 0,
    val lx: Float = 0f, val ly: Float = 0f, val rx: Float = 0f, val ry: Float = 0f,
    val pressures: Pressures = Pressures.NONE,
    val motion: MotionSample = MotionSample(),
    val touchEventMillis: Long = -1,
    val bluetoothMotion: MotionHistory? = null,
) {
    fun pressed(button: Button) = buttons and button.bit != 0
    operator fun get(axis: Axis) = when (axis) {
        Axis.LX -> lx
        Axis.LY -> ly
        Axis.RX -> rx
        Axis.RY -> ry
        Axis.NONE -> 0f
    }
}

/** Twelve DSU pressure bytes at offsets 44–55, stored by value for safe publication. */
data class Pressures(private val first: Long, private val second: Int) {
    operator fun get(index: Int): Int = if (index < 8) {
        (first ushr (8 * index)).toInt() and 255
    } else {
        (second ushr (8 * (index - 8))) and 255
    }

    companion object {
        val NONE = Pressures(0, 0)
        val buttons = listOf(Button.LEFT, Button.DOWN, Button.RIGHT, Button.UP, Button.WEST,
            Button.SOUTH, Button.EAST, Button.NORTH, Button.R, Button.L, Button.ZR, Button.ZL)
        fun from(values: IntArray): Pressures {
            var first = 0L
            var second = 0
            for (i in 0..7) first = first or (values[i].toLong() shl (8 * i))
            for (i in 8..11) second = second or (values[i] shl (8 * (i - 8)))
            return Pressures(first, second)
        }
    }
}
