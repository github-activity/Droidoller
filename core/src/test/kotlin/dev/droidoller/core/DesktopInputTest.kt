package dev.droidoller.core

import org.junit.Assert.*
import org.junit.Test

class DesktopInputTest {
    private val aim = MouseAim(AimSide.RIGHT)
    private val fire = Control("fire", ControlKind.BUTTON, .82f, .5f, .08f, desktopBinding = DesktopBinding.MOUSE_LEFT)
    private val gamepad = Control("run", ControlKind.BUTTON, .22f, .5f, .08f, button = Button.L)
    private val profile = Profile("fps", "FPS", listOf(fire, gamepad), mouseAim = aim)
    private val input = InputState(profile)
    private val router = PointerRouter(input, TestInputScheduler())
    private val codec = DesktopHid()
    private val packets = mutableListOf<Pair<Int, List<Int>>>()

    private fun pump(active: Boolean = true) {
        codec.send(input.desktop, active) { id, bytes ->
            packets += id to bytes.map { it.toInt() and 255 }
            true
        }
    }

    private fun down(id: Int, x: Float, y: Float) = router.down(id, x, y, 1f, 1280f, 640f)
    private fun mouse(mask: Int, x: Int = 0, y: Int = 0) = DesktopHid.MOUSE to
        listOf(mask, x and 255, (x shr 8) and 255, y and 255, (y shr 8) and 255)
    private fun keyboard(modifiers: Int, key: Int = 0) = DesktopHid.KEYBOARD to listOf(modifiers, 0, key, 0, 0, 0, 0, 0)

    @Test fun compositeDescriptorAdvertisesTheMouseBeforeTheGamepadForMacOs() {
        val descriptor = DesktopHid.compositeDescriptor()
        val gamepadDescriptor = SwitchHid.descriptor()
        // Generic Desktop, Mouse, Application, mouse report ID.
        assertArrayEquals(byteArrayOf(0x05, 0x01, 0x09, 0x02, 0xa1.toByte(), 0x01, 0x85.toByte(), 0x02),
            descriptor.copyOfRange(0, 8))
        assertArrayEquals(gamepadDescriptor, descriptor.copyOfRange(descriptor.size - gamepadDescriptor.size, descriptor.size))
    }

    @Test fun aimUsesRelativeDeltasAndStaysCapturedAcrossButtonsAndTheCenterLine() {
        assertNull(down(1, 1200f, 220f))
        assertTrue(router.isTracking(1))
        pump()
        assertTrue(packets.isEmpty())
        assertEquals(gamepad, down(2, gamepad.x * 1280, gamepad.y * 640))
        assertNull(router.move(1, fire.x * 1280, 320f, 1f))
        router.move(1, 600f, 170f, 1f)
        assertTrue(input.snapshot.pressed(Button.L))
        pump()
        assertEquals(listOf(mouse(0, -600, -50)), packets)
        router.up(1)
        assertTrue(input.snapshot.pressed(Button.L))
        router.up(2)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun directClickWinsInsideAimAndCanBeHeldWhileAnotherThumbDrags() {
        assertEquals(fire, down(1, fire.x * 1280, 320f))
        assertFalse(router.aiming)
        down(2, 800f, 220f)
        router.move(2, 810f, 230f, 1f)
        pump()
        assertEquals(listOf(mouse(1), mouse(1, 10, 10)), packets)
        router.up(1)
        pump()
        assertEquals(mouse(0), packets.last())
        assertTrue(router.isTracking(2))
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun openAimSpaceWinsOverTheForgivingRollHitAreaBetweenButtons() {
        val a = gamepad.copy(id = "a", x = .7f, button = Button.EAST)
        val b = a.copy(id = "b", x = .786f, button = Button.SOUTH)
        router.setProfile(profile.copy(controls = listOf(a, b), rollButtons = true))
        val gap = (a.x + b.x) * 640f
        assertNull(down(1, gap, 320f))
        assertTrue(router.isAiming(1))
        assertEquals(PadState(), input.snapshot)
        router.cancel()

        router.setProfile(profile.copy(controls = listOf(a, b), rollButtons = true, mouseAim = MouseAim()))
        assertNotNull(down(1, gap, 320f))
        assertEquals(Button.EAST.bit or Button.SOUTH.bit, input.snapshot.buttons)
    }

    @Test fun leftSideSensitivityViewportChangesAndInversion() {
        router.setProfile(profile.copy(mouseAim = MouseAim(AimSide.LEFT, .5f, invertY = true)))
        down(1, 900f, 130f)
        assertFalse(router.isTracking(1))
        router.down(2, 100f, 130f, 1f, 1280f, 640f, offsetX = 10f, offsetY = 20f)
        router.move(2, 155f, 95f, 1f, offsetX = 15f, offsetY = 15f)
        pump()
        assertEquals(listOf(mouse(0, 30, 20)), packets)
        router.desktopEnabled = false
        router.cancel()
        down(3, 100f, 130f)
        assertFalse(router.isTracking(3))
    }

    @Test fun keySourcesAndShortClickSendOrderedStandardReports() {
        val desktop = input.desktop
        desktop.bind(1, DesktopBinding.SHIFT)
        desktop.bind(2, DesktopBinding.W)
        desktop.bind(3, DesktopBinding.W)
        desktop.bind(2, null)
        desktop.bind(4, DesktopBinding.MOUSE_RIGHT)
        desktop.bind(4, null)
        desktop.bind(3, null)
        desktop.bind(1, null)
        pump()
        assertEquals(listOf(keyboard(2), keyboard(2, 0x1a), mouse(2), mouse(0), keyboard(2), keyboard(0)), packets)
        assertEquals(DesktopButtons.NEUTRAL, desktop.buttons)
    }

    @Test fun aimCancellationAndProfileChangeDropDeltasAndReleaseDesktopInputs() {
        val w = gamepad.copy(desktopBinding = DesktopBinding.W)
        router.setProfile(profile.copy(controls = listOf(fire, w)))
        down(1, w.x * 1280, 320f)
        down(2, 800f, 220f)
        router.move(2, 825f, 220f, 1f)
        router.cancelPointer(2)
        pump()
        assertEquals(listOf(keyboard(0, 0x1a)), packets)
        assertEquals(PadState(), input.snapshot)
        router.setProfile(profile)
        pump()
        assertEquals(listOf(keyboard(0, 0x1a), keyboard(0)), packets)
        assertFalse(router.isTracking(1))
    }

    @Test fun swipingFromThumbRestCanCrossBetweenGamepadAndDesktopButtons() {
        val rest = Control("rest", ControlKind.THUMB_REST, .5f, .5f, .07f)
        router.setProfile(profile.copy(controls = profile.controls + rest))
        down(1, rest.x * 1280, 320f)
        router.move(1, fire.x * 1280, 320f, 1f)
        assertTrue(input.desktop.buttons.holds(DesktopBinding.MOUSE_LEFT))
        assertEquals(PadState(), input.snapshot)
        router.move(1, gamepad.x * 1280, 320f, 1f)
        assertFalse(input.desktop.buttons.holds(DesktopBinding.MOUSE_LEFT))
        assertTrue(input.snapshot.pressed(Button.L))
        router.cancelTouches()
        assertEquals(PadState(), input.snapshot)
        pump()
        assertEquals(listOf(mouse(1), mouse(0)), packets)
    }
}
