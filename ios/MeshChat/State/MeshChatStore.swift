import Combine
import Foundation
import SwiftUI

struct ChatMessageItem: Identifiable, Equatable {
    let id: String
    let chatId: String
    let senderId: String
    let senderName: String
    let isOutgoing: Bool
    let kind: MediaKindFfi
    let text: String
    let rawData: Data?
    let timestampMs: UInt64
    let hops: UInt8
    var acknowledged: Bool
}

struct GroupChannelItem: Identifiable, Codable, Equatable {
    let id: String // 32-char hex groupId
    var name: String
    var passphrase: String
}

@MainActor
final class MeshChatStore: ObservableObject {
    let ble = CoreBluetoothMeshEngine()
    private let keychain = KeychainIdentityStore()
    private let engineQueue = DispatchQueue(label: "com.meshchat.rust.engine", qos: .userInitiated)

    private var engine: MeshEngine?
    private var txTimer: Timer?
    private var announceTimer: Timer?
    private var cancellables = Set<AnyCancellable>()

    @Published var isInitialized: Bool = false
    @Published var deviceIdHex: String = ""
    @Published var displayName: String = ""
    @Published var ed25519PublicHex: String = ""
    @Published var peers: [PeerInfoFfi] = []
    @Published var savedContactIds: Set<String> = []
    @Published var groups: [GroupChannelItem] = []
    @Published var messagesByChat: [String: [ChatMessageItem]] = [:]
    @Published var unreadCounts: [String: Int] = [:]
    @Published var relayedCount: Int = 0
    @Published var bleStatusText: String = "Initializing CoreBluetooth..."
    @Published var connectedNeighborCount: Int = 0
    @Published var errorBanner: String? = nil

    private let savedContactsKey = "meshchat_saved_contacts_v1"
    private let groupsKey = "meshchat_groups_v1"

    init() {
        loadLocalMetadata()
        bindBluetooth()
        if let secretJson = keychain.loadSecretBundleJson() {
            initializeFromSecretJson(secretJson)
        }
    }

    private func nowMs() -> UInt64 {
        UInt64(Date().timeIntervalSince1970 * 1000)
    }

    private func loadLocalMetadata() {
        if let saved = UserDefaults.standard.stringArray(forKey: savedContactsKey) {
            savedContactIds = Set(saved)
        }
        if let data = UserDefaults.standard.data(forKey: groupsKey),
           let decoded = try? JSONDecoder().decode([GroupChannelItem].self, from: data) {
            groups = decoded
        }
    }

    private func persistLocalMetadata() {
        UserDefaults.standard.set(Array(savedContactIds), forKey: savedContactsKey)
        if let data = try? JSONEncoder().encode(groups) {
            UserDefaults.standard.set(data, forKey: groupsKey)
        }
    }

    private func bindBluetooth() {
        ble.$statusText
            .receive(on: DispatchQueue.main)
            .assign(to: &$bleStatusText)
        ble.$connectedNeighborCount
            .receive(on: DispatchQueue.main)
            .assign(to: &$connectedNeighborCount)

        ble.onPacketReceived = { [weak self] data in
            Task { @MainActor in
                self?.handleIncomingPacket(data)
            }
        }
        ble.onNewLinkConnected = { [weak self] in
            Task { @MainActor in
                self?.broadcastAnnounce()
            }
        }
    }

    func createNewIdentity(name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        engineQueue.async { [weak self] in
            do {
                let eng = try MeshEngine.newRandom(displayName: trimmed)
                let secret = try eng.exportSecretJson()
                let devId = try eng.deviceIdHex()
                let disp = try eng.displayName()
                let pub = try eng.ed25519PublicHex()
                Task { @MainActor in
                    guard let self else { return }
                    self.keychain.saveSecretBundleJson(secret)
                    self.finishInit(engine: eng, deviceId: devId, displayName: disp, pubKey: pub)
                }
            } catch {
                Task { @MainActor in
                    self?.errorBanner = "Identity init failed: \(error.localizedDescription)"
                }
            }
        }
    }

    private func initializeFromSecretJson(_ secretJson: String) {
        engineQueue.async { [weak self] in
            do {
                let eng = try MeshEngine.fromSecretJson(secretJson: secretJson)
                let devId = try eng.deviceIdHex()
                let disp = try eng.displayName()
                let pub = try eng.ed25519PublicHex()
                Task { @MainActor in
                    self?.finishInit(engine: eng, deviceId: devId, displayName: disp, pubKey: pub)
                }
            } catch {
                Task { @MainActor in
                    self?.keychain.clearIdentity()
                    self?.isInitialized = false
                }
            }
        }
    }

