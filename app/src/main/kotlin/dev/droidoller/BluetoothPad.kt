package dev.droidoller

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import dev.droidoller.core.DesktopButtons
import dev.droidoller.core.DesktopHid
import dev.droidoller.core.DesktopInput
import dev.droidoller.core.InputHandoff
import dev.droidoller.core.PadState
import dev.droidoller.core.RumbleInput
import dev.droidoller.core.RumblePlayback
import dev.droidoller.core.SwitchHid
import java.util.concurrent.atomic.AtomicBoolean

internal enum class BluetoothState { OFF, STARTING, READY, CONNECTING, CONNECTED, ERROR }

internal data class BluetoothHost(val address: String, val name: String)

internal data class BluetoothStatus(
    val state: BluetoothState = BluetoothState.OFF,
    val host: String? = null,
    val error: String? = null,
    val paired: List<BluetoothHost> = emptyList(),
    val recent: List<BluetoothHost> = emptyList(),
    val startupFailure: HidStartupFailure? = null,
    val connectedDevice: BluetoothHost? = null,
    val attemptedDevice: BluetoothHost? = null,
    val reconnectAttempt: Int? = null,
    val desktopReports: Boolean = false,
) {
    val canManageHosts get() = state in BluetoothState.READY..BluetoothState.CONNECTED
    val canRecoverRegistration get() = (state == BluetoothState.OFF || state == BluetoothState.ERROR) &&
        startupFailure == HidStartupFailure.REGISTRATION_TIMEOUT

    fun devicesPairedSince(previousAddresses: Set<String>) = paired.filter { it.address !in previousAddresses }

    fun withHosts(paired: List<BluetoothHost>, recentAddresses: List<String>): BluetoothStatus {
        val byAddress = paired.associateBy { it.address }
        return copy(paired = paired, recent = recentAddresses.mapNotNull(byAddress::get))
    }

    fun retainingRetryErrorFrom(previous: BluetoothStatus): BluetoothStatus =
        if ((state == BluetoothState.STARTING || state == BluetoothState.CONNECTING) && error == null && previous.error != null) {
            copy(error = previous.error)
        } else this
}

