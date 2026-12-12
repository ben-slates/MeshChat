package com.meshchat.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real Android-to-Android BLE GATT Mesh Engine (Zero Pairing, Zero Classic-MAC/RPA Mismatch):
 *
 * Every phone runs BOTH:
 * 1. BLE Advertiser + GATT Server (accepts incoming connections from nearby phones)
 * 2. BLE Scanner + GATT Client (auto-connects via TRANSPORT_LE to discovered MeshChat phones)
 *
 * Negotiates 517-byte MTU and uses framed chunking so arbitrary E2E-encrypted packets
 * (Text, Photos, Voice Notes up to 512 KB) transfer reliably across multiple hops!
 */
class BluetoothMeshEngine(private val context: Context) {

    companion object {
        val MESH_SERVICE_UUID: UUID = UUID.fromString("7d2e4c10-9a8b-4f3c-b5d1-6e0f2a3b4c5d")
        val CHAR_RX_UUID: UUID = UUID.fromString("7d2e4c11-9a8b-4f3c-b5d1-6e0f2a3b4c5d")
        val CHAR_TX_UUID: UUID = UUID.fromString("7d2e4c12-9a8b-4f3c-b5d1-6e0f2a3b4c5d")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private const val FRAME_START: Byte = 0x01
        private const val FRAME_CONT: Byte = 0x02
        private const val MAX_PACKET_BYTES = 550_000
    }

    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager?.adapter

    private val running = AtomicBoolean(false)

    // Outgoing GATT client connections (address -> ClientLink)
    private val clientLinks = ConcurrentHashMap<String, ClientLink>()
    // Incoming GATT server subscribers (address -> BluetoothDevice)
    private val serverSubscribers = ConcurrentHashMap<String, BluetoothDevice>()
    // Reassembly buffers per remote address
    private val rxAssemblers = ConcurrentHashMap<String, PacketAssembler>()
    // Connection attempt throttle per address
    private val lastConnectAttempt = ConcurrentHashMap<String, Long>()
    // Per-device negotiated chunk payload size
    private val deviceChunkSize = ConcurrentHashMap<String, Int>()

    private var gattServer: BluetoothGattServer? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private var bleAdvertiseCallback: AdvertiseCallback? = null
    private var bleScanCallback: ScanCallback? = null
    private var watchdogJob: Job? = null

