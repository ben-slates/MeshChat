# MeshChat

**Offline Bluetooth Multi-Hop End-to-End Encrypted Messaging for Android**

MeshChat is a decentralized peer-to-peer messaging application that lets Android phones exchange **encrypted text messages, photos, and voice notes** purely over **Bluetooth Low Energy (BLE) Mesh** — with **zero Wi-Fi, zero mobile data, zero internet, and zero pairing popups**.

Messages automatically hop across up to **7 intermediate relay phones** (`Alice → Bob → Charlie`). Intermediate relay nodes verify packet signatures and forward raw ciphertext bytes, while **end-to-end ChaCha20-Poly1305 encryption** ensures relay phones cannot view, decrypt, or tamper with messages, photos, or voice notes.

---

## Key Features

- **100% Offline Bluetooth-Only Mesh:** No `INTERNET` or Wi-Fi permissions in `AndroidManifest.xml`.
- **Dual-Role BLE GATT Mesh (Zero Pairing):** Every phone simultaneously runs a BLE Advertiser + GATT Server (Peripheral) and a BLE Scanner + GATT Client (Central) with 517-byte MTU negotiation and automatic packet fragmentation/reassembly.
- **Multi-Hop Relaying (`TTL = 7`):** Reach people beyond direct Bluetooth range through intermediate MeshChat phones with LRU loop prevention (`DedupCache`) and randomized relay backoff.
- **End-to-End Encrypted Media:** Send **Text**, **compressed Photos (JPEG ≤ 80 KB)**, and **Voice Notes (AAC/M4A)** up to 512 KB per packet — all encrypted inside the ChaCha20-Poly1305 ciphertext.
- **Modern Cryptography (Shared Rust Core):**
  - **ChaCha20-Poly1305** AEAD with header AAD binding (immutable fields authenticated; mutable `ttl` excluded so multi-hop decrements preserve authenticity).
  - **X25519** Diffie-Hellman + **HKDF-SHA256** directional session keys (`tx_key ≠ rx_key` to defeat reflection attacks).
  - **Ed25519** digital signatures verified before processing or forwarding.
  - **64-slot sliding `ReplayWindow`** + strictly monotonic non-repeating 96-bit AEAD nonces.
  - **Android Keystore AES-256-GCM** protection for private identity keys at rest.
- **WhatsApp-Style Dark UI (Jetpack Compose):**
  - Edge-to-edge dark theme (`#0B141A`, `#1F2C34`, `#005C4B`, `#00A884`), chat search bar, colored/photo avatars, inline image & playable voice-note bubbles, blue delivery double-ticks (`✓✓`), and subtle dot-grid chat wallpaper.
  - **Profile Settings & QR Code Sharing:** Edit Display Name, Bio/About, and Profile Picture, and share your cryptographic profile via scannable QR code.
  - **Persistent Foreground Service & Notifications:** Keeps the Bluetooth mesh relay alive in the background and delivers high-priority Android notifications for incoming messages.
  - **Auto-Prompt Permissions & Bluetooth:** Automatically prompts for Bluetooth permissions and "Turn on Bluetooth" whenever the app opens or resumes.

---

## Architecture Overview

```
┌───────────────────────────────────────────────────────────────────┐
│                Android UI (Kotlin + Jetpack Compose)              │
│   MainActivity • SimpleMeshScreens • MeshViewModel • Theme        │
├───────────────────────────────────────────────────────────────────┤
│            Platform Services & Media (Android Kotlin)             │
│  BluetoothMeshEngine (BLE GATT Central+Peripheral, 517B MTU)      │
│  MeshForegroundService • KeystoreIdentityStore                    │
│  ImageCompressor • VoiceNoteManager • QrCodeGenerator • Notifier  │
├───────────────────────────────────────────────────────────────────┤
│                  UniFFI Bridge (ffi/ — meshchat-ffi)              │
│   Thread-safe MeshEngine • MediaKindFfi • uniffi-bindgen Kotlin   │
├───────────────────────────────────────────────────────────────────┤
│              Shared Rust Mesh Core (core/ — meshchat-core)        │
│   identity • crypto • packet • dedup • peer • scheduler           │
│   storage • routing (Multi-hop TTL=7 + Store-and-Forward)         │
└───────────────────────────────────────────────────────────────────┘
```

