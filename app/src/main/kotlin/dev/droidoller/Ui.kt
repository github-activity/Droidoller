package dev.droidoller

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import dev.droidoller.core.Control
import dev.droidoller.core.ControlKind
import dev.droidoller.core.Dsu
import dev.droidoller.core.GameRumble
import dev.droidoller.core.Profile
import dev.droidoller.core.ServerState
import dev.droidoller.core.ServerStats
import dev.droidoller.core.Transport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val GamepadSidePadding = 8.dp
internal val GamepadHeaderHeight = 48.dp

@Composable
internal fun Droidoller(activity: MainActivity) {
    val snackbar = remember { SnackbarHostState() }
    val screen = activity.screen
    val bluetooth = activity.bluetoothMode
    val rumble = screen == Screen.GAME && activity.gameRumbleEnabled && activity.canVibrate
    LaunchedEffect(activity, rumble) {
        if (rumble) {
            val period = GameRumble.INTERVAL_MILLIS
            var tick = SystemClock.uptimeMillis()
            while (true) {
                activity.updateGameRumble()
                val now = SystemClock.uptimeMillis()
                tick += ((now - tick) / period + 1) * period
                delay(tick - now)
            }
        }
    }
    val batteryPolling = activity
    LaunchedEffect(batteryPolling) {
        while (true) {
            activity.battery = withContext(Dispatchers.IO) { batteryStatus(activity) }
            delay(15_000)
        }
    }
    var addresses by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(activity, bluetooth) {
        while (!bluetooth) {
            addresses = withContext(Dispatchers.IO) { localAddresses(activity) }
            delay(2_000)
        }
    }
    fun visibleStats(): ServerStats {
        val current = activity.server.stats
        if (screen != Screen.GAME) return current
        return ServerStats(state = current.state, clients = current.clients, error = current.error)
    }
    var stats by remember(screen) { mutableStateOf(visibleStats()) }
    LaunchedEffect(activity, screen, bluetooth) {
        while (!bluetooth) {
            stats = visibleStats()
            delay(250)
        }
    }
    val message = activity.message
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message, duration = SnackbarDuration.Short)
            activity.consumeMessage()
        }
    }
    BackHandler(screen != Screen.HOME && screen != Screen.EDITOR) { activity.show(Screen.HOME) }
    var settingsSection by rememberSaveable { mutableStateOf(SettingsSection.NETWORK) }
    val fullscreen = activity.settings.fullscreen
    CompositionLocalProvider(LocalFullscreen provides fullscreen) {
        MaterialTheme(colorScheme = nexusColors) {
            if (activity.bluetoothMode && activity.bluetoothPickerOpen) BluetoothDevicePicker(activity)
            Surface(Modifier.fillMaxSize(), color = Ink, contentColor = MaterialTheme.colorScheme.onBackground) {
                val insets = if (fullscreen)
                    WindowInsets.displayCutout.union(WindowInsets.waterfall).union(WindowInsets.ime)
                    else WindowInsets.safeDrawing
                BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
                    val minimumWide = 620.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val wide = maxWidth >= minimumWide && maxWidth > maxHeight
                    Column(Modifier.fillMaxSize()) {
                        if (screen != Screen.GAME && screen != Screen.EDITOR) Navigation(activity, stats, wide)
                        when (screen) {
                            Screen.HOME -> Home(activity, stats, addresses, wide)
                            Screen.PROFILES -> Profiles(activity, wide)
                            Screen.SETTINGS -> SettingsScreen(activity, stats, addresses, wide, settingsSection) {
                                settingsSection = it
                            }
                            Screen.DIAGNOSTICS -> Diagnostics(activity, stats, addresses, wide)
                            Screen.GAME -> Game(activity, stats, addresses)
                            Screen.EDITOR -> Editor(activity)
                        }
                    }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
                }
            }
        }
    }
}

@Composable
private fun Navigation(activity: MainActivity, stats: ServerStats, inline: Boolean) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = if (inline) 20.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.foundation.Image(painterResource(R.drawable.ic_droidoller), null, Modifier.size(30.dp))
            Text(
                stringResource(R.string.app_name),
                modifier = if (inline) Modifier else Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (inline) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                NavigationButtons(activity)
            }
            when {
                !activity.bluetoothMode -> ServerBadge(stats)
                activity.bluetoothRecoveryStep == BluetoothRecoveryStep.RESTORE_SCANNING -> StatusPill("Restore scanning", Notice)
                activity.bluetoothRecoveryStep != null -> StatusPill("Bluetooth repair", Notice)
                activity.bluetoothStartPending -> StatusPill("Starting Bluetooth", TextMuted)
                else -> BluetoothBadge(activity.bluetoothStatus)
            }
        }
        if (!inline) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            NavigationButtons(activity)
        }
        HorizontalDivider(color = Line)
    }
}

