package dev.droidoller.core

import kotlin.math.abs
import kotlin.math.hypot

/** Mutated by the input thread. The network thread reads only the published immutable state. */
class InputState(
    initial: Profile,
    scheduler: MacroScheduler? = null,
    nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    val desktop: DesktopInput = DesktopInput(),
    private val onButtonsChanged: (Int) -> Unit = {},
) {
    var profile = initial
        private set
    @Volatile var snapshot = PadState()
        private set
    var heldButtons = 0
        private set

    private data class Digital(val mask: Int, val pressure: Int)
    private data class Latch(val controlId: String, val source: Any)
    private data class Stick(
        val control: Control, var raw: Vec, var output: Vec,
        var reference: Vec = Vec(), var movement: Long = 0,
    )

    private val digital = mutableMapOf<Any, Digital>()
    private val latchedSources = mutableMapOf<Button, Latch>()
    private val buttonTiming = scheduler?.let { ButtonTiming(it, nowMillis, ::publish) }
    private var cancelledButtons = 0
    private var retriggeredButtons = 0
    private val sticks = linkedMapOf<String, Stick>()
    private val pressureValues = IntArray(12)
    private val axes = FloatArray(4)
    private var motion = MotionSample()
    private var bluetoothMotion: MotionHistory? = null
    private var tilt = 0f
    private var sequence = 0L
    private var inFrame = false
    private var touchEventMillis = -1L
    private var dirty = false
    var combinedOwner: String? = null
        private set
    var combinedOutput = Vec()
        private set

    fun physical(id: String): Vec? = sticks[id]?.raw
    fun physicalPositions(): Map<String, Vec> = sticks.mapValues { it.value.raw }
    fun setProfile(profile: Profile) {
        this.profile = profile
        clear()
    }

    fun button(source: Any, button: Button, pressure: Int = 255) =
        buttons(source, button.bit, pressure)

    internal fun momentaryButton(source: Any, button: Button, pressure: Int, entering: Boolean) {
        if (entering && button in latchedSources) {
            frame {
                releaseLatch(button)
                if (digital.values.none { it.mask and button.bit != 0 }) {
                    retriggeredButtons = retriggeredButtons or button.bit
                }
                button(source, button, pressure)
            }
        } else button(source, button, pressure)
    }

    fun buttons(source: Any, mask: Int, pressure: Int = 255) {
        if (mask == 0) {
            releaseButton(source)
            return
        }
        val level = pressure.coerceIn(0, 255)
        val previous = digital[source]
        if (previous?.mask == mask && previous.pressure == level) return
        digital[source] = Digital(mask, level)
        changed()
    }

    internal fun releaseButton(source: Any, cancelled: Boolean = false) {
        val previous = digital.remove(source) ?: return
        if (cancelled) cancelledButtons = cancelledButtons or previous.mask
        changed()
    }

    fun isLatched(control: Control) = latchedSources[control.button]?.controlId == control.id

    internal fun toggleLatch(control: Control, source: Any) {
        val button = control.button
        if (releaseLatch(button)) return
        latchedSources[button] = Latch(control.id, source)
        button(source, button)
    }

    internal fun releaseLatch(button: Button, source: Any? = null, cancelled: Boolean = false): Boolean {
        val owner = latchedSources[button]?.source ?: return false
        if (source != null && owner !== source) return false
        latchedSources.remove(button)
        releaseButton(owner, cancelled)
        return true
    }

    internal fun clearLatches(owns: (Any) -> Boolean) {
        val sources = latchedSources.values.iterator()
        while (sources.hasNext()) {
            val source = sources.next().source
            if (owns(source)) {
                sources.remove()
                releaseButton(source, cancelled = true)
            }
        }
    }

    fun stick(control: Control, raw: Vec): Vec {
        val previous = sticks[control.id]
        if (previous?.control == control && previous.raw == raw) return previous.output
        val output = control.stick.transform(raw)
        val entry = if (previous?.control == control) previous
            else Stick(control, raw, output).also { sticks[control.id] = it }
        entry.raw = raw
        entry.output = output
        if (isCombined(control)) {
            val reference = entry.reference
            if (output.x == 0f && output.y == 0f) {
                entry.reference = output
            } else if (hypot(output.x - reference.x, output.y - reference.y) >= OWNERSHIP_DELTA) {
                entry.reference = output
                entry.movement = ++sequence
                combinedOwner = control.id
            }
            if (combinedOwner == null) combinedOwner = control.id
        }
        changed()
        return output
    }

    fun release(source: String) {
        val button = digital.remove(source)
        val stick = sticks.remove(source)
        if (combinedOwner == source) {
            var newest: Stick? = null
            for (candidate in sticks.values) {
                if (!isCombined(candidate.control)) continue
                val active = candidate.output.x != 0f || candidate.output.y != 0f
                val previous = newest
                if (previous == null) {
                    newest = candidate
                } else {
                    val previousActive = previous.output.x != 0f || previous.output.y != 0f
                    if ((active && !previousActive) || (active == previousActive && candidate.movement > previous.movement)) {
                        newest = candidate
                    }
                }
            }
            combinedOwner = newest?.control?.id
        }
        if (button != null || stick != null) changed()
    }

    fun sensor(sample: MotionSample, bluetooth: Boolean = false) {
        if (sample.micros >= motion.micros) {
            motion = sample
            val previous = bluetoothMotion?.takeIf { sample.micros - it.newest.micros in 1L..50_000L }
            bluetoothMotion = if (bluetooth) {
                MotionHistory(sample, previous?.newest ?: sample, previous?.previous ?: sample)
            } else null
            if (inFrame) dirty = true else snapshot = snapshot.copy(motion = sample, bluetoothMotion = bluetoothMotion)
        }
    }

    fun clearBluetoothMotion() {
        if (bluetoothMotion == null) return
        bluetoothMotion = null
        if (inFrame) dirty = true else snapshot = snapshot.copy(bluetoothMotion = null)
    }

    fun tilt(value: Float) {
        if (tilt != value) {
            tilt = value
            changed()
        }
    }

    fun clear() {
        desktop.clear()
        digital.clear()
        latchedSources.clear()
        buttonTiming?.clear()
        cancelledButtons = 0
        retriggeredButtons = 0
        sticks.clear()
        combinedOwner = null
        combinedOutput = Vec()
        tilt = 0f
        motion = MotionSample(micros = motion.micros)
        bluetoothMotion = null
        if (snapshot.touchEventMillis >= 0) snapshot = snapshot.copy(touchEventMillis = -1)
        changed()
    }

    /** Publish the entire Android pointer event as one controller state. */
    fun frame(eventMillis: Long = -1, update: () -> Unit) {
        if (inFrame) {
            update()
            return
        }
        inFrame = true
        touchEventMillis = eventMillis
        try {
            update()
        } finally {
            inFrame = false
            try {
                if (dirty) publish()
            } finally {
                touchEventMillis = -1
            }
        }
    }

    private fun changed() {
        if (inFrame) dirty = true else publish()
    }

    private fun isCombined(control: Control) = profile.combined && control.stick.combined

    private fun merge(axis: Axis, value: Float) {
        if (axis != Axis.NONE && abs(value) > abs(axes[axis.ordinal])) axes[axis.ordinal] = value
    }

    private fun publish() {
        dirty = false
        pressureValues.fill(0)
        axes.fill(0f)
        var mask = 0
        for (digitalSource in digital.values) {
            mask = mask or digitalSource.mask
            for (index in Pressures.buttons.indices) {
                if (digitalSource.mask and Pressures.buttons[index].bit != 0) {
                    pressureValues[index] = maxOf(pressureValues[index], digitalSource.pressure)
                }
            }
        }
        if (profile.motion.mode.tilt) merge(profile.motion.axis, tilt)
        for (stick in sticks.values) {
            if (!isCombined(stick.control)) {
                merge(stick.control.stick.xAxis, stick.output.x)
                merge(stick.control.stick.yAxis, stick.output.y)
            }
        }
        val combined = sticks[combinedOwner]?.output
        combinedOutput = combined ?: Vec()
        if (combined != null) {
            merge(profile.combinedX, combined.x)
            merge(profile.combinedY, combined.y)
        }
        heldButtons = mask
        val outgoing = buttonTiming?.update(mask, pressureValues, cancelledButtons, retriggeredButtons) ?: mask
        cancelledButtons = 0
        retriggeredButtons = 0
        val previous = snapshot
        val changedButtons = previous.buttons != outgoing
        val pressures = Pressures.from(pressureValues)
        var time = touchEventMillis
        if ((time >= 0 || previous.touchEventMillis >= 0) && !changedButtons && previous.pressures == pressures &&
            previous.lx == axes[0] && previous.ly == axes[1] && previous.rx == axes[2] && previous.ry == axes[3]) {
            time = previous.touchEventMillis
        }
        snapshot = PadState(outgoing, axes[0], axes[1], axes[2], axes[3], pressures, motion, time, bluetoothMotion)
        if (changedButtons) onButtonsChanged(outgoing)
    }

    companion object {
        const val OWNERSHIP_DELTA = .09f
    }
}