    private var onPacketCb: ((ByteArray) -> Unit)? = null
    private var onNeighborChangeCb: ((Int) -> Unit)? = null
    private var onNewLinkCb: (() -> Unit)? = null
    private var onStatusCb: ((String) -> Unit)? = null

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    fun connectedNeighborCount(): Int {
        val unique = HashSet<String>()
        unique.addAll(clientLinks.keys)
        unique.addAll(serverSubscribers.keys)
        return unique.size
    }

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        onPacketReceived: (ByteArray) -> Unit,
        onNeighborCountChanged: (Int) -> Unit,
        onNewLinkConnected: () -> Unit,
        onStatus: (String) -> Unit,
    ) {
        if (running.getAndSet(true)) return
        val bt = adapter
        val mgr = btManager
        if (bt == null || mgr == null || !bt.isEnabled) {
            running.set(false)
            onStatus("Turn ON Bluetooth")
            return
        }

        onPacketCb = onPacketReceived
        onNeighborChangeCb = onNeighborCountChanged
        onNewLinkCb = onNewLinkConnected
        onStatusCb = onStatus

        // 1. Open BLE GATT Server
        startGattServer(mgr)

        // 2. Start BLE Advertising (connectable, MeshChat Service UUID)
        startBleAdvertising(bt)

        // 3. Start BLE Scanning (low latency, MeshChat Service UUID)
        startBleScanning(scope, bt)

        // 4. Watchdog: keep scanning alive if Android pauses idle scans
        watchdogJob = scope.launch(Dispatchers.IO) {
            while (isActive && running.get()) {
                delay(15_000)
                if (connectedNeighborCount() == 0 && bt.isEnabled) {
                    restartBleScan(scope, bt)
                }
            }
        }

        onStatus("Scanning nearby via BLE Mesh...")
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        running.set(false)
        watchdogJob?.cancel()
        watchdogJob = null

        val bt = adapter
        bleAdvertiseCallback?.let { cb ->
            runCatching { bt?.bluetoothLeAdvertiser?.stopAdvertising(cb) }
        }
        bleAdvertiseCallback = null

        bleScanCallback?.let { cb ->
            runCatching { bt?.bluetoothLeScanner?.stopScan(cb) }
        }
        bleScanCallback = null

        for (link in clientLinks.values) {
            runCatching { link.gatt.disconnect() }
            runCatching { link.gatt.close() }
        }
        clientLinks.clear()
        serverSubscribers.clear()
        rxAssemblers.clear()
        lastConnectAttempt.clear()

        runCatching { gattServer?.close() }
        gattServer = null
        txCharacteristic = null
        onNeighborChangeCb?.invoke(0)
    }

    /**
     * Broadcast a serialized MeshPacket to all connected BLE GATT neighbors (both client and server links).
     */
    @SuppressLint("MissingPermission")
    fun broadcastPacket(bytes: ByteArray) {
        if (bytes.isEmpty() || bytes.size > MAX_PACKET_BYTES) return

        // 1. Send to all outgoing GATT client connections (write to remote CHAR_RX_UUID)
        for ((addr, link) in clientLinks) {
            val rxChar = link.rxChar ?: continue
            val chunkPayload = (deviceChunkSize[addr] ?: 180).coerceAtLeast(20)
            val chunks = sliceIntoFrames(bytes, chunkPayload)
            synchronized(link.writeLock) {
                for (chunk in chunks) {
                    writeCharacteristicCompat(link.gatt, rxChar, chunk)
                    Thread.sleep(6)
                }
            }
        }

        // 2. Notify all incoming GATT server subscribers (notify on local CHAR_TX_UUID)
        val server = gattServer
        val txChar = txCharacteristic
        if (server != null && txChar != null) {
            for ((addr, device) in serverSubscribers) {
                val chunkPayload = (deviceChunkSize[addr] ?: 180).coerceAtLeast(20)
                val chunks = sliceIntoFrames(bytes, chunkPayload)
                synchronized(server) {
                    for (chunk in chunks) {
                        notifyCharacteristicCompat(server, device, txChar, chunk)
                        Thread.sleep(6)
                    }
                }
            }
        }
    }

    private fun sliceIntoFrames(packet: ByteArray, maxChunkSize: Int): List<ByteArray> {
        val frames = ArrayList<ByteArray>()
        val firstPayloadCap = (maxChunkSize - 5).coerceAtLeast(15)
        val firstLen = minOf(packet.size, firstPayloadCap)
        val first = ByteBuffer.allocate(5 + firstLen)
            .put(FRAME_START)
            .putInt(packet.size)
            .put(packet, 0, firstLen)
            .array()
        frames.add(first)

        var offset = firstLen
        val contPayloadCap = (maxChunkSize - 1).coerceAtLeast(19)
        while (offset < packet.size) {
            val len = minOf(packet.size - offset, contPayloadCap)
            val frame = ByteArray(1 + len)
            frame[0] = FRAME_CONT
            System.arraycopy(packet, offset, frame, 1, len)
            frames.add(frame)
            offset += len
        }
        return frames
    }

    private fun onChunkReceived(remoteAddr: String, chunk: ByteArray) {
        if (chunk.isEmpty()) return
        val asm = rxAssemblers.computeIfAbsent(remoteAddr) { PacketAssembler() }
        val completed = asm.push(chunk)
        if (completed != null) {
            onPacketCb?.invoke(completed)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGattServer(mgr: BluetoothManager) {
        val callback = object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                val addr = device.address ?: return
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    serverSubscribers[addr] = device
                    notifyNeighborCount()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    serverSubscribers.remove(addr)
                    rxAssemblers.remove(addr)
                    notifyNeighborCount()
                }
            }

            override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
                device.address?.let { deviceChunkSize[it] = (mtu - 5).coerceIn(20, 500) }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?,
            ) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
                }
                if (characteristic.uuid == CHAR_RX_UUID && value != null) {
                    device.address?.let { addr ->
                        serverSubscribers[addr] = device
                        onChunkReceived(addr, value)
                    }
                }
            }

            override fun onDescriptorWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                descriptor: BluetoothGattDescriptor,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?,
            ) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
                }
                if (descriptor.uuid == CCCD_UUID) {
                    device.address?.let { addr ->
                        serverSubscribers[addr] = device
                        notifyNeighborCount()
                        onNewLinkCb?.invoke()
                    }
                }
            }
        }

        val server = runCatching { mgr.openGattServer(context, callback) }.getOrNull() ?: return
        val service = BluetoothGattService(MESH_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)

        val rxChar = BluetoothGattCharacteristic(
            CHAR_RX_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        val txChar = BluetoothGattCharacteristic(
            CHAR_TX_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        txChar.addDescriptor(
            BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            )
        )

        service.addCharacteristic(rxChar)
        service.addCharacteristic(txChar)
        server.addService(service)

        gattServer = server
        txCharacteristic = txChar
    }

    @SuppressLint("MissingPermission")
    private fun startBleAdvertising(bt: BluetoothAdapter) {
        val advertiser = bt.bluetoothLeAdvertiser
        if (advertiser == null) {
            onStatusCb?.invoke("BLE advertising unsupported on this phone (scan-only)")
            return
        }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(MESH_SERVICE_UUID))
            .build()

        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                onStatusCb?.invoke("Bluetooth Mesh Online • Visible to nearby phones")
            }

            override fun onStartFailure(errorCode: Int) {
                onStatusCb?.invoke("BLE advertise error $errorCode • Scanning...")
            }
        }
        bleAdvertiseCallback = cb
        runCatching { advertiser.startAdvertising(settings, data, cb) }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScanning(scope: CoroutineScope, bt: BluetoothAdapter) {
        val scanner = bt.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(MESH_SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                connectGattClient(scope, device)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (r in results) {
                    r.device?.let { connectGattClient(scope, it) }
                }
            }
        }
        bleScanCallback = cb
        runCatching { scanner.startScan(listOf(filter), settings, cb) }
    }

    @SuppressLint("MissingPermission")
    private fun restartBleScan(scope: CoroutineScope, bt: BluetoothAdapter) {
        bleScanCallback?.let { cb ->
            runCatching { bt.bluetoothLeScanner?.stopScan(cb) }
        }
        startBleScanning(scope, bt)
    }

    @SuppressLint("MissingPermission")
    private fun connectGattClient(scope: CoroutineScope, device: BluetoothDevice) {
        val addr = device.address ?: return
        if (clientLinks.containsKey(addr)) return
        val now = System.currentTimeMillis()
        val prev = lastConnectAttempt[addr] ?: 0L
        if (now - prev < 6_000L) return
        lastConnectAttempt[addr] = now

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    clientLinks[addr] = ClientLink(gatt)
                    notifyNeighborCount()
                    runCatching { gatt.requestMtu(517) }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    clientLinks.remove(addr)
                    rxAssemblers.remove(addr)
                    runCatching { gatt.close() }
                    notifyNeighborCount()
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                deviceChunkSize[addr] = (mtu - 5).coerceIn(20, 500)
                runCatching { gatt.discoverServices() }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) return
                val svc = gatt.getService(MESH_SERVICE_UUID) ?: return
                val rxChar = svc.getCharacteristic(CHAR_RX_UUID)
                val txChar = svc.getCharacteristic(CHAR_TX_UUID)

                clientLinks[addr]?.rxChar = rxChar

                // Subscribe to remote TX notifications so we receive packets from the remote server!
                if (txChar != null) {
                    gatt.setCharacteristicNotification(txChar, true)
                    val cccd = txChar.getDescriptor(CCCD_UUID)
                    if (cccd != null) {
                        writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    }
                }

                // Trigger signed Announce exchange on a background coroutine after descriptor write settles
                scope.launch(Dispatchers.IO) {
                    delay(300)
                    onNewLinkCb?.invoke()
                }
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                if (characteristic.uuid == CHAR_TX_UUID) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value ?: return
                    onChunkReceived(addr, bytes)
                }
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                if (characteristic.uuid == CHAR_TX_UUID) {
                    onChunkReceived(addr, value)
                }
            }
        }

        runCatching {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        char: BluetoothGattCharacteristic,
        data: ByteArray,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(char, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
        } else {
            @Suppress("DEPRECATION")
            char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            @Suppress("DEPRECATION")
            char.value = data
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(char)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        desc: BluetoothGattDescriptor,
        value: ByteArray,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(desc, value)
        } else {
            @Suppress("DEPRECATION")
            desc.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(desc)
        }
    }

    @SuppressLint("MissingPermission")
    private fun notifyCharacteristicCompat(
        server: BluetoothGattServer,
        device: BluetoothDevice,
        char: BluetoothGattCharacteristic,
        data: ByteArray,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            server.notifyCharacteristicChanged(device, char, false, data)
        } else {
            @Suppress("DEPRECATION")
            char.value = data
            @Suppress("DEPRECATION")
            server.notifyCharacteristicChanged(device, char, false)
        }
    }

    private fun notifyNeighborCount() {
        onNeighborChangeCb?.invoke(connectedNeighborCount())
    }

    private class ClientLink(val gatt: BluetoothGatt) {
        @Volatile
        var rxChar: BluetoothGattCharacteristic? = null
        val writeLock = Any()
    }

    private class PacketAssembler {
        private var expectedLen = -1
        private val buf = ByteArrayOutputStream()

        @Synchronized
        fun push(frame: ByteArray): ByteArray? {
            if (frame.isEmpty()) return null
            when (frame[0]) {
                FRAME_START -> {
                    if (frame.size < 5) return null
                    val total = ByteBuffer.wrap(frame, 1, 4).int
                    if (total <= 0 || total > MAX_PACKET_BYTES) {
                        reset()
                        return null
                    }
                    buf.reset()
                    expectedLen = total
                    buf.write(frame, 5, frame.size - 5)
                }
                FRAME_CONT -> {
                    if (expectedLen <= 0) return null
                    buf.write(frame, 1, frame.size - 1)
                }
                else -> return null
            }

            if (expectedLen > 0 && buf.size() >= expectedLen) {
                val out = buf.toByteArray().copyOf(expectedLen)
                reset()
                return out
            }
            return null
        }

        private fun reset() {
            expectedLen = -1
            buf.reset()
        }
    }
}
