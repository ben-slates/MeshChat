# MeshChat

Offline, end-to-end encrypted Bluetooth Low Energy (BLE) multi-hop messaging for **Android** and **iOS**, powered by a shared Rust networking and cryptography core. Communicate via text, photos, files, and voice notes across nearby and multi-hop relay phones with zero Wi-Fi, cellular data, internet, or central servers.

---

## Downloads

Prebuilt binaries are available on [GitHub Releases](https://github.com/ben-slates/MeshChat/releases/tag/v1.0.0):

| Platform | Asset | Notes |
|---|---|---|
| **Android** (API 26+) | `MeshChat.apk` | Signed Release APK (`arm64-v8a` + `x86_64`, minified & resource-shrunk) |
| **iOS** (iOS 16+) | `MeshChat.ipa` | Release `arm64` IPA (sideload via AltStore, SideStore, Sideloadly, or TrollStore) |

---

## Key Features

- **Zero-Internet Bluetooth Mesh (Android + iOS Interoperable):** Neither platform requires Wi-Fi or Internet (`AndroidManifest.xml` requests no `INTERNET` permission). Both Android (`BluetoothMeshEngine.kt`) and iOS (`CoreBluetoothMeshEngine.swift`) run dual-role BLE GATT (Central + Peripheral) using identical Service/RX/TX UUIDs and chunk framing.
- **Multi-Hop Relaying (`TTL = 7`):** Intermediate MeshChat phones verify `Ed25519` packet signatures, decrement `TTL`, drop duplicates via a bounded LRU `DedupCache`, and relay opaque ciphertext to neighboring devices.
- **End-to-End Encrypted Direct & Group Messaging:** Send UTF-8 text, compressed JPEG photos, AAC/M4A voice notes, and files (up to `512 KiB` per `MeshPacket v2`) encrypted with `ChaCha20-Poly1305` using directional `X25519` + `HKDF-SHA256` keys and `Ed25519` signatures. Relay devices cannot decrypt direct chats.
- **On-Device Security:** Private keys are zeroized on drop in Rust (`zeroize`) and stored at rest in hardware-backed **Android Keystore** (`AES-256-GCM`) or **iOS Keychain**. Includes optional **Fingerprint / Face ID / Touch ID App Lock**.
- **Modern Messaging UI (Jetpack Compose & SwiftUI):**
  - 5-tab navigation: **Chats**, **Groups**, **Contacts**, **Calls** (honest notice that BLE GATT does not support live voice/video streaming), and **Settings**.
  - Dark & Light theme support (Dark default), unread badges, chat & contact search, delivery/ACK indicators, **Reply / Forward / Copy / Delete** actions, encrypted group creation & member management, Profile Photo / Bio / QR sharing, storage management, and in-app Privacy Policy.

---

## Prerequisites

### Android & Shared Rust Core
- **Rust** stable toolchain (`rustup`) with Android targets:
  ```bash
  rustup target add aarch64-linux-android x86_64-linux-android
  ```
- **JDK 17+** (tested with JDK 21) and **Gradle 8.11+**
- **Android SDK** (`compileSdk = 35`, `minSdk = 26`) and **Android NDK** (tested with NDK `27.2.12479018`)

### iOS (macOS or GitHub Actions `macos-15`)
- **macOS** with **Xcode 16+**, **XcodeGen** (`brew install xcodegen`), and Rust iOS target:
  ```bash
  rustup target add aarch64-apple-ios
  ```

---

## Configuration & Environment Variables

| Variable / File | Required For | Purpose |
|---|---|---|
| `ANDROID_HOME` | Android Gradle & NDK builds | Path to your Android SDK directory |
| `JAVA_HOME` | Gradle | Path to JDK 17 or JDK 21 installation |
| `android/local.properties` | Gradle builds | Sets `sdk.dir=/path/to/android/sdk` (gitignored) |
| `android/keystore.properties` | Signed Android Release APK | Sets `storeFile`, `storePassword`, `keyAlias`, `keyPassword` (gitignored) |
| `MESHCHAT_KEYSTORE_PATH` / `MESHCHAT_KEYSTORE_PASSWORD` / `MESHCHAT_KEY_ALIAS` / `MESHCHAT_KEY_PASSWORD` | CI Release Signing | Optional env-var alternative to `keystore.properties` |
| `CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER` | Cross-compiling `arm64-v8a` | Points Cargo to NDK `aarch64-linux-android26-clang` |
| `CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER` | Cross-compiling `x86_64` | Points Cargo to NDK `x86_64-linux-android26-clang` |

---

## Quick Start

### 1. Clone and Run the Rust Test Suite

```bash
git clone git@github.com:ben-slates/MeshChat.git
cd MeshChat
cargo test --workspace
```

### 2. Cross-Compile Native Android Libraries (`arm64-v8a` & `x86_64`)

Prebuilt stripped libraries are included in `android/app/src/main/jniLibs/`. To rebuild them from Rust source:

```bash
NDK_BIN="$ANDROID_HOME/ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK_BIN/aarch64-linux-android26-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$NDK_BIN/x86_64-linux-android26-clang"

cargo build --release -p meshchat-ffi --lib --target aarch64-linux-android
cargo build --release -p meshchat-ffi --lib --target x86_64-linux-android

mkdir -p android/app/src/main/jniLibs/arm64-v8a android/app/src/main/jniLibs/x86_64
cp target/aarch64-linux-android/release/libmeshchat_ffi.so android/app/src/main/jniLibs/arm64-v8a/
cp target/x86_64-linux-android/release/libmeshchat_ffi.so android/app/src/main/jniLibs/x86_64/
"$NDK_BIN/llvm-strip" android/app/src/main/jniLibs/*/libmeshchat_ffi.so
```

### 3. Build and Install the Android APK

Create `android/local.properties`:

```bash
echo "sdk.dir=$ANDROID_HOME" > android/local.properties
```

Build debug or signed release APK:

```bash
cd android
# Debug build
gradle :app:assembleDebug --no-daemon

# Signed, minified Release build (requires android/keystore.properties or MESHCHAT_KEYSTORE_* env vars)
gradle :app:assembleRelease --no-daemon

adb install -r app/build/outputs/apk/release/app-release.apk
```

### 4. Build the iOS IPA

iOS builds run automatically on **GitHub Actions** (`macos-15`) via [.github/workflows/ios-release.yml](.github/workflows/ios-release.yml) whenever a `v*` tag is pushed (or manually via `workflow_dispatch`).

To build locally on macOS, see [ios/README.md](ios/README.md).

---

## Project Structure

```text
MeshChat/
├── Cargo.toml                                 # Rust workspace (core + ffi)
├── .github/workflows/ios-release.yml          # GitHub Actions macOS iOS IPA build & release upload
├── core/                                      # Shared Rust mesh networking & crypto engine (meshchat-core)
│   ├── src/
│   │   ├── identity/mod.rs                    # Ed25519 + X25519 DeviceIdentity & self-certifying DeviceId
│   │   ├── crypto/mod.rs                      # ChaCha20-Poly1305, X25519, HKDF-SHA256, Ed25519, ReplayWindow
│   │   ├── packet/mod.rs                      # MeshPacket v2 binary codec (up to 512 KiB, TTL excluded from AAD/sig)
│   │   ├── dedup/mod.rs                       # Bounded LRU DedupCache keyed by (DeviceId, MessageId)
│   │   ├── peer/mod.rs                        # Discovered PeerTable with inactivity expiration
│   │   ├── scheduler/mod.rs                   # Priority TxScheduler with randomized backoff
│   │   ├── storage/mod.rs                     # StorageBackend trait, InMemoryStorage, atomic FileStorage
│   │   └── routing/mod.rs                     # MeshNode multi-hop routing, ACKs, store-and-forward
│   └── tests/
│       ├── mesh_integration.rs                # Multi-hop, loop prevention, replay, store-and-forward tests
│       └── security_and_perf.rs               # 250+ packet fuzz tests, 5-node ring test, 200 KB media benchmark
├── ffi/                                       # UniFFI 0.28 Kotlin + Swift bindings (meshchat-ffi)
│   ├── src/lib.rs                             # Thread-safe MeshEngine & MediaKindFfi (Text/Image/VoiceNote/File)
│   ├── src/bin/uniffi-bindgen.rs              # Kotlin & Swift bindings generator CLI
│   └── tests/ffi_interop.rs                   # 3-phone multi-hop encrypted Text + Image + VoiceNote test
├── android/                                   # Native Android Kotlin + Jetpack Compose app
│   └── app/src/main/
│       ├── AndroidManifest.xml                # Bluetooth-only permissions, adjustResize, Foreground Service
│       ├── java/com/meshchat/
│       │   ├── MainActivity.kt                # FragmentActivity, BT auto-prompt, BiometricPrompt, file/photo pickers
│       │   ├── bluetooth/BluetoothMeshEngine.kt
│       │   ├── media/{MediaHelpers.kt, ProfileQrAndNotifier.kt}
│       │   ├── security/{KeystoreIdentityStore.kt, BiometricLockHelper.kt}
│       │   ├── service/MeshForegroundService.kt
│       │   └── ui/{components/MeshComponents.kt, state/MeshViewModel.kt, screens/, theme/Theme.kt}
│       └── java/uniffi/meshchat_ffi/meshchat_ffi.kt
├── ios/                                       # Native iOS SwiftUI + CoreBluetooth app
│   ├── project.yml                            # XcodeGen project specification
│   ├── README.md                              # macOS / Xcode build instructions
│   └── MeshChat/
│       ├── Info.plist                         # BLE background modes & privacy usage strings
│       ├── Bluetooth/CoreBluetoothMeshEngine.swift
│       ├── Security/KeychainIdentityStore.swift
│       ├── State/MeshChatStore.swift          # Rust MeshEngine bridge, BLE relay loop, chat/group state
│       ├── Theme/MeshTheme.swift
│       ├── Views/MeshChatApp.swift
│       └── Generated/{meshchat_ffi.swift, meshchat_ffiFFI.h, meshchat_ffiFFI.modulemap}
├── DOCUMENTATION.md                           # Complete A-to-Z technical reference with Mermaid diagrams
├── protocol/packet-format.md                  # Mesh packet wire specification
└── docs/                                      # Architecture, security, protocol, and development notes
```

---

## Development & Testing

### Running Rust Tests

```bash
# Run all 19 unit, integration, fuzz, and 3-phone FFI interop tests
cargo test --workspace
```

### Regenerating UniFFI Kotlin & Swift Bindings

Whenever you change `ffi/src/lib.rs`, regenerate both Kotlin and Swift bindings:

```bash
cargo build -p meshchat-ffi

cargo run -p meshchat-ffi --bin uniffi-bindgen -- generate \
  --library target/debug/libmeshchat_ffi.so \
  --language kotlin \
  --out-dir android/app/src/main/java

cargo run -p meshchat-ffi --bin uniffi-bindgen -- generate \
  --library target/debug/libmeshchat_ffi.so \
  --language swift \
  --out-dir ios/MeshChat/Generated
```

### Deep Technical Reference

See [DOCUMENTATION.md](DOCUMENTATION.md) for byte-level wire diagrams, cryptographic key-derivation graphs, BLE GATT connection sequences, `PacketAssembler` state machines, and threat-model mitigations.

---

## Contributing

1. Fork the repository and create a feature branch from `main`.
2. Ensure `cargo test --workspace` passes with zero warnings.
3. If modifying `ffi/src/lib.rs`, regenerate Kotlin and Swift bindings with `uniffi-bindgen` and verify both Android (`gradle :app:assembleRelease`) and iOS (`ios-release.yml`) builds.
4. Open a pull request describing your changes.

## License

Dual-licensed under **MIT** or **Apache-2.0** (as declared in `Cargo.toml`).
