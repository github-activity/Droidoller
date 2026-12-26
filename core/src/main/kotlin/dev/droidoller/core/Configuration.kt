package dev.droidoller.core

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

enum class Transport { DSU, BLUETOOTH }

data class Settings(
    val port: Int = Dsu.DEFAULT_PORT,
    val rate: Int = 125,
    val haptics: Boolean = true,
    val hapticStrength: Float = .5f,
    val animations: Boolean = true,
    val brightness: Float = 0f,
    val snapToGrid: Boolean = true,
    val gridDp: Int = 16,
    val gameRumble: Boolean = true,
    val rumbleStrength: Float = 1f,
    val transport: Transport = Transport.BLUETOOTH,
    val bluetoothRumble: Boolean = true,
    val rumblePlayback: RumblePlayback = RumblePlayback.IMMERSIVE,
    val bluetoothAutoReconnect: Boolean = true,
    val showInputTiming: Boolean = false,
    val stickFeedback: StickFeedbackSettings = StickFeedbackSettings(),
    val fullscreen: Boolean = true,
)

object Configuration {
    const val SCHEMA = 6
    private const val GAMEPAD_SCHEMA = 5
    const val MAX_BYTES = 256 * 1024
    const val MAX_PROFILES = 32
    const val MAX_CONTROLS = 48
    const val MAX_CONTROL_DESCRIPTION = 160
    const val MAX_BUTTON_SUBTEXT = 32
    const val MAX_PROFILE_DESCRIPTION = 160
    const val MAX_AUTHOR = 64
    val GRID_SPACING = listOf(8, 12, 16, 24, 32)

    // Match only the exact prior shipped layouts, so edited or copied profiles survive the preset refresh.
    private val legacyPresetDigests = setOf(
        "2c7b73b200e9c9007a0ca33cf9ec8e4ab9f2bc9a2c9e7ad2537a14eafe4cd28d", // Conventional racing
        "db3e1886142926ca7c491b7db714167c69ae53c98ae3fd8bd24a480d4bed2ad3",
        "dcca6f4d458b658f01fdc2564450a519038d6d93b7a73b5994d43d7e999e90fe", // Combined racing
        "3d114d46f3bc1777838dc83f6d160de445878232a8952b57e8271622b97d6aa5",
        "42219b49800938b0fe1ec228307acfe0bfe16a1ab9c3e5de2ebb13846300a3d4", // Tilt steering
        "a7ee296e9c53ea2c1a0ab24d5751fe10f95856e2eb69583eeb154e0ad9a6f270",
    )

    fun export(profile: Profile) = encode(profile).toString(2)
    fun import(source: String): Profile = decodeProfile(source).copy(id = newId())
    internal fun decodeProfile(source: String): Profile = parse(document(source))
    fun createProfile(name: String, base: Profile? = null): Profile =
        (base ?: Presets.blank).copy(id = newId(), name = name, author = "")
    fun newId(): String = UUID.randomUUID().toString()
    fun reset(profile: Profile): Profile = Presets.baseline(profile.preset).copy(
        id = profile.id, name = profile.name, author = profile.author, description = profile.description,
    )

    fun saveProfiles(profiles: List<Profile>): String = JSONArray(profiles.map(::encode)).toString()
    fun loadProfiles(source: String): List<Profile> {
        val array = JSONArray(source)
        val profiles = (0 until minOf(array.length(), MAX_PROFILES)).mapNotNull {
            runCatching { parse(array.getJSONObject(it)) }.getOrNull()
        }.distinctBy { it.id }
        return profiles.ifEmpty { Presets.profiles }.map { profile ->
            if (profile.id == profile.preset && profile.id in listOf("racing", "combined", "tilt")) {
                val baseline = Presets.baseline(profile.id)
                if (profile != baseline) {
                    val digest = MessageDigest.getInstance("SHA-256").digest(export(profile).encodeToByteArray()).toHexString()
                    if (digest in legacyPresetDigests) return@map baseline
                }
            }
            profile
        }
    }

    fun encodeSettings(s: Settings) = JSONObject()
        .put("schema", 1).put("port", s.port).put("rate", s.rate)
        .put("haptics", s.haptics).put("hapticStrength", s.hapticStrength.toDouble())
        .put("animations", s.animations).put("brightness", s.brightness.toDouble()).put("fullscreen", s.fullscreen)
        .put("snapToGrid", s.snapToGrid).put("gridDp", s.gridDp)
        .put("gameRumble", s.gameRumble).put("rumbleStrength", s.rumbleStrength.toDouble())
        .put("transport", s.transport.name).put("bluetoothRumble", s.bluetoothRumble)
        .put("bluetoothAutoReconnect", s.bluetoothAutoReconnect)
        .put("showInputTiming", s.showInputTiming)
        .put("stickFeedback", with(s.stickFeedback) {
            JSONObject().put("enabled", enabled).put("strength", strength.toDouble()).put("feel", feel.name)
                .put("pickup", pickup).put("center", center).put("edge", edge)
                .put("straight", straight).put("visualCenter", visualCenter)
        })
        .put("rumblePlayback", s.rumblePlayback.name).toString()