/** Classic HID device and its report state live on one worker. Android controls pairing and encryption. */
@RequiresApi(28)
@SuppressLint("MissingPermission") // The activity requests permission before starting. Calls also handle revocation.
internal class BluetoothPad(
    context: Context,
    private val serial: ByteArray,
    private val state: () -> PadState,
    private val desktopInput: DesktopInput,
    private val battery: () -> Int,
    recentHosts: List<String>,
    saveRecent: (List<String>) -> Unit,
    private val handoff: InputHandoff,
    private val journal: BluetoothJournal,
    private val statusChanged: (BluetoothStatus) -> Unit,
) {
    private val app = context.applicationContext
    private val adapter get() = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val worker = HandlerThread("Droidoller Bluetooth").apply { start() }
    private val queue = Handler(worker.looper)
    private val main = Handler(Looper.getMainLooper())
    private val callbacks = java.util.concurrent.Executor { queue.post(it) }
    private var session: Session? = null
    private var status = BluetoothStatus()
    private val reconnect = BluetoothReconnect(recentHosts, saveRecent)
    private var foreground = false
    private var pairing = false
    private val recovery = HidStartupRecovery()
    private var restartPending = false
    private var desktopReports = false
    private val desktopFlushQueued = AtomicBoolean()
    @Volatile var registrationWindowFocused = false
    private val restart = Runnable {
        restartPending = false
        guarded { if (foreground && session == null) openOrIdle() }
    }
    private enum class Phase { BINDING, WAITING_FOR_FOREGROUND, REGISTERING, REGISTERED }
    @Volatile private var playing = false
    @Volatile private var motor = 0
    @Volatile private var motorAt = 0L
    @Volatile var rumblePlayback = RumblePlayback.IMMERSIVE
    @Volatile var rumbleCommands = 0L
        private set
    val rumbleInput = RumbleInput()

    val rumbleLevel get() = if (playing && SystemClock.uptimeMillis() - motorAt < 250) motor else 0

    fun start(autoReconnect: Boolean, manual: Boolean, access: BluetoothForeground, desktopReports: Boolean) = enqueue {
        val active = session
        if (!access.canResume(registered = active?.registered == true)) return@enqueue
        this.desktopReports = desktopReports
        val newRequest = !foreground || manual
        foreground = true
        reconnect.enabled = autoReconnect
        if (active != null && active.desktopReports != desktopReports && access == BluetoothForeground.ACTIVITY) {
            journal.record("Restarting HID with mouse and keyboard reports=$desktopReports")
            playing = false
            cancelRestart()
            recovery.reset()
            reconnect.begin()
            stopOnWorker(BluetoothStatus(BluetoothState.STARTING))
            restartPending = true
            queue.postDelayed(restart, 500)
            return@enqueue
        }
        if (newRequest) {
            recovery.reset()
            if (active?.automaticConnectionInFlight != true) reconnect.begin()
            cancelRestart()
            journal.record(if (manual) "Gamepad start requested" else "Activity resumed with gamepad enabled")
        }
        if (active != null) active.resume(newRequest)
        else if (!restartPending && (newRequest || status.state != BluetoothState.ERROR)) openOrIdle()
    }

    fun background() = enqueue {
        foreground = false
        cancelRestart()
        val active = session
        if (active?.registered == false || active == null && status.state == BluetoothState.STARTING) {
            journal.record("Activity paused during HID startup; releasing the pending session")
            stopOnWorker(BluetoothStatus(error = status.error))
        } else {
            active?.pause()
        }
    }

    fun setAutoReconnect(enabled: Boolean) = enqueue {
        if (reconnect.enabled == enabled) return@enqueue
        reconnect.enabled = enabled
        if (enabled && foreground) {
            reconnect.begin()
            session?.maybeReconnect()
        } else if (!enabled) session?.stopReconnectRetry()
    }

    private fun openOrIdle() {
        if (open()) return
        // The radio or focus can change before the queued start or retry runs.
        foreground = false
        publish(BluetoothStatus(error = status.error, startupFailure = status.startupFailure))
    }

    private fun open(): Boolean {
        if (!foreground || !registrationWindowFocused) return false
        val radio = adapter
        val radioState = radio?.state
        journal.record("HID start attempt ${recovery.attempt}/${HidStartupRecovery.MAX_ATTEMPTS}; adapter state=${radioState ?: "unavailable"}")
        if (radio == null || radioState != BluetoothAdapter.STATE_ON) return false
        rumbleCommands = 0
        rumbleInput.reset()
        publish(BluetoothStatus(BluetoothState.STARTING))
        val next = Session(desktopReports)
        session = next
        val accepted = radio.getProfileProxy(app, next, BluetoothProfile.HID_DEVICE)
        journal.record("getProfileProxy(HID_DEVICE) returned $accepted")
        if (accepted) next.armStartupTimeout() else startupFailed(HidStartupFailure.PROXY_UNAVAILABLE)
        return true
    }

    fun refreshHosts() = enqueue { session?.refreshHosts() }

    fun connect(address: String, onUnavailable: () -> Unit) = enqueue {
        val active = session
        if (active?.registered == true && foreground) {
            active.chooseHost(address)
        } else {
            journal.record("Host connect unavailable; registered=${active?.registered == true}; foreground=$foreground")
            main.post { onUnavailable() }
        }
    }

    fun disconnectHost() = enqueue { session?.disconnectHost() }

    fun setPairing(active: Boolean) = enqueue {
        pairing = active
        if (active) session?.preparePairing()
    }

    fun setPlaying(enabled: Boolean) {
        if (playing == enabled) return
        playing = enabled
        enqueue {
            if (!playing) clearMotor()
            session?.sendInput()
        }
    }

    fun flushInput() = enqueue { session?.sendInput(immediate = true) }

    fun flushDesktopInput() {
        if (!playing || !desktopFlushQueued.compareAndSet(false, true)) return
        enqueue {
            desktopFlushQueued.set(false)
            if (foreground) session?.sendDesktopInput()
        }
    }

    fun stop(keepLastError: Boolean = false) = enqueue { shutdown(keepLastError) }

    fun close() {
        queue.post {
            shutdown()
            worker.quitSafely()
        }
    }

    private fun enqueue(action: () -> Unit) {
        queue.post { guarded(action) }
    }

    private fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (_: SecurityException) {
            startupFailed(HidStartupFailure.PERMISSION)
        }
    }

    private fun publish(candidate: BluetoothStatus) {
        val value = candidate.copy(desktopReports = session?.desktopReports == true)
            .retainingRetryErrorFrom(status)
        if (value == status) return
        if (value.state != status.state) journal.record("Gamepad state: ${status.state} → ${value.state}")
        status = value
        main.post { statusChanged(value) }
    }

    private fun setMotor(value: Int) {
        motor = value
        motorAt = SystemClock.uptimeMillis()
    }

    private fun clearMotor() {
        setMotor(0)
        rumbleInput.takePeak()
    }

    private fun stopOnWorker(next: BluetoothStatus) {
        val previous = session
        session = null
        previous?.close()
        clearMotor()
        publish(next)
    }

    private fun shutdown(keepLastError: Boolean = false) {
        foreground = false
        pairing = false
        cancelRestart()
        stopOnWorker(if (keepLastError) BluetoothStatus(error = status.error, startupFailure = status.startupFailure)
            else BluetoothStatus())
    }

    private fun cancelRestart() {
        restartPending = false
        queue.removeCallbacks(restart)
    }

    private fun startupFailed(failure: HidStartupFailure) {
        journal.record("HID failure ${failure.name}")
        playing = false
        val delay = if (foreground) recovery.nextDelay(failure) else null
        if (delay == null) {
            stopOnWorker(BluetoothStatus(BluetoothState.ERROR, error = failure.terminalMessage, startupFailure = failure))
            return
        }
        stopOnWorker(BluetoothStatus(BluetoothState.STARTING, error = failure.message))
        restartPending = true
        journal.record("Scheduling fresh proxy and registration after ${delay} ms")
        queue.postDelayed(restart, delay)
    }

    private inner class Session(val desktopReports: Boolean) : BluetoothHidDevice.Callback(), BluetoothProfile.ServiceListener {
        private var hid: BluetoothHidDevice? = null
        private var device: BluetoothDevice? = null
        private var pending: BluetoothDevice? = null
        private var pendingAutomaticAttempt: Int? = null
        private var retryHost: BluetoothHost? = null
        val automaticConnectionInFlight get() = pendingAutomaticAttempt != null || retryHost != null
        private var releasing: BluetoothDevice? = null
        private var releaseRequested = false
        private var manuallyDisconnected = false
        private val selection = BluetoothHostSelection()
        private var codec = SwitchHid(serial)
        private var desktopHid = if (desktopReports) DesktopHid() else null
        private val transmitDesktop: (Int, ByteArray) -> Boolean = { id, data ->
            val peer = device
            peer != null && hid?.sendReport(peer, id, data) == true
        }
        private var reportProtocol = true
        private var epoch = 0L
        private var imuCadence = false
        private var phase = Phase.BINDING
        private var reportedImportance: Int? = null
        val registered get() = phase == Phase.REGISTERED
        private val requestRegistration = Runnable { current(::registerWhenVisible) }
        private val startupTimeout = Runnable {
            current {
                when (phase) {
                    Phase.BINDING -> startupFailed(HidStartupFailure.PROXY_TIMEOUT)
                    Phase.WAITING_FOR_FOREGROUND -> startupFailed(HidStartupFailure.FOREGROUND_TIMEOUT)
                    Phase.REGISTERING -> startupFailed(HidStartupFailure.REGISTRATION_TIMEOUT)
                    Phase.REGISTERED -> Unit
                }
            }
        }
        private val neutral = PadState()
        private val connectionTimeout = Runnable {
            current {
                val peer = pending ?: return@current
                detach(peer)
                hid?.disconnect(peer)
            }
        }
        private val reconnectRetry = Runnable {
            current {
                val host = retryHost ?: return@current
                retryHost = null
                if (!canReconnect()) ready()
                else if (!requestAutomaticConnection()) ready(CONNECT_FAILED, host)
            }
        }
        private val releaseTimeout = Runnable {
            current {
                val peer = releasing ?: return@current
                if (hid?.getConnectionState(peer) == BluetoothProfile.STATE_DISCONNECTED) detach(peer)
                else releaseFailed(peer)
            }
        }
        private val ticks = object : Runnable {
            override fun run() = current {
                if (device == null || !foreground) return@current
                sendInput()
                val now = SystemClock.uptimeMillis()
                if (imuCadence != codec.streamsMotion) {
                    imuCadence = codec.streamsMotion
                    epoch = now
                }
                // Skip elapsed ticks when Android stalls the worker.
                val next = if (imuCadence) {
                    // A Switch IMU report contains three samples on a 5 ms sensor clock.
                    epoch + ((now - epoch) / 15 + 1) * 15
                } else {
                    val tick = (now - epoch) * 60L / 1000 + 1
                    epoch + (tick * 1000 + 59) / 60
                }
                queue.postAtTime(this, next)
            }
        }

        private fun current(action: () -> Unit) {
            if (session === this) guarded(action)
        }

        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) = enqueue {
            if (session !== this) {
                adapter?.closeProfileProxy(profile, proxy)
                journal.record("Closed a HID proxy delivered after its session ended")
                return@enqueue
            }
            if (profile != BluetoothProfile.HID_DEVICE || proxy !is BluetoothHidDevice) {
                adapter?.closeProfileProxy(profile, proxy)
                startupFailed(HidStartupFailure.PROXY_UNAVAILABLE)
                return@enqueue
            }
            hid = proxy
            journal.record("HID service connected")
            phase = Phase.WAITING_FOR_FOREGROUND
            armStartupTimeout()
            queue.postDelayed(requestRegistration, 250)
        }

        fun armStartupTimeout() {
            queue.removeCallbacks(startupTimeout)
            queue.postDelayed(startupTimeout, 5_000)
        }

        private fun registerWhenVisible() {
            if (phase != Phase.WAITING_FOR_FOREGROUND || !foreground || !registrationWindowFocused) return
            val process = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(process)
            if (process.importance != reportedImportance) {
                reportedImportance = process.importance
                journal.record("HID registration foreground check: importance=${process.importance}")
            }
            if (process.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE) {
                queue.postDelayed(requestRegistration, 250)
                return
            }
            val descriptor = SwitchHid.descriptor().let { if (desktopReports) it + DesktopHid.descriptor() else it }
            val description = if (desktopReports) "Droidoller gamepad, mouse and keyboard" else "Droidoller gamepad"
            val sdp = BluetoothHidDeviceAppSdpSettings("Wireless Gamepad", description, "",
                BluetoothHidDevice.SUBCLASS2_GAMEPAD, descriptor)
            phase = Phase.REGISTERING
            armStartupTimeout()
            val accepted = hid?.registerApp(sdp, null, null, callbacks, this) == true
            journal.record("registerApp returned $accepted; awaiting registration callback=$accepted")
            if (!accepted) startupFailed(HidStartupFailure.REGISTRATION_REJECTED)
        }

        override fun onServiceDisconnected(profile: Int) =
            enqueue { current {
                journal.record("HID service disconnected; phase=$phase")
                startupFailed(HidStartupFailure.SERVICE_LOST)
            } }

        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) = current {
            journal.record("Registration callback: registered=$registered; virtual cable=${pluggedDevice != null}")
            if (!registered) {
                startupFailed(HidStartupFailure.REGISTRATION_LOST)
            } else if (phase == Phase.REGISTERING) {
                phase = Phase.REGISTERED
                queue.removeCallbacks(startupTimeout)
                finishHidRegistration(hid?.connectedDevices.orEmpty(), ::attach, ::tryAutomaticConnection) { ready() }
            }
        }

        override fun onConnectionStateChanged(peer: BluetoothDevice, connection: Int) = current {
            journal.record("Host connection callback: state=$connection")
            if (!registered) return@current
            when (connection) {
                BluetoothProfile.STATE_CONNECTED -> attach(peer)
                BluetoothProfile.STATE_CONNECTING -> {
                    if (peer == releasing) requestRelease(peer)
                    else if (device == null && pending == null && releasing == null && retryHost == null &&
                        peer.bondState == BluetoothDevice.BOND_BONDED && selection.accepts(peer.address)) connecting(peer)
                }
                BluetoothProfile.STATE_DISCONNECTED -> detach(peer)
            }
        }

        override fun onVirtualCableUnplug(peer: BluetoothDevice) = current { detach(peer, retry = false) }

        private fun attach(peer: BluetoothDevice): Boolean {
            if (peer == releasing) {
                requestRelease(peer)
                return false
            }
            val paired = peer.bondState == BluetoothDevice.BOND_BONDED
            if (!paired || releasing != null ||
                !selection.accepts(peer.address) || (device != null && device != peer) ||
                (pending != null && pending != peer) || (retryHost?.let { it.address != peer.address } == true)) {
                journal.record("Rejected a host connection: host unpaired or another host selected")
                if (!paired) detach(peer, unpaired = true)
                hid?.disconnect(peer)
                return false
            }
            if (device == peer) return true
            cancelReconnectRetry()
            device = peer
            pending = null
            pendingAutomaticAttempt = null
            queue.removeCallbacks(connectionTimeout)
            reportProtocol = true
            codec = SwitchHid(serial)
            desktopHid = if (desktopReports) DesktopHid() else null
            clearMotor()
            reconnect.connected(peer.address)
            manuallyDisconnected = false
            selection.allowConnections()
            connected(peer)
            startTicks()
            return true
        }

        private fun startTicks() {
            epoch = SystemClock.uptimeMillis()
            queue.removeCallbacks(ticks)
            ticks.run()
        }

        private fun detach(peer: BluetoothDevice, retry: Boolean = true, unpaired: Boolean = false) {
            if (device != peer && pending != peer) return
            val switching = releasing == peer
            val wasConnected = device == peer
            val wasAutomatic = pendingAutomaticAttempt != null
            device = null
            pending = null
            pendingAutomaticAttempt = null
            playing = false
            queue.removeCallbacks(ticks)
            queue.removeCallbacks(connectionTimeout)
            clearMotor()
            if (switching) {
                releasing = null
                queue.removeCallbacks(releaseTimeout)
                val next = selection.target
                if (next == null) {
                    if (pairing) selection.allowConnections()
                    ready()
                } else requestConnection(next)
                return
            }
            if (wasConnected || unpaired) {
                if (unpaired || !retry || !tryAutomaticConnection()) ready()
            } else connectionFailed(peer.host(), retry && wasAutomatic)
        }

        private fun hosts(): List<BluetoothHost> = adapter?.bondedDevices.orEmpty().map {
            BluetoothHost(it.address, it.name ?: it.address)
        }.sortedBy { it.name.lowercase() }

        private fun publishHosts(value: BluetoothStatus) = publish(value.withHosts(hosts(), reconnect.recent))

        private fun BluetoothDevice.host() = BluetoothHost(address, name ?: address)

        private fun connected(peer: BluetoothDevice, error: String? = null, failed: BluetoothHost? = null) {
            val host = peer.host()
            publishHosts(BluetoothStatus(BluetoothState.CONNECTED, host.name, error = error,
                connectedDevice = host, attemptedDevice = failed))
        }

        private fun ready(error: String? = null, failed: BluetoothHost? = null) =
            publishHosts(BluetoothStatus(BluetoothState.READY, error = error, attemptedDevice = failed))

        fun refreshHosts() {
            if (!status.canManageHosts) return
            val paired = hosts()
            val peer = device ?: pending
            when {
                peer != null && paired.none { it.address == peer.address } -> {
                    journal.record("Cleared an active HID link after its host was unpaired")
                    detach(peer, unpaired = true)
                    hid?.disconnect(peer)
                }
                retryHost?.let { host -> paired.none { it.address == host.address } } == true -> stopReconnectRetry()
                else -> publish(status.withHosts(paired, reconnect.recent))
            }
        }

        private fun canReconnect() = foreground && reconnect.enabled && !pairing && selection.allowsAutomaticConnection &&
            device == null && pending == null && releasing == null && retryHost == null

        fun maybeReconnect() {
            if (status.state == BluetoothState.READY) tryAutomaticConnection()
        }

        private fun tryAutomaticConnection() = canReconnect() && requestAutomaticConnection()

        private fun requestAutomaticConnection(): Boolean {
            val paired = adapter?.bondedDevices.orEmpty().map { it.address }
            val address = reconnect.target(paired) ?: return false
            val attempt = reconnect.attempt
            journal.record("Automatic host connection attempt $attempt/${BluetoothReconnect.MAX_ATTEMPTS}")
            requestConnection(address, automaticAttempt = attempt)
            return true
        }

        private fun connectionFailed(host: BluetoothHost, automatic: Boolean) {
            if (!automatic || !canReconnect() || !reconnect.canRetry(host.address)) {
                ready(CONNECT_FAILED, host)
                return
            }
            retryHost = host
            publishHosts(BluetoothStatus(BluetoothState.CONNECTING, host.name,
                attemptedDevice = host, reconnectAttempt = reconnect.attempt + 1))
            journal.record("Retrying the automatic host connection in $RECONNECT_DELAY_MS ms")
            queue.postDelayed(reconnectRetry, RECONNECT_DELAY_MS)
        }

        private fun cancelReconnectRetry(): BluetoothHost? {
            val host = retryHost ?: return null
            retryHost = null
            queue.removeCallbacks(reconnectRetry)
            return host
        }

        fun stopReconnectRetry() {
            if (cancelReconnectRetry() != null) ready()
        }

        fun resume(newRequest: Boolean) {
            if (newRequest && manuallyDisconnected && device == null && releasing == null) {
                manuallyDisconnected = false
                selection.allowConnections()
            }
            if (phase == Phase.WAITING_FOR_FOREGROUND) {
                queue.removeCallbacks(requestRegistration)
                queue.postDelayed(requestRegistration, 250)
            }
            val peer = device
            if (peer != null) {
                val linkState = hid?.getConnectionState(peer)
                if (releasing == null) {
                    if (linkState == BluetoothProfile.STATE_CONNECTED) startTicks() else detach(peer)
                } else if (linkState == BluetoothProfile.STATE_DISCONNECTED) detach(peer)
            }
            refreshHosts()
            maybeReconnect()
        }

        fun pause() {
            queue.removeCallbacks(ticks)
            stopReconnectRetry()
        }

        private fun pairedPeer(address: String) = adapter?.bondedDevices?.firstOrNull { it.address == address }

        private fun requestConnection(address: String, automaticAttempt: Int? = null) {
            val peer = pairedPeer(address)
            if (peer == null) {
                if (selection.target != null) selection.select(null)
                ready("This device is no longer paired. Pair it again before connecting.")
                return
            }
            val accepted = hid?.connect(peer) == true
            journal.record("Host connect request returned $accepted")
            if (accepted) connecting(peer, automaticAttempt)
            else connectionFailed(peer.host(), automaticAttempt != null)
        }

        fun chooseHost(address: String) {
            val peer = pairedPeer(address)
            if (peer == null) {
                publishHosts(status.copy(error = "This device is no longer paired. Pair it again before connecting."))
                return
            }
            if (releasing == null && (peer == device || peer == pending || retryHost?.address == address)) return
            cancelReconnectRetry()
            manuallyDisconnected = false
            reconnect.skipForSession()
            selection.select(address)
            if (releasing != null) {
                publishSwitching(peer.host())
                return
            }
            val previous = device ?: pending
            if (previous == null) requestConnection(address) else release(previous, peer.host())
        }

        fun disconnectHost() {
            val previous = device ?: pending ?: return
            manuallyDisconnected = true
            reconnect.skipForSession()
            selection.select(null)
            if (releasing == null) release(previous, null) else publishSwitching(null)
        }

        fun preparePairing() {
            stopReconnectRetry()
            reconnect.skipForSession()
            if (releasing != null || pending != null) disconnectHost()
            else selection.allowConnections()
        }

        private fun release(peer: BluetoothDevice, next: BluetoothHost?) {
            releasing = peer
            releaseRequested = false
            playing = false
            if (peer == device) sendInput()
            clearMotor()
            queue.removeCallbacks(ticks)
            queue.removeCallbacks(connectionTimeout)
            publishSwitching(next)
            requestRelease(peer)
            // Android may not know the pending peer until it delivers its first connection callback.
            if (releaseRequested || peer == pending) {
                queue.postDelayed(releaseTimeout, 5_000)
            } else if (hid?.getConnectionState(peer) == BluetoothProfile.STATE_DISCONNECTED) {
                detach(peer)
            } else {
                releaseFailed(peer)
            }
        }

        private fun requestRelease(peer: BluetoothDevice) {
            if (releaseRequested) return
            releaseRequested = hid?.disconnect(peer) == true
            journal.record("Host disconnect request returned $releaseRequested; switching=${selection.target != null}")
        }

        private fun releaseFailed(peer: BluetoothDevice) {
            val failed = status.attemptedDevice
            releasing = null
            selection.select(null)
            val error = "Could not disconnect the previous device. Try again or disconnect from that device."
            if (peer == device) {
                connected(peer, error, failed)
                startTicks()
            } else {
                pending = null
                pendingAutomaticAttempt = null
                ready(error, failed)
            }
        }

        private fun publishSwitching(next: BluetoothHost?) {
            publishHosts(BluetoothStatus(BluetoothState.CONNECTING, next?.name,
                connectedDevice = device?.host(), attemptedDevice = next))
        }

        private fun connecting(peer: BluetoothDevice, automaticAttempt: Int? = null) {
            pending = peer
            pendingAutomaticAttempt = automaticAttempt
            val host = peer.host()
            publishHosts(BluetoothStatus(BluetoothState.CONNECTING, host.name, attemptedDevice = host,
                reconnectAttempt = automaticAttempt))
            queue.removeCallbacks(connectionTimeout)
            queue.postDelayed(connectionTimeout, 12_000)
        }

        fun sendInput(immediate: Boolean = false) {
            val peer = device ?: return
            if (!reportProtocol) return
            if (!immediate) sendDesktopInput()
            val id = codec.inputId
            val state = padState()
            // Hosts time the three IMU samples from the report cadence. Avoid replaying
            // them in extra reports triggered by button presses between ticks.
            if (immediate && codec.streamsMotion && state.bluetoothMotion != null) return
            val report = codec.input(id, state, battery(), SystemClock.uptimeMillis(),
                SystemClock.elapsedRealtimeNanos() / 1_000) ?: return
            if (hid?.sendReport(peer, id, report) == true && state.touchEventMillis >= 0) handoff.sent(state)
        }

        fun sendDesktopInput() {
            if (reportProtocol && device != null) desktopHid?.send(desktopInput, playing, transmitDesktop)
        }

        override fun onGetReport(peer: BluetoothDevice, type: Byte, id: Byte, size: Int) = current {
            if (device != peer) return@current
            val report = if (type == BluetoothHidDevice.REPORT_TYPE_INPUT)
                desktopHid?.reply(id.toInt() and 0xff, if (playing) desktopInput.buttons else DesktopButtons.NEUTRAL)
                    ?: codec.input(id.toInt() and 0xff, padState(), battery(), SystemClock.uptimeMillis(),
                    SystemClock.elapsedRealtimeNanos() / 1_000) else null
            if (report != null) hid?.replyReport(peer, type, id, report)
            else hid?.reportError(peer, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
        }

        override fun onSetProtocol(peer: BluetoothDevice, protocol: Byte) = current {
            if (device == peer) reportProtocol = protocol == BluetoothHidDevice.PROTOCOL_REPORT_MODE
        }

        override fun onSetReport(peer: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) = current {
            if (device != peer) return@current
            val result = type == BluetoothHidDevice.REPORT_TYPE_OUTPUT && acceptOutput(peer, id, data)
            hid?.reportError(peer, if (result) BluetoothHidDevice.ERROR_RSP_SUCCESS
                else BluetoothHidDevice.ERROR_RSP_INVALID_PARAM)
        }

        override fun onInterruptData(peer: BluetoothDevice, reportId: Byte, data: ByteArray) = current {
            if (device == peer) acceptOutput(peer, reportId, data)
        }

        private fun acceptOutput(peer: BluetoothDevice, id: Byte, data: ByteArray): Boolean {
            if (desktopReports && (id.toInt() and 0xff) == DesktopHid.KEYBOARD) return data.size == 1
            val result = codec.receive(id.toInt() and 0xff, data, padState(), battery(), SystemClock.uptimeMillis())
                ?: return false
            result.reply?.let { hid?.sendReport(peer, SwitchHid.REPLY, it) }
            result.rumble?.let { level ->
                if (id.toInt() == SwitchHid.RUMBLE || level > 0) rumbleCommands++
                val playbackLevel = if (rumblePlayback == RumblePlayback.IMMERSIVE) result.mixedRumble ?: level else level
                val active = playing
                if (active) setMotor(playbackLevel)
                rumbleInput.record(level, retainPeak = active, playbackLevel = playbackLevel)
            }
            return true
        }

        private fun padState() = if (playing) state() else neutral

        fun close() {
            cancelReconnectRetry()
            queue.removeCallbacks(ticks)
            queue.removeCallbacks(connectionTimeout)
            queue.removeCallbacks(releaseTimeout)
            queue.removeCallbacks(startupTimeout)
            queue.removeCallbacks(requestRegistration)
            val proxy = hid ?: return
            runCatching {
                val peer = device
                if (peer != null) {
                    if (reportProtocol) desktopHid?.send(desktopInput, active = false, transmitDesktop)
                    val id = codec.inputId
                    if (reportProtocol) codec.input(id, neutral, battery(), SystemClock.uptimeMillis())?.let {
                        proxy.sendReport(peer, id, it)
                    }
                    proxy.disconnect(peer)
                }
            }
            runCatching { proxy.unregisterApp() }
                .onSuccess { journal.record("unregisterApp returned $it") }
                .onFailure { journal.record("unregisterApp failed with ${it.javaClass.simpleName}") }
            runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy) }
                .onSuccess { journal.record("Closed HID service proxy") }
                .onFailure { journal.record("Closing HID service proxy failed with ${it.javaClass.simpleName}") }
        }
    }

    private companion object {
        const val RECONNECT_DELAY_MS = 1_000L
        const val CONNECT_FAILED = "Could not connect. Wake the host or connect from its Bluetooth settings."
    }
}
