package dev.droidoller.core

data class ButtonMacro(
    val followUps: List<Button> = listOf(Button.EAST),
    val tapMillis: Int = DEFAULT_TAP_MILLIS,
) {
    init {
        require(followUps.size in 1..MAX_FOLLOW_UPS) { "A macro needs 1 to $MAX_FOLLOW_UPS follow-up outputs." }
        require(tapMillis in TAP_MILLIS) { "Macro tap length must be 40–500 ms." }
    }

    companion object {
        const val MAX_FOLLOW_UPS = 7
        const val DEFAULT_TAP_MILLIS = 80
        val TAP_MILLIS = 40..500
    }
}

enum class HapticStyle(val label: String) {
    AUTO("Automatic"), OFF("Off"), FIRM("Firm click"), LIGHT("Light tap"), SNAP("Snap"),
    DOUBLE("Double tap"), BUMPER("Bumper"), TRIGGER("Trigger"), ROCKER("D-pad"),
    STICK_CLICK("Stick click"), SYSTEM("Menu click");

    companion object {
        fun forButton(button: Button): HapticStyle = when (button) {
            Button.EAST -> FIRM
            Button.SOUTH -> LIGHT
            Button.NORTH -> SNAP
            Button.WEST -> DOUBLE
            Button.L, Button.R -> BUMPER
            Button.ZL, Button.ZR -> TRIGGER
            Button.UP, Button.DOWN, Button.LEFT, Button.RIGHT -> ROCKER
            Button.L3, Button.R3 -> STICK_CLICK
            Button.PLUS, Button.MINUS, Button.HOME, Button.CAPTURE -> SYSTEM
        }
    }
}

enum class VolumeKey(val label: String, val badge: String) {
    UP("Volume up", "Vol +"), DOWN("Volume down", "Vol -"),
}

data class Control(
    val id: String,
    val kind: ControlKind,
    val x: Float,
    val y: Float,
    val size: Float,
    val label: String = "",
    val button: Button = Button.EAST,
    val stick: StickConfig = StickConfig(),
    val opacity: Float = 1f,
    val color: Int = 0xff19212a.toInt(),
    val hidden: Boolean = false,
    val pressure: Boolean = false,
    val macro: ButtonMacro? = null,
    val haptic: HapticStyle = HapticStyle.AUTO,
    val tapToHold: Boolean = false,
    val description: String = "",
    val volumeKeys: Set<VolumeKey> = emptySet(),
    val desktopBinding: DesktopBinding? = null,
    val subtext: String = "",
) {
    init {
        require(macro == null || kind == ControlKind.BUTTON) { "Only touch buttons can run a macro." }
        require(!tapToHold || (kind == ControlKind.BUTTON && macro == null)) {
            "Tap to hold requires a regular touch button."
        }
        require(volumeKeys.isEmpty() || kind == ControlKind.BUTTON) { "Only buttons can use volume keys." }
        require(desktopBinding == null || (kind == ControlKind.BUTTON && macro == null && !tapToHold)) {
            "A keyboard or mouse binding requires a momentary button."
        }
    }

    fun buttonLabel(labels: Labels) = label.ifBlank { desktopBinding?.label ?: button.label(labels) }

    fun hapticStyle(): HapticStyle = when {
        kind == ControlKind.STICK || kind == ControlKind.THUMB_REST -> HapticStyle.OFF
        haptic != HapticStyle.AUTO -> haptic
        kind == ControlKind.DPAD -> HapticStyle.ROCKER
        desktopBinding != null -> HapticStyle.LIGHT
        else -> HapticStyle.forButton(button)
    }
}

data class Profile(
    val id: String,
    val name: String,
    val controls: List<Control>,
    val preset: String = "standard",
    val labels: Labels = Labels.NINTENDO,
    val combined: Boolean = false,
    val combinedX: Axis = Axis.LX,
    val combinedY: Axis = Axis.RY,
    val motion: MotionConfig = MotionConfig(),
    val swipeButtons: Boolean = false,
    val rollButtons: Boolean = false,
    val showGuideOnFirstPlay: Boolean = true,
    val author: String = "",
    // An absent value uses the stock subtitle. An empty value clears it.
    val description: String? = null,
    val mouseAim: MouseAim = MouseAim(),
) {
    val usesDesktopHid = mouseAim.side != AimSide.OFF || controls.any { it.desktopBinding != null }
}

object Presets {
    internal val blank = Profile("scratch", "Blank profile", emptyList(), preset = "scratch", swipeButtons = true)
    val profiles: List<Profile> by lazy {
        listOf("racing", "standard", "combined", "tilt").map { id ->
            val path = "/droidoller/presets/$id.json"
            val json = checkNotNull(Presets::class.java.getResourceAsStream(path)) { "Missing preset $path" }
                .bufferedReader().use { it.readText() }
            Configuration.decodeProfile(json)
        }
    }
    val default get() = profiles.first()

    fun baseline(id: String) =
        if (id == blank.id) blank else profiles.firstOrNull { it.id == id } ?: profiles.first { it.id == "standard" }
}
