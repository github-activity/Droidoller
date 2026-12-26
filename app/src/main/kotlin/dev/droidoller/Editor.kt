package dev.droidoller

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.droidoller.core.AimSide
import dev.droidoller.core.Axis
import dev.droidoller.core.Button
import dev.droidoller.core.ButtonMacro
import dev.droidoller.core.Configuration
import dev.droidoller.core.Control
import dev.droidoller.core.ControlKind
import dev.droidoller.core.Curve
import dev.droidoller.core.DesktopBinding
import dev.droidoller.core.HapticStyle
import dev.droidoller.core.Labels
import dev.droidoller.core.MotionConfig
import dev.droidoller.core.MotionMode
import dev.droidoller.core.Profile
import dev.droidoller.core.VolumeKey
import dev.droidoller.core.Shape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.Locale
import kotlin.math.roundToInt

private enum class InspectorTab { LAYOUT, CONTROL, MOTION }

private enum class ButtonOutput(val label: String) {
    GAMEPAD("Gamepad"), KEYBOARD("Keyboard"), MOUSE("Mouse click"),
}

private enum class ButtonGesture(val label: String) {
    DIRECT("Direct press"),
    SWIPE("Hold and swipe"),
    ROLL("Roll between face buttons"),
}

internal data class ProfileDocuments(
    val import: () -> Unit,
    val export: (Profile) -> Unit,
)

internal fun profileFilename(name: String): String {
    val basename = name.replace(Regex("[^a-zA-Z0-9_-]+"), "-").trim('-').ifBlank { "droidoller-profile" }
    return "$basename.json"
}

@Composable
internal fun rememberProfileDocuments(activity: MainActivity): ProfileDocuments {
    val scope = rememberCoroutineScope()
    var export by remember { mutableStateOf<Profile?>(null) }
    val reader = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val source = checkNotNull(activity.contentResolver.openInputStream(uri)) { "Could not open this file." }
                    source.use { Configuration.import(it.readProfileText()) }
                }
            }
            result.fold(onSuccess = { activity.addProfile(it) },
                onFailure = { activity.inform("Import failed. ${it.message?.take(120).orEmpty()}") })
        }
    }
    val writer = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val profile = export
        export = null
        if (uri == null || profile == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")) { "Could not open the destination." }
                        .use { it.write(Configuration.export(profile).toByteArray(Charsets.UTF_8)) }
                }
            }
            result.fold(onSuccess = { activity.inform("Profile exported.") },
                onFailure = { activity.inform("Export failed. ${it.message.orEmpty()}") })
        }
    }
    return ProfileDocuments(
        { reader.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
        { profile ->
            export = profile
            writer.launch(profileFilename(profile.name))
        },
    )
}

internal fun InputStream.readProfileText() = readBoundedText(Configuration.MAX_BYTES)

internal fun InputStream.readBoundedText(maxBytes: Int): String {
    val bytes = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
        val length = read(buffer)
        if (length < 0) break
        require(bytes.size() + length <= maxBytes) { "This file is too large." }
        bytes.write(buffer, 0, length)
    }
    return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
}

private class History(profile: Profile) {
    var current by mutableStateOf(profile)
        private set
    private val undo = mutableStateListOf<Profile>()
    private val redo = mutableStateListOf<Profile>()
    private var beforeGesture: Profile? = null
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun edit(next: Profile, transient: Boolean = false) {
        if (next == current) return
        if (transient) {
            if (beforeGesture == null) beforeGesture = current
        } else {
            finish()
            record(current)
        }
        current = next
    }

    fun finish(cancelled: Boolean = false) {
        val prior = beforeGesture ?: return
        beforeGesture = null
        if (cancelled) current = prior else if (prior != current) record(prior)
    }

    private fun record(prior: Profile) {
        if (undo.size == 40) undo.removeAt(0)
        undo.add(prior)
        redo.clear()
    }

    fun undo() {
        finish()
        if (undo.isEmpty()) return
        redo.add(current)
        current = undo.removeAt(undo.lastIndex)
    }

    fun redo() {
        finish()
        if (redo.isEmpty()) return
        undo.add(current)
        current = redo.removeAt(redo.lastIndex)
    }
}