data class ControlBounds(val x: Float, val y: Float, val radius: Float) {
    val wideButtonHalfWidth get() = radius * .99f
    val wideButtonHalfHeight get() = radius * .62f
    private val wideButtonCorner get() = wideButtonHalfHeight * .48f

    fun contains(px: Float, py: Float, wideButton: Boolean = false): Boolean {
        val dx = px - x
        val dy = py - y
        if (dx * dx + dy * dy <= radius * radius) return true
        if (!wideButton) return false
        val corner = wideButtonCorner
        val cx = (abs(dx) - (wideButtonHalfWidth - corner)).coerceAtLeast(0f)
        val cy = (abs(dy) - (wideButtonHalfHeight - corner)).coerceAtLeast(0f)
        return cx * cx + cy * cy <= corner * corner
    }
}

val Control.wideButton: Boolean get() = kind == ControlKind.BUTTON && buttonLabel(Labels.NINTENDO).length > 2

fun Control.bounds(width: Float, height: Float): ControlBounds {
    val radius = (minOf(width, height) * size).coerceAtMost(minOf(width, height) / 2)
    return ControlBounds((x * width).coerceIn(radius, width - radius),
        (y * height).coerceIn(radius, height - radius), radius)
}

/** A pointer keeps its initial control. Regular buttons can also press the button under the thumb. */
class PointerRouter(private val input: InputState, scheduler: MacroScheduler) {
    private val macros = ButtonMacros(input, scheduler)
    var stickFeedback: StickFeedbackSettings? = null
    var desktopEnabled = true
    private var aimPointer: Int? = null
    private var aimX = 0f
    private var aimY = 0f
    val aiming get() = aimPointer != null
    private var pendingStickCue: StickFeedbackEvent? = null