@Composable
private fun NavigationButtons(activity: MainActivity) {
    Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
        for ((screen, label) in listOf(
            Screen.HOME to "Play", Screen.PROFILES to "Profiles",
            Screen.SETTINGS to "Settings", Screen.DIAGNOSTICS to "Diagnostics",
        )) {
            val active = activity.screen == screen
            TextButton(
                onClick = { activity.show(screen) },
                modifier = Modifier.semantics { selected = active },
                shape = ActionCorner,
                contentPadding = PaddingValues(horizontal = 10.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = if (active) Accent else TextMuted),
            ) {
                Text(label, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun ServerBadge(stats: ServerStats) {
    val text = when (stats.state) {
        ServerState.RUNNING -> if (stats.clients == 0) "Listening" else "${stats.clients} subscribed"
        ServerState.STARTING -> "Starting"
        ServerState.ERROR -> "Server error"
        ServerState.STOPPED -> "Offline"
    }
    val tint = when (stats.state) {
        ServerState.RUNNING -> Accent
        ServerState.ERROR -> Notice
        else -> TextMuted
    }
    StatusPill(text, tint)
}

@Composable
private fun StatusPill(text: String, tint: Color) {
    Surface(color = PanelAlt, border = BorderStroke(1.dp, Line), shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(tint, RoundedCornerShape(50)))
            Spacer(Modifier.width(6.dp))
            Text(text, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun BluetoothBadge(status: BluetoothStatus) {
    val text = when (status.state) {
        BluetoothState.OFF -> "Bluetooth off"
        BluetoothState.STARTING -> "Starting Bluetooth"
        BluetoothState.READY -> "Ready to pair"
        BluetoothState.CONNECTING -> "Connecting"
        BluetoothState.CONNECTED -> "Bluetooth connected"
        BluetoothState.ERROR -> "Bluetooth error"
    }
    val tint = when (status.state) {
        BluetoothState.CONNECTED -> Accent
        BluetoothState.ERROR -> Notice
        else -> TextMuted
    }
    StatusPill(text, tint)
}

@Composable
private fun Home(
    activity: MainActivity, stats: ServerStats, addresses: List<String>, wide: Boolean,
) {
    if (wide) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.weight(.39f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PlayPanel(activity, stats)
                if (!activity.bluetoothMode) Connection(activity, stats, addresses, compact = true)
            }
            PreviewPanel(activity, Modifier.weight(.61f).fillMaxHeight())
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PlayPanel(activity, stats)
            PreviewPanel(activity, Modifier.fillMaxWidth().height(250.dp))
            if (!activity.bluetoothMode) Connection(activity, stats, addresses)
        }
    }
}

@Composable
private fun PlayPanel(activity: MainActivity, stats: ServerStats) {
    NexusPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            TransportPicker(activity)
            val repair = activity.bluetoothRecoveryStep.takeIf { activity.bluetoothMode }
            if (repair != null) {
                BluetoothRecoveryControls(activity, repair)
                return@Column
            }
            val starting = activity.bluetoothStartPending
            val fixBluetooth = activity.bluetoothMode && !starting && activity.bluetoothStatus.canRecoverRegistration
            ActiveProfileLink(activity.profile.name) { activity.show(Screen.PROFILES) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                val waiting = starting || activity.bluetoothPlayWaiting
                Button(
                    onClick = if (fixBluetooth) activity::startBluetoothRecovery else activity::playFromHome,
                    enabled = !waiting || fixBluetooth, shape = ActionCorner,
                    colors = if (fixBluetooth) ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ) else ButtonDefaults.buttonColors(),
                    modifier = Modifier.semantics {
                        if (waiting && !fixBluetooth) stateDescription = if (starting) "Starting Bluetooth" else "Connecting"
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    if (waiting && !fixBluetooth) {
                        ConnectionSpinner()
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(when {
                        fixBluetooth -> "Fix Bluetooth"
                        starting -> "Starting…"
                        activity.bluetoothMode || stats.state == ServerState.RUNNING -> "Play"
                        else -> "Start & play"
                    })
                }
                if (activity.bluetoothMode) ManageBluetoothButton(activity)
            }
            if (fixBluetooth) {
                Text(HidStartupFailure.REGISTRATION_TIMEOUT.message, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            } else if (activity.bluetoothMode) BluetoothConnectionStatus(activity.bluetoothStatus, starting)
            else if (activity.profile.usesDesktopHid) Hint("This profile’s mouse and keyboard controls use Bluetooth.")
        }
    }
}

@Composable
private fun ActiveProfileLink(name: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(ActionCorner)
            .background(PanelAlt).border(1.dp, Line, ActionCorner)
            .clickable(role = Role.Button, onClickLabel = "Open Profiles", onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 11.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Active profile", color = TextMuted, style = MaterialTheme.typography.labelMedium)
            Text(name, color = TextBright, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(painterResource(R.drawable.ic_chevron_end), null, Modifier.size(19.dp), tint = Accent)
    }
}

@Composable
internal fun TransportPicker(activity: MainActivity) {
    if (!activity.bluetoothAvailable && !activity.bluetoothMode) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SelectionChip("Bluetooth", activity.bluetoothMode) {
            activity.applySettings(activity.settings.copy(transport = Transport.BLUETOOTH))
        }
        SelectionChip("Wi-Fi DSU", !activity.bluetoothMode) {
            activity.applySettings(activity.settings.copy(transport = Transport.DSU))
        }
    }
}

@Composable
internal fun BluetoothConnection(activity: MainActivity) {
    PanelGroup("Bluetooth gamepad") {
        BluetoothConnectionStatus(activity.bluetoothStatus, activity.bluetoothStartPending)
        ManageBluetoothButton(activity)
    }
}

@Composable
private fun BluetoothConnectionStatus(status: BluetoothStatus, startPending: Boolean) {
    val stateText = if (startPending) "Starting Bluetooth…" else when (status.state) {
        BluetoothState.STARTING -> "Starting Bluetooth…"
        BluetoothState.CONNECTED -> status.host?.let { "Connected to $it" }
        BluetoothState.CONNECTING -> status.host?.let {
            when {
                status.connectedDevice != null -> "Switching to $it…"
                status.reconnectAttempt == 2 -> "Retrying $it…"
                else -> "Connecting to $it…"
            }
        } ?: "Disconnecting…"
        else -> null
    }
    stateText?.let { Text(it, color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
        overflow = TextOverflow.Ellipsis) }
    status.error?.let { Text(it, color = Notice, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun ManageBluetoothButton(activity: MainActivity) {
    OutlinedButton(
        onClick = activity::openBluetoothPicker,
        shape = ActionCorner,
        contentPadding = PaddingValues(horizontal = 10.dp),
        border = BorderStroke(1.dp, Outline),
    ) { Text(if (activity.bluetoothRecoveryStep != null) "Continue repair" else "Manage") }
}

@Composable
private fun BluetoothDevicePicker(activity: MainActivity) {
    val status = activity.bluetoothStatus
    val pairing = activity.bluetoothPairing
    val dismiss = if (pairing) activity::finishBluetoothPairing else activity::closeBluetoothPicker
    AppDialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            val wide = !pairing && status.canManageHosts && maxWidth >= 540.dp * LocalDensity.current.fontScale
            val height = maxHeight
            Surface(
                Modifier.widthIn(max = if (wide) 640.dp else 420.dp).fillMaxWidth().heightIn(max = height),
                shape = RoundedCornerShape(20.dp), color = Panel, border = BorderStroke(1.dp, Line),
            ) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (pairing) "Pair new device" else "Manage Bluetooth",
                            Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = dismiss) { Text(if (pairing) "Back" else "Done") }
                    }
                    HorizontalDivider(color = Line)
                    key(pairing) {
                        Column(
                            Modifier.fillMaxWidth().weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (pairing) {
                                Text("Open Bluetooth settings on the device you want to play on and select this phone.")
                                status.error?.let { Text(it, color = Notice, style = MaterialTheme.typography.bodySmall) }
                                val newDevices = activity.newlyPairedBluetoothDevices
                                if (newDevices.isNotEmpty()) BluetoothHostRows("Newly paired devices", newDevices,
                                    status, activity::connectBluetooth)
                            } else if (wide) {
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    Column(Modifier.weight(.44f)) { BluetoothManageStatus(activity) }
                                    Column(Modifier.weight(.56f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        BluetoothManageDevices(activity)
                                    }
                                }
                            } else {
                                BluetoothManageStatus(activity)
                                BluetoothManageDevices(activity)
                            }
                        }
                    }
                    val (label, action) = when {
                        pairing -> "Make discoverable again" to activity::makeBluetoothDiscoverable
                        status.canManageHosts -> "Pair new device" to activity::makeBluetoothDiscoverable
                        status.canRecoverRegistration -> "Fix Bluetooth" to activity::startBluetoothRecovery
                        status.error != null -> "Retry Bluetooth" to activity::startBluetoothFromPicker
                        else -> "Start Bluetooth" to activity::startBluetoothFromPicker
                    }
                    HorizontalDivider(color = Line)
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!pairing && status.state in BluetoothState.STARTING..BluetoothState.CONNECTED) {
                            TextButton(onClick = activity::stopBluetooth) { Text("Stop Bluetooth") }
                        }
                        if (status.state != BluetoothState.STARTING) {
                            Button(onClick = action, shape = ActionCorner) { Text(label) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionSpinner() {
    CircularProgressIndicator(Modifier.size(14.dp), color = Accent, strokeWidth = 2.dp)
}

@Composable
private fun BluetoothManageStatus(activity: MainActivity) {
    val status = activity.bluetoothStatus
    Surface(Modifier.fillMaxWidth(), color = PanelAlt, shape = ActionCorner) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            val label = when (status.state) {
                BluetoothState.OFF -> "Bluetooth off"
                BluetoothState.STARTING -> "Starting Bluetooth…"
                BluetoothState.READY -> if (status.paired.isEmpty()) "Ready to pair" else "Ready to connect"
                BluetoothState.CONNECTING -> when {
                    status.connectedDevice != null -> "Switching devices…"
                    status.attemptedDevice == null -> "Disconnecting…"
                    status.reconnectAttempt == 2 -> "Retrying connection…"
                    else -> "Connecting…"
                }
                BluetoothState.CONNECTED -> "Connected"
                BluetoothState.ERROR -> "Bluetooth error"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (status.state == BluetoothState.STARTING) ConnectionSpinner()
                Text(label, color = if (status.state == BluetoothState.CONNECTED) Accent else TextBright,
                    style = MaterialTheme.typography.titleSmall)
            }
            if (status.state == BluetoothState.CONNECTED) {
                status.connectedDevice?.let { Hint(it.name) }
            }
            status.error?.let { Text(it, color = Notice, style = MaterialTheme.typography.bodySmall) }
            Toggle("Automatically reconnect", activity.settings.bluetoothAutoReconnect) {
                activity.applySettings(activity.settings.copy(bluetoothAutoReconnect = it))
            }
            if (status.connectedDevice != null && status.state == BluetoothState.CONNECTED) {
                TextButton(onClick = activity::disconnectBluetoothHost, contentPadding = PaddingValues(horizontal = 3.dp)) {
                    Text("Disconnect device")
                }
            }
        }
    }
}

@Composable
private fun BluetoothManageDevices(activity: MainActivity) {
    val status = activity.bluetoothStatus
    if (!status.canManageHosts) {
        if (status.error != null) FlowRow {
            TextButton(onClick = { activity.show(Screen.DIAGNOSTICS) }) { Text("Diagnostics") }
            TextButton(onClick = activity::openAndroidBluetoothSettings) { Text("Android Bluetooth settings") }
            if (status.canRecoverRegistration) {
                TextButton(onClick = activity::startBluetoothFromPicker) { Text("Retry Bluetooth") }
            }
        }
        return
    }
    val current = status.connectedDevice
    val recent = status.recent.filter { it.address != current?.address }
    val recentAddresses = recent.mapTo(hashSetOf()) { it.address }
    val other = status.paired.filter { it.address != current?.address && it.address !in recentAddresses }
    if (status.paired.isEmpty()) Hint("Pair a new device to connect your phone as a Bluetooth gamepad.")
    if (recent.isNotEmpty()) BluetoothHostRows("Recent devices", recent, status, activity::connectBluetooth)
    if (other.isNotEmpty()) BluetoothHostRows("Other paired devices", other, status, activity::connectBluetooth)
}

@Composable
private fun BluetoothRecoveryControls(activity: MainActivity, step: BluetoothRecoveryStep) {
    val (title, detail) = when (step) {
        BluetoothRecoveryStep.TURN_OFF_RADIO -> "Turn off Bluetooth" to
            "Switch off Bluetooth in Android Settings, then return here."
        BluetoothRecoveryStep.CHECK_SCANNING -> "Check Bluetooth scanning" to
            "In Location services, switch off Bluetooth scanning if it’s on. Tell us its starting state when you return."
        BluetoothRecoveryStep.TURN_OFF_SCANNING -> "Turn off Bluetooth scanning" to
            "Switch it off temporarily in Location services. You’ll be prompted to restore it after the repair."
        BluetoothRecoveryStep.ENABLE_RADIO, BluetoothRecoveryStep.STARTING_GAMEPAD -> "Restarting Bluetooth gamepad" to
            "Accept Android’s prompt to turn Bluetooth back on."
        BluetoothRecoveryStep.RESTORE_SCANNING -> "Restore Bluetooth scanning" to
            "Bluetooth scanning was on before the repair. Turn it back on in Location services, then return here."
    }
    val waiting = step == BluetoothRecoveryStep.ENABLE_RADIO || step == BluetoothRecoveryStep.STARTING_GAMEPAD
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (waiting) ConnectionSpinner()
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
    Text(detail, color = TextMuted, style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!waiting) {
            Button(onClick = activity::openBluetoothRecoverySettings, shape = ActionCorner,
                contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(if (step == BluetoothRecoveryStep.TURN_OFF_RADIO) "Bluetooth settings" else "Scanning settings")
            }
        }
        when {
            step == BluetoothRecoveryStep.CHECK_SCANNING -> {
                TextButton(onClick = { activity.confirmOriginalBluetoothScanning(wasOn = false) }) { Text("Was off") }
                TextButton(onClick = { activity.confirmOriginalBluetoothScanning(wasOn = true) }) { Text("Switched it off") }
            }
            activity.bluetoothScanningState == null && step == BluetoothRecoveryStep.TURN_OFF_SCANNING ->
                TextButton(onClick = { activity.advanceBluetoothRecovery(confirmUnknownScanning = true) }) {
                    Text("Scanning is off")
                }
            activity.bluetoothScanningState == null && step == BluetoothRecoveryStep.RESTORE_SCANNING ->
                TextButton(onClick = { activity.advanceBluetoothRecovery(confirmUnknownScanning = true) }) {
                    Text("Scanning is back on")
                }
        }
        if (step != BluetoothRecoveryStep.RESTORE_SCANNING) {
            TextButton(onClick = activity::cancelBluetoothRecovery) { Text("Cancel") }
        }
    }
}

@Composable
private fun BluetoothHostRows(title: String, hosts: List<BluetoothHost>, status: BluetoothStatus,
    connect: (BluetoothHost) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(title)
        for (host in hosts) {
            val attempted = status.attemptedDevice?.address == host.address
            val connecting = attempted && status.state == BluetoothState.CONNECTING
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ActionCorner).background(PanelAlt)
                    .clickable(enabled = !connecting, role = Role.Button, onClick = { connect(host) })
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(host.name, Modifier.weight(1f), color = TextBright, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (connecting) {
                    ConnectionSpinner()
                    Text(if (status.reconnectAttempt == 2) "Retrying…" else "Connecting…", color = TextMuted,
                        style = MaterialTheme.typography.labelMedium)
                } else {
                    Text(if (attempted && status.error != null) "Retry" else "Connect", color = Accent,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun PreviewPanel(activity: MainActivity, modifier: Modifier) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val window = LocalWindowInfo.current.containerSize
    val insets = WindowInsets.displayCutout.union(WindowInsets.waterfall)
    val gameWidth = window.width - insets.getLeft(density, direction) - insets.getRight(density, direction) -
        with(density) { GamepadSidePadding.roundToPx() * 2 }
    val gameHeight = window.height - insets.getTop(density) - insets.getBottom(density) -
        with(density) { GamepadHeaderHeight.roundToPx() + DividerDefaults.Thickness.roundToPx() }
    val gameAspect = if (gameWidth > 0 && gameHeight > 0) gameWidth.toFloat() / gameHeight else 16f / 9f
    NexusPanel(modifier) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("Controller layout") }
                TextButton(onClick = { activity.show(Screen.EDITOR) }) { Text("Edit layout") }
            }
            Box(Modifier.weight(1f).fillMaxWidth().background(Ink, ActionCorner)
                .border(1.dp, Line, ActionCorner).padding(4.dp), contentAlignment = Alignment.Center) {
                ControllerSurface(activity.profile, Modifier.aspectRatio(gameAspect), activity, SurfaceMode.TEST)
            }
        }
    }
}

@Composable
internal fun Connection(activity: MainActivity, stats: ServerStats, addresses: List<String>, compact: Boolean = false) {
    val port = activity.settings.port
    val address = addresses.firstOrNull()
    NexusPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("Local connection") }
                if (!compact) ServerBadge(stats)
            }
            Spacer(Modifier.height(6.dp))
            Text(address?.let { "$it:$port" } ?: "No local IPv4 address", color = if (address != null) Accent else Notice,
                fontFamily = FontFamily.Monospace, fontSize = if (compact) 15.sp else 19.sp)
            Text("UDP · Slot ${Dsu.SLOT} · ${activity.settings.rate} Hz", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { address?.let(activity::copy) }, enabled = address != null,
                    contentPadding = PaddingValues(horizontal = 7.dp)) { Text("Copy IP") }
                TextButton(onClick = { address?.let { activity.copy("$it:$port") } }, enabled = address != null,
                    contentPadding = PaddingValues(horizontal = 7.dp)) { Text("Copy IP:port") }
            }
            if (!compact) {
                if (addresses.size > 1) {
                    Text("Other local addresses", color = TextMuted, style = MaterialTheme.typography.labelMedium)
                    for (other in addresses.drop(1)) {
                        TextButton(onClick = { activity.copy("$other:$port") }) { Text("$other:$port") }
                    }
                }
                Text(stats.error ?: when {
                    stats.state == ServerState.STOPPED -> "Start the server before adding a DSU controller in your emulator."
                    address == null -> "Join Wi-Fi or turn on a hotspot, then check for a local address."
                    stats.clients == 0 -> "Enter this address manually in your emulator. Both devices must be on the same LAN."
                    else -> "Receiving DSU subscription requests."
                }, color = if (stats.error != null) Notice else TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            val running = stats.state == ServerState.RUNNING || stats.state == ServerState.STARTING
            TextButton(
                onClick = { if (running) activity.stopServer() else activity.startServer() },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) { Text(if (running) "Stop server" else "Start server") }
        }
    }
}