    fun decodeSettings(source: String): Settings {
        val defaults = Settings()
        val o = runCatching { document(source) }.getOrElse { return defaults }
        val stickFeedback = o.optJSONObject("stickFeedback") ?: JSONObject()
        val stickDefaults = defaults.stickFeedback
        return Settings(
            port = o.optInt("port").takeIf { it in 1..65535 } ?: Dsu.DEFAULT_PORT,
            rate = o.optInt("rate").takeIf { it in Dsu.RATES } ?: 125,
            haptics = o.optBoolean("haptics", defaults.haptics),
            hapticStrength = o.optDouble("hapticStrength").valid(.05f, 1f, defaults.hapticStrength),
            animations = o.optBoolean("animations", true),
            brightness = o.optDouble("brightness", 0.0).valid(0f, 1f, 0f),
            fullscreen = o.optBoolean("fullscreen", defaults.fullscreen),
            snapToGrid = o.optBoolean("snapToGrid", true),
            gridDp = o.optInt("gridDp").takeIf { it in GRID_SPACING } ?: 16,
            gameRumble = o.optBoolean("gameRumble", defaults.gameRumble),
            rumbleStrength = o.optDouble("rumbleStrength").valid(.05f, 1f, defaults.rumbleStrength),
            transport = Transport.entries.firstOrNull { it.name == o.optString("transport") } ?: defaults.transport,
            bluetoothRumble = o.optBoolean("bluetoothRumble", defaults.bluetoothRumble),
            bluetoothAutoReconnect = o.optBoolean("bluetoothAutoReconnect", defaults.bluetoothAutoReconnect),
            showInputTiming = o.optBoolean("showInputTiming"),
            stickFeedback = StickFeedbackSettings(
                enabled = stickFeedback.optBoolean("enabled", stickDefaults.enabled),
                strength = stickFeedback.optDouble("strength").valid(.05f, 1f, stickDefaults.strength),
                feel = StickFeel.entries.firstOrNull { it.name == stickFeedback.optString("feel") } ?: stickDefaults.feel,
                pickup = stickFeedback.optBoolean("pickup", stickDefaults.pickup),
                center = stickFeedback.optBoolean("center", stickDefaults.center),
                edge = stickFeedback.optBoolean("edge", stickDefaults.edge),
                straight = stickFeedback.optBoolean("straight", stickDefaults.straight),
                visualCenter = stickFeedback.optBoolean("visualCenter", stickDefaults.visualCenter),
            ),
            // The old default was written to settings even when the user never chose it.
            rumblePlayback = RumblePlayback.entries.firstOrNull { it.name == o.optString("rumblePlayback") }
                ?: defaults.rumblePlayback,
        )
    }

    private fun Double.valid(min: Float, max: Float, default: Float) =
        takeIf { isFinite() && toFloat() in min..max }?.toFloat() ?: default

    private fun document(source: String): JSONObject {
        require(source.length <= MAX_BYTES && source.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) {
            "The profile file is too large."
        }
        // Bound nesting before passing untrusted input to JSONObject.
        var depth = 0
        var inString = false
        var escaped = false
        for (character in source) {
            if (inString) {
                if (escaped) escaped = false
                else if (character == '\\') escaped = true
                else if (character == '"') inString = false
            } else when (character) {
                '"' -> inString = true
                '{', '[' -> require(++depth <= 12) { "The profile is nested too deeply." }
                '}', ']' -> require(--depth >= 0) { "Invalid profile JSON." }
            }
        }
        require(depth == 0 && !inString && source.trim().endsWith('}')) { "Invalid profile JSON." }
        val tokener = org.json.JSONTokener(source)
        val root = tokener.nextValue()
        require(root is JSONObject && tokener.nextClean() == '\u0000') { "Invalid profile JSON." }
        return root
    }

