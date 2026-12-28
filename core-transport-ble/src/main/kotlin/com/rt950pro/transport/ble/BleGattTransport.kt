@file:Suppress("DEPRECATION", "MissingPermission")

package com.rt950pro.transport.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.rt950pro.protocol.Link
import com.rt950pro.transport.RadioTransport
import com.rt950pro.transport.TransportCaps
import com.rt950pro.transport.TransportEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

data class BleConfig(
    /** ATT payload of the default 23-byte MTU (tools/ferrite_link.py: BLE_CHUNK). */
    val chunkSize: Int = Link.BLE_CHUNK,
    /** Pause between chunks: starts at 25 ms (800 B/s, safe for BT513) and adapts when enabled. */
    val paceMs: Long = Link.BLE_PACE_MS,
    /** Adaptive pacing: gradually speeds up on clean writes, backs off on errors/disconnects. */
    val adaptivePacing: Boolean = true,
    val minPaceMs: Long = 8L,
    val maxPaceMs: Long = 60L,
    /** LINK-15.1: FF31 speed unlock (115200 bps). Off by default so BT513 stays at reliable 9600 bps. */
    val enableFf31Unlock: Boolean = false,
    /** ATT MTU to request after connecting (falls back safely to 23/20B if unsupported). */
    val preferredMtu: Int = 247,
    /** Re-establish GATT on unexpected disconnect and emit Connected so the app can HELLO again. */
    val autoReconnect: Boolean = true,
    val connectTimeoutMs: Long = 10_000,
    val writeTimeoutMs: Long = 1_000,
    val reconnectDelaysMs: List<Long> = listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L),
)

data class BleDeviceInfo(
    val address: String,
    val name: String?,
    val rssi: Int,
    val serviceUuids: List<String> = emptyList(),
    val isRadioCandidate: Boolean = false,
)

const val WALKIE_TALKIE_BLE_NAME = "WALKIE-TALKIE"

/**
 * The RT-950 Pro advertises the generic name WALKIE-TALKIE. Use that exact advertised name
 * because FFE0/FFE1 service UUIDs are not consistently present in scan advertisements.
 */
fun matchesRadioBleFilter(name: String?): Boolean =
    name?.trim()?.equals(WALKIE_TALKIE_BLE_NAME, ignoreCase = true) == true

enum class BleLinkState {
    DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, CLOSED,
}

private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
private val FFE0_UUID: UUID = UUID.fromString(Link.FFE0_UUID)
private val FFE1_UUID: UUID = UUID.fromString(Link.FFE1_UUID)
private val FF31_UUID: UUID = UUID.fromString(Link.FF31_UUID)
private val UNLOCK_REPLY_LEN = 20 // "!!!!" + 16 bytes on FFE1 (LINK-15.1)

fun Context.hasBlePermissions(): Boolean {
    val needed = requiredBlePermissions()
    return needed.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
}

fun requiredBlePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

/** BLE scan for Ferrite radios; caller must hold BLUETOOTH_SCAN (API 31+) or ACCESS_FINE_LOCATION (<= 30). */
class BleScanner(private val context: Context) {
    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private var scanCallback: ScanCallback? = null

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    fun getRemoteDevice(address: String): BluetoothDevice? =
        runCatching { adapter?.getRemoteDevice(address) }.getOrNull()