@Composable
private fun Game(activity: MainActivity, stats: ServerStats, addresses: List<String>) {
    val profile = activity.profile
    val guide = remember(profile) { profile.controls.filter { !it.hidden && it.description.isNotBlank() } }
    var guideIndex by rememberSaveable(profile.id, activity.guideOpen) { mutableIntStateOf(0) }
    val annotated = if (activity.guideOpen) guide.getOrNull(guideIndex) else null
    BackHandler(annotated != null) { activity.setGuideOpen(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = GamepadSidePadding)) {
        GameHeader(activity, stats, addresses.firstOrNull(), guide.isNotEmpty())
        HorizontalDivider(color = PanelAlt)
        if (annotated != null) {
            val title = annotated.label.ifBlank {
                if (annotated.kind == ControlKind.BUTTON) annotated.buttonLabel(profile.labels)
                else annotated.kind.display()
            }
            Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = ActionCorner,
                color = Panel, border = BorderStroke(1.dp, Line)) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).heightIn(max = 76.dp).verticalScroll(rememberScrollState(0))) {
                        Text("$title  ·  ${guideIndex + 1} of ${guide.size}", style = MaterialTheme.typography.titleSmall)
                        Text(annotated.description, style = MaterialTheme.typography.bodySmall)
                    }
                    if (guideIndex > 0) TextButton(onClick = { guideIndex-- }) { Text("Back") }
                    if (guideIndex < guide.lastIndex) TextButton(onClick = { guideIndex++ }) { Text("Next") }
                    TextButton(onClick = { activity.setGuideOpen(false) }) {
                        Text(if (guideIndex < guide.lastIndex) "Skip" else "Done")
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            key(profile.id) {
                ControllerSurface(profile, Modifier.fillMaxSize(), activity, SurfaceMode.GAME, guideHighlight = annotated?.id)
            }
            if (activity.bluetoothMode && !activity.gameTransportReady) {
                val status = activity.bluetoothStatus
                val waiting = status.state == BluetoothState.STARTING || status.state == BluetoothState.CONNECTING
                val reconnect = activity.settings.bluetoothAutoReconnect && status.recent.isNotEmpty()
                Row(Modifier.align(Alignment.TopCenter).background(Ink).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val detail = when {
                        status.state == BluetoothState.CONNECTING -> status.host?.let { "Connecting to $it…" } ?: "Connecting…"
                        waiting -> "Starting Bluetooth…"
                        status.error != null -> status.error
                        reconnect -> "Bluetooth disconnected."
                        else -> "Bluetooth disconnected. Open Play to choose a host."
                    }
                    Text(detail, Modifier.weight(1f, fill = false), color = if (waiting) TextMuted else Notice,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                    if (status.canRecoverRegistration) {
                        TextButton(onClick = activity::startBluetoothRecovery) { Text("Fix Bluetooth") }
                    } else if (!waiting && reconnect) TextButton(onClick = activity::startBluetooth) { Text("Reconnect") }
                }
            } else if (!activity.bluetoothMode && stats.state == ServerState.ERROR) {
                Text(stats.error ?: "Could not start the server.", color = Notice,
                    modifier = Modifier.align(Alignment.TopCenter).background(Ink).padding(6.dp), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun GameHeader(activity: MainActivity, stats: ServerStats, ip: String?, hasGuide: Boolean) {
    var profilesOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    BackHandler(profilesOpen) { profilesOpen = false }
    val address = ip?.takeUnless { activity.bluetoothMode }?.let { "$it:${activity.settings.port}" }
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = GamepadHeaderHeight)) {
        val wide = maxWidth >= 550.dp * LocalDensity.current.fontScale
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { activity.show(Screen.HOME) }) { Text("‹ Exit") }
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { profilesOpen = true }) {
                    Text("${activity.profile.name} ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // Keep focus on gameplay so opening the profile picker does not pause Bluetooth input.
                DropdownMenu(expanded = profilesOpen, onDismissRequest = { profilesOpen = false },
                    properties = PopupProperties(focusable = false)) {
                    for (profile in activity.profiles) {
                        DropdownMenuItem(
                            text = { Text(profile.name, fontWeight = if (profile.id == activity.profile.id) FontWeight.Bold else FontWeight.Normal) },
                            onClick = { profilesOpen = false; activity.choose(profile.id) },
                            modifier = Modifier.semantics { selected = profile.id == activity.profile.id },
                        )
                    }
                }
            }
            TextButton(onClick = { activity.show(Screen.EDITOR) }) { Text("Edit") }
            if (activity.settings.showInputTiming) InputTiming(activity)
            if (wide && hasGuide) TextButton(onClick = { activity.setGuideOpen(true) }) { Text("Guide") }
            if (address != null || activity.profile.motion.mode.tilt || (hasGuide && !wide)) {
                Box {
                    TextButton(onClick = { moreOpen = true }) { Text("More") }
                    DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                        if (hasGuide && !wide) DropdownMenuItem(text = { Text("Control guide") },
                            onClick = { moreOpen = false; activity.setGuideOpen(true) })
                        if (activity.profile.motion.mode.tilt) DropdownMenuItem(text = { Text("Calibrate tilt") },
                            onClick = { moreOpen = false; activity.calibrate() })
                        if (address != null) DropdownMenuItem(text = { Text("Copy $address") },
                            onClick = { moreOpen = false; activity.copy(address) })
                    }
                }
            }
            if (wide) {
                if (activity.bluetoothMode) BluetoothBadge(activity.bluetoothStatus) else ServerBadge(stats)
            }
        }
    }
}

