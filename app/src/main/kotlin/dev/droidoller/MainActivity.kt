package dev.droidoller

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration as AndroidConfiguration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings as AndroidSettings
import android.util.Log
import android.view.KeyEvent
import android.view.Surface
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import dev.droidoller.core.Configuration
import dev.droidoller.core.DesktopInput
import dev.droidoller.core.DsuServer
import dev.droidoller.core.GameRumble
import dev.droidoller.core.HapticStyle
import dev.droidoller.core.InputHandoff
import dev.droidoller.core.StickCue
import dev.droidoller.core.Identity
import dev.droidoller.core.InputState
import dev.droidoller.core.MacroScheduler
import dev.droidoller.core.PointerRouter
import dev.droidoller.core.Profile
import dev.droidoller.core.ServerState
import dev.droidoller.core.Settings
import dev.droidoller.core.Transport
import dev.droidoller.core.VolumeButtons
import dev.droidoller.core.VolumeKey

enum class Screen { HOME, PROFILES, SETTINGS, DIAGNOSTICS, GAME, EDITOR }

class MainActivity : ComponentActivity() {
    lateinit var storage: Storage
        private set
    internal lateinit var bluetoothJournal: BluetoothJournal
        private set
    lateinit var input: InputState
        private set
    lateinit var pointers: PointerRouter
        private set
    lateinit var motion: MotionSensors
        private set
    lateinit var server: DsuServer
        private set

    var profiles by mutableStateOf<List<Profile>>(emptyList())
        private set
    var settings by mutableStateOf(Settings())
        private set
    var selected by mutableStateOf("")
        private set
    var screen by mutableStateOf(Screen.HOME)
        private set
    var editorReturnScreen = Screen.HOME
        private set
    private var calibrationProfile: Profile? = null
    private var calibrationTarget = CalibrationPreview.TILT
    internal var guideOpen by mutableStateOf(false)
        private set
    internal val inputHandoff = InputHandoff(SystemClock::uptimeMillis)
    var message by mutableStateOf<String?>(null)
        private set
    val profile get() = profiles.firstOrNull { it.id == selected } ?: profiles.first()

