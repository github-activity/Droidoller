package dev.droidoller

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.view.Surface
import androidx.core.content.edit
import dev.droidoller.core.Configuration
import dev.droidoller.core.GyroCalibration
import dev.droidoller.core.GyroFilter
import dev.droidoller.core.GyroVector
import dev.droidoller.core.Identity
import dev.droidoller.core.InputState
import dev.droidoller.core.MotionConfig
import dev.droidoller.core.MotionSample
import dev.droidoller.core.Presets
import dev.droidoller.core.Profile
import dev.droidoller.core.Settings
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import kotlin.math.atan2
import kotlin.math.hypot

class Storage(context: Context) {
    private val prefs = context.getSharedPreferences("droidoller", Context.MODE_PRIVATE)

    fun profiles(): List<Profile> = prefs.getString("profiles", null)?.let {
        runCatching { Configuration.loadProfiles(it) }.getOrNull()
    } ?: Presets.profiles

    fun selected(): String = prefs.getString("selected", null) ?: Presets.default.id
    fun settings(): Settings = Configuration.decodeSettings(prefs.getString("settings", "{}") ?: "{}")

    internal fun hasSeenGuide(id: String): Boolean = prefs.getBoolean("guide.$id", false)

    internal fun markGuideSeen(id: String) = prefs.edit { putBoolean("guide.$id", true) }

    internal fun forgetGuide(id: String) = prefs.edit { remove("guide.$id") }

    internal fun bluetoothHistory(): List<String> = prefs.getString("bluetoothHistory", null)?.split(',').orEmpty()

    internal fun saveBluetoothHistory(addresses: List<String>) {
        prefs.edit { putString("bluetoothHistory", addresses.joinToString(",")) }
    }

    internal fun bluetoothEvents(): String = prefs.getString("bluetoothEvents", "").orEmpty()

    internal fun saveBluetoothEvents(events: String) = prefs.edit { putString("bluetoothEvents", events) }

    internal var restoreBluetoothScanning: Boolean
        get() = prefs.getBoolean("restoreBluetoothScanning", false)
        set(value) = prefs.edit { putBoolean("restoreBluetoothScanning", value) }

    internal var communityForkConfirmed: Boolean
        get() = prefs.getBoolean("communityForkConfirmed", false)
        set(value) = prefs.edit { putBoolean("communityForkConfirmed", value) }

    fun saveProfiles(profiles: List<Profile>, selected: String) {
        prefs.edit {
            putString("profiles", Configuration.saveProfiles(profiles))
            putString("selected", selected)
        }
    }

    fun save(settings: Settings) {
        prefs.edit { putString("settings", Configuration.encodeSettings(settings)) }
    }

    fun identity(fullMotion: Boolean): Identity {
        val random = SecureRandom()
        val serverId = if (prefs.contains("serverId")) prefs.getInt("serverId", 0) else random.nextInt()
        val saved = prefs.getString("deviceId", null)
        val mac = if (saved?.length == 12) {
            ByteArray(6) { saved.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        } else {
            ByteArray(6).also {
                random.nextBytes(it)
                it[0] = ((it[0].toInt() and 0xfc) or 2).toByte()
            }
        }
        prefs.edit {
            putInt("serverId", serverId)
            putString("deviceId", mac.joinToString("") { "%02x".format(it.toInt() and 255) })
        }
        return Identity(serverId, mac, if (fullMotion) 2 else 1)
    }

    fun calibration(id: String): Float? =
        prefs.getFloat("tilt.$id", Float.NaN).takeIf { it.isFinite() }

    fun calibrate(id: String, center: Float?) {
        prefs.edit {
            if (center == null) remove("tilt.$id") else putFloat("tilt.$id", center)
        }
    }

    internal fun gyroBias(id: String): GyroVector = GyroVector(
        prefs.getFloat("gyro.$id.x", 0f), prefs.getFloat("gyro.$id.y", 0f), prefs.getFloat("gyro.$id.z", 0f),
    ).let { if (it.isFinite) it else GyroVector() }

    internal fun saveGyroBias(id: String, bias: GyroVector?) {
        prefs.edit {
            if (bias == null) {
                remove("gyro.$id.x")
                remove("gyro.$id.y")
                remove("gyro.$id.z")
            } else {
                putFloat("gyro.$id.x", bias.x)
                putFloat("gyro.$id.y", bias.y)
                putFloat("gyro.$id.z", bias.z)
            }
        }
    }
}

fun localAddresses(context: Context): List<String> {
    val wifi = linkedSetOf<String>()
    val other = linkedSetOf<String>()
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val active = connectivity.activeNetwork
    val capabilities = connectivity.getNetworkCapabilities(active)
    if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
        capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) {
        connectivity.getLinkProperties(active)?.linkAddresses?.forEach {
            if (it.address is Inet4Address) it.address.hostAddress?.let(wifi::add)
        }
    }
    // A hotspot or Wi-Fi without internet may not be the active Android network.
    runCatching {
        for (network in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
            val name = network.name.lowercase()
            if (!network.isUp || network.isLoopback ||
                listOf("rmnet", "ccmni", "pdp", "tun", "ipsec", "clat").any { name.startsWith(it) }) continue
            val destination = if (listOf("wlan", "ap", "eth", "swlan", "softap").any { name.startsWith(it) }) wifi else other
            network.inetAddresses.toList().filterIsInstance<Inet4Address>().forEach { address ->
                if (!address.isLoopbackAddress && !address.isLinkLocalAddress) address.hostAddress?.let(destination::add)
            }
        }
    }
    return (wifi + other).toList()
}