@Composable
private fun InputTiming(activity: MainActivity) {
    var millis by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(activity) {
        while (true) {
            millis = activity.inputHandoff.latestMillis()
            delay(1_000)
        }
    }
    val value = millis?.let { "$it ms" } ?: "—"
    Text("Send $value", color = TextMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
        modifier = Modifier.padding(horizontal = 4.dp))
}

@Composable
internal fun ControllerSurface(
    profile: Profile, modifier: Modifier, activity: MainActivity? = null,
    mode: SurfaceMode = SurfaceMode.PREVIEW, selection: String? = null, gridDp: Int = 0,
    onSelect: (String?) -> Unit = {}, onMove: (String, Float, Float) -> Unit = { _, _, _ -> },
    onResize: (String, Float) -> Unit = { _, _ -> },
    onDragEnd: (Boolean) -> Unit = {},
    guideHighlight: String? = null,
) {
    val playing = mode == SurfaceMode.GAME && activity?.gameTransportReady == true
    AndroidView(factory = { PadSurface(it) }, modifier = modifier, update = { view ->
        view.mode = mode
        view.profile = profile
        view.contentDescription = when (mode) {
            SurfaceMode.GAME -> "${profile.name} touchscreen controller"
            SurfaceMode.TEST -> "${profile.name} interactive controller preview"
            SurfaceMode.PREVIEW -> "${profile.name} layout preview"
            SurfaceMode.EDIT -> "Drag a control to move it"
        }
        view.input = if (playing) activity.input else null
        view.router = if (playing) activity.pointers else null
        view.selected = selection
        view.guideHighlight = guideHighlight
        view.measureInput = playing && activity?.settings?.showInputTiming == true
        view.showMouseAim = mode != SurfaceMode.GAME || activity?.bluetoothMode == true
        view.stickFeedback = if (mode == SurfaceMode.TEST || playing) activity?.settings?.let { settings ->
            val feedback = settings.stickFeedback
            val current = if (settings.haptics && activity.canVibrate) feedback else feedback.copy(enabled = false)
            current.takeIf { it.visualCenter || (it.enabled && (it.pickup || it.center || it.edge || it.straight)) }
        } else null
        view.onStickCue = { activity?.stickHaptic(it) }
        view.gridDp = gridDp
        view.gridHaptics = activity?.settings?.haptics == true
        view.animate = activity?.settings?.animations ?: false
        view.onPress = { control: Control ->
            if (activity != null && (mode == SurfaceMode.TEST || activity.screen == Screen.GAME)) {
                activity.haptic(control.hapticStyle())
            }
        }
        view.onSelect = onSelect
        view.onMove = onMove
        view.onResize = onResize
        view.onDragEnd = onDragEnd
        view.invalidate()
    })
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun Hint(text: String) {
    Text(text, color = TextMuted, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun BoxScope.ScrollIndicator(state: ScrollableState, gutterWidth: Dp) {
    val indicator = state.scrollIndicatorState ?: return
    val viewport = indicator.viewportSize
    val content = indicator.contentSize
    val range = content - viewport
    if (viewport <= 0 || range <= 0 || (!state.canScrollForward && !state.canScrollBackward)) return
    val scope = rememberCoroutineScope()
    val viewportHeight = with(LocalDensity.current) { viewport.toDp() }
    Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomEnd) {
        BoxWithConstraints(Modifier.width(gutterWidth).height(viewportHeight).padding(vertical = 6.dp)) {
            val thumbHeight = (maxHeight * (viewport.toFloat() / content) * .88f)
                .coerceIn(minOf(28.dp, maxHeight), maxHeight)
            val travel = maxHeight - thumbHeight
            val action = if (state.canScrollForward) Modifier
                .clickable(interactionSource = null, indication = null, role = Role.Button) {
                    scope.launch { state.animateScrollBy(viewport * .8f) }
                }
                .semantics { contentDescription = "Scroll down" }
            else Modifier
            Box(
                Modifier.align(Alignment.TopEnd)
                    .offset {
                        val fraction = (indicator.scrollOffset.toFloat() / range).coerceIn(0f, 1f)
                        IntOffset(0, (travel * fraction).roundToPx())
                    }
                    .fillMaxWidth().height(thumbHeight)
                    .then(action),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(5.dp).fillMaxHeight().background(TextMuted.copy(alpha = .64f), CircleShape))
            }
        }
    }
}

@Composable
internal fun PanelGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    PanelGroup(header = { SectionTitle(title) }, content = content)
}