    private fun encode(p: Profile): JSONObject = JSONObject()
        .put("schema", if (p.usesDesktopHid) SCHEMA else GAMEPAD_SCHEMA)
        .put("id", p.id).put("name", p.name).put("preset", p.preset)
        .apply {
            if (p.author.isNotBlank()) put("author", p.author)
            p.description?.let { put("description", it) }
            if (p.mouseAim != MouseAim()) with(p.mouseAim) {
                put("mouseAim", JSONObject().put("side", side.name)
                    .put("sensitivity", sensitivity.toDouble()).put("invertY", invertY))
            }
        }
        .put("labels", p.labels.name).put("combined", p.combined).put("swipeButtons", p.swipeButtons)
        .put("rollButtons", p.rollButtons)
        .put("showGuideOnFirstPlay", p.showGuideOnFirstPlay)
        .put("combinedX", p.combinedX.name).put("combinedY", p.combinedY.name)
        .put("motion", with(p.motion) {
            JSONObject().put("mode", mode.name).put("axis", axis.name).put("degrees", degrees.toDouble())
                .put("sensitivity", sensitivity.toDouble()).put("deadzone", deadzone.toDouble()).put("smoothing", smoothing.toDouble())
                .put("inverted", inverted).also {
                    if (gyroSensitivity != 1f) it.put("gyroSensitivity", gyroSensitivity.toDouble())
                    if (gyroSmoothingMillis != 0) it.put("gyroSmoothingMillis", gyroSmoothingMillis)
                }
        }).put("controls", JSONArray(p.controls.map { c ->
            JSONObject().put("id", c.id).put("kind", c.kind.name).put("x", c.x.toDouble()).put("y", c.y.toDouble())
                .put("size", c.size.toDouble()).put("label", c.label).put("button", c.button.name)
                .put("opacity", c.opacity.toDouble()).put("color", c.color).put("hidden", c.hidden)
                .put("pressure", c.pressure).put("stick", with(c.stick) {
                    JSONObject().put("xAxis", xAxis.name).put("yAxis", yAxis.name)
                        .put("invertX", invertX).put("invertY", invertY)
                        .put("sensitivity", sensitivity.toDouble()).put("deadzone", deadzone.toDouble()).put("curve", curve.name)
                        .put("floating", floating).put("range", range.toDouble()).put("shape", shape.name)
                        .put("combined", combined)
                }).also { encoded ->
                    c.desktopBinding?.let { encoded.put("desktopBinding", it.name) }
                    if (c.haptic != HapticStyle.AUTO) encoded.put("haptic", c.haptic.name)
                    if (c.tapToHold) encoded.put("tapToHold", true)
                    if (c.description.isNotBlank()) encoded.put("description", c.description)
                    if (c.kind == ControlKind.BUTTON && c.subtext.isNotBlank()) encoded.put("subtext", c.subtext)
                    if (c.volumeKeys.isNotEmpty()) encoded.put("volumeKeys", JSONArray(c.volumeKeys.map { it.name }))
                    c.macro?.let { macro ->
                        encoded.put("macro", JSONObject().put("tapMillis", macro.tapMillis)
                            .put("followUps", JSONArray(macro.followUps.map { it.name })))
                    }
                }
        }))