@Composable
internal fun Editor(activity: MainActivity) {
    val history = remember(activity.profile.id) { History(activity.profile) }
    val current = history.current
    var selected by remember { mutableStateOf<String?>(null) }
    val gridDp = if (activity.settings.snapToGrid) activity.settings.gridDp else 0
    var testing by remember { mutableStateOf(false) }
    var inspectorOpen by remember { mutableStateOf(false) }
    var inspectorTab by remember { mutableStateOf(InspectorTab.LAYOUT) }
    var exit by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    val selectedControl = current.controls.firstOrNull { it.id == selected }
    val returnScreen = activity.editorReturnScreen
    val backLabel = when (returnScreen) {
        Screen.PROFILES -> "Profiles"
        Screen.SETTINGS -> "Settings"
        Screen.GAME -> "Game"
        else -> "Play"
    }
    val close = {
        if (current != activity.profile) exit = true else activity.show(returnScreen)
    }
    BackHandler { if (testing) testing = false else close() }
    if (exit || reset) {
        AppAlertDialog(onDismissRequest = { exit = false; reset = false },
            title = { Text(if (exit) "Discard layout changes?" else "Reset layout?") },
            text = { Text(if (exit) "Your saved profile will be kept." else "Restore the preset controls and settings. You can undo this in the editor.") },
            confirmButton = { TextButton(onClick = {
                if (exit) activity.show(returnScreen) else history.edit(Configuration.reset(history.current))
                exit = false
                reset = false
            }) { Text(if (exit) "Discard" else "Reset") } },
            dismissButton = { TextButton(onClick = { exit = false; reset = false }) { Text("Cancel") } })
    }

    fun updateControl(control: Control, transient: Boolean = false) {
        history.edit(history.current.copy(controls = history.current.controls.map {
            if (it.id == control.id) control else it
        }), transient)
    }
    fun addControl(kind: ControlKind, copied: Control? = null) {
        val profile = history.current
        if (profile.controls.size >= Configuration.MAX_CONTROLS) {
            activity.inform("The layout supports up to ${Configuration.MAX_CONTROLS} controls.")
            return
        }
        val id = Configuration.newId()
        val control = if (copied == null) {
            val size = when (kind) {
                ControlKind.BUTTON, ControlKind.THUMB_REST -> .10f
                ControlKind.STICK, ControlKind.DPAD -> .145f
            }
            Control(id, kind, .5f, .5f, size)
        } else copied.copy(id = id, x = (copied.x + .045f).coerceAtMost(1f), y = (copied.y + .05f).coerceAtMost(1f))
        history.edit(profile.copy(controls = profile.controls + control))
        selected = id
    }

    Column(Modifier.fillMaxSize().padding(horizontal = GamepadSidePadding)) {
        Row(Modifier.fillMaxWidth().heightIn(min = GamepadHeaderHeight), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = close) { Text("‹  $backLabel") }
            Text(current.name, modifier = Modifier.weight(1f), color = TextBright, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            if (!testing) TextButton(onClick = {
                history.finish()
                inspectorTab = if (selectedControl == null) InspectorTab.LAYOUT else InspectorTab.CONTROL
                inspectorOpen = true
            }) { Text("Settings") }
            TextButton(onClick = {
                history.finish()
                testing = !testing
            }) { Text(if (testing) "Edit" else "Test") }
            Button(onClick = {
                history.finish()
                activity.updateProfile(history.current)
                activity.show(returnScreen)
            }, shape = ActionCorner) { Text("Save") }
        }
        HorizontalDivider(color = PanelAlt)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            ControllerSurface(current, Modifier.fillMaxSize(), activity,
                mode = if (testing) SurfaceMode.TEST else SurfaceMode.EDIT,
                selection = selected, gridDp = gridDp, onSelect = {
                    history.finish()
                    selected = it
                }, onMove = { id, x, y ->
                    history.current.controls.firstOrNull { it.id == id }?.let {
                        updateControl(it.copy(x = x, y = y), true)
                    }
                }, onResize = { id, size ->
                    history.current.controls.firstOrNull { it.id == id }?.let { updateControl(it.copy(size = size), true) }
                }, onDragEnd = history::finish)
            if (current.controls.isEmpty() && !testing) {
                OutlinedButton(
                    onClick = {
                        inspectorTab = InspectorTab.LAYOUT
                        inspectorOpen = true
                    },
                    modifier = Modifier.align(Alignment.Center),
                    shape = ActionCorner,
                ) { Text("Add controls") }
            }
        }
    }

    if (inspectorOpen) {
        AppDialog(onDismissRequest = { inspectorOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
                Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth(.94f).fillMaxHeight(.88f),
                    color = Panel, shape = ActionCorner, tonalElevation = 0.dp) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            SelectionChip("Layout", inspectorTab == InspectorTab.LAYOUT) { inspectorTab = InspectorTab.LAYOUT }
                            Spacer(Modifier.width(6.dp))
                            if (selectedControl != null) {
                                SelectionChip("Control", inspectorTab == InspectorTab.CONTROL) { inspectorTab = InspectorTab.CONTROL }
                                Spacer(Modifier.width(6.dp))
                            }
                            SelectionChip("Motion", inspectorTab == InspectorTab.MOTION) { inspectorTab = InspectorTab.MOTION }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { inspectorOpen = false }) { Text("Done") }
                        }
                        val scroll = rememberScrollState()
                        LaunchedEffect(inspectorTab, selected) { scroll.scrollTo(0) }
                        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (inspectorTab == InspectorTab.MOTION) {
                                MotionInspector(activity, current, update = { motion, transient ->
                                    history.edit(history.current.copy(motion = motion), transient)
                                }, finish = { history.finish() })
                            } else if (inspectorTab == InspectorTab.CONTROL && selectedControl != null) {
                                key(selectedControl.id) {
                                    ControlInspector(selectedControl, current, ::updateControl, { history.finish() },
                                        duplicate = { addControl(selectedControl.kind, selectedControl) }, remove = {
                                            history.edit(history.current.copy(
                                                controls = history.current.controls.filter { it.id != selected }))
                                            selected = null
                                            inspectorTab = InspectorTab.LAYOUT
                                        })
                                }
                            } else {
                                PanelGroup("Layout tools") {
                                    Toggle("Snap to grid", activity.settings.snapToGrid) {
                                        activity.applySettings(activity.settings.copy(snapToGrid = it))
                                    }
                                    if (activity.settings.snapToGrid) {
                                        Choice("Spacing", activity.settings.gridDp, Configuration.GRID_SPACING, { "$it dp" }) {
                                            activity.applySettings(activity.settings.copy(gridDp = it))
                                        }
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        TextButton(onClick = history::undo, enabled = history.canUndo) { Text("Undo") }
                                        TextButton(onClick = history::redo, enabled = history.canRedo) { Text("Redo") }
                                        TextButton(onClick = {
                                            addControl(ControlKind.BUTTON)
                                            inspectorOpen = false
                                        }) {
                                            Text("+ Button")
                                        }
                                        TextButton(onClick = {
                                            addControl(ControlKind.STICK)
                                            inspectorOpen = false
                                        }) {
                                            Text("+ Stick")
                                        }
                                        TextButton(onClick = {
                                            addControl(ControlKind.DPAD)
                                            inspectorOpen = false
                                        }) {
                                            Text("+ D-pad")
                                        }
                                        TextButton(onClick = {
                                            addControl(ControlKind.THUMB_REST)
                                            inspectorOpen = false
                                        }) {
                                            Text("+ Thumb rest")
                                        }
                                        TextButton(onClick = {
                                            history.edit(history.current.copy(
                                                controls = history.current.controls.map { it.copy(x = 1f - it.x) }))
                                        }) { Text("Mirror") }
                                        TextButton(onClick = {
                                            inspectorOpen = false
                                            reset = true
                                        }) { Text("Reset") }
                                    }
                                }
                                PanelGroup("Mouse aim") {
                                    val aim = current.mouseAim
                                    Choice("Aim area", aim.side, AimSide.entries, { it.label }) {
                                        history.edit(history.current.copy(mouseAim = aim.copy(side = it)))
                                    }
                                    if (aim.side != AimSide.OFF) {
                                        Hint("Drag in the outlined area to aim over Bluetooth. Controls inside it still work.")
                                        Meter("Sensitivity", aim.sensitivity, .25f..4f, factor(aim.sensitivity), { value ->
                                            history.edit(history.current.copy(mouseAim = aim.copy(sensitivity = value)), transient = true)
                                        }, { history.finish() })
                                        Toggle("Invert vertical", aim.invertY) {
                                            history.edit(history.current.copy(mouseAim = aim.copy(invertY = it)))
                                        }
                                    }
                                }
                                PanelGroup("Buttons and sticks") {
                                    val gesture = when {
                                        current.swipeButtons -> ButtonGesture.SWIPE
                                        current.rollButtons -> ButtonGesture.ROLL
                                        else -> ButtonGesture.DIRECT
                                    }
                                    Choice("Button gestures", gesture, ButtonGesture.entries, { it.label }) {
                                        history.edit(history.current.copy(swipeButtons = it == ButtonGesture.SWIPE,
                                            rollButtons = it == ButtonGesture.ROLL))
                                    }
                                    if (gesture == ButtonGesture.SWIPE) {
                                        Hint("Hold one regular button and slide onto another to press both.")
                                    } else if (gesture == ButtonGesture.ROLL) {
                                        Hint("Slide between nearby A, B, X or Y buttons to switch presses. Their edges can press both briefly.")
                                    }
                                    Choice("Button labels", current.labels, Labels.entries, { it.display() }) {
                                        history.edit(history.current.copy(labels = it))
                                    }
                                    Toggle("Show control guide on first play", current.showGuideOnFirstPlay) {
                                        history.edit(history.current.copy(showGuideOnFirstPlay = it))
                                    }
                                    Toggle("Combined sticks", current.combined) {
                                        history.edit(history.current.copy(combined = it))
                                    }
                                    if (current.combined) {
                                        Choice("Combined X", current.combinedX, Axis.entries, ::axisName) {
                                            history.edit(history.current.copy(combinedX = it))
                                        }
                                        Choice("Combined Y", current.combinedY, Axis.entries, ::axisName) {
                                            history.edit(history.current.copy(combinedY = it))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MotionInspector(
    activity: MainActivity, draft: Profile, update: (MotionConfig, Boolean) -> Unit, finish: () -> Unit,
) {
    val motion = draft.motion
    var showMotionHelp by rememberSaveable { mutableStateOf(false) }
    var calibration by remember(draft.id) { mutableStateOf<CalibrationPreview?>(null) }
    var calibrationStatus by remember { mutableStateOf<String?>(null) }
    var gyroStatus by remember(draft.id) { mutableStateOf<String?>(null) }
    calibration?.let { target ->
        DisposableEffect(draft.id, target) {
            activity.calibrating(draft, target)
            onDispose { activity.calibrating(null) }
        }
    }
    if (calibration == CalibrationPreview.GYRO) {
        LaunchedEffect(draft.id) {
            delay(1_600)
            gyroStatus = if (activity.motion.saveGyroCalibration()) "Gyro calibration saved."
            else "Calibration couldn’t get a steady reading. Set the phone down and try again."
            calibration = null
        }
    }
    PanelGroup("Motion and tilt steering") {
        Choice("Motion mode", motion.mode, MotionMode.entries, {
            when (it) {
                MotionMode.DISABLED -> "Disabled"
                MotionMode.NATIVE -> "Native motion"
                MotionMode.TILT -> "Tilt steering"
                MotionMode.BOTH -> "Native and tilt"
            }
        }, onHelp = { showMotionHelp = !showMotionHelp }) {
            calibration = null
            calibrationStatus = null
            gyroStatus = null
            update(motion.copy(mode = it), false)
        }
        if (showMotionHelp) {
            Hint("Disabled · Turns off motion input.")
            Hint("Native motion · Sends gyro and accelerometer data to games or emulators that accept Wi-Fi DSU or Switch-style Bluetooth motion. Use it for gyro aiming.")
            Hint("Tilt steering · Maps phone tilt to one stick axis over Bluetooth or Wi-Fi DSU.")
            Hint("Native and tilt · Sends motion data and tilt-to-stick input together.")
        }
        if (motion.mode.native && !activity.motion.fullMotion) {
            Hint("Full native motion requires an accelerometer and gyroscope.")
        }
        if (motion.mode.native) {
            SectionTitle("Gyro aiming")
            Meter("Gyro sensitivity", motion.gyroSensitivity, .25f..6f, factor(motion.gyroSensitivity),
                { update(motion.copy(gyroSensitivity = it), true) }, finish)
            Meter("Gyro smoothing", motion.gyroSmoothingMillis.toFloat(), 0f..40f,
                if (motion.gyroSmoothingMillis == 0) "Off" else "${motion.gyroSmoothingMillis} ms",
                { update(motion.copy(gyroSmoothingMillis = it.roundToInt()), true) }, finish)
            Hint("Raise sensitivity to aim with less phone movement. Smoothing steadies small jumps and adds a slight delay.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (calibration == CalibrationPreview.GYRO) {
                    TextButton(onClick = {
                        calibration = null
                        gyroStatus = null
                    }) { Text("Cancel gyro calibration") }
                } else {
                    TextButton(onClick = {
                        gyroStatus = "Keep the phone still…"
                        calibration = CalibrationPreview.GYRO
                    }, enabled = activity.motion.gyroAvailable && calibration == null) { Text("Calibrate gyro") }
                    TextButton(onClick = {
                        activity.motion.resetGyroCalibration(draft.id)
                        gyroStatus = "Gyro calibration reset."
                    }, enabled = activity.motion.gyroAvailable && calibration == null) { Text("Reset gyro calibration") }
                }
            }
            Hint(gyroStatus ?: "Set the phone down before calibrating. This corrects slow drift while it’s still.")
        }
        if (motion.mode.tilt) {
            if (!activity.motion.tiltAvailable) Hint("This phone does not provide a rotation-vector or gravity sensor.")
            Choice("Tilt axis", motion.axis, Axis.entries, ::axisName) { update(motion.copy(axis = it), false) }
            Toggle("Invert steering", motion.inverted) { update(motion.copy(inverted = it), false) }
            Meter("Tilt range", motion.degrees, 10f..85f, "${motion.degrees.toInt()}°",
                { update(motion.copy(degrees = it), true) }, finish)
            Meter("Tilt sensitivity", motion.sensitivity, .25f..3f, factor(motion.sensitivity),
                { update(motion.copy(sensitivity = it), true) }, finish)
            Meter("Deadzone", motion.deadzone, 0f.. .6f, percent(motion.deadzone),
                { update(motion.copy(deadzone = it), true) }, finish)
            Meter("Tilt smoothing", motion.smoothing, 0f.. .9f, percent(motion.smoothing),
                { update(motion.copy(smoothing = it), true) }, finish)
            SectionTitle("Tilt calibration")
            Hint("Hold the phone upright in your playing position. Neutral is saved on this phone.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (calibration != CalibrationPreview.TILT) {
                    TextButton(onClick = {
                        calibration = CalibrationPreview.TILT
                        calibrationStatus = "Hold the phone steady, then save neutral."
                    }, enabled = activity.motion.tiltAvailable && calibration == null) { Text("Start calibration") }
                } else {
                    TextButton(onClick = {
                        if (activity.motion.calibrate()) {
                            calibration = null
                            calibrationStatus = "Tilt neutral saved."
                        } else {
                            calibrationStatus = "Hold the phone more upright, then try again."
                        }
                    }) { Text("Save neutral") }
                    TextButton(onClick = {
                        calibration = null
                        calibrationStatus = null
                    }) { Text("Cancel calibration") }
                }
                TextButton(onClick = {
                    activity.motion.reset()
                    calibrationStatus = "Tilt neutral reset."
                }, enabled = activity.motion.tiltAvailable) { Text("Reset neutral") }
            }
            calibrationStatus?.let { Hint(it) }
        }
    }
}

@Composable
private fun ControlInspector(
    c: Control, profile: Profile, update: (Control, Boolean) -> Unit, finish: () -> Unit,
    duplicate: () -> Unit, remove: () -> Unit,
) {
    if (c.kind == ControlKind.BUTTON) {
        ButtonActions(c, profile) { update(it, false) }
    }
    PanelGroup(c.label.ifBlank { c.kind.display() }) {
        if (c.kind == ControlKind.THUMB_REST) {
            Hint("Rest your thumb here, then slide onto a nearby regular button. The rest sends no input.")
        }
        OutlinedTextField(c.label, { value ->
            if (value.length <= 24 && value.none { it.isISOControl() }) update(c.copy(label = value), true)
        }, Modifier.fillMaxWidth(), label = { Text("Custom label") }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { finish() }))
        if (c.kind == ControlKind.BUTTON) {
            OutlinedTextField(c.subtext, { value ->
                if (value.length <= Configuration.MAX_BUTTON_SUBTEXT && value.none { it.isISOControl() }) {
                    update(c.copy(subtext = value), true)
                }
            }, Modifier.fillMaxWidth(), label = { Text("Button subtext") }, singleLine = true,
                placeholder = { Text("Slash") },
                supportingText = { Text("Optional label shown near the button") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { finish() }))
        }
        OutlinedTextField(c.description, { value ->
            if (value.length <= Configuration.MAX_CONTROL_DESCRIPTION && value.none { it.isISOControl() }) {
                update(c.copy(description = value), true)
            }
        }, Modifier.fillMaxWidth(), label = { Text("What this control does") }, singleLine = true,
            supportingText = { Text("Optional text for the profile guide") },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { finish() }))
        Meter("Radius", c.size, .035f.. .28f, percent(c.size),
            { update(c.copy(size = it), true) }, finish)
        Meter("Opacity", c.opacity, .15f..1f, percent(c.opacity),
            { update(c.copy(opacity = it), true) }, finish)
        Choice("Color", c.color, (listOf(0xff19212a.toInt(), 0xff132d36.toInt(), 0xff27243a.toInt(),
            0xff363016.toInt(), 0xff3b2329.toInt(), 0xff253826.toInt()) + c.color).distinct(), {
            when (it) {
                0xff19212a.toInt() -> "Graphite"
                0xff132d36.toInt() -> "Teal"
                0xff27243a.toInt() -> "Violet"
                0xff363016.toInt() -> "Gold"
                0xff3b2329.toInt() -> "Rose"
                0xff253826.toInt() -> "Fern"
                else -> String.format(Locale.ROOT, "#%06X", it and 0xffffff)
            }
        }) { update(c.copy(color = it), false) }
        Toggle("Hide control", c.hidden) { update(c.copy(hidden = it), false) }
        if (c.kind == ControlKind.DPAD) HapticChoice(c) { update(it, false) }
        if (c.kind == ControlKind.STICK) {
            val s = c.stick
            Toggle("Use combined mapping", s.combined) { update(c.copy(stick = s.copy(combined = it)), false) }
            Choice("Horizontal axis", s.xAxis, Axis.entries, ::axisName) { update(c.copy(stick = s.copy(xAxis = it)), false) }
            Choice("Vertical axis", s.yAxis, Axis.entries, ::axisName) { update(c.copy(stick = s.copy(yAxis = it)), false) }
            Toggle("Invert horizontal", s.invertX) { update(c.copy(stick = s.copy(invertX = it)), false) }
            Toggle("Invert vertical", s.invertY) { update(c.copy(stick = s.copy(invertY = it)), false) }
            Toggle("Floating origin", s.floating) { update(c.copy(stick = s.copy(floating = it)), false) }
            Choice("Response curve", s.curve, Curve.entries, { it.display() }) { update(c.copy(stick = s.copy(curve = it)), false) }
            Choice("Normalization", s.shape, Shape.entries, { it.display() }) { update(c.copy(stick = s.copy(shape = it)), false) }
            Meter("Sensitivity", s.sensitivity, .25f..3f, factor(s.sensitivity),
                { update(c.copy(stick = s.copy(sensitivity = it)), true) }, finish)
            Meter("Deadzone", s.deadzone, 0f.. .6f, percent(s.deadzone),
                { update(c.copy(stick = s.copy(deadzone = it)), true) }, finish)
            Meter("Movement range", s.range, .25f..2f, percent(s.range),
                { update(c.copy(stick = s.copy(range = it)), true) }, finish)
        }
        FlowRow {
            TextButton(onClick = duplicate) { Text("Duplicate") }
            TextButton(onClick = remove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun ButtonActions(control: Control, profile: Profile, update: (Control) -> Unit) {
    val macro = control.macro
    val names: (Button) -> String = { buttonName(it, profile.labels) }
    PanelGroup("Button actions") {
        val binding = control.desktopBinding
        val output = when {
            binding == null -> ButtonOutput.GAMEPAD
            binding.isMouse -> ButtonOutput.MOUSE
            else -> ButtonOutput.KEYBOARD
        }
        Choice("Output", output, ButtonOutput.entries, { it.label }) { next ->
            if (next != output) when (next) {
                ButtonOutput.GAMEPAD -> update(control.copy(desktopBinding = null))
                ButtonOutput.KEYBOARD -> update(control.copy(desktopBinding = DesktopBinding.SPACE, macro = null, tapToHold = false))
                ButtonOutput.MOUSE -> update(control.copy(desktopBinding = DesktopBinding.MOUSE_LEFT, macro = null, tapToHold = false))
            }
        }
        if (binding == null) {
            Choice(if (macro == null) "Mapped button" else "First output", control.button, Button.entries, names) {
                update(control.copy(button = it))
            }
        } else {
            val options = if (binding.isMouse) DesktopBinding.mouse else DesktopBinding.keyboard
            Choice(if (binding.isMouse) "Click" else "Key", binding, options, { it.label }) {
                update(control.copy(desktopBinding = it))
            }
            Hint("Bluetooth · Hold the button to hold its output.")
        }
        val keyOptions = listOf(emptySet(), setOf(VolumeKey.UP), setOf(VolumeKey.DOWN), VolumeKey.entries.toSet())
        Choice("Volume key", control.volumeKeys, keyOptions, { keys ->
            when (keys.size) {
                0 -> "None"
                1 -> keys.first().label
                else -> "Both volume keys"
            }
        }) { update(control.copy(volumeKeys = it)) }
        for (key in control.volumeKeys) {
            val others = profile.controls.count { it.id != control.id && key in it.volumeKeys }
            if (others > 0) {
                val buttons = if (others == 1) "button" else "buttons"
                Text("${key.label} also triggers $others other $buttons in this profile.",
                    color = Notice, style = MaterialTheme.typography.bodySmall)
            }
        }
        HapticChoice(control, update)
        if (binding != null) return@PanelGroup
        Toggle("Button macro", macro != null) { enabled ->
            update(control.copy(macro = if (enabled) ButtonMacro() else null, tapToHold = false))
        }
        if (macro == null) {
            Toggle("Tap to hold", control.tapToHold) { update(control.copy(tapToHold = it)) }
            if (control.tapToHold) {
                Hint("Tap again to release. A regular button with the same mapping releases the hold and sends a fresh press.")
            } else {
                Toggle("Use touch pressure", control.pressure) { update(control.copy(pressure = it)) }
            }
            return@PanelGroup
        }

        Hint("A tap plays the sequence once. Keep your finger down to hold the final output.")
        for ((index, output) in macro.followUps.withIndex()) {
            val label = if (index == macro.followUps.lastIndex) "Final output" else "Output ${index + 2}"
            Choice(label, output, Button.entries, names) { button ->
                val outputs = macro.followUps.toMutableList()
                outputs[index] = button
                update(control.copy(macro = macro.copy(followUps = outputs)))
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                onClick = { update(control.copy(macro = macro.copy(followUps = macro.followUps + Button.EAST))) },
                enabled = macro.followUps.size < ButtonMacro.MAX_FOLLOW_UPS,
            ) { Text("Add output") }
            if (macro.followUps.size > 1) {
                TextButton(onClick = {
                    update(control.copy(macro = macro.copy(followUps = macro.followUps.dropLast(1))))
                }) { Text("Remove last") }
            }
        }

        val lengths = (listOf(40, 60, 80, 100, 150, 200, 300, 500) + macro.tapMillis).distinct().sorted()
        Choice("Tap length", macro.tapMillis, lengths, { "$it ms" }) {
            update(control.copy(macro = macro.copy(tapMillis = it)))
        }
    }
}

@Composable
private fun HapticChoice(control: Control, update: (Control) -> Unit) {
    Choice("Haptic feel", control.haptic, HapticStyle.entries, { it.label }) {
        update(control.copy(haptic = it))
    }
}

internal fun axisName(axis: Axis) = when (axis) {
    Axis.LX -> "Left X"
    Axis.LY -> "Left Y"
    Axis.RX -> "Right X"
    Axis.RY -> "Right Y"
    Axis.NONE -> "Unmapped"
}

internal fun buttonName(button: Button, labels: Labels) = when (button) {
    Button.EAST, Button.SOUTH, Button.WEST, Button.NORTH ->
        "${button.label(labels)} · ${button.display()}"
    Button.LEFT, Button.RIGHT, Button.UP, Button.DOWN -> "D-pad ${button.display().lowercase()}"
    else -> button.label(labels)
}

internal fun Enum<*>.display() = name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
internal fun percent(value: Float) = "${(value * 100).toInt()}%"
internal fun factor(value: Float) = String.format(Locale.ROOT, "%.2f×", value)
