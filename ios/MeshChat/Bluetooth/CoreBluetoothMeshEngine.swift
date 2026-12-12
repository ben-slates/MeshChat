import CoreBluetooth
import Foundation

/// Dual-role CoreBluetooth BLE GATT Mesh Engine for iOS (Android-interoperable).
///
/// Uses the exact same Service/Characteristic UUIDs and chunk framing as Android `BluetoothMeshEngine.kt`:
/// - Service: 7d2e4c10-9a8b-4f3c-b5d1-6e0f2a3b4c5d
/// - RX Char (Write / WriteWithoutResponse): 7d2e4c11-9a8b-4f3c-b5d1-6e0f2a3b4c5d
/// - TX Char (Notify): 7d2e4c12-9a8b-4f3c-b5d1-6e0f2a3b4c5d
///
/// iOS Background BLE Considerations:
/// - Both `CBCentralManager` and `CBPeripheralManager` use restoration identifiers so iOS can
///   wake the app on incoming BLE events (`UIBackgroundModes: bluetooth-central, bluetooth-peripheral`).
/// - When backgrounded, iOS moves advertised service UUIDs into the proprietary Apple overflow area
///   (visible to other iOS devices, reduced scan duty cycle, and Android scanners may not see backgrounded
///   iOS advertisements until foregrounded).
final class CoreBluetoothMeshEngine: NSObject, ObservableObject {
    static let serviceUUID = CBUUID(string: "7d2e4c10-9a8b-4f3c-b5d1-6e0f2a3b4c5d")
    static let rxCharUUID  = CBUUID(string: "7d2e4c11-9a8b-4f3c-b5d1-6e0f2a3b4c5d")
    static let txCharUUID  = CBUUID(string: "7d2e4c12-9a8b-4f3c-b5d1-6e0f2a3b4c5d")

    private static let frameStart: UInt8 = 0x01
    private static let frameCont: UInt8  = 0x02
    private static let maxPacketBytes    = 550_000

    private var central: CBCentralManager!
    private var peripheral: CBPeripheralManager!
    private var txCharacteristic: CBMutableCharacteristic?

    private var connectedPeripherals: [UUID: CBPeripheral] = [:]
    private var peripheralRxChars: [UUID: CBCharacteristic] = [:]
    private var subscribedCentrals: [UUID: CBCentral] = [:]
    private var assemblers: [UUID: PacketAssembler] = [:]

    @Published var isBluetoothOn: Bool = false
    @Published var connectedNeighborCount: Int = 0
    @Published var statusText: String = "Initializing CoreBluetooth..."

    var onPacketReceived: ((Data) -> Void)?
    var onNewLinkConnected: (() -> Void)?

    override init() {
        super.init()
        let queue = DispatchQueue(label: "com.meshchat.ble", qos: .userInitiated)
        central = CBCentralManager(
            delegate: self,
            queue: queue,
            options: [CBCentralManagerOptionRestoreIdentifierKey: "com.meshchat.central.restore"]
        )
        peripheral = CBPeripheralManager(
            delegate: self,
            queue: queue,
            options: [CBPeripheralManagerOptionRestoreIdentifierKey: "com.meshchat.peripheral.restore"]
        )
    }

    func broadcastPacket(_ data: Data) {
        guard !data.isEmpty, data.count <= Self.maxPacketBytes else { return }

        // 1. Send to all connected remote GATT servers
        for (id, p) in connectedPeripherals {
            guard let rx = peripheralRxChars[id] else { continue }
            let maxLen = max(20, min(500, p.maximumWriteValueLength(for: .withoutResponse)))
            for frame in sliceIntoFrames(data, maxChunkSize: maxLen) {
                p.writeValue(frame, for: rx, type: .withoutResponse)
                Thread.sleep(forTimeInterval: 0.006)
            }
        }

        // 2. Notify all subscribed remote centrals
        if let tx = txCharacteristic, !subscribedCentrals.isEmpty {
            let centrals = Array(subscribedCentrals.values)
            let maxLen = max(20, min(500, centrals.map { $0.maximumUpdateValueLength }.min() ?? 180))
            for frame in sliceIntoFrames(data, maxChunkSize: maxLen) {
                peripheral.updateValue(frame, for: tx, onSubscribedCentrals: centrals)
                Thread.sleep(forTimeInterval: 0.006)
            }
        }
    }

    private func sliceIntoFrames(_ packet: Data, maxChunkSize: Int) -> [Data] {
        var frames: [Data] = []
        let firstCap = max(15, maxChunkSize - 5)
        let firstLen = min(packet.count, firstCap)
        var first = Data(capacity: 5 + firstLen)
        first.append(Self.frameStart)
        var totalBE = UInt32(packet.count).bigEndian
        first.append(Data(bytes: &totalBE, count: 4))
        first.append(packet.prefix(firstLen))
        frames.append(first)

        var offset = firstLen
        let contCap = max(19, maxChunkSize - 1)
        while offset < packet.count {
            let len = min(packet.count - offset, contCap)
            var frame = Data(capacity: 1 + len)
            frame.append(Self.frameCont)
            frame.append(packet[offset..<(offset + len)])
            frames.append(frame)
            offset += len
        }
        return frames
    }

