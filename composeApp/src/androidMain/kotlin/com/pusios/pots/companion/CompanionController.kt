package com.pusios.pots.companion

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import com.pusios.pots.companion.cophone.CoPhoneCrypto
import com.pusios.pots.companion.cophone.CoPhoneDialog
import com.pusios.pots.companion.cophone.CoPhoneGatt
import com.pusios.pots.companion.cophone.CoPhonePrefs
import com.pusios.pots.companion.cophone.CoPhoneUuids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class CompanionControllerImpl(
    private val context: Context,
    private val dataRepository: com.pusios.pots.data.DataRepository,
) : CompanionController {
    private var currentMac: String = ""
    private val prefs = CoPhonePrefs(context)
    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val _status = MutableStateFlow(
        if (prefs.paired) CompanionStatus.Available else CompanionStatus.Disconnected,
    )
    private val _devices = MutableStateFlow(devicesFromPrefs())

    override val status: StateFlow<CompanionStatus> = _status.asStateFlow()
    override val devices: StateFlow<List<CompanionDevice>> = _devices.asStateFlow()
    override val paired: Boolean get() = prefs.paired
    private val _enabled = MutableStateFlow(prefs.enabled)
    override val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private var gatt: CoPhoneGatt? = null
    private var dialog: CoPhoneDialog? = null
    private var audioUpCount = 0L
    private var advertising = false

    /** The 15-minute clock push; one at a time, restarted per link. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timeJob: Job? = null

    /**
     * The cube has no RTC and no network time (that is the point: nothing on
     * the wire but the phone), so the phone's own clock is the only source it
     * has. Sent as soon as the gate opens, then every 15 minutes -- the cube's
     * clock drifts a second a day, and a phone that leaves the room and comes
     * back should not need a re-pair to be right again.
     */
    private fun sendTime(mac: String) {
        val nowMs = System.currentTimeMillis()
        val epoch = nowMs / 1000
        // A phone whose clock is before 2025 helps nobody; the cube would
        // reject it anyway, so do not spend a write on it.
        if (epoch < 1_735_689_600L) return
        val offsetMin = java.util.TimeZone.getDefault().getOffset(nowMs) / 60_000
        val payload = ByteArray(6)
        // <u32 epoch LE><i16 minutesEast LE>
        payload[0] = (epoch and 0xFF).toByte()
        payload[1] = ((epoch shr 8) and 0xFF).toByte()
        payload[2] = ((epoch shr 16) and 0xFF).toByte()
        payload[3] = ((epoch shr 24) and 0xFF).toByte()
        payload[4] = (offsetMin and 0xFF).toByte()
        payload[5] = ((offsetMin shr 8) and 0xFF).toByte()
        gatt?.notify(mac, CoPhoneUuids.CTRL, byteArrayOf(CoPhoneUuids.CP_TIME.toByte()) + payload)
    }

    private fun startTimePushes(mac: String) {
        timeJob?.cancel()
        timeJob = scope.launch {
            while (isActive) {
                sendTime(mac)
                delay(15 * 60 * 1000L)
            }
        }
    }

    /**
     * A bonded cube does not dial the phone, it scans for this service UUID and
     * connects to whoever advertises it (CoPhoneLink::tick -> start_scan). So
     * the advertisement is the only way back after a restart, and it has to run
     * for as long as the companion is enabled -- not just while a pairing code
     * is on screen, which is what left the cube scanning into the void.
     */
    private fun startAdvertising() {
        if (advertising) return
        val adv = adapter?.bluetoothLeAdvertiser ?: return
        if (!hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)) return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .build()
        val data = AdvertiseData.Builder()
            .addServiceUuid(ParcelUuid(CoPhoneUuids.SERVICE))
            .setIncludeDeviceName(false)
            .build()
        val callback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                advertising = true
                Log.i("CoPhone", "advertising")
            }

            override fun onStartFailure(errorCode: Int) {
                advertising = false
                Log.w("CoPhone", "advertise failed: $errorCode")
            }
        }
        try {
            adv.startAdvertising(settings, data, callback)
        } catch (t: Throwable) {
            Log.w("CoPhone", "advertise threw", t)
        }
    }

    private fun stopAdvertising() {
        if (!advertising) return
        advertising = false
        try {
            adapter?.bluetoothLeAdvertiser?.stopAdvertising(object : AdvertiseCallback() {})
        } catch (_: Throwable) {
        }
    }

    private fun devicesFromPrefs(): List<CompanionDevice> {
        if (!prefs.paired) return emptyList()
        return listOf(
            CompanionDevice(
                id = prefs.deviceNodeHex.ifBlank { prefs.deviceMac },
                name = prefs.deviceName.ifBlank { "PotsCharm" },
                mac = prefs.deviceMac,
                nodeId = prefs.deviceNodeHex,
                connected = prefs.connected,
                status = if (prefs.connected) CompanionStatus.Available else CompanionStatus.Disconnected,
            ),
        )
    }

    private fun hasPermission(permission: String): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private val gattListener = object : CoPhoneGatt.Listener {
        override fun onConnected(mac: String) {
            Log.i("CoPhone", "connected mac=$mac paired=${prefs.paired} pairing=${prefs.pairing}")
            currentMac = mac
            dialog?.onConnected(mac)
            if (prefs.paired) {
                prefs.connected = true
                prefs.connectedAtMs = System.currentTimeMillis()
            }
            _status.value = CompanionStatus.Pairing
            _devices.value = devicesFromPrefs().map { it.copy(status = _status.value) }
        }

        override fun onDisconnected(mac: String) {
            dialog?.onDisconnected(mac)
            timeJob?.cancel()
            timeJob = null
            prefs.connected = false
            prefs.connectedAtMs = 0L
            _status.value = if (prefs.paired) CompanionStatus.Disconnected else CompanionStatus.Disconnected
            _devices.value = devicesFromPrefs()
        }

        override fun onAudioUp(bytes: ByteArray) {
            if (++audioUpCount % 50L == 1L) Log.i("CoPhone", "audio up frames=$audioUpCount last=${bytes.size}B")
            dialog?.onAudioUp(bytes)
        }

        override fun onTextUp(text: String) {
            Log.i("CoPhone", "text up: ${text.take(100)}")
            dialog?.onTextUp(text)
        }

        override fun onCtrl(op: Int, rest: ByteArray) {
            Log.i("CoPhone", "ctrl op=0x${"%02x".format(op)} len=${rest.size} mac=$currentMac")
            val mac = currentMac
            if (mac.isBlank()) return
            // Dialog opcodes belong to the voice bridge; pairing/auth stay here.
            when (op) {
                CoPhoneUuids.LISTEN_START, CoPhoneUuids.LISTEN_STOP,
                CoPhoneUuids.ABORT, CoPhoneUuids.PING,
                -> {
                    if (op == CoPhoneUuids.PING) {
                        gatt?.notify(mac, CoPhoneUuids.CTRL, byteArrayOf(CoPhoneUuids.PONG.toByte()))
                    } else {
                        dialog?.onCtrl(op, rest)
                    }
                    return
                }
            }
            when (op) {
                0x13 -> { // OP_PAIR_HELLO from the cube
                    val cubeEph = rest.copyOfRange(0, 32.coerceAtMost(rest.size))
                    val cubeNode = rest.copyOfRange(32, 40.coerceAtMost(rest.size))
                    if (cubeEph.size < 32 || cubeNode.size < 8) return
                    if (prefs.phoneIdHex.length != 12) {
                        val id = ByteArray(6).also { java.security.SecureRandom().nextBytes(it) }
                        prefs.phoneIdHex = bytesToHex(id)
                    }
                    val phoneId = bytesFromHex(prefs.phoneIdHex) ?: return
                    val priv = CoPhoneCrypto.randomScalar()
                    val pub = CoPhoneCrypto.publicKey(priv)
                    val shared = CoPhoneCrypto.x25519(priv, cubeEph)
                    val pairKey = CoPhoneCrypto.pairKey(shared, cubeNode, phoneId)
                    prefs.pairKeyHex = bytesToHex(pairKey)
                    prefs.deviceNodeHex = bytesToHex(cubeNode)
                    prefs.sas = CoPhoneCrypto.sas(pairKey)
                    prefs.awaitCode = true
                    prefs.pairing = true
                    val reply = pub + phoneId
                    gatt?.notify(mac, CoPhoneUuids.CTRL, byteArrayOf(0x14.toByte()) + reply)
                    _status.value = CompanionStatus.Pairing
                    _devices.value = devicesFromPrefs()
                }

                0x15 -> { // OP_PAIR_ACCEPT from cube (ack) or confirmation
                    prefs.pairing = false
                    prefs.awaitCode = false
                    prefs.connected = true
                    prefs.connectedAtMs = System.currentTimeMillis()
                    _status.value = CompanionStatus.Available
                    _devices.value = devicesFromPrefs().map { it.copy(connected = true, status = CompanionStatus.Available) }
                }

                0x17 -> { // auth challenge
                    val pairKey = bytesFromHex(prefs.pairKeyHex)
                    if (pairKey == null) return
                    val phoneNonce = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
                    val respKey = CoPhoneCrypto.respKey(pairKey)
                    val msg = rest.copyOfRange(0, 16) + phoneNonce
                    val hmac = CoPhoneCrypto.hmacSha256(respKey, msg).copyOfRange(0, 16)
                    val reply = hmac + phoneNonce
                    gatt?.notify(mac, CoPhoneUuids.CTRL, byteArrayOf(0x18.toByte()) + reply)
                }

                0x19 -> { // auth OK
                    prefs.connected = true
                    prefs.connectedAtMs = System.currentTimeMillis()
                    _status.value = CompanionStatus.Available
                    dialog?.sendLook()
                    // The agent grid is one press away from the Ready screen: the
                    // roster goes out now, not on the first press, so the menu is
                    // warm before the owner reaches for it.
                    dialog?.sendRoster()
                    startTimePushes(mac)
                }
            }
        }
    }

    init {
        // All listener and bridge fields must be initialized before restoring the link.
        if (prefs.enabled) setEnabled(true)
    }

    override fun refresh() {
        // Opening the companion screen is also a chance to recover: the OS may
        // have torn the GATT server down while the app was in the background.
        if (prefs.enabled) ensureGatt()
        _status.value = when {
            !prefs.enabled -> CompanionStatus.Disconnected
            prefs.paired -> if (prefs.connected) CompanionStatus.Available else CompanionStatus.Disconnected
            else -> CompanionStatus.Disconnected
        }
        _devices.value = devicesFromPrefs()
    }

    override fun setEnabled(enabled: Boolean) {
        prefs.enabled = enabled
        _enabled.value = enabled
        if (!enabled) {
            cancelPairing()
            _status.value = CompanionStatus.Disconnected
            stopGatt()
        } else {
            ensureGatt()
        }
        refresh()
    }

    override fun startPairing() {
        if (prefs.phoneIdHex.length != 12) {
            val id = ByteArray(6).also { java.security.SecureRandom().nextBytes(it) }
            prefs.phoneIdHex = bytesToHex(id)
        }
        prefs.pairing = true
        prefs.awaitCode = false
        if (!prefs.enabled) prefs.enabled = true
        _status.value = CompanionStatus.Pairing
        ensureGatt()
        startAdvertising()
    }

    /** Create the GATT server and the voice-dialog bridge together. */
    private fun ensureGatt() {
        if (gatt != null) {
            startAdvertising()
            return
        }
        try {
            val g = CoPhoneGatt(context, gattListener)
            if (g.start()) {
                gatt = g
                dialog = CoPhoneDialog(context, g, prefs, dataRepository)
            }
        } catch (t: Throwable) {
            _status.value = CompanionStatus.Error
        }
        startAdvertising()
    }

    override fun cancelPairing() {
        prefs.pairing = false
        stopGatt()
        refresh()
        // A bonded cube still has to find us: keep the advertisement up when the
        // companion is on, and only go quiet when it is switched off.
        if (prefs.enabled) ensureGatt() else stopAdvertising()
    }

    override fun confirmCode(code: String): Boolean {
        val pairKey = bytesFromHex(prefs.pairKeyHex) ?: return false
        val cubeNode = bytesFromHex(prefs.deviceNodeHex) ?: return false
        val phoneId = bytesFromHex(prefs.phoneIdHex) ?: return false
        if (pairKey.size != 32 || cubeNode.size < 8 || phoneId.size < 6 || code.length != 6) return false
        Log.i("CoPhone", "confirmCode cubeNode=${prefs.deviceNodeHex} phoneId=${prefs.phoneIdHex} code=$code")
        val hmac = CoPhoneCrypto.confirmHmac(pairKey, cubeNode, phoneId, code)
        Log.i("CoPhone", "confirmCode hmac=${hmac.joinToString("") { "%02x".format(it.toInt() and 0xFF) }}")
        val payload = phoneId + code.toByteArray(Charsets.UTF_8) + hmac
        val mac = currentMac
        if (mac.isBlank()) return false
        gatt?.notify(mac, CoPhoneUuids.CTRL, byteArrayOf(0x15.toByte()) + payload)
        prefs.awaitCode = false
        return true
    }

    override fun forget(deviceId: String) {
        prefs.forget()
        stopGatt()
        _status.value = CompanionStatus.Disconnected
        _devices.value = emptyList()
    }

    override fun updateStatus(status: CompanionStatus) {
        _status.value = status
        _devices.value = devicesFromPrefs().map { it.copy(status = status, connected = status != CompanionStatus.Disconnected) }
    }

    private fun bytesToHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun bytesFromHex(hex: String): ByteArray? {
        val t = hex.trim().lowercase()
        if (t.length % 2 != 0) return null
        return try {
            ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        } catch (t: Throwable) {
            null
        }
    }

    private fun stopGatt() {
        dialog?.shutdown()
        dialog = null
        gatt?.stop()
        gatt = null
    }
}

actual fun createCompanionController(dataRepository: com.pusios.pots.data.DataRepository): CompanionController {
    val app = com.pusios.pots.PotsAppContext.application
        ?: throw IllegalStateException("PotsApplication not initialized")
    return CompanionControllerImpl(app, dataRepository)
}