    fun startScan(
        onUpdate: (List<BleDeviceInfo>) -> Unit,
        onError: (Int) -> Unit = {},
    ): Boolean {
        val scanner = adapter?.bluetoothLeScanner ?: return false
        if (!context.hasBlePermissions()) return false
        stopScan()
        val found = LinkedHashMap<String, BleDeviceInfo>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val addr = result.device.address
                val prev = found[addr]
                val advertisedName = result.scanRecord?.deviceName?.trim()?.takeIf { it.isNotEmpty() }
                val remoteName = runCatching { result.device.name?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
                val name = advertisedName ?: remoteName ?: prev?.name
                val advertised = result.scanRecord?.serviceUuids
                    ?.map { it.uuid.toString().lowercase(Locale.US) }
                    .orEmpty()
                val mergedUuids = ((prev?.serviceUuids.orEmpty()) + advertised).distinct()
                val candidate = matchesRadioBleFilter(name)
                found[addr] = BleDeviceInfo(
                    address = addr,
                    name = name,
                    rssi = result.rssi,
                    serviceUuids = mergedUuids,
                    isRadioCandidate = candidate,
                )
                onUpdate(
                    found.values.toList().sortedWith(
                        compareByDescending<BleDeviceInfo> { it.isRadioCandidate }
                            .thenByDescending { it.rssi },
                    ),
                )
            }

            override fun onScanFailed(errorCode: Int) {
                scanCallback = null
                onError(errorCode)
            }
        }
        scanCallback = cb
        return try {
            scanner.startScan(
                emptyList(),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                cb,
            )
            true
        } catch (_: SecurityException) {
            scanCallback = null
            false
        } catch (_: IllegalStateException) {
            scanCallback = null
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val cb = scanCallback ?: return
        scanCallback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
    }
}

/**
 * Ferrite link over BLE GATT FFE0/FFE1 (BT513 transparent UART).
 * - FFE1: write without response in 20-byte chunks paced 25 ms + notifications
 * - FF31: automatic speed unlock (115200) when [BleConfig.enableFf31Unlock] is enabled and FF31 exists
 * - BT_RATES: 9600 (resting) / 115200 (unlocked)
 */
