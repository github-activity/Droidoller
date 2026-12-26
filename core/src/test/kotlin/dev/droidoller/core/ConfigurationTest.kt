package dev.droidoller.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConfigurationTest {
    @Test fun installsOnlyTheFourSuppliedPresetsAndDefaultsToMarioKart() {
        assertEquals(listOf("Mario Kart", "Standard gamepad", "Combined racing", "Tilt steering"), Presets.profiles.map { it.name })
        assertEquals("Mario Kart", Presets.default.name)
        assertEquals(listOf(11, 17, 5, 6), Presets.profiles.map { it.controls.size })
        val mario = Presets.default
        assertEquals(Button.L, mario.controls.single { it.tapToHold }.button)
        assertEquals(Button.L, mario.controls.single { VolumeKey.UP in it.volumeKeys }.button)
        assertTrue(mario.controls.any { it.description.startsWith("Accelerate") })
        assertEquals(MotionMode.TILT, Presets.baseline("tilt").motion.mode)
        assertTrue(Presets.baseline("tilt").controls.none { it.kind == ControlKind.STICK })
        assertEquals(mario, Configuration.reset(mario.copy(controls = emptyList())))
    }

    @Test fun replacesUntouchedOldPresetsAndKeepsModifiedOrCopiedProfiles() {
        val current = Presets.baseline("combined")
        val upper = current.controls.single { it.kind == ControlKind.STICK }.copy(x = .80f, y = .28f, size = .159f)
        val lower = Control("lower", ControlKind.STICK, .80f, .76f, .159f, "↓ THROTTLE",
            stick = StickConfig(Axis.NONE, Axis.RY, invertY = true, combined = true), color = 0xff27243a.toInt())
        val controls = current.controls.filterNot { it.kind == ControlKind.STICK } + upper + lower
        val oldCombined = current.copy(controls = controls)
        val oldRacing = oldCombined.copy(id = "racing", preset = "racing", name = "Conventional racing",
            combined = false, controls = controls.map { if (it.id == "upper") it.copy(label = "STEER") else it })
        val oldTilt = oldRacing.copy(id = "tilt", preset = "tilt", name = "Tilt steering",
            motion = MotionConfig(mode = MotionMode.TILT),
            controls = oldRacing.controls.map { if (it.id == "upper") it.copy(hidden = true) else it })
        val edited = oldRacing.copy(controls = oldRacing.controls.dropLast(1))
        val copied = oldCombined.copy(id = "my-copy")

        assertEquals(listOf(current, Presets.default, Presets.baseline("tilt"), copied), Configuration.loadProfiles(
            Configuration.saveProfiles(listOf(oldCombined, oldRacing, oldTilt, copied))))
        assertEquals(listOf(edited), Configuration.loadProfiles(Configuration.saveProfiles(listOf(edited))))
    }

    @Test fun blankAndDerivedProfilesKeepIndependentIdentityAndOptionalAuthor() {
        val blank = Configuration.createProfile("My layout")
        val draft = blank.copy(author = "pad-user", motion = MotionConfig(mode = MotionMode.TILT))
        val copy = Configuration.createProfile("My race", Presets.default.copy(author = "another-user"))
        assertTrue(blank.controls.isEmpty())
        assertTrue(blank.swipeButtons)
        assertNotEquals(Presets.default.id, copy.id)
        assertEquals(Presets.default.controls, copy.controls)
        assertEquals("", copy.author)
        assertEquals(draft, Configuration.import(Configuration.export(draft)).copy(id = draft.id))
        assertEquals(draft, Configuration.loadProfiles(Configuration.saveProfiles(listOf(draft))).single())
        assertEquals(blank.copy(author = draft.author), Configuration.reset(draft))
    }

    @Test fun profileDescriptionsSurviveSharingAndLayoutReset() {
        val stock = Presets.default
        val profile = stock.copy(name = "Race night", author = "pad-user", description = "Item hold and volume shortcuts")
        assertEquals(profile, Configuration.import(Configuration.export(profile)).copy(id = profile.id))
        assertEquals(profile, Configuration.loadProfiles(Configuration.saveProfiles(listOf(profile))).single())
        assertEquals(profile, Configuration.reset(profile.copy(controls = emptyList())))
        assertEquals(profile.description, Configuration.createProfile("Race night copy", profile).description)

        assertNull(Configuration.import(Configuration.export(stock)).description)
        assertEquals("", Configuration.import(Configuration.export(stock.copy(description = ""))).description)
    }

    @Test fun thumbRestSurvivesSavingAndSharingAsItsOwnControlKind() {
        val rest = Control("rest", ControlKind.THUMB_REST, .85f, .55f, .08f, "Rest", opacity = .7f)
        val profile = Configuration.createProfile("Thumb rest").copy(controls = listOf(rest))
        assertEquals(profile, Configuration.loadProfiles(Configuration.saveProfiles(listOf(profile))).single())
        assertEquals(rest, Configuration.import(Configuration.export(profile)).controls.single())
        assertEquals(HapticStyle.OFF, rest.hapticStyle())
    }

    @Test fun buttonSubtextSavesAndExportsIndependentlyOfTheLabelAndGuide() {
        val button = Control("slash", ControlKind.BUTTON, .65f, .3f, .1f, "A", description = "Swing the boomerang",
            subtext = "Slash")
        val profile = Configuration.createProfile("Actions").copy(controls = listOf(button))
        assertEquals(button, Configuration.loadProfiles(Configuration.saveProfiles(listOf(profile))).single().controls.single())
        val exported = JSONObject(Configuration.export(profile))
        assertEquals(button, Configuration.import(exported.toString()).controls.single())
        exported.getJSONArray("controls").getJSONObject(0).remove("subtext")
        assertEquals(button.copy(subtext = ""), Configuration.import(exported.toString()).controls.single())
    }

    @Test fun desktopAimAndBindingsRoundTripAndOlderProfilesKeepGamepadReports() {
        val baseline = Presets.default
        assertFalse(Configuration.import(Configuration.export(baseline)).usesDesktopHid)
        val fire = Control("fire", ControlKind.BUTTON, .8f, .4f, .08f, desktopBinding = DesktopBinding.MOUSE_LEFT)
        val profile = baseline.copy(controls = listOf(fire), mouseAim = MouseAim(AimSide.LEFT, 1.75f, true))
        assertTrue(profile.usesDesktopHid)
        val json = Configuration.export(profile)
        assertEquals(Configuration.SCHEMA, JSONObject(json).getInt("schema"))
        assertEquals(profile, Configuration.import(json).copy(id = profile.id))
        val malformed = JSONObject(json)
        malformed.getJSONArray("controls").getJSONObject(0).put("desktopBinding", "INVALID")
        assertThrows(IllegalArgumentException::class.java) { Configuration.import(malformed.toString()) }
    }

    @Test fun persistsGyroTuningAndDefaultsOlderProfilesToUnfilteredMotion() {
        val older = Configuration.import(Configuration.export(Presets.default))
        assertEquals(1f, older.motion.gyroSensitivity, 0f)
        assertEquals(0, older.motion.gyroSmoothingMillis)
        val profile = older.copy(motion = older.motion.copy(
            mode = MotionMode.NATIVE, gyroSensitivity = 2.5f, gyroSmoothingMillis = 10,
        ))
        val exported = Configuration.export(profile)
        assertEquals(profile.motion, Configuration.import(exported).motion)
        assertEquals(profile, Configuration.loadProfiles(Configuration.saveProfiles(listOf(profile))).single())
        val invalid = JSONObject(exported)
        invalid.getJSONObject("motion").put("gyroSensitivity", -10)
        assertThrows(IllegalArgumentException::class.java) { Configuration.import(invalid.toString()) }
        invalid.getJSONObject("motion").put("gyroSensitivity", 3.5).put("gyroSmoothingMillis", 3000)
        assertThrows(IllegalArgumentException::class.java) { Configuration.import(invalid.toString()) }
    }

    @Test fun rejectsInvalidImportedProfileDescriptions() {
        val source = JSONObject(Configuration.export(Presets.default))
        for (invalid in listOf(42, "a".repeat(Configuration.MAX_PROFILE_DESCRIPTION + 1), "with\nline break")) {
            source.put("description", invalid)
            assertThrows(IllegalArgumentException::class.java) { Configuration.import(source.toString()) }
        }
    }

    @Test fun guideDescriptionsAndOptionalFeedbackSettingsRoundTrip() {
        val preset = Presets.profiles.first()
        val profile = preset.copy(showGuideOnFirstPlay = false, controls = preset.controls.map { control ->
            if (control.id == "l") control.copy(description = "Trail a shell for defense") else control
        })
        val imported = Configuration.import(Configuration.export(profile))
        assertEquals(profile, imported.copy(id = profile.id))
        assertEquals(profile, Configuration.loadProfiles(Configuration.saveProfiles(listOf(profile))).single())

        val settings = Settings(showInputTiming = true, stickFeedback = StickFeedbackSettings(
            enabled = false, strength = .82f, feel = StickFeel.FIRM, edge = true, straight = true, visualCenter = false,
        ))
        assertEquals(settings, Configuration.decodeSettings(Configuration.encodeSettings(settings)))
        assertFalse(Configuration.decodeSettings("{}").showInputTiming)
    }
    @Test fun savesBuiltInProfilesWithAndroidJson() {
        val presets = Presets.profiles
        val changed = presets.map { profile ->
            if (profile.id == "combined") {
                profile.copy(controls = profile.controls.map { it.copy(opacity = .62f) })
            } else profile
        }
        assertEquals(changed, Configuration.loadProfiles(Configuration.saveProfiles(changed)))
    }

    @Test fun profileExportImportRetainsSettingsAndCreatesIndependentIdentity() {
        val baseline = Presets.baseline("combined")
        val first = baseline.controls.first().copy(hidden = true, pressure = true, opacity = .4f, label = "USE")
        val edited = baseline.copy(name = "My racing layout", labels = Labels.XBOX,
            combinedX = Axis.RX, combinedY = Axis.LY, controls = listOf(first) + baseline.controls.drop(1),
            motion = MotionConfig(MotionMode.BOTH, Axis.RX, 36f, 1.4f, .14f, .6f, true))
        val json = Configuration.export(edited)
        assertEquals(5, JSONObject(json).getInt("schema"))
        val result = Configuration.import(json)
        assertNotEquals(edited.id, result.id)
        assertEquals(edited, result.copy(id = edited.id))
        assertEquals(listOf(edited, baseline), Configuration.loadProfiles(Configuration.saveProfiles(listOf(edited, baseline.copy(id = "another"))))
            .map { if (it.id == "another") it.copy(id = baseline.id) else it })
    }

    @Test fun rejectsMalformedOutOfRangeAndTooManyControls() {
        val original = Configuration.export(Presets.baseline("standard"))
        val malformed = listOf("", "{broken", "{\"schema\":2}", " ".repeat(Configuration.MAX_BYTES + 10),
            "[ ".repeat(20) + "0" + "]".repeat(20), original + original,
            JSONObject(original).put("schema", Configuration.SCHEMA + 1).toString())
        for (source in malformed) assertThrows(Exception::class.java) { Configuration.import(source) }
        val objectValue = JSONObject(original)
        val controls = objectValue.getJSONArray("controls")
        controls.getJSONObject(0).put("size", 2.0)
        assertThrows(IllegalArgumentException::class.java) { Configuration.import(objectValue.toString()) }
        controls.getJSONObject(0).put("size", .1)
        controls.getJSONObject(0).put("id", controls.getJSONObject(1).getString("id"))
        assertThrows(IllegalArgumentException::class.java) { Configuration.import(objectValue.toString()) }
        repeat(48) { controls.put(JSONObject()) }
        assertThrows(IllegalArgumentException::class.java) { Configuration.import(objectValue.toString()) }
    }

    @Test fun migratesSchemaOneAndPreservesLegacyAxisInversion() {
        val combined = Presets.baseline("combined")
        val lower = combined.controls.single { it.kind == ControlKind.STICK }.let {
            it.copy(id = "lower", stick = it.stick.copy(invertY = true))
        }
        val source = JSONObject(Configuration.export(combined.copy(controls = combined.controls + lower))).put("schema", 1)
        source.remove("motion")
        source.remove("combinedX")
        source.remove("combinedY")
        val controls = source.getJSONArray("controls")
        repeat(controls.length()) { controls.getJSONObject(it).getJSONObject("stick").remove("combined") }
        val imported = Configuration.import(source.toString())
        assertEquals(Axis.LX, imported.combinedX)
        assertEquals(Axis.RY, imported.combinedY)
        assertEquals(MotionMode.DISABLED, imported.motion.mode)
        assertTrue(imported.controls.first { it.id == "lower" }.stick.combined)
        assertTrue(imported.controls.first { it.id == "lower" }.stick.invertY)
    }

    @Test fun validProfilesSurviveMalformedSiblingAndResetPreservesName() {
        val base = Presets.baseline("combined")
        val edited = base.copy(id = "custom", name = "Custom", combined = false, controls = emptyList())
        val saved = "[{},${Configuration.export(edited)}]"
        assertEquals(listOf(edited), Configuration.loadProfiles(saved))
        assertEquals(Presets.profiles, Configuration.loadProfiles("[{}]"))
        assertEquals(base.copy(id = "custom", name = "Custom"), Configuration.reset(edited))
    }

    @Test fun preservesMacroThroughProfileSaveAndExport() {
        val preset = Presets.baseline("standard")
        val edited = preset.copy(controls = preset.controls.map { control ->
            if (control.id == "r") control.copy(macro = ButtonMacro(listOf(Button.EAST, Button.ZR), 100))
            else control
        })
        assertEquals(listOf(edited), Configuration.loadProfiles(Configuration.saveProfiles(listOf(edited))))
        assertEquals(edited, Configuration.import(Configuration.export(edited)).copy(id = edited.id))
    }

    @Test fun perControlHapticsPersistAndOlderProfilesUseAutomaticSignatures() {
        val base = Presets.baseline("standard")
        val customized = base.copy(controls = base.controls.map {
            when (it.id) {
                "east" -> it.copy(haptic = HapticStyle.DOUBLE)
                "r" -> it.copy(haptic = HapticStyle.OFF)
                else -> it
            }
        })
        assertEquals(customized, Configuration.loadProfiles(Configuration.saveProfiles(listOf(customized))).single())
        assertEquals(customized, Configuration.import(Configuration.export(customized)).copy(id = base.id))
        assertEquals(HapticStyle.DOUBLE, customized.controls.first { it.id == "east" }.hapticStyle())
        assertEquals(HapticStyle.OFF, customized.controls.first { it.id == "r" }.hapticStyle())

        val previous = JSONObject(Configuration.export(base)).put("schema", 3)
        val automatic = Configuration.loadProfiles("[$previous]").single().controls.associateBy { it.id }
        assertEquals(HapticStyle.FIRM, automatic.getValue("east").hapticStyle())
        assertEquals(HapticStyle.BUMPER, automatic.getValue("r").hapticStyle())
        assertEquals(HapticStyle.TRIGGER, automatic.getValue("zr").hapticStyle())
        assertEquals(HapticStyle.ROCKER, automatic.getValue("dpad").hapticStyle())
        val face = listOf("east", "south", "north", "west")
        assertEquals(4, face.map { automatic.getValue(it).hapticStyle() }.toSet().size)
    }

    @Test fun swipeButtonsAreStoredPerProfileAndOffInOlderProfiles() {
        val preset = Presets.baseline("standard").copy(swipeButtons = false)
        val enabled = preset.copy(id = "swipe", swipeButtons = true)
        val saved = listOf(preset, enabled)
        assertEquals(saved, Configuration.loadProfiles(Configuration.saveProfiles(saved)))
        assertTrue(Configuration.import(Configuration.export(enabled)).swipeButtons)

        val old = JSONObject(Configuration.export(preset))
        old.remove("swipeButtons")
        assertEquals(preset, Configuration.loadProfiles("[$old]").single())
        assertTrue(Configuration.reset(enabled).swipeButtons)
    }

    @Test fun allBuiltInProfilesDefaultToHoldAndSwipe() {
        assertTrue(Presets.profiles.all { it.swipeButtons && !it.rollButtons })
    }

    @Test fun olderProfilesKeepTheirExistingButtonsWithoutMacros() {
        val preset = Presets.baseline("standard")
        val old = JSONObject(Configuration.export(preset)).put("schema", 2)
        val loaded = Configuration.loadProfiles("[${old}]").single()
        assertEquals(preset, loaded)
        assertTrue(loaded.controls.none { it.macro != null })
    }

    @Test fun rejectsInvalidMacroOutputsAndTimingOnImport() {
        val preset = Presets.baseline("standard")
        val source = JSONObject(Configuration.export(preset))
        val control = source.getJSONArray("controls").getJSONObject(0)
        for (body in listOf(
            """{"tapMillis":10,"followUps":["EAST"]}""",
            """{"tapMillis":80,"followUps":[]}""",
            """{"tapMillis":80,"followUps":["A"]}""",
            """{"tapMillis":80.5,"followUps":["EAST"]}""",
            """{"tapMillis":80,"followUps":["EAST","EAST","EAST","EAST","EAST","EAST","EAST","EAST"]}""",
        )) {
            control.put("macro", JSONObject(body))
            assertThrows(IllegalArgumentException::class.java) { Configuration.import(source.toString()) }
        }
        control.put("kind", "STICK")
        control.put("macro", JSONObject("""{"tapMillis":80,"followUps":["EAST"]}"""))
        assertThrows(IllegalArgumentException::class.java) { Configuration.import(source.toString()) }
    }

    @Test fun settingsRoundTripAndRecoverIndividualInvalidValues() {
        val settings = Settings(23567, 250, false, .88f, false, .75f)
        assertEquals(settings, Configuration.decodeSettings(Configuration.encodeSettings(settings)))
        assertEquals(Settings(), Configuration.decodeSettings("broken"))
        val salvaged = Configuration.decodeSettings("""{"port":-1,"rate":60,"brightness":8,"volumeUp":"bad","animations":false}""")
        assertEquals(Settings(rate = 60, animations = false), salvaged)
    }

    @Test fun oldGlobalVolumeKeysAreIgnoredWhenReadingSettings() {
        val settings = Configuration.decodeSettings("""{"volumeUp":"L","volumeDown":"R","rate":60}""")
        assertEquals(Settings(rate = 60), settings)
        val saved = JSONObject(Configuration.encodeSettings(settings))
        assertFalse(saved.has("volumeUp"))
        assertFalse(saved.has("volumeDown"))
    }

    @Test fun fullscreenDefaultsOnAndAnOptOutSurvivesReloading() {
        val defaults = Configuration.decodeSettings("""{"rate":60}""")
        assertTrue(defaults.fullscreen)
        val windowed = defaults.copy(fullscreen = false)
        assertEquals(windowed, Configuration.decodeSettings(Configuration.encodeSettings(windowed)))
    }

    @Test fun recentProfilesKeepExplicitVolumeAssignmentsAndOlderProfilesDefaultToNone() {
        val preset = Presets.baseline("standard")
        val first = preset.controls.first().copy(volumeKeys = setOf(VolumeKey.UP, VolumeKey.DOWN))
        val profile = preset.copy(controls = listOf(first) + preset.controls.drop(1))
        assertEquals(profile.controls, Configuration.import(Configuration.export(profile)).controls)
        assertEquals(profile, Configuration.loadProfiles(Configuration.saveProfiles(listOf(profile))).single())
        assertTrue(Configuration.import(JSONObject(Configuration.export(preset)).put("schema", 4).toString())
            .controls.all { it.volumeKeys.isEmpty() })
    }

    @Test fun retainsRolledButtonsAndGridAndRumblePreferences() {
        val profile = Presets.baseline("racing").copy(swipeButtons = false, rollButtons = true)
        assertEquals(profile, Configuration.loadProfiles(Configuration.saveProfiles(listOf(profile))).single())
        val settings = Settings(snapToGrid = false, gridDp = 24, gameRumble = true, rumbleStrength = .45f,
            rumblePlayback = RumblePlayback.DIRECT)
        assertEquals(settings, Configuration.decodeSettings(Configuration.encodeSettings(settings)))
        assertEquals(16, Configuration.decodeSettings("""{"gridDp":22000}""").gridDp)
        for (legacy in listOf("DROIDOLLER", "PEANUTS", "bad")) {
            val migrated = Configuration.decodeSettings("""{"rumblePlayback":"$legacy"}""")
            assertEquals(RumblePlayback.IMMERSIVE, migrated.rumblePlayback)
        }
        assertEquals(RumblePlayback.IMMERSIVE, Configuration.decodeSettings("{}").rumblePlayback)
    }

    @Test fun tapToHoldSurvivesSavingAndSharingAndDefaultsOffForOlderProfiles() {
        val preset = Presets.baseline("standard")
        val profile = preset.copy(controls = preset.controls.map { it.copy(tapToHold = it.id == "l") })
        assertEquals(profile, Configuration.loadProfiles(Configuration.saveProfiles(listOf(profile))).single())
        assertEquals(profile.controls, Configuration.import(Configuration.export(profile)).controls)
        assertTrue(Configuration.import(Configuration.export(preset)).controls.none { it.tapToHold })
    }

    @Test fun defaultsToBluetoothAndEnablesBothKindsOfFeedback() {
        val defaults = Configuration.decodeSettings("{}")
        assertEquals(Transport.BLUETOOTH, defaults.transport)
        assertTrue(defaults.haptics)
        assertTrue(defaults.bluetoothRumble)
        assertTrue(defaults.gameRumble)
        assertEquals(.5f, defaults.hapticStrength, 0f)
        assertEquals(1f, defaults.rumbleStrength, 0f)
    }

    @Test fun preservesSavedTransportAndFeedbackPreferences() {
        val settings = Settings(transport = Transport.DSU, haptics = false, bluetoothRumble = false,
            gameRumble = false, hapticStrength = .25f, rumbleStrength = .4f, bluetoothAutoReconnect = false)
        assertEquals(settings, Configuration.decodeSettings(Configuration.encodeSettings(settings)))
        assertEquals(Settings(gameRumble = false), Configuration.decodeSettings("""{"gameRumble":false}"""))
    }
}