    fun takeStickCue(): StickFeedbackEvent? = pendingStickCue.also { pendingStickCue = null }
    // The touch itself is an independent digital source for its secondary button.
    private class Touch(
        val control: Control, val radius: Float, val origin: Vec,
        val rolling: Boolean = false,
        val stickCues: StickCueTracker? = null,
    ) {
        var secondary: Control? = null
        var primary: Control? = null
        val chordSource = if (rolling) Any() else null
        var direction = 0
    }
    private data class Target(val control: Control, val bounds: ControlBounds) {
        val wide = control.wideButton
        fun contains(x: Float, y: Float) = bounds.contains(x, y, wide)
    }
    private val touches = mutableMapOf<Int, Touch>()
    private var width = 0f
    private var height = 0f
    private var layoutProfile: Profile? = null
    private var layoutTargets = emptyList<Target>()

    fun resize(width: Float, height: Float) {
        if (this.width == width && this.height == height) return
        this.width = width
        this.height = height
        layoutProfile = null
    }

    private fun targets(): List<Target> {
        if (layoutProfile !== input.profile) {
            layoutTargets = if (width <= 0f || height <= 0f) emptyList() else
                input.profile.controls.asReversed().filterNot { it.hidden }.map { Target(it, it.bounds(width, height)) }
            layoutProfile = input.profile
        }
        return layoutTargets
    }

    fun origin(id: String): Vec? = touches.values.firstOrNull { it.control.id == id && it.control.stick.floating }
        ?.origin
    fun isHeld(controlId: String): Boolean = touches.values.any { it.control.id == controlId }
    fun isTracking(pointerId: Int): Boolean = pointerId == aimPointer || pointerId in touches
    fun isAiming(pointerId: Int): Boolean = pointerId == aimPointer