For an A-to-Z file-by-file, function-by-function technical breakdown of the entire codebase, see **[DOCUMENTATION.md](DOCUMENTATION.md)**.

---

## Repository Layout

```
MeshChat/
├── Cargo.toml                 # Rust workspace (core + ffi)
├── core/                      # Shared Rust mesh & cryptography engine
│   ├── src/
│   │   ├── identity/mod.rs    # Ed25519 + X25519 DeviceIdentity & DeviceId
│   │   ├── crypto/mod.rs      # ChaCha20-Poly1305, X25519, HKDF, Ed25519, ReplayWindow
│   │   ├── packet/mod.rs      # Versioned v2 binary packet codec (up to 512 KB)
│   │   ├── dedup/mod.rs       # Bounded LRU deduplication cache
│   │   ├── peer/mod.rs        # Discovered peer table with inactivity expiration
│   │   ├── scheduler/mod.rs   # Priority TX queue with randomized backoff
│   │   ├── storage/mod.rs     # StorageBackend trait, InMemoryStorage, FileStorage
│   │   └── routing/mod.rs     # MeshNode multi-hop routing & store-and-forward
│   └── tests/
│       ├── mesh_integration.rs
│       └── security_and_perf.rs
├── ffi/                       # UniFFI 0.28 Kotlin bridge & bindgen CLI
│   ├── src/lib.rs
│   ├── src/bin/uniffi-bindgen.rs
│   └── tests/ffi_interop.rs
├── android/                   # Native Android Jetpack Compose app
│   └── app/src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/meshchat/
│       │   ├── MainActivity.kt
│       │   ├── bluetooth/BluetoothMeshEngine.kt
│       │   ├── media/{MediaHelpers.kt, ProfileQrAndNotifier.kt}
│       │   ├── security/KeystoreIdentityStore.kt
│       │   ├── service/MeshForegroundService.kt
│       │   └── ui/{state/MeshViewModel.kt, screens/SimpleMeshScreens.kt, theme/Theme.kt}
│       ├── java/uniffi/meshchat_ffi/meshchat_ffi.kt
│       ├── jniLibs/{arm64-v8a,x86_64}/libmeshchat_ffi.so
│       └── res/               # Adaptive vector/SVG app icon
├── protocol/packet-format.md  # Binary wire protocol specification
├── docs/                      # Architecture, security, protocol, and dev guides
├── DOCUMENTATION.md           # Complete A-to-Z codebase reference
└── DEVELOPMENT_STATUS.md      # Build & test status log
```

---

## Building from Source

### Prerequisites
- **Rust** stable toolchain (`rustup`) with Android targets:
  ```bash
  rustup target add aarch64-linux-android x86_64-linux-android
  ```
- **JDK 21**, **Gradle 8.11+**, **Android SDK (API 35)**, and **Android NDK 27.2**

### 1. Run Rust Core & Multi-Hop Tests
```bash
cargo test --workspace
```

### 2. Cross-Compile Native Android Libraries (`arm64-v8a` & `x86_64`)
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

### 3. Build & Install the Android APK
```bash
cd android
gradle :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Security Summary

- **No Custom Crypto:** Uses audited Rust crates (`chacha20poly1305`, `ed25519-dalek`, `x25519-dalek`, `hkdf`, `sha2`, `zeroize`).
- **Relay Confidentiality:** Intermediate relay phones only see packet routing headers (`sender_id`, `dest_id`, `ttl`, `message_id`) and opaque encrypted ciphertext. Even if a relay phone is compromised or its Bluetooth traffic is sniffed, direct chats cannot be decrypted.
- **Anti-Replay & Anti-Loop:** Every peer pair tracks a 64-slot sliding sequence-number window (`ReplayWindow`) and a bounded LRU `(sender_id, message_id)` deduplication cache (`DedupCache`).

---

## License

Dual-licensed under **MIT** or **Apache-2.0**.