    private func handleChunk(from peerId: UUID, chunk: Data) {
        let asm = assemblers[peerId] ?? PacketAssembler()
        assemblers[peerId] = asm
        if let complete = asm.push(chunk) {
            onPacketReceived?(complete)
        }
    }

    private func updateCounts() {
        let count = Set(connectedPeripherals.keys).union(subscribedCentrals.keys).count
        DispatchQueue.main.async {
            self.connectedNeighborCount = count
            self.statusText = count > 0 ? "BLE Mesh • \(count) direct link(s)" : "Scanning nearby BLE mesh..."
        }
    }

    private final class PacketAssembler {
        private var expectedLen: Int = -1
        private var buffer = Data()

        func push(_ frame: Data) -> Data? {
            guard let tag = frame.first else { return nil }
            if tag == CoreBluetoothMeshEngine.frameStart {
                guard frame.count >= 5 else { return nil }
                let total = frame.subdata(in: 1..<5).withUnsafeBytes { $0.load(as: UInt32.self).bigEndian }
                guard total > 0, Int(total) <= CoreBluetoothMeshEngine.maxPacketBytes else { reset(); return nil }
                buffer.removeAll(keepingCapacity: true)
                expectedLen = Int(total)
                buffer.append(frame.dropFirst(5))
            } else if tag == CoreBluetoothMeshEngine.frameCont {
                guard expectedLen > 0 else { return nil }
                buffer.append(frame.dropFirst(1))
            } else {
                return nil
            }

            if expectedLen > 0, buffer.count >= expectedLen {
                let out = buffer.prefix(expectedLen)
                reset()
                return Data(out)
            }
            return nil
        }

        private func reset() {
            expectedLen = -1
            buffer.removeAll(keepingCapacity: true)
        }
    }
}

extension CoreBluetoothMeshEngine: CBCentralManagerDelegate, CBPeripheralDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        let on = central.state == .poweredOn
        DispatchQueue.main.async { self.isBluetoothOn = on }
        if on {
            central.scanForPeripherals(
                withServices: [Self.serviceUUID],
                options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
            )
        }
    }

    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        if let peripherals = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral] {
            for p in peripherals {
                p.delegate = self
                connectedPeripherals[p.identifier] = p
            }
            updateCounts()
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover p: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        guard connectedPeripherals[p.identifier] == nil else { return }
        p.delegate = self
        connectedPeripherals[p.identifier] = p
        central.connect(p, options: nil)
    }

    func centralManager(_ central: CBCentralManager, didConnect p: CBPeripheral) {
        p.discoverServices([Self.serviceUUID])
        updateCounts()
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        connectedPeripherals.removeValue(forKey: p.identifier)
        peripheralRxChars.removeValue(forKey: p.identifier)
        assemblers.removeValue(forKey: p.identifier)
        updateCounts()
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let svc = peripheral.services?.first(where: { $0.uuid == Self.serviceUUID }) else { return }
        peripheral.discoverCharacteristics([Self.rxCharUUID, Self.txCharUUID], for: svc)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        for c in service.characteristics ?? [] {
            if c.uuid == Self.rxCharUUID {
                peripheralRxChars[peripheral.identifier] = c
            } else if c.uuid == Self.txCharUUID {
                peripheral.setNotifyValue(true, for: c)
            }
        }
        onNewLinkConnected?()
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard characteristic.uuid == Self.txCharUUID, let data = characteristic.value else { return }
        handleChunk(from: peripheral.identifier, chunk: data)
    }
}

extension CoreBluetoothMeshEngine: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        guard peripheral.state == .poweredOn else { return }
        let rx = CBMutableCharacteristic(type: Self.rxCharUUID, properties: [.write, .writeWithoutResponse], value: nil, permissions: [.writeable])
        let tx = CBMutableCharacteristic(type: Self.txCharUUID, properties: [.notify], value: nil, permissions: [.readable])
        txCharacteristic = tx
        let svc = CBMutableService(type: Self.serviceUUID, primary: true)
        svc.characteristics = [rx, tx]
        peripheral.add(svc)
        peripheral.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [Self.serviceUUID]])
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, willRestoreState dict: [String: Any]) {}

    func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didSubscribeTo characteristic: CBCharacteristic) {
        subscribedCentrals[central.identifier] = central
        updateCounts()
        onNewLinkConnected?()
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom characteristic: CBCharacteristic) {
        subscribedCentrals.removeValue(forKey: central.identifier)
        assemblers.removeValue(forKey: central.identifier)
        updateCounts()
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        for req in requests {
            if req.characteristic.uuid == Self.rxCharUUID, let data = req.value {
                handleChunk(from: req.central.identifier, chunk: data)
            }
            peripheral.respond(to: req, withResult: .success)
        }
    }
}
