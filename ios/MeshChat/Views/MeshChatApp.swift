import SwiftUI
import UIKit

@main
struct MeshChatApp: App {
    @StateObject private var store = MeshChatStore()
    @AppStorage("meshchat_dark_mode") private var darkMode: Bool = true
    @AppStorage("meshchat_bio") private var bio: String = "Hey there! I am using MeshChat."
    @AppStorage("meshchat_biometric_lock") private var biometricLock: Bool = false
    @State private var isUnlocked: Bool = true

    var body: some Scene {
        WindowGroup {
            Group {
                if !store.isInitialized {
                    IdentitySetupView(store: store)
                } else if biometricLock && !isUnlocked {
                    BiometricLockView(isUnlocked: $isUnlocked)
                } else {
                    MainTabView(
                        store: store,
                        bio: $bio,
                        darkMode: $darkMode,
                        biometricLock: $biometricLock
                    )
                }
            }
            .preferredColorScheme(darkMode ? .dark : .light)
            .onAppear {
                if biometricLock && store.isInitialized {
                    isUnlocked = false
                    KeychainIdentityStore.authenticateBiometric { ok in isUnlocked = ok }
                }
            }
        }
    }
}

struct IdentitySetupView: View {
    @ObservedObject var store: MeshChatStore
    @State private var nameInput: String = ""

    var body: some View {
        NavigationStack {
            VStack(spacing: 22) {
                Spacer()
                Image(systemName: "antenna.radiowaves.left.and.right.circle.fill")
                    .font(.system(size: 72))
                    .foregroundColor(MeshTheme.primaryAccent)
                Text("MeshChat")
                    .font(.largeTitle.bold())
                Text("Offline Bluetooth BLE Multi-Hop Mesh Messenger\nChaCha20-Poly1305 • X25519 • Ed25519")
                    .font(.subheadline)
                    .foregroundColor(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal)

                TextField("Your Display Name", text: $nameInput)
                    .textFieldStyle(.roundedBorder)
                    .padding(.horizontal, 28)

                Button {
                    store.createNewIdentity(name: nameInput)
                } label: {
                    Text("Create Encrypted Identity")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                }
                .buttonStyle(.borderedProminent)
                .tint(MeshTheme.primaryAccent)
                .disabled(nameInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                .padding(.horizontal, 28)

                if let err = store.errorBanner {
                    Text(err).font(.caption).foregroundColor(.red).padding(.horizontal)
                }
                Spacer()
            }
        }
    }
}

struct BiometricLockView: View {
    @Binding var isUnlocked: Bool

    var body: some View {
        VStack(spacing: 18) {
            Image(systemName: "faceid")
                .font(.system(size: 56))
                .foregroundColor(MeshTheme.primaryAccent)
            Text("MeshChat Locked").font(.title2.bold())
            Button("Unlock with Face ID / Touch ID") {
                KeychainIdentityStore.authenticateBiometric { ok in isUnlocked = ok }
            }
            .buttonStyle(.borderedProminent)
            .tint(MeshTheme.primaryAccent)
        }
    }
}

struct MainTabView: View {
    @ObservedObject var store: MeshChatStore
    @Binding var bio: String
    @Binding var darkMode: Bool
    @Binding var biometricLock: Bool

    var body: some View {
        TabView {
            ChatsListView(store: store)
                .tabItem { Label("Chats", systemImage: "message.fill") }
            GroupsListView(store: store)
                .tabItem { Label("Groups", systemImage: "person.3.fill") }
            ContactsListView(store: store)
                .tabItem { Label("Contacts", systemImage: "person.2.fill") }
            CallsNoticeView()
                .tabItem { Label("Calls", systemImage: "phone.fill") }
            SettingsView(
                store: store,
                bio: $bio,
                darkMode: $darkMode,
                biometricLock: $biometricLock
            )
            .tabItem { Label("Settings", systemImage: "gearshape.fill") }
        }
        .tint(MeshTheme.primaryAccent)
    }
}

struct ChatsListView: View {
    @ObservedObject var store: MeshChatStore
    @State private var searchText: String = ""

