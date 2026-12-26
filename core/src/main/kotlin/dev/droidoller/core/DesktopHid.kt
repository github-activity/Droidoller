package dev.droidoller.core

/** Mouse and keyboard reports for the composite Bluetooth device. */
class DesktopHid {
    private val mouse = ByteArray(5)
    private val keyboard = ByteArray(8)
    private var sentKeys = DesktopButtons.NEUTRAL
    private var sentMouse = 0

    fun reply(id: Int, buttons: DesktopButtons): ByteArray? = when (id) {
        MOUSE -> mouseReport(buttons.mouse, 0, 0)
        KEYBOARD -> keyboardReport(buttons)
        else -> null
    }

    fun send(input: DesktopInput, active: Boolean, transmit: (Int, ByteArray) -> Boolean) {
        if (!active) {
            sendButtons(DesktopButtons.NEUTRAL, transmit)
            return
        }
        repeat(DesktopInput.MAX_BUTTON_REPORTS) {
            // Keep press/release transitions in order, then move with the final held buttons.
            val frame = input.nextFrame()
            if (!sendButtons(frame.buttons, transmit)) return
            if (!frame.queued) {
                if (frame.x != 0 || frame.y != 0) transmit(MOUSE, mouseReport(sentMouse, frame.x, frame.y))
                return
            }
        }
    }

    private fun sendButtons(buttons: DesktopButtons, transmit: (Int, ByteArray) -> Boolean): Boolean {
        if (sentKeys.modifiers != buttons.modifiers || sentKeys.keys != buttons.keys) {
            if (!transmit(KEYBOARD, keyboardReport(buttons))) return false
            sentKeys = buttons
        }
        if (sentMouse != buttons.mouse) {
            if (!transmit(MOUSE, mouseReport(buttons.mouse, 0, 0))) return false
            sentMouse = buttons.mouse
        }
        return true
    }

    private fun mouseReport(buttons: Int, x: Int, y: Int): ByteArray {
        mouse[0] = buttons.toByte()
        mouse[1] = x.toByte()
        mouse[2] = (x shr 8).toByte()
        mouse[3] = y.toByte()
        mouse[4] = (y shr 8).toByte()
        return mouse
    }

    private fun keyboardReport(buttons: DesktopButtons): ByteArray {
        keyboard.fill(0)
        keyboard[0] = buttons.modifiers.toByte()
        buttons.keys.forEachIndexed { index, key -> keyboard[index + 2] = key.toByte() }
        return keyboard
    }

    companion object {
        const val MOUSE = 0x02
        const val KEYBOARD = 0x04

        // macOS's HID event driver classifies later X/Y fields as controller axes
        // once it has seen a gamepad. Keep the mouse application ahead of it.
        fun compositeDescriptor() = intArrayOf(
            // Generic Desktop / Mouse, with a nested Pointer and signed relative X/Y.
            0x05, 0x01, 0x09, 0x02, 0xa1, 0x01, 0x85, MOUSE, 0x09, 0x01, 0xa1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, 0x95, 0x03, 0x81, 0x02, 0x75, 0x05, 0x95, 0x01, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x16, 0x01, 0x80, 0x26, 0xff, 0x7f,
            0x75, 0x10, 0x95, 0x02, 0x81, 0x06, 0xc0, 0xc0,
            // Generic Desktop / Keyboard, with 8 modifier bits and a six-key array.
            0x05, 0x01, 0x09, 0x06, 0xa1, 0x01, 0x85, KEYBOARD, 0x05, 0x07,
            0x19, 0xe0, 0x29, 0xe7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
            0x75, 0x08, 0x95, 0x01, 0x81, 0x03,
            0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x75, 0x01, 0x95, 0x05, 0x91, 0x02,
            0x75, 0x03, 0x95, 0x01, 0x91, 0x03,
            0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x15, 0x00, 0x25, 0x65,
            0x75, 0x08, 0x95, 0x06, 0x81, 0x00, 0xc0,
        ).map(Int::toByte).toByteArray() + SwitchHid.descriptor()
    }
}
