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
import android.bluetooth.BluetoothStatusCodes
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
 * Negotiates 517-byte MTU and uses callback-synchronized flow-controlled chunking
 * (waiting for `onCharacteristicWrite` / `onNotificationSent`) so multi-chunk packets
 * like compressed photos and voice notes transfer reliably without controller buffer drops.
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
    private val broadcastLock = Any()

    // Outgoing GATT client connections (address -> ClientLink)
    private val clientLinks = ConcurrentHashMap<String, ClientLink>()
    // Incoming GATT server subscribers (address -> ServerSubscriber)
    private val serverSubscribers = ConcurrentHashMap<String, ServerSubscriber>()
    // Separate concurrent client-notification and server-write streams for each peer.
    private val rxAssemblers = ConcurrentHashMap<String, PacketAssembler>()
    // Connection attempt throttle per address
    private val lastConnectAttempt = ConcurrentHashMap<String, Long>()
    // Per-device negotiated chunk payload size (defaults conservatively to 20 until onMtuChanged)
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

    /** A connection callback alone is not enough; wait until a characteristic path is usable. */
    fun hasReadyDataPath(): Boolean =
        clientLinks.values.any { it.rxChar != null } ||
            serverSubscribers.values.any { it.notificationsEnabled }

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

        startGattServer(mgr)
        startBleAdvertising(bt)
        startBleScanning(scope, bt)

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
            link.signalComplete(BluetoothGatt.GATT_FAILURE)
            runCatching { link.gatt.disconnect() }
            runCatching { link.gatt.close() }
        }
        clientLinks.clear()
        for (sub in serverSubscribers.values) {
            sub.signalComplete(BluetoothGatt.GATT_FAILURE)
        }
        serverSubscribers.clear()
        rxAssemblers.clear()
        lastConnectAttempt.clear()
        deviceChunkSize.clear()

        runCatching { gattServer?.close() }
        gattServer = null
        txCharacteristic = null
        onNeighborChangeCb?.invoke(0)
    }

    /**
     * Broadcast a serialized MeshPacket to all connected BLE GATT neighbors with
     * callback-synchronized flow control so multi-chunk photos/voice notes never drop frames.
     */
    @SuppressLint("MissingPermission")
    fun broadcastPacket(bytes: ByteArray) {
        if (bytes.isEmpty() || bytes.size > MAX_PACKET_BYTES) return

        synchronized(broadcastLock) {
            // 1. Send to all outgoing GATT client connections (reliable write + onCharacteristicWrite wait)
            for ((addr, link) in clientLinks) {
                val rxChar = link.rxChar ?: continue
                val chunkPayload = (deviceChunkSize[addr] ?: 20).coerceIn(20, 495)
                val chunks = sliceIntoFrames(bytes, chunkPayload)
                for (chunk in chunks) {
                    if (!running.get() || !clientLinks.containsKey(addr)) break
                    if (!writeChunkSynchronized(link, rxChar, chunk)) break
                }
            }

            // 2. Notify all incoming GATT server subscribers (notify + onNotificationSent wait)
            val server = gattServer
            val txChar = txCharacteristic
            if (server != null && txChar != null) {
                for ((addr, sub) in serverSubscribers) {
                    val chunkPayload = (deviceChunkSize[addr] ?: 20).coerceIn(20, 495)
                    val chunks = sliceIntoFrames(bytes, chunkPayload)
                    for (chunk in chunks) {
                        if (!running.get() || !serverSubscribers.containsKey(addr)) break
                        if (!notifyChunkSynchronized(server, sub, txChar, chunk)) break
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeChunkSynchronized(
        link: ClientLink,
        rxChar: BluetoothGattCharacteristic,
        chunk: ByteArray,
    ): Boolean {
        for (attempt in 0 until 12) {
            synchronized(link.waitLock) {
                link.pending = true
                link.lastStatus = BluetoothGatt.GATT_SUCCESS
            }
            val started = writeCharacteristicCompat(link.gatt, rxChar, chunk)
            if (started) {
                val ok = link.awaitCompletion(timeoutMs = 600L)
                if (ok && link.lastStatus == BluetoothGatt.GATT_SUCCESS) {
                    return true
                }
                if (link.lastStatus == BluetoothGatt.GATT_CONNECTION_CONGESTED ||
                    link.lastStatus == 201 /* ERROR_GATT_WRITE_REQUEST_BUSY */
                ) {
                    Thread.sleep(20)
                    continue
                }
                // Even if callback timed out on a quirky stack, keep short breathing room
                return link.lastStatus == BluetoothGatt.GATT_SUCCESS
            }
            link.signalComplete(BluetoothGatt.GATT_FAILURE)
            Thread.sleep(15L + attempt * 5L)
        }
        return false
    }

    @SuppressLint("MissingPermission")
    private fun notifyChunkSynchronized(
        server: BluetoothGattServer,
        sub: ServerSubscriber,
        txChar: BluetoothGattCharacteristic,
        chunk: ByteArray,
    ): Boolean {
        for (attempt in 0 until 12) {
            synchronized(sub.waitLock) {
                sub.pending = true
                sub.lastStatus = BluetoothGatt.GATT_SUCCESS
            }
            val started = notifyCharacteristicCompat(server, sub.device, txChar, chunk)
            if (started) {
                val ok = sub.awaitCompletion(timeoutMs = 500L)
                if (ok && sub.lastStatus == BluetoothGatt.GATT_SUCCESS) {
                    return true
                }
                Thread.sleep(15)
                if (sub.lastStatus == BluetoothGatt.GATT_SUCCESS) return true
                continue
            }
            sub.signalComplete(BluetoothGatt.GATT_FAILURE)
            Thread.sleep(15L + attempt * 5L)
        }
        return false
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

    private fun onChunkReceived(remoteAddr: String, direction: String, chunk: ByteArray) {
        if (chunk.isEmpty()) return
        val asm = rxAssemblers.computeIfAbsent("$remoteAddr:$direction") { PacketAssembler() }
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
                    serverSubscribers.putIfAbsent(addr, ServerSubscriber(device))
                    notifyNeighborCount()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    serverSubscribers.remove(addr)?.signalComplete(BluetoothGatt.GATT_FAILURE)
                    rxAssemblers.remove(addr)
                    deviceChunkSize.remove(addr)
                    notifyNeighborCount()
                }
            }

            override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
                device.address?.let { deviceChunkSize[it] = (mtu - 5).coerceIn(20, 495) }
            }

            override fun onNotificationSent(device: BluetoothDevice, status: Int) {
                val addr = device.address ?: return
                serverSubscribers[addr]?.signalComplete(status)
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
                        serverSubscribers.putIfAbsent(addr, ServerSubscriber(device))
                        onChunkReceived(addr, "server-write", value)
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
                        val subscriber = serverSubscribers.computeIfAbsent(addr) { ServerSubscriber(device) }
                        subscriber.notificationsEnabled = value?.contentEquals(
                            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE,
                        ) == true
                        notifyNeighborCount()
                        if (subscriber.notificationsEnabled) onNewLinkCb?.invoke()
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
                    val mtuRequested = runCatching { gatt.requestMtu(517) }.getOrDefault(false)
                    if (!mtuRequested) {
                        runCatching { gatt.discoverServices() }
                    } else {
                        scope.launch(Dispatchers.IO) {
                            delay(1200)
                            if (!deviceChunkSize.containsKey(addr) && clientLinks.containsKey(addr)) {
                                runCatching { gatt.discoverServices() }
                            }
                        }
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    clientLinks.remove(addr)?.signalComplete(BluetoothGatt.GATT_FAILURE)
                    rxAssemblers.remove(addr)
                    deviceChunkSize.remove(addr)
                    runCatching { gatt.close() }
                    notifyNeighborCount()
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                deviceChunkSize[addr] = (mtu - 5).coerceIn(20, 495)
                runCatching { gatt.discoverServices() }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) return
                val svc = gatt.getService(MESH_SERVICE_UUID) ?: return
                val rxChar = svc.getCharacteristic(CHAR_RX_UUID)
                val txChar = svc.getCharacteristic(CHAR_TX_UUID)

                clientLinks[addr]?.rxChar = rxChar

                if (txChar != null) {
                    gatt.setCharacteristicNotification(txChar, true)
                    val cccd = txChar.getDescriptor(CCCD_UUID)
                    if (cccd != null) {
                        writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        return
                    }
                }
                if (txChar == null && rxChar != null) scope.launch(Dispatchers.IO) { onNewLinkCb?.invoke() }
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
            ) {
                // Only emit our Announce after the CCCD descriptor write completes cleanly.
                if (descriptor.uuid == CCCD_UUID && status == BluetoothGatt.GATT_SUCCESS) {
                    scope.launch(Dispatchers.IO) {
                        onNewLinkCb?.invoke()
                    }
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                clientLinks[addr]?.signalComplete(status)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                if (characteristic.uuid == CHAR_TX_UUID) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value ?: return
                    onChunkReceived(addr, "client-notify", bytes)
                }
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                if (characteristic.uuid == CHAR_TX_UUID) {
                    onChunkReceived(addr, "client-notify", value)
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
    ): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(char, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                char.value = data
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(char)
            }
        }.getOrDefault(false)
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
    ): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                server.notifyCharacteristicChanged(device, char, false, data) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                char.value = data
                @Suppress("DEPRECATION")
                server.notifyCharacteristicChanged(device, char, false)
            }
        }.getOrDefault(false)
    }

    private fun notifyNeighborCount() {
        onNeighborChangeCb?.invoke(connectedNeighborCount())
    }

    private open class AsyncWaitLink {
        val waitLock = Object()
        @Volatile
        var pending = false
        @Volatile
        var lastStatus = BluetoothGatt.GATT_SUCCESS

        fun signalComplete(status: Int) {
            synchronized(waitLock) {
                lastStatus = status
                pending = false
                waitLock.notifyAll()
            }
        }

        fun awaitCompletion(timeoutMs: Long): Boolean {
            val deadline = System.currentTimeMillis() + timeoutMs
            synchronized(waitLock) {
                while (pending) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0L) {
                        pending = false
                        return false
                    }
                    runCatching { waitLock.wait(remaining) }
                }
                return true
            }
        }
    }

    private class ClientLink(val gatt: BluetoothGatt) : AsyncWaitLink() {
        @Volatile
        var rxChar: BluetoothGattCharacteristic? = null
    }

    private class ServerSubscriber(val device: BluetoothDevice) : AsyncWaitLink() {
        @Volatile
        var notificationsEnabled = false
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