    private var filteredPeers: [PeerInfoFfi] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return store.peers }
        return store.peers.filter {
            $0.displayName.lowercased().contains(q) || $0.deviceIdHex.lowercased().contains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack {
                        OnlineIndicator(isOnline: store.connectedNeighborCount > 0)
                        Text(store.bleStatusText)
                            .font(.caption)
                            .foregroundColor(MeshTheme.primaryAccent)
                        Spacer()
                        Button("Ping") { store.broadcastAnnounce() }
                            .font(.caption.bold())
                    }
                }

                if filteredPeers.isEmpty && store.groups.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "wave.3.right")
                            .font(.largeTitle)
                            .foregroundColor(.secondary)
                        Text("No nearby MeshChat devices yet")
                            .font(.headline)
                        Text("Keep Bluetooth enabled on nearby Android or iOS devices running MeshChat. Multi-hop peers up to 7 hops away appear automatically.")
                            .font(.caption)
                            .foregroundColor(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 32)
                } else {
                    if !filteredPeers.isEmpty {
                        Section("Direct Chats") {
                            ForEach(filteredPeers, id: \.deviceIdHex) { peer in
                                NavigationLink {
                                    ChatThreadView(
                                        store: store,
                                        chatId: peer.deviceIdHex,
                                        title: peer.displayName,
                                        subtitle: peer.hopCount == 0 ? "Direct BLE • E2E Encrypted" : "\(peer.hopCount) hops • E2E Encrypted",
                                        isGroup: false
                                    )
                                } label: {
                                    ChatRowItem(
                                        name: peer.displayName,
                                        isGroup: false,
                                        isMultiHop: peer.hopCount > 0,
                                        preview: store.messagesByChat[peer.deviceIdHex]?.last?.text ?? (peer.hopCount == 0 ? "Nearby via Bluetooth" : "Reachable via \(peer.hopCount) hops"),
                                        unread: store.unreadCounts[peer.deviceIdHex] ?? 0
                                    )
                                }
                            }
                        }
                    }

                    if !store.groups.isEmpty {
                        Section("Encrypted Groups") {
                            ForEach(store.groups) { group in
                                NavigationLink {
                                    ChatThreadView(
                                        store: store,
                                        chatId: group.id,
                                        title: group.name,
                                        subtitle: "Group • ID \(group.id.prefix(8))…",
                                        isGroup: true
                                    )
                                } label: {
                                    ChatRowItem(
                                        name: group.name,
                                        isGroup: true,
                                        isMultiHop: false,
                                        preview: store.messagesByChat[group.id]?.last?.text ?? "Encrypted mesh group",
                                        unread: store.unreadCounts[group.id] ?? 0
                                    )
                                }
                            }
                        }
                    }
                }
            }
            .searchable(text: $searchText, prompt: "Search chats")
            .navigationTitle("MeshChat")
        }
    }
}

struct ChatRowItem: View {
    let name: String
    let isGroup: Bool
    let isMultiHop: Bool
    let preview: String
    let unread: Int

    var body: some View {
        HStack(spacing: 12) {
            ZStack(alignment: .bottomTrailing) {
                ContactAvatar(name: name, isGroup: isGroup, size: 46)
                if !isGroup {
                    OnlineIndicator(isOnline: true, isMultiHop: isMultiHop)
                }
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(name).font(.headline).lineLimit(1)
                Text(preview).font(.subheadline).foregroundColor(.secondary).lineLimit(1)
            }
            Spacer()
            if unread > 0 {
                Text("\(unread)")
                    .font(.caption2.bold())
                    .foregroundColor(.white)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(MeshTheme.primaryAccent)
                    .clipShape(Capsule())
            }
        }
    }
}

struct ChatThreadView: View {
    @ObservedObject var store: MeshChatStore
    let chatId: String
    let title: String
    let subtitle: String
    let isGroup: Bool

    @State private var draft: String = ""

    private var messages: [ChatMessageItem] {
        store.messagesByChat[chatId] ?? []
    }

