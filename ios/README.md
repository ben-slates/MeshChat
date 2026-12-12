# MeshChat iOS (SwiftUI + CoreBluetooth + UniFFI)

Native iOS SwiftUI client sharing the exact same Rust core (`core/` + `ffi/`) and BLE GATT UUIDs/framing as Android for full **Android ↔ iOS offline Bluetooth multi-hop interoperability**.

## Included Modules
- `Generated/meshchat_ffi.swift` & `meshchat_ffiFFI.h`: Auto-generated UniFFI 0.28 Swift bindings
- `Bluetooth/CoreBluetoothMeshEngine.swift`: Dual-role `CBCentralManager` + `CBPeripheralManager` with state restoration (`UIBackgroundModes`)
- `Security/KeychainIdentityStore.swift`: iOS Keychain key storage + `LAContext` Face ID / Touch ID lock
- `Theme/MeshTheme.swift` & `Views/MeshChatApp.swift`: Matching Dark/Light SwiftUI 5-tab interface (Chats, Groups, Contacts, Calls, Settings)

## Building on macOS with Xcode
1. Install iOS Rust targets:
   ```bash
   rustup target add aarch64-apple-ios aarch64-apple-ios-sim
   ```
2. Build `libmeshchat_ffi.a` for iOS:
   ```bash
   cargo build --release -p meshchat-ffi --lib --target aarch64-apple-ios
   ```
3. Create an Xcode iOS App target pointing to `ios/MeshChat/`, link `target/aarch64-apple-ios/release/libmeshchat_ffi.a`, add `ios/MeshChat/Generated/meshchat_ffiFFI.h` as the bridging header, and build on a physical iPhone (iOS Simulator does not support CoreBluetooth hardware).