    fun down(
        id: Int, x: Float, y: Float, pressure: Float, width: Float, height: Float,
        offsetX: Float = 0f, offsetY: Float = 0f,
    ): Control? {
        cancelPointer(id)
        resize(width, height)
        var nearest: Target? = null
        var nearestDistance = Float.POSITIVE_INFINITY
        for (target in targets()) {
            val (control, bounds) = target
            if (target.contains(x, y)) {
                if (canRoll() && control.isFaceButton()) {
                    return startRoll(id, control, pressure, rollTargets(x, y, control))
                }
                if (isHeld(control.id)) return null
                capture(id, control, bounds.copy(x = bounds.x + offsetX, y = bounds.y + offsetY),
                    x + offsetX, y + offsetY, pressure)
                return control
            }
            if (control.kind != ControlKind.STICK) continue
            val dx = (x - bounds.x) / bounds.radius
            val dy = (y - bounds.y) / bounds.radius
            val distance = dx * dx + dy * dy
            val reach = if (control.stick.floating) 2.5f else 1.4f
            if (distance <= reach * reach && distance < nearestDistance && !isHeld(control.id)) {
                nearest = target
                nearestDistance = distance
            }
        }
        if (desktopEnabled && width > 0f && height > 0f && input.profile.mouseAim.contains(x, y, width, height)) {
            if (aimPointer == null) {
                aimPointer = id
                aimX = x + offsetX
                aimY = y + offsetY
            }
            return null
        }
        if (canRoll()) {
            val choice = rollTargets(x, y, null)
            if (choice shr 8 != 0) {
                val first = targets()[(choice and 255) - 1].control
                return startRoll(id, first, pressure, choice)
            }
        }
        val (control, bounds) = nearest ?: return null
        // Reserve the stick from touch-down, even if the thumb missed the artwork.
        capture(id, control, bounds.copy(x = bounds.x + offsetX, y = bounds.y + offsetY),
            x + offsetX, y + offsetY, pressure)
        return control
    }

    fun move(id: Int, x: Float, y: Float, pressure: Float, offsetX: Float = 0f, offsetY: Float = 0f): Control? {
        val screenX = x + offsetX
        val screenY = y + offsetY
        if (aimPointer == id) {
            val config = input.profile.mouseAim
            if (desktopEnabled && width > 0f && height > 0f) {
                val scale = 640f / minOf(width, height) * config.sensitivity
                input.desktop.move((screenX - aimX) * scale, (screenY - aimY) * scale * if (config.invertY) -1 else 1)
            }
            aimX = screenX
            aimY = screenY
            return null
        }
        val touch = touches[id] ?: return null
        if (touch.rolling) return roll(touch, rollTargets(x, y, touch.primary), pressure)
        val entered = update(touch, screenX, screenY, pressure)
        if (touch.control.kind == ControlKind.THUMB_REST ||
            (input.profile.swipeButtons && touch.control.isMomentaryButton())) {
            return swipe(touch, x, y, pressure)
        }
        return entered
    }

    private fun canRoll() = input.profile.rollButtons && !input.profile.swipeButtons

    private fun Control.isMomentaryButton() = kind == ControlKind.BUTTON && macro == null && !tapToHold

    private fun Control.isFaceButton() = isMomentaryButton() && desktopBinding == null &&
        (button == Button.EAST || button == Button.SOUTH || button == Button.NORTH || button == Button.WEST)

    /** One-based indices of the nearest and overlapping face buttons, packed into two bytes. */
    private fun rollTargets(x: Float, y: Float, held: Control?): Int {
        val layout = targets()
        val top = layout.indexOfFirst { it.contains(x, y) }
        if (top >= 0 && !layout[top].control.isFaceButton()) return 0
        var first = -1
        var second = -1
        var firstScore = Float.POSITIVE_INFINITY
        var secondScore = Float.POSITIVE_INFINITY
        for (index in layout.indices) {
            val (control, b) = layout[index]
            if (!control.isFaceButton()) continue
            val dx = (x - b.x) / b.radius
            val dy = (y - b.y) / b.radius
            val distance = dx * dx + dy * dy
            val current = control == held
            if (distance > if (current) 1.56f else 1.39f) continue
            val score = distance - if (current) .13f else 0f
            if (score < firstScore) {
                second = first
                secondScore = firstScore
                first = index
                firstScore = score
            } else if (score < secondScore) {
                second = index
                secondScore = score
            }
        }
        if (first < 0) return top + 1
        val a = layout[first]
        if (second >= 0 && secondScore - firstScore <= .37f) {
            val b = layout[second]
            val dx = b.bounds.x - a.bounds.x
            val dy = b.bounds.y - a.bounds.y
            val span = dx * dx + dy * dy
            val reach = (a.bounds.radius + b.bounds.radius) * 1.18f
            if (a.control.button != b.control.button && span in 1f..(reach * reach)) {
                val along = ((x - a.bounds.x) * dx + (y - a.bounds.y) * dy) / span
                if (along in .28f.. .72f) return (first + 1) or ((second + 1) shl 8)
            }
        }
        return if (a.contains(x, y) || (top < 0 && a.control == held)) first + 1 else top + 1
    }