    var body: some View {
        VStack(spacing: 0) {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 8) {
                        ForEach(messages) { msg in
                            HStack {
                                if msg.isOutgoing { Spacer(minLength: 48) }
                                VStack(alignment: msg.isOutgoing ? .trailing : .leading, spacing: 4) {
                                    if isGroup && !msg.isOutgoing {
                                        Text(msg.senderName)
                                            .font(.caption2.bold())
                                            .foregroundColor(MeshTheme.primaryAccent)
                                    }
                                    Text(msg.text)
                                        .font(.body)
                                        .foregroundColor(.white)
                                    HStack(spacing: 4) {
                                        if msg.hops > 0 {
                                            Text("\(msg.hops)h").font(.caption2).foregroundColor(.white.opacity(0.65))
                                        }
                                        if msg.isOutgoing {
                                            Image(systemName: msg.acknowledged ? "checkmark.circle.fill" : "checkmark")
                                                .font(.caption2)
                                                .foregroundColor(msg.acknowledged ? MeshTheme.readTickBlue : .white.opacity(0.7))
                                        }
                                    }
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(msg.isOutgoing ? MeshTheme.outgoingBubble : MeshTheme.incomingBubble)
                                .clipShape(RoundedRectangle(cornerRadius: 14))
                                .contextMenu {
                                    Button("Copy") {
                                        UIPasteboard.general.string = msg.text
                                    }
                                    Button("Delete", role: .destructive) {
                                        store.deleteMessage(chatId: chatId, messageId: msg.id)
                                    }
                                }
                                if !msg.isOutgoing { Spacer(minLength: 48) }
                            }
                            .id(msg.id)
                        }
                    }
                    .padding()
                }
                .onChange(of: messages.count) { _ in
                    if let last = messages.last {
                        withAnimation { proxy.scrollTo(last.id, anchor: .bottom) }
                    }
                }
            }

            Divider()
            HStack(spacing: 10) {
                TextField("Encrypted message…", text: $draft)
                    .textFieldStyle(.roundedBorder)
                Button {
                    if isGroup {
                        store.sendGroupText(groupIdHex: chatId, text: draft)
                    } else {
                        store.sendDirectText(to: chatId, text: draft)
                    }
                    draft = ""
                } label: {
                    Image(systemName: "paperplane.fill")
                        .foregroundColor(.white)
                        .padding(10)
                        .background(MeshTheme.primaryAccent)
                        .clipShape(Circle())
                }
                .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 1) {
                    Text(title).font(.headline)
                    Text(subtitle).font(.caption2).foregroundColor(.secondary)
                }
            }
        }
        .onAppear { store.markChatRead(chatId) }
    }
}

struct GroupsListView: View {
    @ObservedObject var store: MeshChatStore
    @State private var showCreateSheet = false
    @State private var groupName = ""
    @State private var groupPass = ""
    @State private var joinGroupId = ""

    var body: some View {
        NavigationStack {
            List {
                if store.groups.isEmpty {
                    Text("No encrypted groups yet. Tap + to create or join a Bluetooth mesh group.")
                        .font(.subheadline)
                        .foregroundColor(.secondary)
                } else {
                    ForEach(store.groups) { g in
                        NavigationLink {
                            ChatThreadView(
                                store: store,
                                chatId: g.id,
                                title: g.name,
                                subtitle: "Group ID: \(g.id.prefix(12))…",
                                isGroup: true
                            )
                        } label: {
                            ChatRowItem(
                                name: g.name,
                                isGroup: true,
                                isMultiHop: false,
                                preview: "ID: \(g.id.prefix(12))…",
                                unread: store.unreadCounts[g.id] ?? 0
                            )
                        }
                        .contextMenu {
                            Button("Copy Group ID") { UIPasteboard.general.string = g.id }
                            Button("Delete Group", role: .destructive) { store.deleteGroup(g.id) }
                        }
                    }
                }
            }
            .navigationTitle("Groups")
            .toolbar {
                Button { showCreateSheet = true } label: { Image(systemName: "plus") }
            }
            .sheet(isPresented: $showCreateSheet) {
                NavigationStack {
                    Form {
                        Section("Group Details") {
                            TextField("Group Name", text: $groupName)
                            SecureField("Shared Passphrase", text: $groupPass)
                            TextField("Existing 32-hex Group ID (optional)", text: $joinGroupId)
                                .textInputAutocapitalization(.never)
                        }
                    }
                    .navigationTitle("Create / Join Group")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Cancel") { showCreateSheet = false }
                        }
                        ToolbarItem(placement: .confirmationAction) {
                            Button("Save") {
                                store.createOrJoinGroup(
                                    groupIdHex: joinGroupId.isEmpty ? nil : joinGroupId,
                                    name: groupName,
                                    passphrase: groupPass
                                )
                                groupName = ""
                                groupPass = ""
                                joinGroupId = ""
                                showCreateSheet = false
                            }
                            .disabled(groupName.isEmpty || groupPass.isEmpty)
                        }
                    }
                }
            }
        }
    }
}

