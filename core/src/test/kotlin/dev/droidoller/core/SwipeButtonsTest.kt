package dev.droidoller.core

import org.junit.Assert.*
import org.junit.Test

class SwipeButtonsTest {
    private val a = Control("a", ControlKind.BUTTON, .72f, .72f, .09f, button = Button.EAST)
    private val b = Control("b", ControlKind.BUTTON, .82f, .48f, .09f, button = Button.SOUTH)
    private val r = Control("r", ControlKind.BUTTON, .92f, .72f, .09f, button = Button.R, pressure = true)
    private val stick = Control("stick", ControlKind.STICK, .18f, .48f, .14f)
    private val profile = Presets.baseline("standard").copy(controls = listOf(stick, a, b, r), swipeButtons = true)
    private val clock = TestInputScheduler()
    private val input = InputState(profile)
    private val router = PointerRouter(input, clock)

    private fun down(id: Int, control: Control, pressure: Float = 1f) =
        router.down(id, control.x * 1000, control.y * 500, pressure, 1000f, 500f)

    private fun slide(id: Int, control: Control, pressure: Float = 1f) =
        router.move(id, control.x * 1000, control.y * 500, pressure)

    private fun requireButtons(vararg buttons: Button) =
        assertEquals(buttons.fold(0) { mask, button -> mask or button.bit }, input.snapshot.buttons)

    @Test fun holdsAnchorWhileSlidingOntoAndOffNeighborsDuringSteering() {
        down(1, a)
        down(2, stick)
        router.move(2, 215f, 240f, 1f)
        val steering = input.snapshot.lx
        assertTrue(steering > .5f)
        assertEquals(b, slide(1, b))
        requireButtons(Button.EAST, Button.SOUTH)
        assertNull(slide(1, b))
        router.move(1, 820f, 380f, 1f)
        requireButtons(Button.EAST)
        assertEquals(r, slide(1, r, .5f))
        requireButtons(Button.EAST, Button.R)
        assertEquals(127, input.snapshot.pressures[Pressures.buttons.indexOf(Button.R)])
        assertEquals(b, slide(1, b))
        requireButtons(Button.EAST, Button.SOUTH)
        router.up(1)
        requireButtons()
        assertEquals(steering, input.snapshot.lx, 0f)
        router.up(2)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun directAndSwipePressuresReleaseIndependently() {
        down(1, a)
        slide(1, r, .4f)
        assertEquals(r, down(2, r, .8f))
        val index = Pressures.buttons.indexOf(Button.R)
        assertEquals(204, input.snapshot.pressures[index])
        router.cancelPointer(2)
        requireButtons(Button.EAST, Button.R)
        assertEquals(102, input.snapshot.pressures[index])
        down(3, r, .8f)
        router.cancelPointer(1)
        requireButtons(Button.R)
        assertEquals(204, input.snapshot.pressures[index])
        router.cancel()
        slide(3, a)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun profileMustEnableSwipeAndTouchMustStartOnARegularButton() {
        input.setProfile(profile.copy(swipeButtons = false))
        down(1, a)
        assertNull(slide(1, b))
        requireButtons(Button.EAST)
        router.cancel()

        input.setProfile(profile)
        assertNull(router.down(1, 450f, 200f, 1f, 1000f, 500f))
        assertNull(slide(1, a))
        requireButtons()
        down(2, stick)
        assertNull(slide(2, r))
        requireButtons()
    }

    @Test fun swipingAcrossAMacroDoesNotRunItAndDirectMacroCannotSwipe() {
        val macro = r.copy(macro = ButtonMacro(listOf(Button.NORTH)))
        input.setProfile(profile.copy(controls = listOf(stick, a, b, macro)))
        down(1, a)
        slide(1, macro)
        clock.advanceBy(250)
        requireButtons(Button.EAST)
        router.up(1)
        down(2, macro)
        slide(2, b)
        requireButtons(Button.R)
        clock.advanceBy(250)
        requireButtons(Button.NORTH)
        router.up(2)
        requireButtons()
    }

    @Test fun swipeUsesCurrentGeometryAndTopmostVisibleTarget() {
        val cover = stick.copy(id = "cover", x = b.x, y = b.y, size = b.size)
        input.setProfile(profile.copy(controls = profile.controls + cover))
        down(1, a)
        assertNull(slide(1, b))
        requireButtons(Button.EAST)
        router.cancel()

        input.setProfile(profile.copy(controls = profile.controls + cover.copy(hidden = true)))
        down(1, a)
        router.resize(700f, 350f)
        assertEquals(b, router.move(1, b.x * 700, b.y * 350, 1f, offsetX = 17f, offsetY = 45f))
        requireButtons(Button.EAST, Button.SOUTH)
    }

    @Test fun thumbRestProvidesANeutralSwipeOriginInEveryGestureMode() {
        val rest = Control("rest", ControlKind.THUMB_REST, .82f, .72f, .09f)
        for ((swipe, roll) in listOf(true to false, false to true, false to false)) {
            router.setProfile(profile.copy(controls = profile.controls + rest, swipeButtons = swipe, rollButtons = roll))
            assertEquals(rest, down(1, rest))
            assertTrue(router.isTracking(1))
            assertEquals(PadState(), input.snapshot)

            assertEquals(b, slide(1, b))
            requireButtons(Button.SOUTH)
            slide(1, rest)
            requireButtons()
            assertEquals(r, slide(1, r, .5f))
            requireButtons(Button.R)
            assertEquals(127, input.snapshot.pressures[Pressures.buttons.indexOf(Button.R)])

            router.up(1)
            assertFalse(router.isTracking(1))
            assertEquals(PadState(), input.snapshot)
        }
    }

    @Test fun cancellingAThumbRestSwipeKeepsAnotherFingerOnTheSameButtonActive() {
        val rest = Control("rest", ControlKind.THUMB_REST, .82f, .72f, .09f)
        router.setProfile(profile.copy(controls = profile.controls + rest))
        down(1, rest)
        slide(1, r, .4f)
        down(2, r, .8f)
        router.cancelPointer(1)
        requireButtons(Button.R)
        assertEquals(204, input.snapshot.pressures[Pressures.buttons.indexOf(Button.R)])
        router.up(2)
        assertEquals(PadState(), input.snapshot)
    }
}