    private fun startRoll(id: Int, control: Control, pressure: Float, choice: Int): Control {
        val touch = Touch(control, 0f, Vec(), rolling = true)
        touches[id] = touch
        return roll(touch, choice, pressure) ?: control
    }

    private fun roll(touch: Touch, choice: Int, pressure: Float): Control? {
        val layout = targets()
        val primary = layout.getOrNull((choice and 255) - 1)?.control
        val secondary = layout.getOrNull((choice shr 8) - 1)?.control
        val entered = when {
            primary != null && primary != touch.primary && primary != touch.secondary -> primary
            secondary != null && secondary != touch.primary && secondary != touch.secondary -> secondary
            else -> null
        }
        fun enters(button: Button) = button != touch.primary?.button && button != touch.secondary?.button
        if (primary == null) input.releaseButton(touch)
        else pressButton(touch, primary, pressure, enters(primary.button))
        val chord = checkNotNull(touch.chordSource)
        if (secondary == null) input.releaseButton(chord)
        else pressButton(chord, secondary, pressure, enters(secondary.button))
        touch.primary = primary
        touch.secondary = secondary
        return entered
    }

    private fun swipe(touch: Touch, x: Float, y: Float, pressure: Float): Control? {
        val target = targets().firstOrNull { it.contains(x, y) }?.control
        val previous = touch.secondary
        val next = target?.takeIf { it.isMomentaryButton() && it.id != touch.control.id }
            ?: previous?.takeIf { target == null && nearButton(it, x, y) }
        if (previous != null && (next == null || (next.desktopBinding == null) != (previous.desktopBinding == null))) {
            releaseButton(touch, previous)
        }
        if (next != null) pressButton(touch, next, pressure, next.button != previous?.button || previous.desktopBinding != null)
        touch.secondary = next
        return next?.takeIf { it != previous }
    }

    private fun nearButton(control: Control, x: Float, y: Float): Boolean {
        val b = targets().firstOrNull { it.control == control }?.bounds ?: return false
        val dx = x - b.x
        val dy = y - b.y
        return dx * dx + dy * dy <= b.radius * b.radius * 1.25f
    }

    private fun pressButton(source: Any, control: Control, pressure: Float, entering: Boolean) {
        val binding = control.desktopBinding
        if (binding != null) {
            if (desktopEnabled) input.desktop.bind(source, binding)
            return
        }
        val level = if (control.pressure) (pressure.coerceIn(0f, 1f) * 255).toInt().coerceAtLeast(1) else 255
        input.momentaryButton(source, control.button, level, entering)
    }

    private fun releaseButton(source: Any, control: Control, cancelled: Boolean = false) {
        if (control.desktopBinding != null) input.desktop.bind(source, null)
        else input.releaseButton(source, cancelled)
    }

    private fun capture(id: Int, control: Control, bounds: ControlBounds, x: Float, y: Float, pressure: Float) {
        val floating = control.kind == ControlKind.STICK && control.stick.floating
        val feedback = stickFeedback.takeIf { control.kind == ControlKind.STICK }
        val touch = Touch(control, bounds.radius, if (floating) Vec(x, y) else Vec(bounds.x, bounds.y),
            stickCues = feedback?.let { StickCueTracker(control.stick, it) })
        touches[id] = touch
        if (floating && feedback?.vibrates(StickCue.PICKUP) == true) {
            pendingStickCue = StickFeedbackEvent(control.id, StickCue.PICKUP)
        }
        val macro = control.macro
        when {
            macro != null -> macros.start(control, macro)
            control.tapToHold -> input.toggleLatch(control, touch)
            else -> update(touch, x, y, pressure, entering = true)
        }
    }

