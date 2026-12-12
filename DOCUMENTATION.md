# MeshChat — Complete A-to-Z Codebase Documentation

This document provides a complete, file-by-file and symbol-by-symbol technical reference for the entire **MeshChat** repository — covering the Rust core mesh engine, cryptography, binary packet format, UniFFI Kotlin bindings, Android BLE GATT mesh transport, media pipelines, Android Keystore security, Foreground Service, and Jetpack Compose UI.

---

## Table of Contents

1. [Workspace & Build Configuration](#1-workspace--build-configuration)
2. [Rust Core (`core/` — `meshchat-core`)](#2-rust-core-core--meshchat-core)
   - [2.1 `core/src/lib.rs` & `core/src/error.rs`](#21-coresrclibrs--coresrcerrorrs)
   - [2.2 `core/src/identity/mod.rs`](#22-coresrcidentitymodrs)
   - [2.3 `core/src/crypto/mod.rs`](#23-coresrccryptomodrs)
   - [2.4 `core/src/packet/mod.rs`](#24-coresrcpacketmodrs)
   - [2.5 `core/src/dedup/mod.rs`](#25-coresrcdedupmodrs)
   - [2.6 `core/src/peer/mod.rs`](#26-coresrcpeermodrs)
   - [2.7 `core/src/scheduler/mod.rs`](#27-coresrcschedulermodrs)
   - [2.8 `core/src/storage/mod.rs`](#28-coresrcstoragemodrs)
   - [2.9 `core/src/routing/mod.rs`](#29-coresrcroutingmodrs)
   - [2.10 Rust Test Suites (`core/tests/`)](#210-rust-test-suites-coretests)
3. [UniFFI Bridge (`ffi/` — `meshchat-ffi`)](#3-uniffi-bridge-ffi--meshchat-ffi)
4. [Android Application (`android/`)](#4-android-application-android)
   - [4.1 Manifest, Gradle & ProGuard](#41-manifest-gradle--proguard)
   - [4.2 `BluetoothMeshEngine.kt` (BLE GATT Dual-Role Mesh)](#42-bluetoothmeshenginekt-ble-gatt-dual-role-mesh)
   - [4.3 `MeshForegroundService.kt`](#43-meshforegroundservicekt)
   - [4.4 `KeystoreIdentityStore.kt`](#44-keystoreidentitystorekt)
   - [4.5 `MediaHelpers.kt` & `ProfileQrAndNotifier.kt`](#45-mediahelperskt--profileqrandnotifierkt)
   - [4.6 `MeshViewModel.kt`](#46-meshviewmodelkt)
   - [4.7 `MainActivity.kt`, `SimpleMeshScreens.kt` & `Theme.kt`](#47-mainactivitykt-simplemeshscreenskt--themekt)
   - [4.8 Adaptive Vector / SVG App Icon](#48-adaptive-vector--svg-app-icon)
5. [End-to-End Multi-Hop Data Flow](#5-end-to-end-multi-hop-data-flow)
6. [Security Properties & Threat Model](#6-security-properties--threat-model)

---

## 1. Workspace & Build Configuration

### `Cargo.toml`
Defines a Rust 2021 Cargo workspace (`resolver = "2"`) with two crates:
- `core` (`meshchat-core`): pure Rust networking, routing, and cryptography engine.
- `ffi` (`meshchat-ffi`): UniFFI 0.28 `cdylib`/`staticlib` + `uniffi-bindgen` binary that generates Kotlin JNA bindings.

Workspace-pinned dependencies:
- `chacha20poly1305 = "0.10"`, `ed25519-dalek = "2.1"`, `x25519-dalek = "2.0"`, `hkdf = "0.12"`, `sha2 = "0.10"`, `rand_core = "0.6"`, `rand = "0.8"`, `zeroize = "1.8"`, `serde = "1.0"`, `serde_json = "1.0"`, `thiserror = "2.0"`.

---

## 2. Rust Core (`core/` — `meshchat-core`)

### 2.1 `core/src/lib.rs` & `core/src/error.rs`
- `core/src/lib.rs` exports modules `crypto`, `dedup`, `error`, `identity`, `packet`, `peer`, `routing`, `scheduler`, `storage`, and re-exports core types (`CoreError`, `DeviceId`, `DeviceIdentity`, `IdentitySecretBundle`, `PublicIdentity`, `BROADCAST_ID`, `MeshPacket`, `MessageId`, `PacketType`, `DEFAULT_TTL`, `MESH_VERSION`, `MeshConfig`, `MeshEvent`, `MeshNode`).
- `core/src/error.rs` defines `CoreError` using `thiserror::Error`, covering:
  - Wire parsing errors: `InvalidMagic`, `UnsupportedVersion`, `UnknownPacketType`, `MalformedPacket`, `PayloadTooLarge`
  - Cryptographic errors: `InvalidKey`, `InvalidSignature`, `DecryptionFailed`, `EncryptionFailed`, `NonceExhausted`, `ReplayDetected`, `IdentityMismatch`
  - Mesh/storage errors: `UnknownPeer`, `Storage`

### 2.2 `core/src/identity/mod.rs`
Implements self-certifying cryptographic device identities without accounts or phone numbers:
- **`DeviceId([u8; 8])`**:
  - `DeviceId::from_ed25519_public(pub_key: &[u8; 32]) -> DeviceId`: computes `SHA-256("MeshChat-DeviceId-v1" || ed25519_public)[..8]`.
  - `BROADCAST_ID = DeviceId([0xFF; 8])`.
  - `is_broadcast()`, `as_bytes()`, `to_hex()`.
- **`PublicIdentity`**:
  - Fields: `device_id`, `ed25519_public: [u8; 32]`, `x25519_public: [u8; 32]`, `display_name: String` (max 32 bytes).
  - `verify_self_consistency()`: validates `device_id == DeviceId::from_ed25519_public(&ed25519_public)` and checks curve point validity via `VerifyingKey::from_bytes`.
  - `to_wire_bytes()` / `from_wire_bytes()`: compact binary encoding `[ed25519_pub(32) || x25519_pub(32) || name_len(1) || name_utf8(0..=32)]`.
- **`IdentitySecretBundle`**:
  - Derives `Zeroize` + `ZeroizeOnDrop` so private key bytes are wiped from RAM on drop. Never transmitted over the network; used only for local encrypted storage.
- **`DeviceIdentity`**:
  - `generate(display_name)`: generates fresh Ed25519 `SigningKey` + X25519 `StaticSecret` using `OsRng`.
  - `from_secret_bundle(&bundle)` / `export_secret_bundle()`.
  - `public_identity()`, `device_id()`, `signing_key()`, `x25519_secret()`, `display_name()`.

### 2.3 `core/src/crypto/mod.rs`
Implements all cryptographic operations exclusively via audited Rust crates:
- **`SessionKeys`** (`ZeroizeOnDrop`):
  - `SessionKeys::derive(local: &DeviceIdentity, peer: &PublicIdentity) -> Result<SessionKeys, CoreError>`:
    1. Verifies `peer.verify_self_consistency()`.
    2. Computes X25519 ECDH shared secret: `local.x25519_secret().diffie_hellman(&peer.x25519_key())`.
    3. Canonical salt: `min(local_id, peer_id) || max(local_id, peer_id)`.
    4. Expands two independent 32-byte ChaCha20-Poly1305 keys via HKDF-SHA256:
       - `tx_key = HKDF-Expand("MeshChat-v1-aead:" || local_id || peer_id)`
       - `rx_key = HKDF-Expand("MeshChat-v1-aead:" || peer_id || local_id)`
    - Guarantees `alice.tx_key == bob.rx_key`, `alice.rx_key == bob.tx_key`, and `tx_key != rx_key` (immune to reflection attacks).
- **`NonceGenerator`**:
  - Generates 12-byte (96-bit) AEAD nonces as `[csprng_prefix(4) || monotonic_counter_be(8)]`.
  - Returns `CoreError::NonceExhausted` if `counter == u64::MAX`, preventing nonce reuse mathematically.
- **`encrypt_aead` / `decrypt_aead`**:
  - Wraps `chacha20poly1305::ChaCha20Poly1305` with Associated Data (`aad`) and 16-byte Poly1305 authentication tag.
- **`sign_bytes` / `verify_signature`**:
  - Wraps `ed25519_dalek::SigningKey::sign` and `VerifyingKey::verify`.
- **`derive_group_key(group_id, shared_secret)`**:
  - HKDF-SHA256 symmetric key derivation for group channels.
- **`ReplayWindow`**:
  - 64-slot sliding bitmap (`highest_seq: u32`, `bitmap: u64`).
  - Rejects `seq == 0`, duplicate `seq`, and any `seq` older than `highest_seq - 63`, while accepting out-of-order multi-hop packet arrival within the 64-packet window.

### 2.4 `core/src/packet/mod.rs`
Defines the compact versioned binary wire format (`MESH_VERSION = 2`, `MESH_HEADER_LEN = 50`, `MAX_MESH_PAYLOAD_BYTES = 512 * 1024`):

| Byte Offset | Length | Field | Notes |
|---|---|---|---|
| `0..2` | 2 B | `magic` | `0x4D 0x4D` (`"MM"`) |
| `2` | 1 B | `version` | `0x02` |
| `3` | 1 B | `packet_type` | `1`=Announce, `2`=DirectMessage, `3`=GroupMessage, `4`=Ack, `5`=KeyExchange |
| `4` | 1 B | `ttl` | Mutable per hop; **excluded** from AAD & Ed25519 signature |
| `5` | 1 B | `flags` | `0x01` = `FLAG_ENCRYPTED` |
| `6..14` | 8 B | `sender_id` | Self-certifying `DeviceId` |
| `14..22` | 8 B | `dest_id` | Target `DeviceId` or `BROADCAST_ID` |
| `22..30` | 8 B | `message_id` | Random 64-bit `MessageId` |
| `30..34` | 4 B | `seq_num` | Per-peer monotonic `u32` (big-endian) |
| `34..46` | 12 B | `nonce` | ChaCha20-Poly1305 AEAD nonce |
| `46..50` | 4 B | `payload_len` | `u32` big-endian (`0..=524288`) |
| `50..50+N` | `N` B | `payload` | Ciphertext + 16-byte Poly1305 tag (or signed control payload) |
| `50+N..114+N` | 64 B | `signature` | Ed25519 signature over `associated_data() \|\| payload_len_be(4) \|\| payload` |

- **Why `ttl` is excluded from AAD and Signature:** Intermediate phones decrement `ttl` before forwarding. Excluding `ttl` from AAD and signature allows every hop to verify the originator's signature intact while bounding hop count cleanly.
- Methods: `associated_data()`, `signing_bytes()`, `sign(&DeviceIdentity)`, `verify_signature(&[u8; 32])`, `to_bytes()`, `from_bytes(&[u8])`.

### 2.5 `core/src/dedup/mod.rs`
- **`DedupCache`**: Bounded LRU cache keyed by `(DeviceId, MessageId)` (default capacity 2,048).
- `check_and_insert(sender_id, message_id) -> bool`: returns `true` if already seen (and refreshes recency), `false` if new (evicting least-recently-used key when full). Prevents infinite forwarding loops across mesh cycles.

### 2.6 `core/src/peer/mod.rs`
- **`PeerRecord`**: stores `identity: PublicIdentity`, `last_seen_ms: u64`, `last_snr_db: Option<f32>`, `hop_count: u8`.
- **`PeerTable`**: `upsert()`, `get()`, `list()`, `expire_inactive(now_ms)` (default 5-minute timeout).

### 2.7 `core/src/scheduler/mod.rs`
- **`TxPriority`**: `Ack (5) > DirectMessage (4) > GroupMessage (3) > Announce (2) > Forward (1)`.
- **`BackoffConfig`**: randomized jitter ranges (`min/max_forward_backoff_ms`, `min/max_ack_backoff_ms`) to avoid simultaneous relay collisions.
- **`TxScheduler`**: `enqueue_immediate()`, `enqueue_forward()`, `enqueue_ack()`, `pop_ready(now_ms)`, `next_ready_ms()`.

### 2.8 `core/src/storage/mod.rs`
- **`PendingMessage`**: holds undelivered outbound messages for store-and-forward.
- **`StorageBackend` trait**: `save/load_identity`, `save/load_peers`, `save/load_pending`.
- Implementations: `InMemoryStorage` (tests/ephemeral) and `FileStorage` (atomic write-then-rename JSON files).

### 2.9 `core/src/routing/mod.rs`
- **`MeshNode`**: orchestrates the full mesh state machine:
  - `announce(now_ms)`: builds & signs `PacketType::Announce`, records in `DedupCache`, queues for broadcast.
  - `send_direct_message(dest_id, plaintext, now_ms)`: if peer is known, encrypts with `SessionKeys::tx_key`, signs with Ed25519, queues TX, and tracks in `store_and_forward` until ACKed; if peer is unknown/offline, holds in `store_and_forward` and transmits automatically when the peer announces.
  - `send_group_message(group_id, plaintext, now_ms)`: encrypts with group key and signs.
  - `on_receive_packet(pkt, now_ms, snr_db) -> Result<Vec<MeshEvent>, CoreError>`:
    1. Drops self-echo (`pkt.sender_id == self.id`).
    2. Drops duplicates via `DedupCache`.
    3. Authenticates Ed25519 signature BEFORE processing or forwarding (self-certifying check for `Announce`, `PeerTable` lookup for all other types).
    4. Delivers locally (`PeerDiscovered` + store-and-forward flush; `DirectMessageReceived` with `ReplayWindow` check + AEAD decryption + automatic signed `Ack`; `MessageAcknowledged` clearing `store_and_forward`).
    5. Multi-hop forwarding: if `pkt.ttl > 1` and packet is broadcast or addressed to another peer, decrements `ttl -= 1` and schedules via `TxScheduler::enqueue_forward`.

### 2.10 Rust Test Suites (`core/tests/`)
- `core/tests/mesh_integration.rs`: 3-node multi-hop discovery/DM/ACK, triangle loop prevention & `TTL=1` drop, forged signature & replay rejection, store-and-forward late delivery, and encrypted group isolation.
- `core/tests/security_and_perf.rs`: 250+ randomized malformed/truncated/mutated binary packet fuzz tests, 5-node ring loop stress test, and 200 KB encrypted image wire latency benchmark.

---

## 3. UniFFI Bridge (`ffi/` — `meshchat-ffi`)

### `ffi/src/lib.rs` & `ffi/src/bin/uniffi-bindgen.rs`
Exposes `meshchat-core` to Kotlin via `uniffi 0.28` proc-macros:
- **`MediaKindFfi`**: `Text` (`0x01`), `Image` (`0x02`), `VoiceNote` (`0x03`) — 1-byte media envelope prepended **inside** the ChaCha20-Poly1305 encrypted plaintext (`wrap_media` / `unwrap_media`).
- **`MeshEngine` (`#[derive(uniffi::Object)]`)**: `Mutex<MeshNode>` configured with `default_ttl = 7` and low-latency Bluetooth backoff (`20–80 ms` forward, `10–40 ms` ACK).
  - Constructors: `new_random(display_name)`, `from_secret_json(secret_json)`.
  - Methods: `export_secret_json()`, `device_id_hex()`, `display_name()`, `ed25519_public_hex()`, `announce(now_ms)`, `join_group()`, `send_direct_media()`, `send_group_media()`, `poll_tx_packet(now_ms)`, `on_rx_packet(packet_bytes, now_ms)`, `list_peers(now_ms)`.
- **`ffi/tests/ffi_interop.rs`**: 3-phone multi-hop test (`Alice → Bob relay [verified cannot decrypt!] → Charlie`) transferring Text, 64 KB Image, and 32 KB Voice Note.
- Generated Kotlin bindings live at `android/app/src/main/java/uniffi/meshchat_ffi/meshchat_ffi.kt`.

---

## 4. Android Application (`android/`)

### 4.1 Manifest, Gradle & ProGuard
- **`android/app/src/main/AndroidManifest.xml`**:
  - Permissions: `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`, `BLUETOOTH`/`BLUETOOTH_ADMIN`/`ACCESS_FINE_LOCATION` (API ≤ 30), `RECORD_AUDIO` (voice notes only), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS`.
  - **Zero `INTERNET` or Wi-Fi permissions.**
  - `MainActivity` uses `android:windowSoftInputMode="adjustResize"` and `launchMode="singleTop"`.
  - Registers `MeshForegroundService` with `foregroundServiceType="connectedDevice"`.
- **`android/app/build.gradle.kts`**:
  - `minSdk = 26`, `targetSdk = 35`, `compileSdk = 35`, `ndk { abiFilters += listOf("arm64-v8a", "x86_64") }`.
  - Dependencies: Jetpack Compose BOM `2024.10.01`, Material 3, Material Icons Extended, Lifecycle ViewModel Compose, Coroutines, JNA `5.15.0@aar` (for UniFFI), ZXing Core `3.5.3` (QR code generation).
- **`android/app/proguard-rules.pro`**: keeps `com.sun.jna.**` and `uniffi.meshchat_ffi.**`.

### 4.2 `BluetoothMeshEngine.kt` (BLE GATT Dual-Role Mesh)
Location: `android/app/src/main/java/com/meshchat/bluetooth/BluetoothMeshEngine.kt`
- **UUIDs:**
  - Service: `7d2e4c10-9a8b-4f3c-b5d1-6e0f2a3b4c5d`
  - RX Characteristic (`WRITE | WRITE_NO_RESPONSE`): `7d2e4c11-9a8b-4f3c-b5d1-6e0f2a3b4c5d`
  - TX Characteristic (`NOTIFY` + CCCD `0x2902`): `7d2e4c12-9a8b-4f3c-b5d1-6e0f2a3b4c5d`
- **Dual-Role Operation:**
  - Runs `BluetoothGattServer` + `BluetoothLeAdvertiser` (`ADVERTISE_MODE_LOW_LATENCY`, connectable) **simultaneously** with `BluetoothLeScanner` (`SCAN_MODE_LOW_LATENCY`, filtered by `MESH_SERVICE_UUID`) + `device.connectGatt(..., TRANSPORT_LE)`.
  - Avoids the classic Android BLE RPA vs Classic RFCOMM MAC mismatch bug completely — works with zero pairing dialogs.
- **MTU & Chunking (`sliceIntoFrames` / `PacketAssembler`):**
  - Requests `MTU = 517` upon GATT connect (up to 500-byte payload chunks).
  - Frame format: Start frame `[0x01, total_len_be(4), payload...]`; Continuation frames `[0x02, payload...]`.
  - 6 ms inter-chunk pacing supports reliable transfer of up to 512 KB encrypted images & voice notes.
  - Watchdog restarts BLE scan every 15s if 0 neighbors are connected.

### 4.3 `MeshForegroundService.kt`
Location: `android/app/src/main/java/com/meshchat/service/MeshForegroundService.kt`
- Started automatically when Bluetooth mesh starts.
- Displays a persistent tap-to-open notification (`"MeshChat Node Active — Bluetooth multi-hop relay running • E2E encrypted"`) under `FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` so Android keeps the relay node alive in background.

### 4.4 `KeystoreIdentityStore.kt`
Location: `android/app/src/main/java/com/meshchat/security/KeystoreIdentityStore.kt`
- Wraps the Rust `IdentitySecretBundle` JSON at rest using a hardware-backed Android Keystore `AES-256-GCM` master key (`meshchat_identity_master_key_v1`), storing Base64 ciphertext + IV in private `SharedPreferences`.

### 4.5 `MediaHelpers.kt` & `ProfileQrAndNotifier.kt`
- **`ImageCompressor`** (`MediaHelpers.kt`): decodes gallery `Uri`, scales to max 720px, and iteratively compresses JPEG to `<= 80 KB` for fast BLE mesh delivery.
- **`VoiceNoteManager`** (`MediaHelpers.kt`): records compact 16 kHz / 24 kbps AAC/M4A voice notes via `MediaRecorder` and plays decrypted voice-note bytes via `MediaPlayer`.
- **`QrCodeGenerator`** (`ProfileQrAndNotifier.kt`): generates 560×560 high-contrast QR `Bitmap` using ZXing `QRCodeWriter`.
- **`MessageNotifier`** (`ProfileQrAndNotifier.kt`): creates high-priority notification channel `meshchat_incoming_messages` (`IMPORTANCE_HIGH`, vibration enabled) and posts tap-to-open notifications for incoming texts, photos, and voice notes.

### 4.6 `MeshViewModel.kt`
Location: `android/app/src/main/java/com/meshchat/ui/state/MeshViewModel.kt`
- Holds reactive `StateFlow<MeshUiState>` (identity, bio, profile photo bytes, BLE link/relay counts, peer list, chat messages, voice recording state, status/error text).
- Manages `MeshEngine` lifecycle, 40 ms Bluetooth TX pump, 8-second periodic re-announce when neighbors are connected (for rapid multi-hop discovery behind relay nodes), profile editing (`updateProfile`, `updateProfilePhoto`), media sending (`sendText`, `sendImageUri`, `toggleVoiceRecording`, `playVoiceNote`), incoming notifications, and `resetIdentity()`.

### 4.7 `MainActivity.kt`, `SimpleMeshScreens.kt` & `Theme.kt`
- **`Theme.kt`**: WhatsApp-inspired dark color scheme (`#0B141A` canvas, `#1F2C34` top bar/cards, `#005C4B` outgoing bubbles, `#202C33` incoming bubbles, `#00A884` emerald accent, `#53BDEB` blue double-ticks).
- **`MainActivity.kt`**:
  - Edge-to-edge dark system bars (`enableEdgeToEdge`).
  - `ON_RESUME` lifecycle observer + `ACTION_STATE_CHANGED` `BroadcastReceiver` automatically prompting for Bluetooth permissions and `BluetoothAdapter.ACTION_REQUEST_ENABLE` every time the app opens or resumes.
  - `BackHandler` intercepting system Back so pressing Back inside a chat returns to **Chats** instead of exiting.
- **`SimpleMeshScreens.kt`**:
  - `WelcomeSetupScreen`: 1-step name entry + permission/Bluetooth check.
  - `ChatsTab`: WhatsApp-style pill search bar, circular avatars, last message previews (`📷 Photo` / `🎤 Voice note` / text), `HH:mm` timestamps, single/double delivery ticks.
  - `NearbyTab`: live BLE mesh status card (direct links + relayed packets), refresh button, discovered direct & multi-hop peers.
  - `ChatThreadScreen`: pinned top bar, subtle dot-grid wallpaper canvas, E2E lock notice pill, inline photo & playable voice-note bubbles, scoped `.imePadding()` bottom composer pill with inline camera button and circular Mic/Send/Stop FAB.
  - `SimpleSettingsTab`: editable Display Name, Bio/About, tappable Profile Picture picker, **Share Profile QR** modal dialog, Background Mesh Relay toggle, and **Clear Identity & Reset Keys** button.

### 4.8 Adaptive Vector / SVG App Icon
- `android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` & `ic_launcher_round.xml`
- `android/app/src/main/res/drawable/ic_launcher_background.xml` & `ic_launcher_foreground.xml`
- Source SVG: `android/app/src/main/assets/meshchat_icon.svg`

---

## 5. End-to-End Multi-Hop Data Flow

1. **Discovery (`Alice ↔ Bob ↔ Charlie`):**
   - `Alice` and `Bob` connect over BLE GATT; `Bob` and `Charlie` connect over BLE GATT (`Alice` and `Charlie` are out of direct Bluetooth range).
   - `Alice` sends a signed `Announce(ttl=7)` containing her `PublicIdentity` (`ed25519_pub`, `x25519_pub`, `display_name`).
   - `Bob` verifies `Alice`'s signature, adds `Alice` (`hop_count = 0`), decrements `ttl` to `6`, and broadcasts the exact packet to `Charlie`.
   - `Charlie` verifies `Alice`'s signature (still valid because `ttl` is excluded from signing bytes!) and adds `Alice` (`hop_count = 1`, `"Via 1 relay phone(s)"`).
2. **Encrypted Direct Message / Photo / Voice Note (`Alice → Charlie` via `Bob`):**
   - `Alice` wraps `[MEDIA_TAG || payload]` and encrypts with `ChaCha20-Poly1305` using `SessionKeys::derive(Alice, Charlie).tx_key` + a fresh unique 96-bit nonce + header AAD, signs with `Alice`'s Ed25519 key, and sends over BLE GATT to `Bob`.
   - `Bob` checks `DedupCache`, verifies `Alice`'s Ed25519 signature, sees `dest_id != Bob`, decrements `ttl` to `6`, and relays the opaque ciphertext to `Charlie`. `Bob` cannot decrypt the payload.
   - `Charlie` checks `DedupCache`, verifies `Alice`'s Ed25519 signature, checks `ReplayWindow(Alice, seq_num)`, decrypts with `SessionKeys::derive(Charlie, Alice).rx_key`, displays the message/photo/voice note, fires a high-priority Android notification, and sends a signed `Ack` back through `Bob` to `Alice` (turning `Alice`'s tick into blue double-ticks `✓✓`).

---

## 6. Security Properties & Threat Model

- **Confidentiality:** End-to-end ChaCha20-Poly1305 with X25519 + HKDF-SHA256 directional keys (128-bit security, equivalent to RSA-3072). Intermediate BLE relay phones cannot decrypt direct chats, photos, or voice notes.
- **Authenticity & Integrity:** Ed25519 signatures over immutable header + payload + AEAD AAD prevent spoofing, header tampering, and unauthenticated relay flooding.
- **Replay & Loop Immunity:** Per-peer 64-slot `ReplayWindow` rejects replayed sequence numbers; bounded LRU `DedupCache` prevents forwarding loops in cyclic Bluetooth topologies.
- **At-Rest Key Protection:** Private keys are zeroized on drop in Rust and wrapped with Android Keystore AES-256-GCM on device.