struct ContactsListView: View {
    @ObservedObject var store: MeshChatStore
    @State private var searchText = ""

    private var filteredPeers: [PeerInfoFfi] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return store.peers }
        return store.peers.filter { $0.displayName.lowercased().contains(q) }
    }

    var body: some View {
        NavigationStack {
            List {
                Section("Bluetooth Mesh") {
                    Text(store.bleStatusText)
                    Text("Direct BLE links: \(store.connectedNeighborCount)")
                    Text("Packets relayed for mesh: \(store.relayedCount)")
                }
                Section("Discovered Peers (\(filteredPeers.count))") {
                    ForEach(filteredPeers, id: \.deviceIdHex) { peer in
                        HStack {
                            ContactAvatar(name: peer.displayName, size: 40)
                            VStack(alignment: .leading) {
                                Text(peer.displayName).font(.headline)
                                Text(peer.hopCount == 0 ? "Direct BLE" : "\(peer.hopCount) hops • \(peer.deviceIdHex.prefix(8))…")
                                    .font(.caption)
                                    .foregroundColor(.secondary)
                            }
                            Spacer()
                            Button {
                                store.toggleSavedContact(peer.deviceIdHex)
                            } label: {
                                Image(systemName: store.savedContactIds.contains(peer.deviceIdHex) ? "star.fill" : "star")
                                    .foregroundColor(MeshTheme.primaryAccent)
                            }
                            .buttonStyle(.borderless)
                        }
                    }
                }
            }
            .searchable(text: $searchText, prompt: "Search nearby devices")
            .navigationTitle("Contacts")
            .toolbar {
                Button("Scan") { store.broadcastAnnounce() }
            }
        }
    }
}

struct CallsNoticeView: View {
    var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                Image(systemName: "phone.down.circle").font(.system(size: 52)).foregroundColor(.gray)
                Text("Voice & Video Calls Unavailable").font(.headline)
                Text("MeshChat operates strictly over offline BLE GATT multi-hop mesh without Wi-Fi or Internet. Use encrypted Chats instead.")
                    .font(.subheadline)
                    .foregroundColor(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal)
            }
            .navigationTitle("Calls")
        }
    }
}

struct SettingsView: View {
    @ObservedObject var store: MeshChatStore
    @Binding var bio: String
    @Binding var darkMode: Bool
    @Binding var biometricLock: Bool

    var body: some View {
        NavigationStack {
            Form {
                Section("Profile") {
                    HStack(spacing: 14) {
                        ContactAvatar(name: store.displayName, size: 54)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(store.displayName).font(.headline)
                            Text("ID: \(store.deviceIdHex.prefix(16))…")
                                .font(.caption2)
                                .foregroundColor(.secondary)
                            TextField("Bio / About", text: $bio).font(.caption)
                        }
                    }
                    Button("Copy Device ID") {
                        UIPasteboard.general.string = store.deviceIdHex
                    }
                }
                Section("Security & Appearance") {
                    Toggle("Face ID / Touch ID Lock", isOn: $biometricLock)
                    Toggle("Dark Mode", isOn: $darkMode)
                }
                Section("Bluetooth & Privacy") {
                    SettingsTile(icon: "antenna.radiowaves.left.and.right", title: "CoreBluetooth GATT Mesh", subtitle: store.bleStatusText)
                    SettingsTile(icon: "lock.shield", title: "Encryption", subtitle: "ChaCha20-Poly1305 • X25519 • Ed25519 (7 Hops)")
                    SettingsTile(icon: "hand.raised", title: "Privacy Policy", subtitle: "Zero servers, zero internet, local Keychain storage")
                }
                Section("Storage & Identity") {
                    Button("Clear All Messages", role: .destructive) {
                        store.clearAllMessages()
                    }
                    Button("Clear Identity & Reset", role: .destructive) {
                        store.clearIdentity()
                    }
                }
            }
            .navigationTitle("Settings")
        }
    }
}