    private func finishInit(engine: MeshEngine, deviceId: String, displayName: String, pubKey: String) {
        self.engine = engine
        self.deviceIdHex = deviceId
        self.displayName = displayName
        self.ed25519PublicHex = pubKey
        self.isInitialized = true
        self.errorBanner = nil

        // Re-join any persisted groups inside the Rust engine
        let savedGroups = self.groups
        engineQueue.async {
            for g in savedGroups {
                try? engine.joinGroup(groupIdHex: g.id, passphrase: g.passphrase)
            }
        }

        startTimers()
        broadcastAnnounce()
    }

    private func startTimers() {
        txTimer?.invalidate()
        announceTimer?.invalidate()

        txTimer = Timer.scheduledTimer(withTimeInterval: 0.4, repeats: true) { [weak self] _ in
            Task { @MainActor in
                self?.drainTxQueue()
            }
        }
        announceTimer = Timer.scheduledTimer(withTimeInterval: 6.0, repeats: true) { [weak self] _ in
            Task { @MainActor in
                self?.broadcastAnnounce()
            }
        }
    }

    func broadcastAnnounce() {
        guard let eng = engine else { return }
        let ts = nowMs()
        engineQueue.async { [weak self] in
            _ = try? eng.announce(nowMs: ts)
            let updatedPeers = (try? eng.listPeers(nowMs: ts)) ?? []
            Task { @MainActor in
                self?.peers = updatedPeers
                self?.drainTxQueue()
            }
        }
    }

    private func drainTxQueue() {
        guard let eng = engine else { return }
        let ts = nowMs()
        engineQueue.async { [weak self] in
            guard let self else { return }
            while let pkt = try? eng.pollTxPacket(nowMs: ts) {
                self.ble.broadcastPacket(pkt)
            }
        }
    }

    private func handleIncomingPacket(_ packetBytes: Data) {
        guard let eng = engine else { return }
        let ts = nowMs()
        engineQueue.async { [weak self] in
            guard let self else { return }
            guard let events = try? eng.onRxPacket(packetBytes: packetBytes, nowMs: ts) else { return }
            let updatedPeers = (try? eng.listPeers(nowMs: ts)) ?? []
            Task { @MainActor in
                self.peers = updatedPeers
                for ev in events {
                    self.applyEvent(ev, ts: ts)
                }
                self.drainTxQueue()
            }
        }
    }

    private func applyEvent(_ event: MeshEventFfi, ts: UInt64) {
        switch event {
        case .peerDiscovered:
            break

        case let .directMessageReceived(fromHex, messageIdHex, kind, data, hops):
            let senderName = peers.first(where: { $0.deviceIdHex == fromHex })?.displayName ?? String(fromHex.prefix(8))
            let text = decodeDisplayText(kind: kind, data: data)
            let item = ChatMessageItem(
                id: messageIdHex,
                chatId: fromHex,
                senderId: fromHex,
                senderName: senderName,
                isOutgoing: false,
                kind: kind,
                text: text,
                rawData: kind == .text ? nil : data,
                timestampMs: ts,
                hops: hops,
                acknowledged: true
            )
            appendMessage(item, incrementUnread: true)

        case let .groupMessageReceived(groupIdHex, fromHex, messageIdHex, kind, data, hops):
            let senderName = peers.first(where: { $0.deviceIdHex == fromHex })?.displayName ?? String(fromHex.prefix(8))
            let text = decodeDisplayText(kind: kind, data: data)
            let item = ChatMessageItem(
                id: messageIdHex,
                chatId: groupIdHex,
                senderId: fromHex,
                senderName: senderName,
                isOutgoing: false,
                kind: kind,
                text: text,
                rawData: kind == .text ? nil : data,
                timestampMs: ts,
                hops: hops,
                acknowledged: true
            )
            appendMessage(item, incrementUnread: true)

        case let .messageAcknowledged(fromHex, messageIdHex):
            if var list = messagesByChat[fromHex],
               let idx = list.firstIndex(where: { $0.id == messageIdHex }) {
                list[idx].acknowledged = true
                messagesByChat[fromHex] = list
            }

        case .packetForwarded:
            relayedCount += 1
        }
    }

    private func decodeDisplayText(kind: MediaKindFfi, data: Data) -> String {
        switch kind {
        case .text:
            return String(data: data, encoding: .utf8) ?? "<binary>"
        case .image:
            return "Image (\(data.count / 1024) KB)"
        case .voiceNote:
            return "Voice Note (\(data.count / 1024) KB)"
        case .file:
            return "File (\(data.count / 1024) KB)"
        }
    }

