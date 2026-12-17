# MeshChat

Offline, end-to-end encrypted Bluetooth Low Energy (BLE) multi-hop **text messaging** for **Android**, powered by a shared Rust networking and cryptography core. Communicate across nearby and multi-hop relay phones with zero Wi-Fi, cellular data, internet, or central servers.

> **Platform Support:** Android only (API 26+ / Android 8.0+).

> **Current release:** 1.0.0 (version code 14). This is the Bluetooth-only build with no online accounts or Firebase integration. Cryptographic identity keys and the verified device name are fixed at setup; there is no in-app identity reset. Back up your device securely before reinstalling because identity export/restore is not currently supported.

---

## Download

Download the signed Android APK (`meshchat.apk`) from the [latest GitHub Release](https://github.com/ben-slates/MeshChat/releases/latest/download/meshchat.apk), or visit the [MeshChat landing page](https://ben-slates.github.io/MeshChat/) for features and QR download.

For vulnerability reporting and the app's security limitations, see [SECURITY.md](SECURITY.md).

---

## Key Features

- **Zero-Internet Bluetooth Mesh:** `AndroidManifest.xml` requests no `INTERNET` or Wi-Fi permissions. Discovery and packet delivery run purely over dual-role BLE GATT (Central + Peripheral) with 517-byte MTU negotiation and framed chunking.
- **Multi-Hop Relaying (`TTL = 7`):** Intermediate MeshChat phones automatically verify packet signatures, decrement `TTL`, drop duplicates via a bounded LRU `DedupCache`, and relay opaque ciphertext to neighboring phones.
- **End-to-End Encrypted Text:** Send UTF-8 messages, replies, reactions, edits, and deletes encrypted with `ChaCha20-Poly1305` using directional `X25519` + `HKDF-SHA256` keys and `Ed25519` signatures. Relay phones cannot decrypt direct chats. The Android client intentionally has no photo, profile-image, or voice-note features and requests no microphone permission.
- **Private Groups & Nearby Public Room:** Create named rooms and select discovered members; the random group key is delivered to invitees inside E2E-encrypted direct messages. Every client also joins a public mesh room that anyone can read. Shared group keys can be re-shared and are not individually revocable.
- **Stable Identity & Local Contact Names:** Assign a private nickname to any contact without changing their verified name or cryptographic ID. Direct BLE neighbors receive TTL-1 packets that are not relayed; multi-hop delivery remains available for farther peers.
- **On-Device Security:** Private keys are zeroized on drop in Rust (`zeroize`) and encrypted at rest using hardware-backed Android Keystore (`AES-256-GCM`). Includes optional **Fingerprint / Biometric App Lock** (`androidx.biometric`).
- **Black ASCII-Inspired UI (Jetpack Compose):** True-black surfaces, monospaced type, phosphor-green accents, chat search, multi-select, swipe-right replies, message reactions, local contact nicknames, editable bio, scannable Profile QR code (`com.google.zxing:core`), high-priority message notifications, in-app Privacy Policy viewer, and an auto-starting persistent Foreground Service (`connectedDevice`).

---

## Prerequisites

- **Rust** stable toolchain (`rustup`) with Android targets:
  ```bash
  rustup target add aarch64-linux-android x86_64-linux-android
  ```
- **JDK 17+** (tested with JDK 21) and **Gradle 8.11+**
- **Android SDK** (`compileSdk = 35`, `minSdk = 26`) and **Android NDK** (tested with NDK `27.2.12479018`)

---

## Configuration & Environment Variables

| Variable / File | Required For | Purpose |
|---|---|---|
| `ANDROID_HOME` | Android Gradle & NDK builds | Path to your Android SDK directory |
| `JAVA_HOME` | Gradle | Path to JDK 17 or JDK 21 installation |
| `android/local.properties` | Gradle (`:app:assembleDebug`) | Sets `sdk.dir=/path/to/android/sdk` (gitignored) |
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

Create `android/local.properties` pointing to your Android SDK:

```bash
echo "sdk.dir=$ANDROID_HOME" > android/local.properties
```

Build and install the debug APK:

```bash
cd android
gradle :app:assembleDebug --no-daemon
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Project Structure

```text
MeshChat/
├── Cargo.toml                         # Rust workspace (core + ffi)
├── core/                              # Shared Rust mesh networking & crypto engine (meshchat-core)
│   ├── src/
│   │   ├── identity/mod.rs            # Ed25519 + X25519 DeviceIdentity & self-certifying DeviceId
│   │   ├── crypto/mod.rs              # ChaCha20-Poly1305, X25519, HKDF-SHA256, Ed25519, ReplayWindow
│   │   ├── packet/mod.rs              # MeshPacket v2 binary codec (up to 512 KiB, TTL excluded from AAD/sig)
│   │   ├── dedup/mod.rs               # Bounded LRU DedupCache keyed by (DeviceId, MessageId)
│   │   ├── peer/mod.rs                # Discovered PeerTable with inactivity expiration
│   │   ├── scheduler/mod.rs           # Priority TxScheduler with randomized backoff
│   │   ├── storage/mod.rs             # StorageBackend trait, InMemoryStorage, atomic FileStorage
│   │   └── routing/mod.rs             # MeshNode multi-hop routing, ACKs, store-and-forward
│   └── tests/
│       ├── mesh_integration.rs        # Multi-hop, loop prevention, replay, store-and-forward tests
│       └── security_and_perf.rs       # 250+ packet fuzz tests, 5-node ring test, 200 KB media benchmark
├── ffi/                               # UniFFI 0.28 Kotlin bindings (meshchat-ffi)
│   ├── src/lib.rs                     # Thread-safe MeshEngine & MediaKindFfi envelope
│   ├── src/bin/uniffi-bindgen.rs      # Kotlin bindings generator CLI
│   └── tests/ffi_interop.rs           # 3-phone multi-hop encrypted Text + Image + VoiceNote test
├── android/                           # Native Android Kotlin + Jetpack Compose app
│   └── app/src/main/
│       ├── AndroidManifest.xml        # Bluetooth-only permissions, adjustResize, Foreground Service
│       ├── java/com/meshchat/
│       │   ├── MainActivity.kt        # Edge-to-edge Activity, BT auto-prompt, Biometric lock, BackHandler
│       │   ├── bluetooth/BluetoothMeshEngine.kt
│       │   ├── media/ProfileQrAndNotifier.kt
│       │   ├── security/{KeystoreIdentityStore.kt, BiometricLockHelper.kt}
│       │   ├── service/MeshForegroundService.kt
│       │   └── ui/{state/MeshViewModel.kt, screens/, theme/Theme.kt}
│       └── java/uniffi/meshchat_ffi/meshchat_ffi.kt
├── DOCUMENTATION.md                   # Complete A-to-Z technical reference with Mermaid diagrams
├── protocol/packet-format.md          # Mesh packet wire specification
└── docs/                              # Architecture, security, protocol, and development notes
```

---

## Development & Testing

### Running Rust Tests

```bash
# Run all 19 unit, integration, fuzz, and 3-phone FFI interop tests
cargo test --workspace
```

### Regenerating UniFFI Kotlin Bindings

Whenever you change `ffi/src/lib.rs`, regenerate `meshchat_ffi.kt`:

```bash
cargo build -p meshchat-ffi
cargo run -p meshchat-ffi --bin uniffi-bindgen -- generate \
  --library target/debug/libmeshchat_ffi.so \
  --language kotlin \
  --out-dir android/app/src/main/java
```

### Deep Technical Reference

See [DOCUMENTATION.md](DOCUMENTATION.md) for byte-level wire diagrams, cryptographic key-derivation graphs, BLE GATT connection sequences, `PacketAssembler` state machines, and threat-model mitigations.

---

## Contributing

1. Fork the repository and create a feature branch from `main`.
2. Ensure `cargo test --workspace` passes with zero warnings.
3. If modifying `ffi/src/lib.rs`, regenerate Kotlin bindings with `uniffi-bindgen` and verify `gradle :app:assembleDebug`.
4. Open a pull request describing your changes.

## License

Dual-licensed under **MIT** or **Apache-2.0** (as declared in `Cargo.toml`).