    @Volatile var battery = 0
    private var serverWanted = false
    private var bluetoothWanted = false
    private var bluetoothPermissionPrompt = false
    private var bluetoothEnablePrompt = false
    private var bluetoothEnableAccepted = false
    private var manualBluetoothStart by mutableStateOf(false)
    internal val bluetoothStartPending get() = bluetoothMode && manualBluetoothStart
    private var showDevicesAfterStart = false
    private var playOnBluetoothHost by mutableStateOf<String?>(null)
    internal val bluetoothPlayWaiting get() = bluetoothMode && playOnBluetoothHost != null
    private var pickerTarget: String? = null
    private var lastBluetoothHost by mutableStateOf<String?>(null)
    internal var bluetoothPickerOpen by mutableStateOf(false)
        private set
    private var bluetoothDevicesBeforePairing by mutableStateOf<Set<String>?>(null)
    internal val bluetoothPairing get() = bluetoothDevicesBeforePairing != null
    internal val newlyPairedBluetoothDevices get() =
        bluetoothDevicesBeforePairing?.let(bluetoothStatus::devicesPairedSince).orEmpty()
    private val bluetoothQuickPlayHost: String?
        get() = if (!settings.bluetoothAutoReconnect) null
            else if (bluetoothStatus.canManageHosts) bluetoothStatus.recent.firstOrNull()?.address
            else lastBluetoothHost
    internal var bluetoothRecoveryStep by mutableStateOf<BluetoothRecoveryStep?>(null)
        private set
    internal var bluetoothScanningState by mutableStateOf<Boolean?>(null)
        private set
    private var scanningWasOn: Boolean? = null
    private val restartBluetoothAfterShutdown = Runnable {
        if (bluetoothRecoveryStep == BluetoothRecoveryStep.ENABLE_RADIO && bluetoothMode && resumed && hasWindowFocus()) {
            if (bluetoothAdapterState() == BluetoothAdapter.STATE_OFF) {
                bluetoothRecoveryStep = BluetoothRecoveryStep.STARTING_GAMEPAD
                startBluetooth()
            } else {
                bluetoothRecoveryStep = BluetoothRecoveryStep.TURN_OFF_RADIO
            }
        }
    }
    private val bluetoothRadioTimeout = Runnable {
        if (manualBluetoothStart && !bluetoothEnablePrompt) {
            if (bluetoothAdapterState() == BluetoothAdapter.STATE_ON) continueBluetoothStart()
            else failBluetoothStart("Android did not turn Bluetooth on. Check Android Bluetooth settings.")
        }
    }
    private lateinit var identity: Identity
    private var bluetooth: BluetoothPad? = null
    internal var bluetoothStatus by mutableStateOf(BluetoothStatus())
        private set
    internal val bluetoothAvailable get() = Build.VERSION.SDK_INT >= 28 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
    internal val bluetoothMode get() = settings.transport == Transport.BLUETOOTH
    internal val gameTransportReady get() = !bluetoothMode ||
        (bluetoothStatus.state == BluetoothState.CONNECTED && bluetoothStatus.desktopReports == profile.usesDesktopHid)
    internal val bluetoothRumbleCommands get() = if (Build.VERSION.SDK_INT >= 28) bluetooth?.rumbleCommands ?: 0 else 0
    internal val bluetoothNonzeroRumbleCommands get() = if (Build.VERSION.SDK_INT >= 28)
        bluetooth?.rumbleInput?.nonzeroReports ?: 0 else 0
    internal val bluetoothLastRumbleLevel get() = if (Build.VERSION.SDK_INT >= 28)
        bluetooth?.rumbleInput?.lastNonzeroLevel ?: 0 else 0
    internal val gameRumbleEnabled get() = if (bluetoothMode) settings.bluetoothRumble else settings.gameRumble
    private var foreground = false
    private var resumed = false
    private var rotation = Surface.ROTATION_0
    private val gameRumble = GameRumble()
    private val gameVibrationAttributes by lazy {
        if (Build.VERSION.SDK_INT >= 33) VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_MEDIA).build()
        else null
    }
    private val phoneVibrator: Vibrator by lazy {
        if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }
    val canVibrate by lazy { phoneVibrator.hasVibrator() }
    private val touchHaptics by lazy { TouchHaptics(phoneVibrator) }
    private val hasVibrationAmplitude by lazy { phoneVibrator.hasAmplitudeControl() }
    private lateinit var volumeButtons: VolumeButtons
    private val lanPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && !bluetoothMode) {
            serverWanted = true
            if (foreground) server.start(settings.port, settings.rate)
        } else if (!granted) message = "Allow Nearby devices access in Android settings so Droidoller can receive local DSU packets."
    }
    private val bluetoothPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        bluetoothPermissionPrompt = false
        val granted = canUseBluetooth()
        bluetoothJournal.record("Nearby devices permission result: granted=$granted")
        if (bluetoothMode && bluetoothWanted && manualBluetoothStart) {
            if (granted) continueBluetoothStart()
            else failBluetoothStart("Allow Nearby devices to start Bluetooth gamepad mode.")
        }
    }
    private val bluetoothEnable = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        bluetoothEnablePrompt = false
        val radio = bluetoothAdapterState()
        bluetoothJournal.record("Enable dialog returned ${it.resultCode}; adapter=${radioName(radio)}")
        if (bluetoothMode && bluetoothWanted && manualBluetoothStart) {
            if (radio == BluetoothAdapter.STATE_ON || radio == BluetoothAdapter.STATE_TURNING_ON || it.resultCode == RESULT_OK) {
                bluetoothEnableAccepted = true
                continueBluetoothStart()
            } else failBluetoothStart("Turn on Bluetooth to use gamepad mode.")
        }
    }
    private val bluetoothDiscoverability = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode <= 0) finishBluetoothPairing()
        refreshBluetoothHosts()
    }
    private val bluetoothRecoverySettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        advanceBluetoothRecovery()
    }
    private val bluetoothRadio = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED) {
                refreshBluetoothHosts()
                return
            }
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (bluetoothMode || bluetoothWanted) bluetoothJournal.record("Adapter state changed to ${radioName(state)}")
            if (!bluetoothMode || Build.VERSION.SDK_INT < 28) return
            if (state == BluetoothAdapter.STATE_OFF && bluetoothRecoveryStep == BluetoothRecoveryStep.TURN_OFF_RADIO) {
                advanceBluetoothRecovery()
            }
            if (!bluetoothWanted) return
            when (state) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    bluetooth?.stop(keepLastError = true)
                    if (manualBluetoothStart) continueBluetoothStart()
                    else if (state == BluetoothAdapter.STATE_OFF && bluetoothRecoveryStep == BluetoothRecoveryStep.STARTING_GAMEPAD) {
                        failBluetoothStart("Bluetooth turned off before gamepad mode could start.")
                    }
                }
                BluetoothAdapter.STATE_ON -> advanceBluetoothStart()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        storage = Storage(this)
        lastBluetoothHost = storage.bluetoothHistory().firstOrNull()
        bluetoothJournal = BluetoothJournal(storage.bluetoothEvents(), storage::saveBluetoothEvents,
            mirror = { Log.i("DroidollerHID", it) })
        settings = supportedSettings(storage.settings())
        profiles = storage.profiles()
        selected = storage.selected()
        val inputHandler = Handler(Looper.getMainLooper())
        val scheduler = MacroScheduler { delayMillis, action ->
            val task = Runnable(action)
            val cancel = { inputHandler.removeCallbacks(task) }
            inputHandler.postDelayed(task, delayMillis)
            cancel
        }
        val desktopInput = DesktopInput {
            if (bluetoothMode && Build.VERSION.SDK_INT >= 28) bluetooth?.flushDesktopInput()
        }
        input = InputState(profile, scheduler, SystemClock::uptimeMillis, desktopInput) {
            if (!bluetoothMode) server.requestInputSend()
            else if (Build.VERSION.SDK_INT >= 28) bluetooth?.flushInput()
        }
        pointers = PointerRouter(input, scheduler)
        motion = MotionSensors(this, input, ::screenRotation, storage)
        rotation = screenRotation()
        battery = batteryStatus(this)
        identity = storage.identity(motion.fullMotion)
        server = DsuServer(identity, { input.snapshot }, { battery }, handoff = inputHandoff)
        volumeButtons = VolumeButtons(input, scheduler) { bluetoothMode }
        server.rumbleEnabled = settings.gameRumble && canVibrate
        serverWanted = savedInstanceState?.getBoolean("serverWanted") == true
        bluetoothWanted = savedInstanceState?.getBoolean("bluetoothWanted") == true
        bluetoothRecoveryStep = BluetoothRecoveryStep.entries.firstOrNull {
            it.name == savedInstanceState?.getString("bluetoothRecoveryStep")
        }
        scanningWasOn = savedInstanceState?.getString("bluetoothScanningWasOn")?.toBooleanStrictOrNull()
        bluetoothEnablePrompt = savedInstanceState?.getBoolean("bluetoothEnablePrompt") == true
        bluetoothEnableAccepted = savedInstanceState?.getBoolean("bluetoothEnableAccepted") == true
        bluetoothPermissionPrompt = savedInstanceState?.getBoolean("bluetoothPermissionPrompt") == true
        manualBluetoothStart = savedInstanceState?.getBoolean("manualBluetoothStart") == true
        showDevicesAfterStart = savedInstanceState?.getBoolean("showDevicesAfterStart") == true
        if (bluetoothRecoveryStep == null && bluetoothMode && storage.restoreBluetoothScanning) {
            finishBluetoothRepairAttempt(force = true)
        }
        if (bluetoothMode && bluetoothWanted && savedInstanceState?.getBoolean("bluetoothGame") == true) {
            screen = Screen.GAME
            guideOpen = shouldShowGuide() || (savedInstanceState.getBoolean("guideOpen") && hasGuide())
        }
        if (bluetoothAvailable) {
            bluetoothJournal.record("App started; adapter=${radioName(bluetoothAdapterState())}; permission=${canUseBluetooth()}")
            // Bluetooth state broadcasts come from Android's Bluetooth process.
            val bluetoothEvents = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(this, bluetoothRadio, bluetoothEvents,
                ContextCompat.RECEIVER_EXPORTED)
        }
        setContent { Droidoller(this) }
        val callback = window.callback
        window.callback = object : Window.Callback by callback {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                handleMappedVolumeKey(event) || callback.dispatchKeyEvent(event)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("serverWanted", serverWanted)
        outState.putBoolean("bluetoothWanted", bluetoothWanted)
        outState.putBoolean("bluetoothGame", bluetoothMode && screen == Screen.GAME)
        outState.putBoolean("guideOpen", guideOpen)
        outState.putString("bluetoothRecoveryStep", bluetoothRecoveryStep?.name)
        outState.putString("bluetoothScanningWasOn", scanningWasOn?.toString())
        outState.putBoolean("bluetoothEnablePrompt", bluetoothEnablePrompt)
        outState.putBoolean("bluetoothEnableAccepted", bluetoothEnableAccepted)
        outState.putBoolean("bluetoothPermissionPrompt", bluetoothPermissionPrompt)
        outState.putBoolean("manualBluetoothStart", manualBluetoothStart)
        outState.putBoolean("showDevicesAfterStart", showDevicesAfterStart)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        foreground = true
        if (!bluetoothMode && serverWanted && canUseLan() && server.stats.state == ServerState.STOPPED) {
            server.start(settings.port, settings.rate)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        advanceBluetoothRecovery()
        finishBluetoothPlayWhenFocused()
        advanceBluetoothStart()
        updateBluetoothInput()
        refreshBluetoothHosts()
        updateWindow()
        updateMotion()
    }

    override fun onPause() {
        resumed = false
        window.decorView.removeCallbacks(restartBluetoothAfterShutdown)
        clearGameInput()
        updateBluetoothInput()
        // Android can revoke HID registration in the background. Let it keep a live link where supported.
        if (Build.VERSION.SDK_INT >= 28) {
            bluetooth?.registrationWindowFocused = false
            bluetooth?.background()
        }
        updateMotion()
        super.onPause()
    }

    override fun onStop() {
        foreground = false
        server.stop()
        super.onStop()
    }

    override fun onDestroy() {
        window.decorView.removeCallbacks(restartBluetoothAfterShutdown)
        window.decorView.removeCallbacks(bluetoothRadioTimeout)
        server.close()
        if (bluetoothAvailable) unregisterReceiver(bluetoothRadio)
        if (Build.VERSION.SDK_INT >= 28) bluetooth?.close()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!::input.isInitialized) return
        if (Build.VERSION.SDK_INT >= 28) bluetooth?.registrationWindowFocused = hasFocus && resumed && !bluetoothPickerOpen
        if (!hasFocus) clearGameInput() else {
            updateWindow()
            finishBluetoothRecoveryWhenFocused()
            finishBluetoothPlayWhenFocused()
            advanceBluetoothStart()
        }
        updateBluetoothInput()
        updateMotion()
    }

    override fun onConfigurationChanged(newConfig: AndroidConfiguration) {
        super.onConfigurationChanged(newConfig)
        val currentRotation = screenRotation()
        if (currentRotation != rotation) {
            rotation = currentRotation
            clearGameInput()
            motion.configure(profile, false)
            updateMotion()
        }
    }

    private fun handleMappedVolumeKey(event: KeyEvent): Boolean {
        if (!isGameInputActive() || !::volumeButtons.isInitialized) return false
        val key = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> VolumeKey.UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> VolumeKey.DOWN
            else -> return false
        }
        if (!volumeButtons.isMapped(key) && !volumeButtons.owns(key)) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0 && !event.isCanceled) {
                volumeButtons.down(key)
            }
            KeyEvent.ACTION_UP -> volumeButtons.up(key, event.isCanceled)
            else -> return false
        }
        return true
    }

    fun show(target: Screen) {
        if (target == screen) return
        cancelBluetoothPlayRequest()
        closeBluetoothPicker()
        if (target == Screen.EDITOR) editorReturnScreen = screen
        clearGameInput()
        calibrationProfile = null
        screen = target
        guideOpen = target == Screen.GAME && shouldShowGuide()
        updateBluetoothInput()
        updateWindow()
        updateMotion()
    }

    private fun hasGuide() = profile.controls.any { !it.hidden && it.description.isNotBlank() }

    private fun shouldShowGuide() = profile.showGuideOnFirstPlay && !storage.hasSeenGuide(profile.id) && hasGuide()

    internal fun setGuideOpen(open: Boolean) {
        if (guideOpen == open || (open && !hasGuide())) return
        guideOpen = open
        if (!open) storage.markGuideSeen(profile.id)
    }

    fun play() {
        if (bluetoothMode) {
            if (bluetoothStatus.state != BluetoothState.CONNECTED) {
                message = "Connect a Bluetooth host before playing."
                return
            }
        } else if (server.stats.state in listOf(ServerState.STOPPED, ServerState.ERROR)) startServer()
        show(Screen.GAME)
    }

    fun startServer() {
        if (bluetoothMode) return
        message = null
        if (!canUseLan()) {
            lanPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            return
        }
        serverWanted = true
        if (foreground) server.start(settings.port, settings.rate)
    }

    fun stopServer() {
        serverWanted = false
        clearGameInput()
        server.stop()
    }

    internal fun startBluetooth() {
        if (!bluetoothMode || !bluetoothAvailable || Build.VERSION.SDK_INT < 28) return
        if (bluetoothRecoveryStep != null && bluetoothRecoveryStep != BluetoothRecoveryStep.STARTING_GAMEPAD) {
            show(Screen.HOME)
            return
        }
        bluetoothWanted = true
        manualBluetoothStart = true
        bluetoothJournal.record(
            "Start Bluetooth tapped; adapter=${radioName(bluetoothAdapterState())}; " +
                "permission=${canUseBluetooth()}; focused=${hasWindowFocus()}",
        )
        continueBluetoothStart()
    }

    internal fun startBluetoothFromPicker() {
        closeBluetoothPicker()
        cancelBluetoothPlayRequest()
        showDevicesAfterStart = true
        startBluetooth()
        // Give the activity another chance to continue once Compose removes the dialog window.
        window.decorView.post { if (manualBluetoothStart) continueBluetoothStart() }
    }

    internal fun playFromHome() {
        if (bluetoothMode && bluetoothRecoveryStep != null) return
        if (!bluetoothMode || bluetoothStatus.state == BluetoothState.CONNECTED) {
            play()
            return
        }
        if (bluetoothPlayWaiting || bluetoothStartPending) return
        if (bluetoothStatus.state == BluetoothState.CONNECTING) {
            bluetoothStatus.attemptedDevice?.let {
                showDevicesAfterStart = false
                playOnBluetoothHost = it.address
            }
            return
        }
        if (bluetoothStatus.canRecoverRegistration) {
            startBluetoothRecovery()
            return
        }
        if (bluetoothStatus.state == BluetoothState.ERROR) {
            openBluetoothPicker()
            return
        }
        val target = bluetoothQuickPlayHost
        if (bluetoothStatus.state == BluetoothState.STARTING) {
            showDevicesAfterStart = target == null
            playOnBluetoothHost = target
            return
        }
        if (bluetoothStatus.state == BluetoothState.READY) {
            val host = bluetoothStatus.recent.firstOrNull { it.address == target }
            if (host == null) openBluetoothPicker() else {
                playOnBluetoothHost = host.address
                connectBluetooth(host)
            }
            return
        }
        playOnBluetoothHost = target
        showDevicesAfterStart = target == null
        startBluetooth()
    }

    private fun cancelBluetoothPlayRequest() {
        playOnBluetoothHost = null
        showDevicesAfterStart = false
    }

    private fun finishBluetoothPlayWhenFocused() {
        val target = playOnBluetoothHost ?: return
        if (screen == Screen.HOME && resumed && hasWindowFocus() &&
            bluetoothStatus.state == BluetoothState.CONNECTED && bluetoothStatus.connectedDevice?.address == target) {
            cancelBluetoothPlayRequest()
            play()
        }
    }

    private fun advanceBluetoothStart() {
        if (manualBluetoothStart) continueBluetoothStart() else resumeBluetooth()
    }

    private fun continueBluetoothStart() {
        if (!bluetoothMode || !bluetoothWanted || !manualBluetoothStart || Build.VERSION.SDK_INT < 28 ||
            (bluetoothRecoveryStep != null && bluetoothRecoveryStep != BluetoothRecoveryStep.STARTING_GAMEPAD)) return
        val action = BluetoothStartAction.next(
            windowReady = resumed && hasWindowFocus() && !bluetoothPickerOpen,
            promptOpen = bluetoothEnablePrompt || bluetoothPermissionPrompt,
            permissionGranted = canUseBluetooth(),
            radio = bluetoothAdapterState(),
            enableAccepted = bluetoothEnableAccepted,
        )
        when (action) {
            BluetoothStartAction.WAIT -> Unit
            BluetoothStartAction.REQUEST_PERMISSION -> {
                bluetoothPermissionPrompt = true
                bluetoothJournal.record("Opening Nearby devices permission prompt")
                bluetoothPermissions.launch(arrayOf(
                    Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE,
                ))
            }
            BluetoothStartAction.WAIT_FOR_RADIO -> {
                window.decorView.removeCallbacks(bluetoothRadioTimeout)
                window.decorView.postDelayed(bluetoothRadioTimeout, 8_000L)
            }
            BluetoothStartAction.REQUEST_ENABLE -> {
                window.decorView.removeCallbacks(bluetoothRadioTimeout)
                try {
                    bluetoothEnablePrompt = true
                    bluetoothJournal.record("Opening Android Bluetooth enable dialog")
                    bluetoothEnable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } catch (_: android.content.ActivityNotFoundException) {
                    bluetoothEnablePrompt = false
                    failBluetoothStart("Turn on Bluetooth in Android settings.")
                } catch (_: SecurityException) {
                    bluetoothEnablePrompt = false
                    failBluetoothStart("Allow Nearby devices to turn on Bluetooth.")
                }
            }
            BluetoothStartAction.REGISTER -> {
                window.decorView.removeCallbacks(bluetoothRadioTimeout)
                bluetoothEnableAccepted = false
                resumeBluetooth()
            }
        }
    }

    private fun failBluetoothStart(reason: String) {
        bluetoothWanted = false
        manualBluetoothStart = false
        bluetoothEnableAccepted = false
        window.decorView.removeCallbacks(bluetoothRadioTimeout)
        cancelBluetoothPlayRequest()
        finishBluetoothRepairAttempt()
        bluetoothJournal.record(reason)
        inform(reason)
    }

    private fun resumeBluetooth() {
        if (!bluetoothMode || !bluetoothWanted || bluetoothEnablePrompt ||
            (bluetoothRecoveryStep != null && bluetoothRecoveryStep != BluetoothRecoveryStep.STARTING_GAMEPAD) ||
            Build.VERSION.SDK_INT < 28 || bluetoothAdapterState() != BluetoothAdapter.STATE_ON) return
        val access = BluetoothForeground.active(resumed, hasWindowFocus(), bluetoothPickerOpen) ?: return
        if (bluetooth == null) {
            if (access != BluetoothForeground.ACTIVITY) return
            val store = storage
            bluetooth = BluetoothPad(this, identity.mac, { input.snapshot }, input.desktop, { battery },
                store.bluetoothHistory(), store::saveBluetoothHistory, inputHandoff, bluetoothJournal) { next ->
                val changedHost = (bluetoothStatus.state == BluetoothState.CONNECTED) != (next.state == BluetoothState.CONNECTED) ||
                    bluetoothStatus.connectedDevice != next.connectedDevice
                bluetoothStatus = next
                if (next.canManageHosts || next.state == BluetoothState.ERROR) finishBluetoothRepairAttempt()
                if (changedHost && bluetoothMode) {
                    clearGameInput()
                    updateBluetoothInput()
                    updateMotion()
                }
                if (bluetoothMode) updateBluetoothPlayFlow(next)
            }
        }
        bluetooth?.rumblePlayback = settings.rumblePlayback
        bluetooth?.registrationWindowFocused = access == BluetoothForeground.ACTIVITY
        bluetooth?.start(settings.bluetoothAutoReconnect, manualBluetoothStart, access, profile.usesDesktopHid)
        if (access == BluetoothForeground.ACTIVITY) manualBluetoothStart = false
        updateBluetoothInput()
    }

    private fun updateBluetoothPlayFlow(next: BluetoothStatus) {
        // Registration needs the activity window to regain focus before the picker can reopen.
        if (next.state == BluetoothState.STARTING && bluetoothPickerOpen) {
            closeBluetoothPicker()
            showDevicesAfterStart = true
        }
        if (bluetoothPairing && !next.canManageHosts) finishBluetoothPairing()
        if (next.state == BluetoothState.CONNECTED) {
            next.connectedDevice?.let { lastBluetoothHost = it.address }
            val selected = pickerTarget != null && pickerTarget == next.connectedDevice?.address
            val justPaired = next.connectedDevice?.address?.let { address ->
                bluetoothDevicesBeforePairing?.let { address !in it }
            } == true
            if (selected || justPaired) closeBluetoothPicker()
        }
        if (showDevicesAfterStart && (next.canManageHosts || next.state == BluetoothState.ERROR)) {
            cancelBluetoothPlayRequest()
            if (next.state != BluetoothState.CONNECTED && !next.canRecoverRegistration) openBluetoothPicker()
        }
        if (screen != Screen.HOME) return
        if (next.state == BluetoothState.ERROR || next.state == BluetoothState.OFF && !manualBluetoothStart) {
            cancelBluetoothPlayRequest()
        } else if (playOnBluetoothHost != null) {
            when (next.state) {
                BluetoothState.READY -> {
                    if (next.error != null) cancelBluetoothPlayRequest()
                    else openBluetoothPicker()
                }
                BluetoothState.CONNECTING -> {
                    if (next.reconnectAttempt != null) next.attemptedDevice?.let { playOnBluetoothHost = it.address }
                }
                BluetoothState.CONNECTED -> {
                    if (next.connectedDevice?.address == playOnBluetoothHost) finishBluetoothPlayWhenFocused()
                    else cancelBluetoothPlayRequest()
                }
                else -> Unit
            }
        }
    }

    internal fun stopBluetooth() {
        if (bluetoothWanted) bluetoothJournal.record("Stop Bluetooth requested")
        bluetoothWanted = false
        manualBluetoothStart = false
        bluetoothEnableAccepted = false
        window.decorView.removeCallbacks(bluetoothRadioTimeout)
        if (bluetoothRecoveryStep != null) finishBluetoothRepairAttempt(force = true)
        cancelBluetoothPlayRequest()
        closeBluetoothPicker()
        clearGameInput()
        if (Build.VERSION.SDK_INT >= 28) bluetooth?.stop()
    }

    internal fun openAndroidBluetoothSettings() {
        try {
            startActivity(Intent(AndroidSettings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: android.content.ActivityNotFoundException) {
            inform("Open Bluetooth in Android Settings.")
        }
    }

    internal fun startBluetoothRecovery() {
        if (!bluetoothMode || !bluetoothStatus.canRecoverRegistration || bluetoothRecoveryStep != null) return
        show(Screen.HOME)
        closeBluetoothPicker()
        cancelBluetoothPlayRequest()
        bluetoothWanted = false
        manualBluetoothStart = false
        bluetoothEnableAccepted = false
        window.decorView.removeCallbacks(bluetoothRadioTimeout)
        if (Build.VERSION.SDK_INT >= 28) bluetooth?.stop(keepLastError = true)
        scanningWasOn = readBluetoothScanning()
        if (scanningWasOn == true) storage.restoreBluetoothScanning = true
        bluetoothRecoveryStep = BluetoothRecoveryStep.TURN_OFF_RADIO
        bluetoothJournal.record("Bluetooth repair started; scanning=${scanningWasOn ?: "unknown"}")
        advanceBluetoothRecovery()
    }

    internal fun cancelBluetoothRecovery() {
        if (bluetoothRecoveryStep == BluetoothRecoveryStep.STARTING_GAMEPAD) stopBluetooth()
        else finishBluetoothRepairAttempt(force = true)
    }

    internal fun openBluetoothRecoverySettings() {
        val destinations = when (bluetoothRecoveryStep) {
            BluetoothRecoveryStep.TURN_OFF_RADIO -> listOf(AndroidSettings.ACTION_BLUETOOTH_SETTINGS)
            BluetoothRecoveryStep.CHECK_SCANNING, BluetoothRecoveryStep.TURN_OFF_SCANNING, BluetoothRecoveryStep.RESTORE_SCANNING ->
                listOf("android.settings.LOCATION_SCANNING_SETTINGS", AndroidSettings.ACTION_LOCATION_SOURCE_SETTINGS)
            else -> return
        }
        for (action in destinations + AndroidSettings.ACTION_SETTINGS) {
            try {
                bluetoothRecoverySettings.launch(Intent(action))
                return
            } catch (_: android.content.ActivityNotFoundException) {
                // Settings destinations vary between phone vendors.
            } catch (_: SecurityException) {
                // Use the broader settings page if the specific activity is private.
            }
        }
        inform("Open Android Settings, then return to Droidoller.")
    }

    internal fun confirmOriginalBluetoothScanning(wasOn: Boolean) {
        if (bluetoothRecoveryStep != BluetoothRecoveryStep.CHECK_SCANNING) return
        scanningWasOn = wasOn
        if (wasOn) storage.restoreBluetoothScanning = true
        bluetoothRecoveryStep = BluetoothRecoveryStep.TURN_OFF_SCANNING
        advanceBluetoothRecovery(confirmUnknownScanning = true)
    }

    private fun readBluetoothScanning(): Boolean? = runCatching {
        when (AndroidSettings.Global.getInt(contentResolver, "ble_scan_always_enabled", -1)) {
            0 -> false
            1 -> true
            else -> null
        }
    }.getOrNull()

    internal fun advanceBluetoothRecovery(confirmUnknownScanning: Boolean = false) {
        val step = bluetoothRecoveryStep ?: return
        if (!bluetoothMode || step == BluetoothRecoveryStep.STARTING_GAMEPAD) return
        val scanning = readBluetoothScanning()
        bluetoothScanningState = scanning
        if (scanningWasOn == null && step == BluetoothRecoveryStep.TURN_OFF_RADIO && scanning != null) {
            scanningWasOn = scanning
            if (scanning) storage.restoreBluetoothScanning = true
        }
        val off = bluetoothAdapterState() == BluetoothAdapter.STATE_OFF
        val next = step.afterSettings(off, scanning, confirmUnknownScanning)
        bluetoothRecoveryStep = next
        if (step != next) bluetoothJournal.record("Bluetooth repair: $step → $next; radio off=$off; scanning=${scanning ?: "unknown"}")
        if (next == null) {
            storage.restoreBluetoothScanning = false
            scanningWasOn = null
            advanceBluetoothStart()
        }
        finishBluetoothRecoveryWhenFocused()
    }

    private fun finishBluetoothRecoveryWhenFocused() {
        if (bluetoothRecoveryStep != BluetoothRecoveryStep.ENABLE_RADIO || !bluetoothMode || !resumed || !hasWindowFocus()) return
        // The public adapter can report OFF while Android is still shutting down BLE scanning.
        window.decorView.removeCallbacks(restartBluetoothAfterShutdown)
        window.decorView.postDelayed(restartBluetoothAfterShutdown, 1_000L)
    }

    private fun finishBluetoothRepairAttempt(force: Boolean = false) {
        if (!force && bluetoothRecoveryStep != BluetoothRecoveryStep.STARTING_GAMEPAD) return
        window.decorView.removeCallbacks(restartBluetoothAfterShutdown)
        window.decorView.removeCallbacks(bluetoothRadioTimeout)
        val scanning = readBluetoothScanning()
        bluetoothScanningState = scanning
        bluetoothRecoveryStep = BluetoothRecoveryStep.afterRepair(storage.restoreBluetoothScanning, scanning)
        if (bluetoothRecoveryStep == null) storage.restoreBluetoothScanning = false
        scanningWasOn = null
        bluetoothJournal.record("Bluetooth repair finished; restore scanning=${bluetoothRecoveryStep == BluetoothRecoveryStep.RESTORE_SCANNING}")
    }

    @Suppress("DEPRECATION")
    internal fun bluetoothReport(): String = buildString {
        val info = packageManager.getPackageInfo(packageName, 0)
        appendLine("Droidoller Bluetooth diagnostics")
        appendLine("App ${info.versionName} (${PackageInfoCompat.getLongVersionCode(info)}) · $packageName")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Adapter ${radioName(bluetoothAdapterState())}; Nearby devices granted=${canUseBluetooth()}")
        appendLine("Gamepad ${bluetoothStatus.state}; auto-reconnect=${settings.bluetoothAutoReconnect}")
        appendLine("Start pending=$manualBluetoothStart; enable prompt=$bluetoothEnablePrompt; window focused=${hasWindowFocus()}")
        bluetoothRecoveryStep?.let {
            appendLine("Bluetooth repair $it; scanning restore pending=${storage.restoreBluetoothScanning}")
        }
        bluetoothStatus.error?.let { appendLine(it) }
        appendLine()
        appendLine("App Bluetooth events (UTC)")
        for (event in bluetoothJournal.entries.value) appendLine(event)
    }

    internal fun makeBluetoothDiscoverable() {
        if (!bluetoothPickerOpen || !bluetoothStatus.canManageHosts || !canUseBluetooth() || Build.VERSION.SDK_INT < 28) return
        if (!bluetoothPairing) {
            bluetoothDevicesBeforePairing = bluetoothStatus.paired.mapTo(hashSetOf()) { it.address }
            pickerTarget = null
            bluetooth?.setPairing(true)
        }
        val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
            .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
        try {
            bluetoothDiscoverability.launch(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            finishBluetoothPairing()
            message = "Open Android Bluetooth settings to pair this phone."
        } catch (_: SecurityException) {
            finishBluetoothPairing()
            message = "Allow Nearby devices to make this phone discoverable."
        }
    }

    internal fun connectBluetooth(host: BluetoothHost) {
        if (bluetoothPairing && newlyPairedBluetoothDevices.none { it.address == host.address }) return
        if (Build.VERSION.SDK_INT >= 28 && canUseBluetooth()) {
            val pad = bluetooth ?: return
            if (bluetoothPickerOpen) {
                // A picker can own focus even though Android has resumed the activity.
                resumeBluetooth()
                finishBluetoothPairing()
                pickerTarget = host.address
            }
            pad.connect(host.address) {
                if (!isDestroyed && bluetoothMode && bluetooth === pad && bluetoothWanted) {
                    if (pickerTarget == host.address) pickerTarget = null
                    if (playOnBluetoothHost == host.address) cancelBluetoothPlayRequest()
                    inform("Bluetooth gamepad is not ready. Start Bluetooth again if it stopped.")
                }
            }
        }
    }

    internal fun openBluetoothPicker() {
        if (bluetoothRecoveryStep != null) {
            show(Screen.HOME)
            return
        }
        cancelBluetoothPlayRequest()
        if (manualBluetoothStart || bluetoothStatus.state == BluetoothState.STARTING) {
            showDevicesAfterStart = true
            return
        }
        bluetoothPickerOpen = true
        resumeBluetooth()
        refreshBluetoothHosts()
    }

    internal fun closeBluetoothPicker() {
        bluetoothPickerOpen = false
        finishBluetoothPairing()
        pickerTarget = null
    }

    internal fun finishBluetoothPairing() {
        if (!bluetoothPairing) return
        bluetoothDevicesBeforePairing = null
        if (Build.VERSION.SDK_INT >= 28) bluetooth?.setPairing(false)
    }

    internal fun disconnectBluetoothHost() {
        cancelBluetoothPlayRequest()
        if (Build.VERSION.SDK_INT >= 28 && canUseBluetooth()) bluetooth?.disconnectHost()
    }

    internal fun refreshBluetoothHosts() {
        if (Build.VERSION.SDK_INT >= 28 && canUseBluetooth()) bluetooth?.refreshHosts()
    }

    fun applySettings(requested: Settings) {
        val next = supportedSettings(requested)
        val previous = settings
        if (previous.transport != next.transport) {
            stopServer()
            stopBluetooth()
        }
        settings = next
        if (previous.transport != next.transport && bluetoothMode && storage.restoreBluetoothScanning) {
            finishBluetoothRepairAttempt(force = true)
        }
        server.rumbleEnabled = next.gameRumble && canVibrate
        if (Build.VERSION.SDK_INT >= 28) {
            bluetooth?.rumblePlayback = next.rumblePlayback
            if (previous.bluetoothAutoReconnect != next.bluetoothAutoReconnect) {
                bluetooth?.setAutoReconnect(next.bluetoothAutoReconnect)
            }
        }
        if (!gameRumbleEnabled || previous.rumblePlayback != next.rumblePlayback) stopGameRumble()
        storage.save(next)
        updateWindow()
        if (previous.transport != next.transport) updateMotion()
        if (!bluetoothMode && serverWanted && foreground && canUseLan() &&
            (previous.port != next.port || previous.rate != next.rate)) server.start(next.port, next.rate)
    }

    private fun supportedSettings(value: Settings): Settings =
        if (value.transport == Transport.BLUETOOTH && !bluetoothAvailable) value.copy(transport = Transport.DSU)
        else value

    fun choose(id: String) {
        if (selected == id || profiles.none { it.id == id }) return
        selected = id
        if (screen == Screen.GAME) guideOpen = shouldShowGuide()
        saveProfiles()
    }

    fun updateProfile(value: Profile) {
        profiles = profiles.map { if (it.id == value.id) value else it }
        saveProfiles()
    }

    fun addProfile(value: Profile) {
        if (profiles.size >= Configuration.MAX_PROFILES) {
            message = "The profile limit is ${Configuration.MAX_PROFILES}."
            return
        }
        profiles = profiles + value
        selected = value.id
        saveProfiles()
    }

    fun removeProfile(id: String) {
        if (profiles.size <= 1) return
        profiles = profiles.filterNot { it.id == id }
        if (selected == id) selected = profiles.first().id
        storage.calibrate(id, null)
        storage.saveGyroBias(id, null)
        storage.forgetGuide(id)
        saveProfiles()
    }

    fun restorePresets() {
        val missing = dev.droidoller.core.Presets.profiles.filter { preset -> profiles.none { it.id == preset.id } }
        profiles = (profiles + missing).take(Configuration.MAX_PROFILES)
        saveProfiles()
    }

    private fun saveProfiles() {
        val changedReports = input.profile.usesDesktopHid != profile.usesDesktopHid
        clearGameInput(profile)
        storage.saveProfiles(profiles, selected)
        updateBluetoothInput()
        updateMotion()
        if (changedReports && bluetoothMode) resumeBluetooth()
    }

    internal fun calibrating(draft: Profile?, target: CalibrationPreview = CalibrationPreview.TILT) {
        calibrationProfile = draft
        calibrationTarget = target
        updateMotion()
    }

    fun calibrate() {
        message = if (motion.calibrate()) "Tilt neutral saved." else "Hold the screen at a more upright angle, then calibrate again."
    }

    fun copy(text: String, label: String = "Droidoller address") {
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        if (Build.VERSION.SDK_INT < 33) message = if (label == "Droidoller address") "Copied $text" else "Copied $label"
    }

    fun consumeMessage() { message = null }
    fun inform(value: String) { message = value }

    fun haptic(style: HapticStyle) {
        if (style != HapticStyle.OFF && settings.haptics && !gameRumble.vibrating && canVibrate) {
            touchHaptics.play(style, settings.hapticStrength)
        }
    }

    internal fun stickHaptic(cue: StickCue, preview: Boolean = false) {
        val feedback = settings.stickFeedback
        if (settings.haptics && canVibrate && !gameRumble.vibrating && (preview || feedback.vibrates(cue))) {
            touchHaptics.playStick(cue, feedback.feel, feedback.strength)
        }
    }

    fun updateGameRumble() {
        if (!gameRumbleEnabled || !canVibrate || !isGameInputActive()) {
            stopGameRumble()
            return
        }
        val level: Int
        val peak: Int
        if (bluetoothMode) {
            if (Build.VERSION.SDK_INT < 28) return
            level = bluetooth?.rumbleLevel ?: 0
            peak = bluetooth?.rumbleInput?.takePeak() ?: 0
        } else {
            level = server.rumbleLevel
            peak = server.takeRumblePeak()
        }
        val playback = settings.rumblePlayback
        val next = gameRumble.update(SystemClock.uptimeMillis(), level, peak, settings.rumbleStrength,
            hasVibrationAmplitude, playback) ?: return
        if (next == 0) phoneVibrator.cancel() else vibrateGame(playback.pulseMillis, next)
    }

    fun testGameRumble() {
        if (canVibrate) vibrateGame(180, (settings.rumbleStrength * 255).toInt().coerceIn(1, 255))
    }

    private fun vibrateGame(duration: Long, level: Int) {
        val amplitude = if (hasVibrationAmplitude) level else VibrationEffect.DEFAULT_AMPLITUDE
        val effect = VibrationEffect.createOneShot(duration, amplitude)
        if (Build.VERSION.SDK_INT >= 33) phoneVibrator.vibrate(effect, checkNotNull(gameVibrationAttributes))
        else phoneVibrator.vibrate(effect)
    }

    private fun stopGameRumble() {
        server.takeRumblePeak()
        if (Build.VERSION.SDK_INT >= 28) bluetooth?.rumbleInput?.takePeak()
        if (gameRumble.clear()) phoneVibrator.cancel()
    }

    private fun clearGameInput(nextProfile: Profile? = null) {
        inputHandoff.clear()
        stopGameRumble()
        input.frame {
            volumeButtons.clear()
            if (nextProfile == null) pointers.cancel() else pointers.setProfile(nextProfile)
        }
        if (bluetoothMode && Build.VERSION.SDK_INT >= 28) bluetooth?.flushInput()
    }

    private fun isGameInputActive() = resumed && screen == Screen.GAME && hasWindowFocus() && gameTransportReady

    private fun updateBluetoothInput() {
        pointers.desktopEnabled = bluetoothMode
        if (Build.VERSION.SDK_INT >= 28) bluetooth?.setPlaying(bluetoothMode && isGameInputActive())
    }

    private fun updateMotion() {
        val draft = calibrationProfile
        if (draft != null && screen == Screen.EDITOR) {
            // The editor dialog owns window focus during calibration.
            motion.configure(draft, resumed, calibrationPreview = calibrationTarget)
            return
        }
        motion.configure(profile, resumed && hasWindowFocus() &&
            (screen == Screen.GAME && gameTransportReady || screen == Screen.DIAGNOSTICS),
            bluetooth = bluetoothMode && screen == Screen.GAME)
    }

    private fun updateWindow() {
        val gaming = screen == Screen.GAME
        window.applyFullscreen(settings.fullscreen)
        if (gaming) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val brightness = settings.brightness
        window.attributes = window.attributes.apply { screenBrightness = if (gaming && brightness > 0f) brightness else -1f }
    }

    private fun canUseLan(): Boolean = Build.VERSION.SDK_INT < 37 ||
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    private fun canUseBluetooth(): Boolean = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
        checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED

    private fun bluetoothAdapterState(): Int {
        if (!canUseBluetooth()) return BluetoothAdapter.ERROR
        return try {
            getSystemService(BluetoothManager::class.java)?.adapter?.state ?: BluetoothAdapter.ERROR
        } catch (_: SecurityException) {
            BluetoothAdapter.ERROR
        }
    }

    private fun radioName(state: Int) = when (state) {
        BluetoothAdapter.STATE_OFF -> "off"
        BluetoothAdapter.STATE_TURNING_ON -> "turning on"
        BluetoothAdapter.STATE_ON -> "on"
        BluetoothAdapter.STATE_TURNING_OFF -> "turning off"
        else -> "unavailable"
    }

    @Suppress("DEPRECATION")
    private fun screenRotation(): Int = if (Build.VERSION.SDK_INT >= 30) display?.rotation ?: Surface.ROTATION_0
        else windowManager.defaultDisplay.rotation

}