class BleGattTransport(
    private val context: Context,
    private val device: BluetoothDevice,
    private val config: BleConfig = BleConfig(),
    private val onLog: ((String) -> Unit)? = null,
) : RadioTransport {
    override val caps: TransportCaps = TransportCaps(
        canSetBaud = true,
        isBle = true,
        isCable = false,
        mtuHint = config.chunkSize,
    )

    private val events = Channel<TransportEvent>(Channel.UNLIMITED)
    override val incoming: Flow<TransportEvent> = events.receiveAsFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _linkState = MutableStateFlow(BleLinkState.DISCONNECTED)
    val linkState: StateFlow<BleLinkState> = _linkState

    @Volatile
    override var currentRate: Int = Link.BT_BAUD_DEFAULT
        private set

    @Volatile
    override var negotiatedMtu: Int = 23
        private set

    @Volatile
    override var highPriorityActive: Boolean = false
        private set

    @Volatile
    private var activeChunkSize: Int = config.chunkSize

    val currentChunkSize: Int
        get() = activeChunkSize

    val displayName: String
        get() = runCatching { device.name }.getOrNull() ?: device.address

    val hasFf31: Boolean
        get() = controlChar != null

    private val writeMutex = Mutex()
    private val unlockLock = Any()
    private val pacer = AdaptivePacer(
        basePaceMs = config.paceMs,
        minPaceMs = config.minPaceMs,
        maxPaceMs = config.maxPaceMs,
        enabled = config.adaptivePacing,
    )

    val currentPaceMs: Long
        get() = pacer.currentPaceMs

    @Volatile
    private var gatt: BluetoothGatt? = null
    @Volatile
    private var dataChar: BluetoothGattCharacteristic? = null
    @Volatile
    private var controlChar: BluetoothGattCharacteristic? = null
    @Volatile
    private var connectDeferred: CompletableDeferred<Unit>? = null
    @Volatile
    private var descriptorDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var mtuDeferred: CompletableDeferred<Int>? = null
    @Volatile
    private var writeDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var writeDeferredUuid: UUID? = null
    private var unlockReply: ByteArrayOutputStream? = null
    private var unlockReplyDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var reconnectJob: Job? = null
    @Volatile
    private var reconnectAttemptDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var localClose = false
    @Volatile
    private var everConnected = false
    @Volatile
    private var reconnectRoundExhausted = false

    private fun log(msg: String) {
        onLog?.invoke(msg)
    }

    private fun offer(event: TransportEvent) {
        try {
            events.trySend(event)
        } catch (_: ClosedSendChannelException) {
            // already closed
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            when (newState) {
                BluetoothGatt.STATE_CONNECTED -> {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        log("BLE GATT connect error status=$status")
                        connectDeferred?.completeExceptionally(IOException("GATT connect status=$status"))
                        if (connectDeferred == null && !localClose && config.autoReconnect && everConnected) {
                            reconnectAttemptDeferred?.complete(false)
                            scheduleReconnect()
                        }
                        return
                    }
                    log("BLE GATT connected, discovering services...")
                    _linkState.value = if (connectDeferred != null) BleLinkState.CONNECTING else BleLinkState.RECONNECTING
                    if (!g.discoverServices()) {
                        log("BLE discoverServices() returned false")
                        failSetupOrReconnect(IOException("discoverServices failed to start"))
                    }
                }
                BluetoothGatt.STATE_DISCONNECTED -> {
                    log("BLE GATT disconnected (status=$status, local=$localClose)")
                    currentRate = Link.BT_BAUD_DEFAULT
                    negotiatedMtu = 23
                    activeChunkSize = config.chunkSize
                    highPriorityActive = false
                    pacer.configure(basePaceMs = config.paceMs, minPaceMs = config.minPaceMs, maxPaceMs = config.maxPaceMs)
                    pacer.onError()
                    dataChar = null
                    controlChar = null
                    val pendingConnect = connectDeferred
                    connectDeferred = null
                    pendingConnect?.completeExceptionally(IOException("BLE disconnected (status=$status)"))
                    descriptorDeferred?.complete(false)
                    descriptorDeferred = null
                    mtuDeferred?.complete(23)
                    mtuDeferred = null
                    writeDeferred?.complete(false)
                    writeDeferred = null
                    writeDeferredUuid = null
                    resetUnlock()
                    if (!localClose) {
                        offer(TransportEvent.Closed("BLE disconnected (status=$status)"))
                        reconnectAttemptDeferred?.complete(false)
                        if (config.autoReconnect && everConnected && pendingConnect == null && !reconnectRoundExhausted) {
                            scheduleReconnect()
                        } else {
                            _linkState.value = BleLinkState.DISCONNECTED
                        }
                    } else {
                        _linkState.value = BleLinkState.CLOSED
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("BLE discoverServices status=$status")
                failSetupOrReconnect(IOException("discoverServices status=$status"))
                return
            }
            val data = g.getService(FFE0_UUID)?.getCharacteristic(FFE1_UUID)
            val control = g.services.firstNotNullOfOrNull { it.getCharacteristic(FF31_UUID) }
            if (data == null) {
                log("BLE FFE0/FFE1 characteristic not found")
                failSetupOrReconnect(IOException("FFE1 characteristic not found"))
                return
            }
            dataChar = data
            controlChar = control
            log("BLE FFE1 found (FF31=${if (control != null) "yes" else "no"})")
            data.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            if (!enableNotifications(g, data)) {
                log("BLE FFE1 enableNotifications() failed")
                failSetupOrReconnect(IOException("FFE1 notifications unavailable"))
                return
            }
            scope.launch {
                val ok = try {
                    withTimeout(config.connectTimeoutMs) {
                        descriptorDeferred?.await() ?: false
                    }
                } catch (_: Exception) {
                    false
                } finally {
                    descriptorDeferred = null
                }
                val deferred = connectDeferred
                connectDeferred = null
                if (ok && !localClose && g === gatt) {
                    // Best-effort MTU negotiation for higher throughput (safe fallback to 23B/20B chunk).
                    if (config.preferredMtu > 23) {
                        val md = CompletableDeferred<Int>()
                        mtuDeferred = md
                        val startedMtu = runCatching { g.requestMtu(config.preferredMtu) }.getOrDefault(false)
                        if (startedMtu) {
                            val gotMtu = try {
                                withTimeout(1_200L) { md.await() }
                            } catch (_: Exception) {
                                23
                            } finally {
                                mtuDeferred = null
                            }
                            negotiatedMtu = gotMtu.coerceAtLeast(23)
                            activeChunkSize = computeSafeChunkSize(negotiatedMtu, Link.BT_BAUD_DEFAULT)
                            log("BLE MTU negotiated=$negotiatedMtu chunk=${activeChunkSize}B (rate=${Link.BT_BAUD_DEFAULT} bps)")
                        } else {
                            mtuDeferred = null
                        }
                    }
                    everConnected = true
                    reconnectRoundExhausted = false
                    reconnectAttemptDeferred?.complete(true)
                    reconnectAttemptDeferred = null
                    reconnectJob?.cancel()
                    reconnectJob = null
                    currentRate = Link.BT_BAUD_DEFAULT
                    pacer.configure(basePaceMs = 25L, minPaceMs = 8L, maxPaceMs = config.maxPaceMs)
                    _linkState.value = BleLinkState.CONNECTED
                    log("BLE ready (FFE1 notify ON, ${currentRate} bps, MTU=$negotiatedMtu, chunk=${activeChunkSize}B/${pacer.currentPaceMs}ms adaptive=${config.adaptivePacing})")
                    offer(TransportEvent.Connected)
                    deferred?.complete(Unit)
                } else if (!localClose) {
                    log("BLE FFE1 CCCD write failed")
                    if (deferred != null) {
                        deferred.completeExceptionally(IOException("FFE1 notify enable failed"))
                    } else if (config.autoReconnect && everConnected) {
                        reconnectAttemptDeferred?.complete(false)
                        scheduleReconnect()
                    } else {
                        _linkState.value = BleLinkState.DISCONNECTED
                    }
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (g !== gatt) return
            val effective = if (status == BluetoothGatt.GATT_SUCCESS && mtu >= 23) mtu else 23
            mtuDeferred?.complete(effective)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (g !== gatt) return
            if (descriptor.uuid == CCCD_UUID) {
                descriptorDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (g !== gatt) return
            if (characteristic.uuid == writeDeferredUuid) {
                writeDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (g !== gatt) return
            @Suppress("DEPRECATION")
            onChanged(characteristic, characteristic.value ?: return)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (g !== gatt) return
            onChanged(characteristic, value)
        }

        private fun onChanged(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid != FFE1_UUID) return
            var leftover: ByteArray? = null
            var consumed = false
            synchronized(unlockLock) {
                val buf = unlockReply
                if (buf != null) {
                    consumed = true
                    buf.write(value)
                    if (buf.size() >= UNLOCK_REPLY_LEN) {
                        val got = buf.toByteArray()
                        val ok = got.size >= UNLOCK_REPLY_LEN &&
                            got[0] == '!'.code.toByte() && got[1] == '!'.code.toByte() &&
                            got[2] == '!'.code.toByte() && got[3] == '!'.code.toByte()
                        if (got.size > UNLOCK_REPLY_LEN) {
                            leftover = got.copyOfRange(UNLOCK_REPLY_LEN, got.size)
                        }
                        val d = unlockReplyDeferred
                        unlockReply = null
                        unlockReplyDeferred = null
                        d?.complete(ok)
                    }
                }
            }
            if (consumed) {
                // Drop the module's unlock reply; forward only trailing link bytes if any.
                leftover?.let { offer(TransportEvent.Bytes(it)) }
                return
            }
            offer(TransportEvent.Bytes(value.copyOf()))
        }
    }

    private fun failSetupOrReconnect(err: IOException) {
        val deferred = connectDeferred
        if (deferred != null) {
            deferred.completeExceptionally(err)
        } else if (!localClose && config.autoReconnect && everConnected && !reconnectRoundExhausted) {
            reconnectAttemptDeferred?.complete(false)
            scheduleReconnect()
        } else if (!localClose) {
            _linkState.value = BleLinkState.DISCONNECTED
        }
    }

    private fun resetUnlock() {
        val d = synchronized(unlockLock) {
            unlockReply = null
            val tmp = unlockReplyDeferred
            unlockReplyDeferred = null
            tmp
        }
        d?.complete(false)
    }

    @SuppressLint("MissingPermission")
    private fun enableNotifications(g: BluetoothGatt, data: BluetoothGattCharacteristic): Boolean {
        if (!g.setCharacteristicNotification(data, true)) return false
        val cccd = data.getDescriptor(CCCD_UUID) ?: return false
        val d = CompletableDeferred<Boolean>()
        descriptorDeferred = d
        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        }
        if (!started) {
            descriptorDeferred = null
        }
        return started
    }

    @SuppressLint("MissingPermission")
    private fun scheduleReconnect() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            _linkState.value = BleLinkState.RECONNECTING
            for ((idx, delayMs) in config.reconnectDelaysMs.withIndex()) {
                if (localClose) return@launch
                log("BLE reconnect attempt ${idx + 1}/${config.reconnectDelaysMs.size} in ${delayMs}ms...")
                delay(delayMs)
                if (localClose || _linkState.value == BleLinkState.CONNECTED) return@launch
                val old = gatt
                gatt = null
                dataChar = null
                controlChar = null
                if (old != null) {
                    runCatching {
                        old.disconnect()
                        old.close()
                    }
                }
                val attempt = CompletableDeferred<Boolean>()
                reconnectAttemptDeferred = attempt
                val newGatt = runCatching {
                    device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
                }.getOrNull()
                if (newGatt != null) {
                    gatt = newGatt
                    val ok = try {
                        withTimeout(config.connectTimeoutMs) { attempt.await() }
                    } catch (_: TimeoutCancellationException) {
                        false
                    } finally {
                        reconnectAttemptDeferred = null
                    }
                    if (ok || localClose || _linkState.value == BleLinkState.CONNECTED) return@launch
                } else {
                    reconnectAttemptDeferred = null
                }
            }
            if (!localClose && _linkState.value != BleLinkState.CONNECTED) {
                reconnectRoundExhausted = true
                log("BLE reconnect attempts exhausted")
                _linkState.value = BleLinkState.DISCONNECTED
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect() {
        if (!context.hasBlePermissions()) {
            throw SecurityException("BLUETOOTH_CONNECT / ACCESS_FINE_LOCATION permission required")
        }
        localClose = false
        everConnected = false
        reconnectRoundExhausted = false
        currentRate = Link.BT_BAUD_DEFAULT
        _linkState.value = BleLinkState.CONNECTING
        log("BLE connecting to $displayName (${device.address})...")
        val deferred = CompletableDeferred<Unit>()
        connectDeferred = deferred
        val g = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        if (g == null) {
            connectDeferred = null
            _linkState.value = BleLinkState.DISCONNECTED
            throw IOException("connectGatt returned null for ${device.address}")
        }
        gatt = g
        try {
            withTimeout(config.connectTimeoutMs) { deferred.await() }
        } catch (t: CancellationException) {
            connectDeferred = null
            close()
            throw t
        } catch (t: Exception) {
            connectDeferred = null
            close()
            throw IOException("BLE connect to ${device.address} failed: ${t.message}", t)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun writeChunk(char: BluetoothGattCharacteristic, data: ByteArray, noResponse: Boolean): Boolean {
        val g = gatt ?: return false
        // WRITE_NO_RESPONSE has no peripheral acknowledgment. Some Android stacks never call
        // onCharacteristicWrite for it, so waiting here can add the full 1s timeout to every
        // 20-byte BLE chunk. The existing inter-chunk pacer provides the backpressure instead.
        val d = if (noResponse) null else CompletableDeferred<Boolean>()
        writeDeferred = d
        writeDeferredUuid = if (d == null) null else char.uuid
        val writeType = if (noResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(char, data, writeType) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            char.value = data
            @Suppress("DEPRECATION")
            char.writeType = writeType
            @Suppress("DEPRECATION")
            g.writeCharacteristic(char)
        }
        if (!ok) {
            if (writeDeferred === d) {
                writeDeferred = null
                writeDeferredUuid = null
            }
            return false
        }
        if (noResponse) return true
        return try {
            withTimeout(config.writeTimeoutMs) { d!!.await() }
        } catch (_: TimeoutCancellationException) {
            false
        } finally {
            if (writeDeferred === d) {
                writeDeferred = null
                writeDeferredUuid = null
            }
        }
    }

    override suspend fun write(bytes: ByteArray) {
        // A reconnect can publish CONNECTING before Android has completed service discovery.
        // Wait for that specific setup window instead of failing HELLO on a transient race.
        if (dataChar == null || _linkState.value != BleLinkState.CONNECTED) {
            val stateAtWrite = _linkState.value
            if (stateAtWrite == BleLinkState.CONNECTING || stateAtWrite == BleLinkState.RECONNECTING) {
                log("BLE write queued while GATT finishes FFE1 setup (state=$stateAtWrite)")
                try {
                    withTimeout(config.connectTimeoutMs) {
                        linkState.first { it == BleLinkState.CONNECTED && dataChar != null }
                    }
                } catch (_: TimeoutCancellationException) {
                    throw IOException("FFE1 did not become ready before BLE setup deadline (state=${_linkState.value})")
                }
            }
        }
        if (localClose || _linkState.value != BleLinkState.CONNECTED) {
            throw IOException("BLE link not connected (${_linkState.value})")
        }
        if (dataChar == null) throw IOException("FFE1 not ready after GATT setup")
        writeMutex.withLock {
            var offset = 0
            while (offset < bytes.size) {
                val activeChar = dataChar ?: throw IOException("FFE1 lost during write")
                val chunk = activeChunkSize.coerceIn(Link.BLE_CHUNK, 180)
                val end = minOf(offset + chunk, bytes.size)
                val chunkOk = writeChunk(activeChar, bytes.copyOfRange(offset, end), noResponse = true)
                if (!chunkOk) {
                    pacer.onError()
                    // Safely fall back to 20-byte chunks if an enlarged MTU write fails
                    if (activeChunkSize > Link.BLE_CHUNK) {
                        log("BLE writeChunk failed with chunk=${activeChunkSize}B — falling back to ${Link.BLE_CHUNK}B")
                        activeChunkSize = Link.BLE_CHUNK
                    }
                    throw IOException("FFE1 writeChunk failed at offset=$offset")
                }
                pacer.onSuccess()
                offset = end
                val pauseMs = pacer.currentPaceMs
                if (offset < bytes.size && pauseMs > 0) delay(pauseMs)
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun setHighPriority(enabled: Boolean): Boolean {
        val g = gatt ?: return false
        val prio = if (enabled) BluetoothGatt.CONNECTION_PRIORITY_HIGH else BluetoothGatt.CONNECTION_PRIORITY_BALANCED
        val ok = runCatching { g.requestConnectionPriority(prio) }.getOrDefault(false)
        if (ok) {
            highPriorityActive = enabled
            log("BLE connection priority -> ${if (enabled) "HIGH" else "BALANCED"}")
        }
        return ok
    }

    /** LINK-15.1: BAUD must first be agreed with the radio (Link.Msg.BAUD 115200), then call setBaud(). */
    override suspend fun setBaud(rate: Int): Boolean {
        if (rate !in Link.BT_RATES) {
            log("BLE setBaud($rate) rejected: supported=${Link.BT_RATES.joinToString()}")
            return false
        }
        if (rate == Link.BT_BAUD_FAST && !config.enableFf31Unlock) {
            log("BLE setBaud(115200) blocked: enableFf31Unlock=false")
            return false
        }
        if (rate == Link.BT_BAUD_FAST) {
            val ok = unlockFf31()
            currentRate = if (ok) Link.BT_BAUD_FAST else Link.BT_BAUD_DEFAULT
            activeChunkSize = computeSafeChunkSize(negotiatedMtu, currentRate)
            if (ok) pacer.configure(basePaceMs = 10L, minPaceMs = 4L, maxPaceMs = config.maxPaceMs)
            else pacer.configure(basePaceMs = 25L, minPaceMs = 8L, maxPaceMs = config.maxPaceMs)
            log("BLE FF31 unlock -> ${if (ok) "OK (115200, chunk=${activeChunkSize}B)" else "FAILED (staying 9600, chunk=${activeChunkSize}B)"}")
            return ok
        }
        currentRate = Link.BT_BAUD_DEFAULT
        activeChunkSize = computeSafeChunkSize(negotiatedMtu, currentRate)
        pacer.configure(basePaceMs = 25L, minPaceMs = 8L, maxPaceMs = config.maxPaceMs)
        log("BLE rate set to 9600 (chunk=${activeChunkSize}B)")
        return true
    }

    /**
     * At 9600 bps the BT513 transparent UART bridge drains only ~960 B/s, so large >20 B
     * WRITE_NO_RESPONSE bursts can overflow its RX buffer and drop protocol frames.
     * Keep 20 B chunks at 9600 bps and unlock larger MTU chunks at 115200 bps.
     */
    private fun computeSafeChunkSize(mtu: Int, baudRate: Int): Int {
        if (baudRate < Link.BT_BAUD_FAST || mtu <= 23) return config.chunkSize
        return (mtu - 3).coerceIn(config.chunkSize, 180)
    }

    /** LINK-15.1: `3F 3F 3F 3F 02` + 15 random bytes, written with response to FF31; `!!!!` + 16 on FFE1. */
    suspend fun unlockFf31(): Boolean {
        if (!config.enableFf31Unlock) return false
        val control = controlChar ?: run {
            log("BLE FF31 unlock aborted: FF31 characteristic missing")
            return false
        }
        val reply = CompletableDeferred<Boolean>()
        synchronized(unlockLock) {
            unlockReply = ByteArrayOutputStream(UNLOCK_REPLY_LEN)
            unlockReplyDeferred = reply
        }
        val payload = ByteArray(20).apply {
            for (i in 0..3) this[i] = 0x3F
            this[4] = 0x02
            val rnd = ByteArray(15)
            SecureRandom().nextBytes(rnd)
            rnd.copyInto(this, destinationOffset = 5)
        }
        val written = writeMutex.withLock {
            writeChunk(control, payload, noResponse = false).also { if (!it) resetUnlock() }
        }
        if (!written) return false
        return try {
            withTimeout(1_500) { reply.await() }
        } catch (_: Exception) {
            resetUnlock()
            false
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun close() {
        localClose = true
        reconnectAttemptDeferred?.complete(false)
        reconnectAttemptDeferred = null
        reconnectJob?.cancel()
        reconnectJob = null
        _linkState.value = BleLinkState.CLOSED
        val g = gatt
        gatt = null
        val data = dataChar
        dataChar = null
        controlChar = null
        connectDeferred?.completeExceptionally(IOException("transport closed"))
        connectDeferred = null
        descriptorDeferred?.complete(false)
        descriptorDeferred = null
        writeDeferred?.complete(false)
        writeDeferred = null
        writeDeferredUuid = null
        resetUnlock()
        if (g != null) {
            runCatching {
                if (data != null) g.setCharacteristicNotification(data, false)
                g.disconnect()
                g.close()
            }
        }
        offer(TransportEvent.Closed("local close"))
        events.close()
    }
}