@Composable
internal fun PanelGroup(header: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    NexusPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            header()
            content()
        }
    }
}

@Composable
internal fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AccentInk,
                checkedTrackColor = Accent,
                uncheckedThumbColor = TextMuted,
                uncheckedTrackColor = PanelAlt,
                uncheckedBorderColor = Outline,
            ),
        )
    }
}

@Composable
internal fun <T> Choice(
    label: String, value: T, values: List<T>, names: (T) -> String,
    onHelp: (() -> Unit)? = null, onChange: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f, fill = false))
            if (onHelp != null) {
                IconButton(onClick = onHelp, modifier = Modifier.size(40.dp)) {
                    Icon(painterResource(R.drawable.ic_info), "About ${label.lowercase()}",
                        Modifier.size(18.dp), tint = Accent)
                }
            }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            OutlinedButton(
                onClick = { expanded = true },
                shape = ActionCorner,
                border = BorderStroke(1.dp, Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(names(value), modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                Text("▾", color = Accent)
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                shape = ActionCorner,
                containerColor = PanelAlt,
                border = BorderStroke(1.dp, Line),
            ) {
                for (item in values) {
                    val active = item == value
                    DropdownMenuItem(
                        text = { Text(names(item), color = if (active) Accent else TextBright) },
                        modifier = Modifier.semantics { selected = active }
                            .background(if (active) AccentContainer else Color.Transparent),
                        onClick = { expanded = false; onChange(item) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun Meter(label: String, value: Float, range: ClosedFloatingPointRange<Float>, display: String,
    change: (Float) -> Unit, finish: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f))
        Text(display, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge, color = Accent)
    }
    val slider = remember(range) { SliderState(value, 0, range) }
    SideEffect { slider.value = value }
    Slider(state = slider, onValueChange = change, onValueChangeFinished = finish,
        colors = SliderDefaults.colors(inactiveTrackColor = Outline))
}