    private fun update(touch: Touch, x: Float, y: Float, pressure: Float, entering: Boolean = false): Control? {
        val control = touch.control
        if (control.macro != null || control.tapToHold) return null
        when (control.kind) {
            ControlKind.STICK -> {
                val travel = touch.radius * control.stick.range
                val raw = Vec((x - touch.origin.x) / travel, (touch.origin.y - y) / travel)
                val output = input.stick(control, raw)
                if (touch.stickCues != null && stickFeedback != null) {
                    val cue = touch.stickCues.move(raw, output,
                        input.combinedOwner == control.id && input.profile.combinedX != Axis.NONE &&
                            input.profile.combinedY != Axis.NONE)
                    if (cue != null && (pendingStickCue == null || cue == StickCue.CENTER)) {
                        pendingStickCue = StickFeedbackEvent(control.id, cue)
                    }
                }
            }
            ControlKind.BUTTON -> pressButton(control.id, control, pressure, entering)
            ControlKind.THUMB_REST -> Unit
            ControlKind.DPAD -> {
                val dx = (x - touch.origin.x) / touch.radius
                val dy = (touch.origin.y - y) / touch.radius
                val previous = touch.direction
                val next = dpadDirection(dx, dy, previous)
                touch.direction = next
                input.buttons(control.id, next)
                if (next and previous.inv() != 0) return control
            }
        }
        return null
    }

    fun up(id: Int) {
        val control = releaseTouch(id, cancelled = false) ?: return
        if (control.macro != null) macros.up(control.id) else input.release(control.id)
    }

    fun cancelPointer(id: Int) {
        val control = releaseTouch(id, cancelled = true) ?: return
        if (control.macro != null) macros.cancel(control.id)
        else if (control.kind == ControlKind.STICK) input.release(control.id)
        else input.releaseButton(control.id, cancelled = true)
    }

    private fun releaseTouch(id: Int, cancelled: Boolean): Control? {
        if (aimPointer == id) {
            aimPointer = null
            if (cancelled) input.desktop.clearMotion()
            return null
        }
        val touch = touches.remove(id) ?: return null
        if (touch.control.tapToHold) {
            if (cancelled) input.releaseLatch(touch.control.button, source = touch, cancelled = true)
            return null
        }
        if (touch.rolling) {
            input.releaseButton(touch, cancelled)
            touch.chordSource?.let { input.releaseButton(it, cancelled) }
            return null
        }
        touch.secondary?.let { releaseButton(touch, it, cancelled) }
        if (touch.control.desktopBinding != null) {
            input.desktop.bind(touch.control.id, null)
            return null
        }
        return touch.control
    }

    fun cancelTouches() {
        pendingStickCue = null
        input.frame {
            aimPointer?.let(::cancelPointer)
            while (touches.isNotEmpty()) cancelPointer(touches.keys.first())
            macros.cancelAll()
            input.clearLatches { it is Touch }
        }
    }

    fun cancel() {
        replaceProfile(null)
    }

    fun setProfile(profile: Profile) {
        replaceProfile(profile)
    }

    private fun replaceProfile(profile: Profile?) {
        pendingStickCue = null
        aimPointer = null
        input.frame {
            touches.clear()
            macros.cancelAll()
            if (profile == null) input.clear() else input.setProfile(profile)
        }
    }
}

internal fun dpadDirection(x: Float, y: Float, previous: Int): Int {
    val threshold = if (previous == 0) .28f else .22f
    if (x * x + y * y < threshold * threshold) return 0
    val horizontal = if (x < 0f) Button.LEFT.bit else Button.RIGHT.bit
    val vertical = if (y < 0f) Button.DOWN.bit else Button.UP.bit
    val ax = abs(x)
    val ay = abs(y)
    val keepDiagonal = previous == (horizontal or vertical)
    val ratio = if (keepDiagonal) .40f else .51f
    if (ay < ax * ratio) return horizontal
    if (ax < ay * ratio) return vertical
    return horizontal or vertical
}
