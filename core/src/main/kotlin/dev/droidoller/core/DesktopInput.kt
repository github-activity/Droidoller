package dev.droidoller.core

import kotlin.math.abs

enum class AimSide(val label: String) { OFF("Off"), LEFT("Left half"), RIGHT("Right half") }

data class MouseAim(val side: AimSide = AimSide.OFF, val sensitivity: Float = 1f, val invertY: Boolean = false) {
    fun contains(x: Float, y: Float, width: Float, height: Float): Boolean =
        x in 0f..width && y in 0f..height && when (side) {
            AimSide.OFF -> false
            AimSide.LEFT -> x < width / 2f
            AimSide.RIGHT -> x >= width / 2f
        }
}

/** USB HID keyboard usage IDs and mouse button masks. */
enum class DesktopBinding(val label: String, val usage: Int, val isMouse: Boolean = false) {
    A("A", 0x04), B("B", 0x05), C("C", 0x06), D("D", 0x07), E("E", 0x08), F("F", 0x09),
    G("G", 0x0a), H("H", 0x0b), I("I", 0x0c), J("J", 0x0d), K("K", 0x0e), L("L", 0x0f),
    M("M", 0x10), N("N", 0x11), O("O", 0x12), P("P", 0x13), Q("Q", 0x14), R("R", 0x15),
    S("S", 0x16), T("T", 0x17), U("U", 0x18), V("V", 0x19), W("W", 0x1a), X("X", 0x1b),
    Y("Y", 0x1c), Z("Z", 0x1d),
    ONE("1", 0x1e), TWO("2", 0x1f), THREE("3", 0x20), FOUR("4", 0x21), FIVE("5", 0x22),
    SIX("6", 0x23), SEVEN("7", 0x24), EIGHT("8", 0x25), NINE("9", 0x26), ZERO("0", 0x27),
    ENTER("Enter", 0x28), ESCAPE("Esc", 0x29), BACKSPACE("Backspace", 0x2a), TAB("Tab", 0x2b), SPACE("Space", 0x2c),
    RIGHT("Right arrow", 0x4f), LEFT("Left arrow", 0x50), DOWN("Down arrow", 0x51), UP("Up arrow", 0x52),
    CONTROL("Ctrl", 0xe0), SHIFT("Shift", 0xe1), ALT("Alt / Option", 0xe2), GUI("Super / Command", 0xe3),
    MOUSE_LEFT("Left click", 1, true), MOUSE_RIGHT("Right click", 2, true), MOUSE_MIDDLE("Middle click", 4, true);

    companion object {
        val keyboard = (listOf(W, A, S, D, SPACE, SHIFT, CONTROL, ESCAPE) + entries.filterNot { it.isMouse }).distinct()
        val mouse = entries.filter { it.isMouse }
    }
}

data class DesktopButtons(val modifiers: Int = 0, val keys: List<Int> = emptyList(), val mouse: Int = 0) {
    fun holds(binding: DesktopBinding): Boolean = when {
        binding.isMouse -> mouse and binding.usage != 0
        binding.usage >= 0xe0 -> modifiers and (1 shl (binding.usage - 0xe0)) != 0
        else -> binding.usage in keys
    }

    companion object { val NEUTRAL = DesktopButtons() }
}

internal data class DesktopFrame(val buttons: DesktopButtons, val queued: Boolean, val x: Int = 0, val y: Int = 0)

/** Multiple fingers or volume keys can hold the same binding. Relative movement is consumed once. */
class DesktopInput(private val onReportsReady: () -> Unit = {}) {
    private val sources = mutableMapOf<Any, DesktopBinding>()
    private val pending = ArrayDeque<DesktopButtons>()
    private var dx = 0f
    private var dy = 0f
    @Volatile var buttons = DesktopButtons.NEUTRAL
        private set

    fun bind(source: Any, binding: DesktopBinding?) {
        if (sources[source] == binding) return
        if (binding == null) sources.remove(source) else sources[source] = binding
        var modifiers = 0
        var mouse = 0
        val keys = arrayListOf<Int>()
        for (held in sources.values) {
            when {
                held.isMouse -> mouse = mouse or held.usage
                held.usage >= 0xe0 -> modifiers = modifiers or (1 shl (held.usage - 0xe0))
                keys.size < 6 && held.usage !in keys -> keys += held.usage
            }
        }
        val next = DesktopButtons(modifiers, keys.sorted(), mouse)
        synchronized(this) {
            if (next == buttons) return
            buttons = next
            if (pending.size == MAX_BUTTON_REPORTS) pending.clear()
            pending.addLast(next)
        }
        onReportsReady()
    }

    fun move(x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        val ready = synchronized(this) {
            // Bound the displacement that can build up if the transport stalls.
            dx = (dx + x).coerceIn(-4096f, 4096f)
            dy = (dy + y).coerceIn(-4096f, 4096f)
            abs(dx) >= 1f || abs(dy) >= 1f
        }
        if (ready) onReportsReady()
    }

    @Synchronized internal fun nextFrame(): DesktopFrame {
        pending.removeFirstOrNull()?.let { return DesktopFrame(it, queued = true) }
        val x = dx.toInt()
        val y = dy.toInt()
        dx -= x
        dy -= y
        return DesktopFrame(buttons, queued = false, x, y)
    }

    @Synchronized fun clearMotion() {
        dx = 0f
        dy = 0f
    }

    fun clear() {
        sources.clear()
        val ready = synchronized(this) {
            val active = pending.isNotEmpty() || buttons != DesktopButtons.NEUTRAL
            pending.clear()
            buttons = DesktopButtons.NEUTRAL
            clearMotion()
            active
        }
        if (ready) onReportsReady()
    }

    companion object { internal const val MAX_BUTTON_REPORTS = 32 }
}
