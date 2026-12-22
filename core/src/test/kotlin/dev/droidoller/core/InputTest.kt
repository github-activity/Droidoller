package dev.droidoller.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sqrt

private const val TOLERANCE = .0001f

class InputTest {
    @Test fun switchingProfilesReleasesOldTouchesAndUsesNewMappingOnFirstPress() {
        val control = Control("shared", ControlKind.BUTTON, .25f, .5f, .10f, button = Button.EAST)
        val first = Presets.baseline("standard").copy(controls = listOf(control))
        val nextControl = control.copy(x = .75f, button = Button.SOUTH, description = "Brake")
        val next = first.copy(id = "race", controls = listOf(nextControl))
        val clock = TestInputScheduler()
        val input = InputState(first, clock, { clock.now })
        val router = PointerRouter(input, clock)
        assertEquals(control, router.down(1, 200f, 250f, 1f, 800f, 500f))
        assertTrue(input.snapshot.pressed(Button.EAST))

        router.setProfile(next)
        assertEquals(0, input.snapshot.buttons)
        assertFalse(router.isTracking(1))
        assertEquals(nextControl, router.down(1, 600f, 250f, 1f, 800f, 500f))
        assertTrue(input.snapshot.pressed(Button.SOUTH))
        assertFalse(input.snapshot.pressed(Button.EAST))
    }