fun batteryStatus(context: Context): Int {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
    return when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0)) {
        BatteryManager.BATTERY_STATUS_FULL -> 0xef
        BatteryManager.BATTERY_STATUS_CHARGING -> 0xee
        else -> {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
            when {
                percent < 0 -> 0
                percent <= 7 -> 1
                percent <= 20 -> 2
                percent <= 55 -> 3
                percent <= 90 -> 4
                else -> 5
            }
        }
    }
}

internal enum class CalibrationPreview { TILT, GYRO }

class MotionSensors(
    context: Context,
    private val input: InputState,
    private val rotation: () -> Int,
    private val storage: Storage,
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val accel = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val vector = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gravity = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val matrix = FloatArray(9)
    val fullMotion get() = accel != null && gyro != null
    internal val gyroAvailable get() = gyro != null
    val tiltAvailable get() = vector != null || gravity != null
    private var config = MotionConfig()
    private var profileId = ""
    private var center = 0f
    private var angle: Float? = null
    private var smoothed = 0f
    private val gyroFilter = GyroFilter()
    private var gyroCalibration: GyroCalibration? = null
    private var angularVelocity = GyroVector()
    private val acceleration = FloatArray(3)
    private var lastTimestamp = 0L
    private var accelerationMicros = 0L
    private var gyroMicros = 0L
    private var active = false
    private var calibrationPreview: CalibrationPreview? = null
    private var bluetoothTransport = false
    private var bluetoothMotion = false

    internal fun configure(
        profile: Profile, enabled: Boolean, calibrationPreview: CalibrationPreview? = null, bluetooth: Boolean = false,
    ) {
        val streamBluetooth = bluetooth && fullMotion && profile.motion.mode.native && calibrationPreview == null
        if (profileId == profile.id && config == profile.motion && active == enabled &&
            this.calibrationPreview == calibrationPreview && bluetoothTransport == bluetooth) return
        this.calibrationPreview = calibrationPreview
        bluetoothTransport = bluetooth
        bluetoothMotion = streamBluetooth
        manager.unregisterListener(this)
        input.clearBluetoothMotion()
        config = profile.motion
        profileId = profile.id
        active = enabled
        center = storage.calibration(profileId) ?: 0f
        angle = null
        smoothed = 0f
        gyroFilter.reset(storage.gyroBias(profileId))
        angularVelocity = GyroVector()
        accelerationMicros = 0L
        gyroMicros = 0L
        gyroCalibration = if (enabled && calibrationPreview == CalibrationPreview.GYRO) GyroCalibration() else null
        input.tilt(0f)
        if (!enabled) return
        if (gyroCalibration != null) gyro?.let { manager.registerListener(this, it, 8_000) }
        if (config.mode.native && calibrationPreview == null && (!bluetooth || streamBluetooth)) {
            val period = if (streamBluetooth) 5_000 else 8_000
            accel?.let { manager.registerListener(this, it, period) }
            gyro?.let { manager.registerListener(this, it, period) }
        }
        if (config.mode.tilt && calibrationPreview != CalibrationPreview.GYRO) {
            (vector ?: gravity)?.let { manager.registerListener(this, it, 16_000) }
        }
    }

    internal fun saveGyroCalibration(): Boolean {
        val bias = gyroCalibration?.bias() ?: return false
        storage.saveGyroBias(profileId, bias)
        return true
    }

    internal fun resetGyroCalibration(id: String) {
        storage.saveGyroBias(id, null)
        if (profileId == id) gyroFilter.reset(GyroVector())
    }

    fun calibrate(): Boolean {
        val current = angle ?: return false
        center = current
        smoothed = 0f
        input.tilt(0f)
        storage.calibrate(profileId, center)
        return true
    }

    fun reset() {
        center = 0f
        smoothed = 0f
        input.tilt(0f)
        storage.calibrate(profileId, null)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val values = event.values
        val rotation = rotation()
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val micros = event.timestamp / 1_000
                val raw = GyroVector(values[0] * RAD_TO_DEG, values[1] * RAD_TO_DEG, values[2] * RAD_TO_DEG)
                gyroCalibration?.let {
                    it.sample(raw, micros)
                    return
                }
                if (!raw.isFinite || micros <= gyroMicros) return
                gyroMicros = micros
                angularVelocity = gyroFilter.sample(raw, micros, config.gyroSensitivity, config.gyroSmoothingMillis)
                if (bluetoothMotion && accelerationMicros > 0 &&
                    kotlin.math.abs(micros - accelerationMicros) <= 50_000L) {
                    // Sample Bluetooth aim on the gyro clock and pair it with recent acceleration.
                    publishMotion(micros, rotation, bluetooth = true)
                }
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val timestamp = event.timestamp / 1_000
                if (timestamp <= accelerationMicros ||
                    !values[0].isFinite() || !values[1].isFinite() || !values[2].isFinite()) return
                accelerationMicros = timestamp
                for (axis in acceleration.indices) acceleration[axis] = values[axis] / SensorManager.GRAVITY_EARTH
                if (!bluetoothMotion) publishMotion(timestamp, rotation, bluetooth = false)
            }
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(matrix, values)
                updateTilt(matrix[6], matrix[7], rotation)
            }
            Sensor.TYPE_GRAVITY -> updateTilt(values[0] / SensorManager.GRAVITY_EARTH,
                values[1] / SensorManager.GRAVITY_EARTH, rotation)
        }
    }

    private fun publishMotion(micros: Long, rotation: Int, bluetooth: Boolean) {
        if (micros <= lastTimestamp) return
        lastTimestamp = micros
        val (x, y, z) = if (gyroMicros > 0 && kotlin.math.abs(micros - gyroMicros) <= 50_000L) angularVelocity
        else GyroVector()
        input.sensor(MotionSample(micros,
            screenX(acceleration[0], acceleration[1], rotation), -acceleration[2],
            -screenY(acceleration[0], acceleration[1], rotation),
            screenX(x, y, rotation), z, screenY(x, y, rotation)), bluetooth = bluetooth)
    }

    private fun updateTilt(rawX: Float, rawY: Float, rotation: Int) {
        val x = screenX(rawX, rawY, rotation)
        val y = screenY(rawX, rawY, rotation)
        if (hypot(x, y) < .18f) {
            angle = null
            smoothed = 0f
            input.tilt(0f)
            return
        }
        val next = atan2(-x, y) * RAD_TO_DEG
        angle = next
        val desired = config.steering(next - center)
        smoothed += (desired - smoothed) * (1f - config.smoothing)
        if (calibrationPreview == null) input.tilt(if (kotlin.math.abs(smoothed) < .001f) 0f else smoothed)
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    private fun screenX(x: Float, y: Float, rotation: Int) = when (rotation) {
        Surface.ROTATION_90 -> y
        Surface.ROTATION_180 -> -x
        Surface.ROTATION_270 -> -y
        else -> x
    }

    private fun screenY(x: Float, y: Float, rotation: Int) = when (rotation) {
        Surface.ROTATION_90 -> -x
        Surface.ROTATION_180 -> -y
        Surface.ROTATION_270 -> x
        else -> y
    }

    companion object { private const val RAD_TO_DEG = 57.2957795f }
}
