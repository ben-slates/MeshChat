import SwiftUI

@main
struct MeshChatApp: App {
    @StateObject private var bleEngine = CoreBluetoothMeshEngine()
    @AppStorage("meshchat_dark_mode") private var darkMode: Bool = true
    @AppStorage("meshchat_display_name") private var displayName: String = "iOS User"
    @AppStorage("meshchat_bio") private var bio: String = "Hey there! I am using MeshChat."
    @AppStorage("meshchat_biometric_lock") private var biometricLock: Bool = false
    @State private var isUnlocked: Bool = true

    var body: some Scene {
        WindowGroup {
            Group {
                if biometricLock && !isUnlocked {
                    VStack(spacing: 18) {
                        Image(systemName: "faceid").font(.system(size: 52)).foregroundColor(MeshTheme.primaryAccent)
                        Text("MeshChat Locked").font(.title2.bold())
                        Button("Unlock") {
                            KeychainIdentityStore.authenticateBiometric { ok in isUnlocked = ok }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(MeshTheme.primaryAccent)
                    }
                } else {
                    TabView {
                        ChatsListView(ble: bleEngine)
                            .tabItem { Label("Chats", systemImage: "message.fill") }
                        GroupsListView()
                            .tabItem { Label("Groups", systemImage: "person.3.fill") }
                        ContactsListView(ble: bleEngine)
                            .tabItem { Label("Contacts", systemImage: "person.2.fill") }
                        CallsNoticeView()
                            .tabItem { Label("Calls", systemImage: "phone.fill") }
                        SettingsView(
                            displayName: $displayName,
                            bio: $bio,
                            darkMode: $darkMode,
                            biometricLock: $biometricLock,
                            ble: bleEngine
                        )
                            .tabItem { Label("Settings", systemImage: "gearshape.fill") }
                    }
                    .tint(MeshTheme.primaryAccent)
                }
            }
            .preferredColorScheme(darkMode ? .dark : .light)
            .onAppear {
                if biometricLock {
                    isUnlocked = false
                    KeychainIdentityStore.authenticateBiometric { ok in isUnlocked = ok }
                }
            }
        }
    }
}

struct ChatsListView: View {
    @ObservedObject var ble: CoreBluetoothMeshEngine
    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                Text(ble.statusText).font(.caption).foregroundColor(MeshTheme.primaryAccent)
                Spacer()
                Text("Nearby & multi-hop BLE conversations appear here automatically.")
                    .font(.subheadline).foregroundColor(MeshTheme.secondaryText).multilineTextAlignment(.center).padding()
                Spacer()
            }
            .navigationTitle("MeshChat")
        }
    }
}

struct GroupsListView: View {
    var body: some View {
        NavigationStack {
            Text("Create or join encrypted Bluetooth mesh groups.")
                .foregroundColor(MeshTheme.secondaryText).padding()
                .navigationTitle("Groups")
        }
    }
}

struct ContactsListView: View {
    @ObservedObject var ble: CoreBluetoothMeshEngine
    var body: some View {
        NavigationStack {
            List {
                Section("Bluetooth Mesh Status") {
                    Text(ble.statusText)
                    Text("Direct BLE links: \(ble.connectedNeighborCount)")
                }
            }
            .navigationTitle("Contacts")
        }
    }
}

struct CallsNoticeView: View {
    var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                Image(systemName: "phone.down.circle").font(.system(size: 52)).foregroundColor(.gray)
                Text("Voice & Video Calls Unavailable").font(.headline)
                Text("MeshChat operates strictly over offline BLE GATT multi-hop mesh without Wi-Fi or Internet. Use encrypted Voice Notes inside Chats instead.")
                    .font(.subheadline).foregroundColor(.secondary).multilineTextAlignment(.center).padding(.horizontal)
            }
            .navigationTitle("Calls")
        }
    }
}

struct SettingsView: View {
    @Binding var displayName: String
    @Binding var bio: String
    @Binding var darkMode: Bool
    @Binding var biometricLock: Bool
    @ObservedObject var ble: CoreBluetoothMeshEngine

    var body: some View {
        NavigationStack {
            Form {
                Section("Profile") {
                    HStack(spacing: 14) {
                        ContactAvatar(name: displayName, size: 54)
                        VStack(alignment: .leading) {
                            TextField("Display Name", text: $displayName).font(.headline)
                            TextField("Bio / About", text: $bio).font(.caption).foregroundColor(.secondary)
                        }
                    }
                }
                Section("Security & Appearance") {
                    Toggle("Face ID / Touch ID Lock", isOn: $biometricLock)
                    Toggle("Dark Mode", isOn: $darkMode)
                }
                Section("Bluetooth & Privacy") {
                    SettingsTile(icon: "antenna.radiowaves.left.and.right", title: "CoreBluetooth GATT Mesh", subtitle: ble.statusText)
                    SettingsTile(icon: "lock.shield", title: "Encryption", subtitle: "ChaCha20-Poly1305 • Up to 7 Bluetooth Hops")
                    SettingsTile(icon: "hand.raised", title: "Privacy Policy", subtitle: "Zero servers, zero internet, local Keychain storage")
                }
            }
            .navigationTitle("Settings")
        }
    }
}