    @Test fun duplicateButtonsKeepIndependentPressureAndDigitalSources() {
        val input = InputState(Presets.baseline("standard"))
        input.button("touch-a", Button.ZR, 90)
        input.button("volume-a", Button.ZR, 220)
        input.button("item", Button.ZL, 33)
        assertTrue(input.snapshot.pressed(Button.ZR))
        assertTrue(input.snapshot.pressed(Button.ZL))
        assertEquals(220, input.snapshot.pressures[10])
        input.release("volume-a")
        assertTrue(input.snapshot.pressed(Button.ZR))
        assertEquals(90, input.snapshot.pressures[10])
        assertEquals(33, input.snapshot.pressures[11])
        input.release("touch-a")
        assertFalse(input.snapshot.pressed(Button.ZR))
        assertTrue(input.snapshot.pressed(Button.ZL))
        input.clear()
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun transformationPreservesDeadzoneGainCurvesAndNormalization() {
        val settings = StickConfig(deadzone = .2f)
        assertEquals(Vec(), settings.transform(Vec(.15f, .1f)))
        assertEquals(.5f, settings.transform(Vec(.6f, 0f)).x, TOLERANCE)
        assertEquals(.75f, settings.copy(sensitivity = 1.5f).transform(Vec(.6f, 0f)).x, TOLERANCE)
        assertEquals(.25f, settings.copy(curve = Curve.PRECISE).transform(Vec(.6f, 0f)).x, TOLERANCE)
        assertEquals(-.5f, settings.copy(invertX = true).transform(Vec(.6f, 0f)).x, TOLERANCE)
        assertEquals(-.5f, settings.copy(invertY = true).transform(Vec(0f, .6f)).y, TOLERANCE)
        assertEquals(sqrt(.5f), settings.transform(Vec(1f, 1f)).x, TOLERANCE)
        assertEquals(Vec(1f, 1f), settings.copy(shape = Shape.SQUARE).transform(Vec(1f, 1f)))
        assertEquals(Vec(1f, 0f), settings.transform(Vec(10f, 0f)))
    }

    @Test fun axesCanBeRoutedIndependentlyAcrossLogicalSticks() {
        val profile = Presets.baseline("standard")
        val input = InputState(profile)
        val stick = profile.controls.first { it.kind == ControlKind.STICK }
            .copy(stick = StickConfig(Axis.RX, Axis.LY, deadzone = 0f, invertY = true))
        input.stick(stick, Vec(-.25f, .5f))
        assertEquals(-.25f, input.snapshot.rx, TOLERANCE)
        assertEquals(-.5f, input.snapshot.ly, TOLERANCE)
        assertEquals(0f, input.snapshot.lx, TOLERANCE)
        input.release(stick.id)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun pointersDriveTwoSticksAndTwoButtonsIndependently() {
        val p = Presets.baseline("standard")
        val input = InputState(p)
        val pointers = PointerRouter(input, TestInputScheduler())
        val width = 850f
        val height = 400f
        fun down(id: Int, name: String) {
            val bounds = p.controls.first { it.id == name }.bounds(width, height)
            assertEquals(name, pointers.down(id, bounds.x, bounds.y, 1f, width, height)?.id)
        }
        down(21, "left-stick")
        down(75, "right-stick")
        down(32, "east")
        down(17, "zl")
        pointers.move(21, 152f, 180f, 1f)
        pointers.move(75, 600f, 280f, 1f)
        assertTrue(input.snapshot.lx > .2f)
        assertTrue(input.snapshot.rx < -.2f)
        assertTrue(input.snapshot.ry > .2f)
        assertTrue(input.snapshot.pressed(Button.EAST))
        assertTrue(input.snapshot.pressed(Button.ZL))
        pointers.up(32)
        assertFalse(input.snapshot.pressed(Button.EAST))
        assertTrue(input.snapshot.pressed(Button.ZL))
        pointers.up(75)
        assertEquals(0f, input.snapshot.rx, TOLERANCE)
        assertTrue(input.snapshot.lx > .2f)
        pointers.cancel() // ACTION_CANCEL and activity focus loss take this same path.
        assertEquals(PadState(), input.snapshot)
        pointers.move(21, 180f, 180f, 1f)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun overlapUsesTopmostAndFloatingStickStartsNeutral() {
        val simple = Presets.baseline("standard")
        val first = Control("first", ControlKind.BUTTON, .5f, .5f, .15f)
        val second = Control("second", ControlKind.STICK, .5f, .5f, .15f, stick = StickConfig(floating = true))
        val input = InputState(simple.copy(controls = listOf(first, second)))
        val router = PointerRouter(input, TestInputScheduler())
        assertEquals("second", router.down(1, 525f, 250f, 1f, 1000f, 500f)?.id)
        assertNull(router.down(2, 500f, 250f, 1f, 1000f, 500f))
        assertEquals(Vec(525f, 250f), router.origin("second"))
        assertEquals(PadState(), input.snapshot)
        router.move(1, 560f, 250f, 1f)
        assertTrue(input.snapshot.lx > .5f)
        router.up(1)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun heldStickSurvivesSurfaceMovementAndReleasesIndependently() {
        val profile = Presets.baseline("standard")
        val input = InputState(profile)
        val router = PointerRouter(input, TestInputScheduler())
        val stick = profile.controls.first { it.id == "left-stick" }.bounds(850f, 400f)
        router.down(1, stick.x, stick.y, 1f, 850f, 400f, 10f, 60f)
        router.move(1, stick.x + 35, stick.y, 1f, 10f, 60f)
        val held = input.snapshot
        assertTrue(held.lx > .5f)
        router.move(1, stick.x + 35 - 8, stick.y - 24, 1f, 18f, 84f)
        assertEquals(held, input.snapshot)
        val button = profile.controls.first { it.id == "east" }.bounds(820f, 420f)
        router.down(2, button.x, button.y, 1f, 820f, 420f, 18f, 84f)
        assertTrue(input.snapshot.pressed(Button.EAST))
        router.cancelPointer(2)
        assertEquals(held, input.snapshot)
        router.up(1)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun fixedStickAcceptsRimTouchImmediatelyAndKeepsItUntilLift() {
        val profile = Presets.baseline("standard")
        val stick = Control("stick", ControlKind.STICK, .35f, .5f, .15f)
        val button = Control("button", ControlKind.BUTTON, .225f, .5f, .08f, button = Button.EAST)
        val input = InputState(profile.copy(controls = listOf(stick, button)))
        val router = PointerRouter(input, TestInputScheduler())
        assertEquals("stick", router.down(1, 451f, 250f, 1f, 1000f, 500f)?.id)
        assertEquals(1f, input.snapshot.lx, TOLERANCE)
        router.move(1, 410f, 250f, 1f)
        assertTrue(input.snapshot.lx > .7f)
        router.move(1, 225f, 250f, 1f)
        assertTrue(input.snapshot.lx < -.9f)
        assertFalse(input.snapshot.pressed(Button.EAST))
        router.up(1)

        assertNull(router.down(2, 500f, 250f, 1f, 1000f, 500f))
        router.move(2, 410f, 250f, 1f)
        assertEquals(PadState(), input.snapshot)
        assertEquals("button", router.down(3, 260f, 250f, 1f, 1000f, 500f)?.id)
        router.move(3, 410f, 250f, 1f)
        assertTrue(input.snapshot.pressed(Button.EAST))
        assertEquals(0f, input.snapshot.lx, TOLERANCE)
        router.cancel()

        assertEquals("stick", router.down(4, 436f, 250f, 1f, 1000f, 500f)?.id)
        router.cancelPointer(4)
        router.move(4, 410f, 250f, 1f)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun floatingStickPicksNearestFreeStickOutsideItsRingAndUsesTouchDownAsCenter() {
        val left = Control("left", ControlKind.STICK, .25f, .50f, .14f, stick = StickConfig(floating = true))
        val right = Control("right", ControlKind.STICK, .56f, .50f, .14f,
            stick = StickConfig(Axis.RX, Axis.RY, floating = true))
        val input = InputState(Presets.baseline("standard").copy(controls = listOf(left, right)))
        val router = PointerRouter(input, TestInputScheduler())
        assertEquals(left, router.down(1, 385f, 250f, 1f, 1000f, 500f, 8f, 30f))
        assertEquals(Vec(393f, 280f), router.origin(left.id))
        assertEquals(PadState(), input.snapshot)
        assertEquals(right, router.down(2, 390f, 250f, 1f, 1000f, 500f, 8f, 30f))
        router.move(1, 388f, 250f, 1f, 8f, 30f)
        assertEquals(PadState(), input.snapshot)
        router.move(1, 413f, 222f, 1f, 8f, 30f)
        assertTrue(input.snapshot.lx in .4f.. .6f)
        assertEquals(input.snapshot.lx, input.snapshot.ly, TOLERANCE)
        router.move(2, 350f, 250f, 1f, 8f, 30f)
        assertTrue(input.snapshot.rx < -.6f)
        router.up(1)
        assertEquals(0f, input.snapshot.lx, TOLERANCE)
        assertTrue(input.snapshot.rx < -.6f)
        router.cancelTouches()
        assertEquals(PadState(), input.snapshot)
        assertNull(router.down(3, 735.5f, 250f, 1f, 1000f, 500f))
    }

    @Test fun floatingReachDoesNotTakeButtonDpadOrHiddenStickTouches() {
        val floating = Control("floating", ControlKind.STICK, .25f, .5f, .14f, stick = StickConfig(floating = true))
        val button = Control("button", ControlKind.BUTTON, .38f, .5f, .05f, button = Button.EAST)
        val dpad = Control("dpad", ControlKind.DPAD, .25f, .76f, .10f)
        val hidden = floating.copy(id = "hidden", x = .7f, hidden = true)
        val input = InputState(Presets.baseline("standard").copy(controls = listOf(button, dpad, floating, hidden)))
        val router = PointerRouter(input, TestInputScheduler())
        assertEquals(button, router.down(1, 380f, 250f, 1f, 1000f, 500f))
        assertEquals(dpad, router.down(2, 250f, 350f, 1f, 1000f, 500f))
        assertNull(router.down(3, 700f, 250f, 1f, 1000f, 500f))
        router.move(1, 250f, 250f, 1f)
        assertTrue(input.snapshot.pressed(Button.EAST))
        assertTrue(input.snapshot.pressed(Button.UP))
        assertEquals(0f, input.snapshot.lx, TOLERANCE)
        assertNull(router.origin(floating.id))
    }

    @Test fun publishesOneSnapshotForAllPointersInAnEvent() {
        val input = InputState(Presets.baseline("standard"))
        val neutral = input.snapshot
        input.frame {
            input.button("one", Button.ZR)
            input.button("two", Button.ZL)
            assertSame(neutral, input.snapshot)
        }
        val pressed = input.snapshot
        assertTrue(pressed.pressed(Button.ZR))
        assertTrue(pressed.pressed(Button.ZL))
        input.frame {
            input.button("one", Button.ZR)
            input.button("two", Button.ZL)
        }
        assertSame(pressed, input.snapshot)
    }

    private fun dualCombinedProfile(): Profile {
        val profile = Presets.baseline("combined")
        val upper = profile.controls.single { it.kind == ControlKind.STICK }
        val lower = upper.copy(id = "lower", stick = upper.stick.copy(xAxis = Axis.NONE, yAxis = Axis.RY, invertY = true))
        return profile.copy(controls = profile.controls + lower)
    }

    @Test fun combinedPresetRoutesOneStickToSteeringAndThrottle() {
        val profile = Presets.baseline("combined")
        val input = InputState(profile)
        val stick = profile.controls.single { it.kind == ControlKind.STICK }
        input.stick(stick, Vec(.4f, .6f))
        assertTrue(input.snapshot.lx > 0f)
        assertTrue(input.snapshot.ry > 0f)
        input.stick(stick, Vec(-.4f, -.6f))
        assertTrue(input.snapshot.lx < 0f)
        assertTrue(input.snapshot.ry < 0f)
        assertEquals(0, input.snapshot.buttons)
        input.release(stick.id)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun combinedSticksUseProportionalAnalogAndIndependentVerticalInversion() {
        val profile = dualCombinedProfile()
        val input = InputState(profile)
        val top = profile.controls.first { it.id == "upper" }
        val bottom = profile.controls.first { it.id == "lower" }
        assertFalse(top.stick.invertY)
        assertTrue(bottom.stick.invertY)
        for ((control, direction) in listOf(top to 1f, bottom to -1f)) {
            input.stick(control, Vec(.4f, .6f * direction))
            assertTrue(input.snapshot.lx in .25f.. .45f)
            assertTrue(input.snapshot.ry in .50f.. .63f)
            assertEquals(0, input.snapshot.buttons)
            assertEquals(Pressures.NONE, input.snapshot.pressures)
            input.stick(control, Vec(-.4f, -.6f * direction))
            assertTrue(input.snapshot.lx in -.45f.. -.25f)
            assertTrue(input.snapshot.ry in -.63f.. -.50f)
            assertEquals(0, input.snapshot.buttons)
            input.release(control.id)
            assertEquals(PadState(), input.snapshot)
        }
        val changed = top.copy(stick = top.stick.copy(invertX = true, invertY = true))
        input.stick(changed, Vec(.6f, .4f))
        assertTrue(input.snapshot.lx < 0)
        assertTrue(input.snapshot.ry < 0)
    }

    @Test fun mostRecentMeaningfulJoystickOwnsGroupAndFallsBackWhenReleased() {
        val profile = dualCombinedProfile()
        val input = InputState(profile)
        val top = profile.controls.first { it.id == "upper" }
        val bottom = profile.controls.first { it.id == "lower" }
        input.stick(top, Vec(.3f, .5f))
        assertEquals("upper", input.combinedOwner)
        val previous = input.snapshot
        input.stick(bottom, Vec(.01f, -.09f))
        assertEquals(previous, input.snapshot)
        assertEquals("upper", input.combinedOwner)
        input.stick(bottom, Vec(-.5f, -.4f))
        assertEquals("lower", input.combinedOwner)
        assertTrue(input.snapshot.lx < 0f)
        input.stick(top, Vec(.31f, .52f))
        assertEquals("lower", input.combinedOwner)
        input.stick(top, Vec(.55f, .6f))
        assertEquals("upper", input.combinedOwner)
        input.release(top.id)
        assertEquals("lower", input.combinedOwner)
        assertTrue(input.snapshot.ry > 0f)
        input.release(bottom.id)
        assertNull(input.combinedOwner)
        assertEquals(Vec(), input.combinedOutput)
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun conventionalRacingAndSelectableCombinedAxes() {
        val original = dualCombinedProfile().copy(combined = false)
        val top = original.controls.first { it.id == "upper" }
        val bottom = original.controls.first { it.id == "lower" }
        val input = InputState(original)
        input.stick(top, Vec(.5f, .5f))
        input.stick(bottom, Vec(-.5f, -.5f))
        assertTrue(input.snapshot.lx > 0f)
        assertTrue(input.snapshot.ry > 0f)
        assertEquals(0f, input.snapshot.ly, TOLERANCE)
        assertEquals(0f, input.snapshot.rx, TOLERANCE)
        input.setProfile(original.copy(combined = true, combinedX = Axis.RX, combinedY = Axis.LY))
        input.stick(top, Vec(.5f, .5f))
        assertTrue(input.snapshot.rx > 0f)
        assertTrue(input.snapshot.ly > 0f)
        assertEquals(0, input.snapshot.buttons)
        input.clear()
        assertEquals(PadState(), input.snapshot)
    }

    @Test fun centeringAnInactiveCombinedStickCannotZeroTheOtherStick() {
        val profile = dualCombinedProfile()
        val input = InputState(profile)
        val top = profile.controls.first { it.id == "upper" }
        val bottom = profile.controls.first { it.id == "lower" }
        input.stick(top, Vec(.55f, .4f))
        input.stick(bottom, Vec(-.5f, -.5f))
        val held = input.snapshot
        input.stick(top, Vec())
        assertEquals("lower", input.combinedOwner)
        assertEquals(held, input.snapshot)
        input.release(bottom.id)
        assertEquals(PadState(), input.snapshot)
        input.release(top.id)
        assertNull(input.combinedOwner)
    }

    @Test fun tiltAndMotionStayIndependentAndClearWithoutTimestampRegression() {
        val input = InputState(Presets.baseline("tilt"))
        input.tilt(.7f)
        input.sensor(MotionSample(128, az = .5f))
        input.sensor(MotionSample(127, az = 1f))
        assertEquals(.7f, input.snapshot.lx, TOLERANCE)
        assertEquals(.5f, input.snapshot.motion.az, TOLERANCE)
        input.clear()
        assertEquals(128L, input.snapshot.motion.micros)
        assertEquals(0f, input.snapshot.lx, TOLERANCE)
        assertEquals(0f, input.snapshot.motion.az, TOLERANCE)
        assertEquals(1f, MotionConfig().steering(60f), TOLERANCE)
        assertEquals(-1f, MotionConfig(inverted = true).steering(60f), TOLERANCE)
        assertEquals(0f, MotionConfig().steering(2f), TOLERANCE)
    }

    @Test fun bluetoothMotionHistoryFollowsSamplesAndClearsAcrossInputSessions() {
        val input = InputState(Presets.baseline("tilt"))
        val first = MotionSample(1_000, yaw = 1f)
        val second = MotionSample(6_000, yaw = 2f)
        val third = MotionSample(11_000, yaw = 3f)
        input.sensor(first, bluetooth = true)
        input.sensor(second, bluetooth = true)
        input.sensor(third, bluetooth = true)
        input.sensor(second, bluetooth = true)
        assertEquals(MotionHistory(third, second, first), input.snapshot.bluetoothMotion)
        input.clearBluetoothMotion()
        assertNull(input.snapshot.bluetoothMotion)
        assertEquals(third, input.snapshot.motion)
        val resumed = MotionSample(70_000, yaw = 4f)
        input.sensor(resumed, bluetooth = true)
        assertEquals(MotionHistory(resumed), input.snapshot.bluetoothMotion)
        input.clear()
        assertNull(input.snapshot.bluetoothMotion)
        assertEquals(resumed.micros, input.snapshot.motion.micros)
        input.sensor(MotionSample(80_000))
        assertNull(input.snapshot.bluetoothMotion)
    }
}