    private fun parse(o: JSONObject): Profile {
        val schema = o.getInt("schema")
        require(schema in 1..SCHEMA) { "Unsupported profile version $schema." }
        val list = o.getJSONArray("controls")
        require(list.length() <= MAX_CONTROLS) { "A profile supports up to $MAX_CONTROLS controls." }
        val controls = (0 until list.length()).map { index ->
            val c = list.getJSONObject(index)
            val stick = c.optJSONObject("stick") ?: JSONObject()
            val kind = c.choice("kind", ControlKind.BUTTON)
            Control(
                c.safeString("id", 64), kind,
                c.number("x", 0f, 1f, .5f), c.number("y", 0f, 1f, .5f),
                c.number("size", .035f, .28f, .09f), c.safeString("label", 24, ""),
                c.choice("button", Button.EAST), StickConfig(
                    stick.choice("xAxis", Axis.LX), stick.choice("yAxis", Axis.LY),
                    stick.optBoolean("invertX"), stick.optBoolean("invertY"),
                    stick.number("sensitivity", .25f, 3f, 1f), stick.number("deadzone", 0f, .6f, .08f),
                    stick.choice("curve", Curve.LINEAR), stick.optBoolean("floating"),
                    stick.number("range", .25f, 2f, .8f), stick.choice("shape", Shape.CIRCLE),
                    stick.optBoolean("combined", schema == 1 && o.optBoolean("combined")),
                ), c.number("opacity", .15f, 1f, 1f), c.optInt("color", 0xff19212a.toInt()),
                c.optBoolean("hidden"), c.optBoolean("pressure"),
                macro = readMacro(c), haptic = c.choice("haptic", HapticStyle.AUTO),
                tapToHold = c.optBoolean("tapToHold"),
                description = c.safeString("description", MAX_CONTROL_DESCRIPTION, ""),
                volumeKeys = readVolumeKeys(c),
                desktopBinding = if (c.has("desktopBinding")) c.choice("desktopBinding", DesktopBinding.SPACE) else null,
                subtext = if (kind == ControlKind.BUTTON) c.safeString("subtext", MAX_BUTTON_SUBTEXT, "") else "",
            )
        }
        require(controls.map { it.id }.toSet().size == controls.size) { "Control IDs must be unique." }
        val motion = o.optJSONObject("motion") ?: JSONObject()
        val mouseAim = if (o.has("mouseAim")) o.getJSONObject("mouseAim") else JSONObject()
        return Profile(
            o.safeString("id", 64), o.safeString("name", 40), controls,
            o.safeString("preset", 64, "standard"), o.choice("labels", Labels.NINTENDO),
            o.optBoolean("combined"), o.choice("combinedX", Axis.LX), o.choice("combinedY", Axis.RY),
            MotionConfig(motion.choice("mode", MotionMode.DISABLED), motion.choice("axis", Axis.LX),
                motion.number("degrees", 10f, 85f, 40f), motion.number("sensitivity", .25f, 3f, 1f),
                motion.number("deadzone", 0f, .6f, .08f), motion.number("smoothing", 0f, .9f, .25f),
                motion.optBoolean("inverted"), motion.number("gyroSensitivity", .25f, 6f, 1f),
                motion.number("gyroSmoothingMillis", 0f, 40f, 0f).toInt()),
            swipeButtons = o.optBoolean("swipeButtons"),
            rollButtons = o.optBoolean("rollButtons") && !o.optBoolean("swipeButtons"),
            showGuideOnFirstPlay = o.optBoolean("showGuideOnFirstPlay", true),
            author = o.safeString("author", MAX_AUTHOR, ""),
            description = if (o.has("description")) o.safeString("description", MAX_PROFILE_DESCRIPTION, "") else null,
            mouseAim = MouseAim(mouseAim.choice("side", AimSide.OFF),
                mouseAim.number("sensitivity", .25f, 4f, 1f), mouseAim.optBoolean("invertY")),
        )
    }

    private fun readVolumeKeys(control: JSONObject): Set<VolumeKey> {
        if (!control.has("volumeKeys")) return emptySet()
        val keys = control.getJSONArray("volumeKeys")
        require(keys.length() <= VolumeKey.entries.size) { "Too many volume keys." }
        return (0 until keys.length()).mapTo(linkedSetOf()) { index ->
            val name = keys.getString(index)
            VolumeKey.entries.firstOrNull { it.name == name } ?: throw IllegalArgumentException("Invalid volume key.")
        }
    }

    private fun readMacro(control: JSONObject): ButtonMacro? {
        if (!control.has("macro")) return null
        val macro = control.getJSONObject("macro")
        val outputs = macro.getJSONArray("followUps")
        require(outputs.length() in 1..ButtonMacro.MAX_FOLLOW_UPS) { "Invalid macro length." }
        val tapMillis = macro.opt("tapMillis")
        require(tapMillis is Int && tapMillis in ButtonMacro.TAP_MILLIS) { "Invalid macro tap length." }
        return ButtonMacro(List(outputs.length()) { index ->
            val name = outputs.getString(index)
            Button.entries.firstOrNull { it.name == name } ?: throw IllegalArgumentException("Invalid macro button.")
        }, tapMillis)
    }

    private inline fun <reified T : Enum<T>> JSONObject.choice(key: String, default: T): T {
        if (!has(key)) return default
        return enumValues<T>().firstOrNull { it.name == optString(key) }
            ?: throw IllegalArgumentException("Invalid value for $key.")
    }

    private fun JSONObject.safeString(key: String, max: Int, default: String? = null): String {
        if (!has(key) && default != null) return default
        val value = opt(key) as? String ?: throw IllegalArgumentException("Missing or invalid $key.")
        require(value.length <= max && (default == "" || value.isNotBlank()) && value.none { it.isISOControl() }) {
            "Invalid $key."
        }
        return value
    }

    private fun JSONObject.number(key: String, min: Float, max: Float, default: Float): Float {
        if (!has(key)) return default
        val value = (opt(key) as? Number)?.toFloat()
        require(value != null && value.isFinite() && value in min..max) { "Invalid value for $key." }
        return value
    }
}