    private func appendMessage(_ item: ChatMessageItem, incrementUnread: Bool) {
        var list = messagesByChat[item.chatId] ?? []
        guard !list.contains(where: { $0.id == item.id }) else { return }
        list.append(item)
        messagesByChat[item.chatId] = list
        if incrementUnread {
            unreadCounts[item.chatId, default: 0] += 1
        }
    }

    func markChatRead(_ chatId: String) {
        unreadCounts[chatId] = 0
    }

    func sendDirectText(to peerIdHex: String, text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let eng = engine, let data = trimmed.data(using: .utf8) else { return }
        let ts = nowMs()
        engineQueue.async { [weak self] in
            guard let self else { return }
            do {
                let msgId = try eng.sendDirectMedia(destIdHex: peerIdHex, kind: .text, data: data, nowMs: ts)
                Task { @MainActor in
                    let item = ChatMessageItem(
                        id: msgId,
                        chatId: peerIdHex,
                        senderId: self.deviceIdHex,
                        senderName: self.displayName,
                        isOutgoing: true,
                        kind: .text,
                        text: trimmed,
                        rawData: nil,
                        timestampMs: ts,
                        hops: 0,
                        acknowledged: false
                    )
                    self.appendMessage(item, incrementUnread: false)
                    self.drainTxQueue()
                }
            } catch {
                Task { @MainActor in
                    self.errorBanner = "Send failed: \(error.localizedDescription)"
                }
            }
        }
    }

    func sendGroupText(groupIdHex: String, text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let eng = engine, let data = trimmed.data(using: .utf8) else { return }
        let ts = nowMs()
        engineQueue.async { [weak self] in
            guard let self else { return }
            do {
                let msgId = try eng.sendGroupMedia(groupIdHex: groupIdHex, kind: .text, data: data, nowMs: ts)
                Task { @MainActor in
                    let item = ChatMessageItem(
                        id: msgId,
                        chatId: groupIdHex,
                        senderId: self.deviceIdHex,
                        senderName: self.displayName,
                        isOutgoing: true,
                        kind: .text,
                        text: trimmed,
                        rawData: nil,
                        timestampMs: ts,
                        hops: 0,
                        acknowledged: true
                    )
                    self.appendMessage(item, incrementUnread: false)
                    self.drainTxQueue()
                }
            } catch {
                Task { @MainActor in
                    self.errorBanner = "Group send failed: \(error.localizedDescription)"
                }
            }
        }
    }

    func createOrJoinGroup(groupIdHex: String?, name: String, passphrase: String) {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanPass = passphrase.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanName.isEmpty, !cleanPass.isEmpty, let eng = engine else { return }

        let gid: String
        if let provided = groupIdHex?.trimmingCharacters(in: .whitespacesAndNewlines), provided.count == 32 {
            gid = provided.lowercased()
        } else {
            var bytes = [UInt8](repeating: 0, count: 16)
            _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
            gid = bytes.map { String(format: "%02x", $0) }.joined()
        }

        engineQueue.async { [weak self] in
            do {
                try eng.joinGroup(groupIdHex: gid, passphrase: cleanPass)
                Task { @MainActor in
                    guard let self else { return }
                    if !self.groups.contains(where: { $0.id == gid }) {
                        self.groups.append(GroupChannelItem(id: gid, name: cleanName, passphrase: cleanPass))
                        self.persistLocalMetadata()
                    }
                }
            } catch {
                Task { @MainActor in
                    self?.errorBanner = "Group join failed: \(error.localizedDescription)"
                }
            }
        }
    }

    func deleteGroup(_ groupId: String) {
        groups.removeAll { $0.id == groupId }
        messagesByChat.removeValue(forKey: groupId)
        unreadCounts.removeValue(forKey: groupId)
        persistLocalMetadata()
    }

    func toggleSavedContact(_ peerId: String) {
        if savedContactIds.contains(peerId) {
            savedContactIds.remove(peerId)
        } else {
            savedContactIds.insert(peerId)
        }
        persistLocalMetadata()
    }

    func deleteMessage(chatId: String, messageId: String) {
        messagesByChat[chatId]?.removeAll { $0.id == messageId }
    }

    func clearAllMessages() {
        messagesByChat.removeAll()
        unreadCounts.removeAll()
    }

    func clearIdentity() {
        txTimer?.invalidate()
        announceTimer?.invalidate()
        keychain.clearIdentity()
        engine = nil
        isInitialized = false
        deviceIdHex = ""
        displayName = ""
        ed25519PublicHex = ""
        peers.removeAll()
        messagesByChat.removeAll()
        unreadCounts.removeAll()
    }
}
