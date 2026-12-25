package dev.droidoller.core

/** Activates the active profile's assigned buttons as independent physical input sources. */
class VolumeButtons(private val input: InputState, scheduler: MacroScheduler, private val desktopEnabled: () -> Boolean = { true }) {
    private data class Source(val key: VolumeKey, val controlId: String)
    private data class Press(val control: Control, val source: Source)
    private val pressed = mutableMapOf<VolumeKey, List<Press>>()
    private val macros = ButtonMacros(input, scheduler)

    fun owns(key: VolumeKey) = key in pressed
    fun isMapped(key: VolumeKey) = input.profile.controls.any { it.matches(key) }

    private fun Control.matches(key: VolumeKey) = key in volumeKeys && (desktopBinding == null || desktopEnabled())

    fun down(key: VolumeKey) {
        if (owns(key)) return
        val bindings = input.profile.controls.filter { it.matches(key) }
            .map { Press(it, Source(key, it.id)) }
        if (bindings.isEmpty()) return
        pressed[key] = bindings
        input.frame {
            // One key press toggles each logical latch at most once, even with duplicate assignments.
            val toggled = mutableSetOf<Button>()
            for ((control, source) in bindings) {
                if (control.tapToHold && toggled.add(control.button)) input.toggleLatch(control, source)
            }
            for ((control, source) in bindings) {
                val macro = control.macro
                when {
                    control.desktopBinding != null -> input.desktop.bind(source, control.desktopBinding)
                    macro != null -> macros.start(control, macro, source)
                    !control.tapToHold -> input.momentaryButton(source, control.button, 255, entering = control.button !in toggled)
                }
            }
        }
    }

    fun up(key: VolumeKey, cancelled: Boolean = false) {
        val bindings = pressed.remove(key) ?: return
        input.frame {
            for ((control, source) in bindings) {
                when {
                    control.desktopBinding != null -> input.desktop.bind(source, null)
                    control.macro != null -> if (cancelled) macros.cancel(source) else macros.up(source)
                    control.tapToHold -> if (cancelled) input.releaseLatch(control.button, source, cancelled = true) else Unit
                    else -> input.releaseButton(source, cancelled)
                }
            }
        }
    }

    fun clear() = input.frame {
        for (key in pressed.keys.toList()) up(key, cancelled = true)
        macros.cancelAll()
        input.clearLatches { it is Source }
    }
}
