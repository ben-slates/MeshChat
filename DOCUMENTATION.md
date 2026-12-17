# MeshChat — Complete Engineering Documentation (A–Z)

> **App Version:** 1.0.0 (version code 14; Protocol v2 — Bluetooth-Only Multi-Hop Encrypted Mesh)
> **Stack:** Shared Rust Core (`meshchat-core`) + UniFFI 0.28 (`meshchat-ffi`) + Native Android Kotlin / Jetpack Compose (`android/`)  
> **Transport:** Dual-Role Bluetooth Low Energy (BLE) GATT Central + Peripheral (Zero Wi-Fi, Zero Internet, Zero Pairing)  
> **Cryptography:** `ChaCha20-Poly1305` (AEAD) • `X25519` (ECDH) • `HKDF-SHA256` • `Ed25519` (Signatures) • `Android Keystore AES-256-GCM`

> **Current Android client scope:** Text-only chat. Photo/profile-image and voice-note capture, playback, and sending have been removed; the Android client ignores legacy image/audio message kinds and requests no microphone permission. The Rust wire protocol still documents legacy media discriminators for backward compatibility, not as current app features.

> **Security policy:** Vulnerability reporting, threat boundaries, and known group/identity limitations are documented in [`SECURITY.md`](SECURITY.md).

---

## Table of Contents

1. [Executive System Architecture & Mesh Topology](#1-executive-system-architecture--mesh-topology)
2. [Complete Repository & Dependency Map](#2-complete-repository--dependency-map)
3. [Binary Wire Protocol Specification (`MeshPacket v2`)](#3-binary-wire-protocol-specification-meshpacket-v2)
4. [Cryptographic Architecture & Key Lifecycle](#4-cryptographic-architecture--key-lifecycle)
5. [Multi-Hop Routing, Deduplication & Store-and-Forward](#5-multi-hop-routing-deduplication--store-and-forward)
6. [Rust Core (`meshchat-core`) — Complete API Reference](#6-rust-core-meshchat-core--complete-api-reference)
7. [UniFFI Cross-Language Bridge (`meshchat-ffi`)](#7-uniffi-cross-language-bridge-meshchat-ffi)
8. [Android BLE GATT Dual-Role Mesh Transport](#8-android-ble-gatt-dual-role-mesh-transport)
9. [Text Messaging, QR Profile Sharing & Notifications](#9-text-messaging-qr-profile-sharing--notifications)
10. [Android Lifecycle, Threading & State Architecture](#10-android-lifecycle-threading--state-architecture)
11. [WhatsApp-Style UI Design System & Navigation](#11-whatsapp-style-ui-design-system--navigation)
12. [Automated Test & Verification Matrix](#12-automated-test--verification-matrix)
13. [Security Threat Model & Attack Mitigation Matrix](#13-security-threat-model--attack-mitigation-matrix)
14. [Build, Cross-Compilation & Troubleshooting Playbook](#14-build-cross-compilation--troubleshooting-playbook)
15. [Static Landing Page & GitHub Pages Deployment](#15-static-landing-page--github-pages-deployment)
16. [Requested Feature Coverage Audit](#16-requested-feature-coverage-audit)

---

## 1. Executive System Architecture & Mesh Topology

MeshChat is structured as a strict 4-layer stack where **all cryptography, binary serialization, replay protection, deduplication, and multi-hop routing live in a single memory-safe Rust core**, while Android handles BLE GATT radio I/O, hardware Keystore protection, foreground lifecycle, and Jetpack Compose rendering.

### 1.1 Layered Architecture Graph

```mermaid
flowchart TD
    subgraph UI["Layer 1: Android UI (Kotlin + Jetpack Compose)"]
        A1["MainActivity (Edge-to-Edge, BackHandler, BT Auto-Prompt)"]
        A2["SimpleMeshScreens (Chats, Nearby, ChatThread, Settings + QR)"]
        A3["Theme (WhatsApp Dark Palette)"]
    end

    subgraph VM["Layer 2: State, Media & Platform Services (Android)"]
        B1["MeshViewModel (StateFlow, 40ms TX Pump, 8s Sync)"]
        B2["BluetoothMeshEngine (BLE GATT Server + Client, 517B MTU)"]
        B3["MeshForegroundService (Persistent ConnectedDevice Notification)"]
        B4["KeystoreIdentityStore (Hardware AES-256-GCM)"]
        B5["QrCodeGenerator & MessageNotifier"]
    end

    subgraph FFI["Layer 3: UniFFI 0.28 Bridge (ffi/ — meshchat-ffi)"]
        C1["meshchat_ffi.kt (Generated JNA Kotlin Bindings)"]
        C2["libmeshchat_ffi.so (arm64-v8a / x86_64)"]
        C3["MeshEngine (Mutex<MeshNode>, MediaKindFfi Envelope)"]
    end

    subgraph CORE["Layer 4: Shared Rust Mesh Core (core/ — meshchat-core)"]
        D1["routing (MeshNode, Multi-Hop TTL=7, Store-and-Forward)"]
        D2["crypto (X25519, HKDF-SHA256, ChaCha20-Poly1305, Ed25519, ReplayWindow)"]
        D3["packet (MeshPacket v2 Binary Codec, up to 512 KB)"]
        D4["identity (DeviceIdentity, Self-Certifying DeviceId, ZeroizeOnDrop)"]
        D5["dedup (LRU DedupCache) & peer (PeerTable)"]
        D6["scheduler (Priority TxScheduler + Randomized Backoff)"]
    end

    A1 --> B1
    A2 --> B1
    B1 --> B2
    B1 --> B3
    B1 --> B4
    B1 --> B5
    B1 --> B6
    B1 --> C1
    C1 --> C2
    C2 --> C3
    C3 --> D1
    D1 --> D2
    D1 --> D3
    D1 --> D4
    D1 --> D5
    D1 --> D6
```

### 1.2 Three-Phone Multi-Hop Relay Topology (End-to-End Encrypted)

When **Alice** and **Charlie** are outside direct Bluetooth range of each other, **Bob** acts as a zero-knowledge Bluetooth relay. Bob verifies Alice's Ed25519 signature, decrements `TTL`, deduplicates loops, and forwards the opaque ciphertext — **Bob cannot read or decrypt Alice ↔ Charlie's text**.

```mermaid
flowchart LR
    subgraph Alice["Phone A: Alice"]
        A_APP["Plaintext: Text / Photo / Voice"]
        A_ENC["Encrypt (ChaCha20-Poly1305)<br/>Key = X25519(Alice, Charlie)<br/>Sign = Ed25519(Alice)"]
        A_APP --> A_ENC
    end

    subgraph Bob["Phone B: Bob (Intermediate Relay)"]
        B_VER["1. DedupCache Check<br/>2. Verify Ed25519(Alice)<br/>3. dest_id != Bob (CANNOT DECRYPT)<br/>4. TTL = TTL - 1<br/>5. Randomized Backoff (20-80ms)"]
    end

    subgraph Charlie["Phone C: Charlie"]
        C_DEC["1. DedupCache + ReplayWindow<br/>2. Verify Ed25519(Alice)<br/>3. Decrypt (ChaCha20-Poly1305)<br/>4. Render + Fire Notification<br/>5. Send Signed ACK back"]
    end

    A_ENC -- "BLE GATT (517B MTU)<br/>Opaque Ciphertext, TTL=7" --> B_VER
    B_VER -- "BLE GATT (517B MTU)<br/>Opaque Ciphertext, TTL=6" --> C_DEC
```

---

## 2. Complete Repository & Dependency Map

### 2.1 File Inventory

| Path | Language | Purpose |
|---|---|---|
| `Cargo.toml` | TOML | Rust workspace manifest (`members = ["core", "ffi"]`) + pinned crypto deps |
| `core/Cargo.toml` | TOML | `meshchat-core` crate manifest |
| `core/src/lib.rs` | Rust | Core crate root and public re-exports |
| `core/src/error.rs` | Rust | `CoreError` enum (wire, crypto, replay, peer, storage errors) |
| `core/src/identity/mod.rs` | Rust | `DeviceId`, `PublicIdentity`, `IdentitySecretBundle`, `DeviceIdentity` |
| `core/src/crypto/mod.rs` | Rust | `SessionKeys`, `NonceGenerator`, AEAD, Ed25519, group keys, `ReplayWindow` |
| `core/src/packet/mod.rs` | Rust | `MeshPacket` v2 binary codec, AAD builder, Ed25519 signing/verification |
| `core/src/dedup/mod.rs` | Rust | Bounded LRU `DedupCache` keyed by `(DeviceId, MessageId)` |
| `core/src/peer/mod.rs` | Rust | `PeerRecord` & `PeerTable` with inactivity expiration |
| `core/src/scheduler/mod.rs` | Rust | `TxPriority`, `BackoffConfig`, `TxScheduler` |
| `core/src/storage/mod.rs` | Rust | `PendingMessage`, `StorageBackend`, `InMemoryStorage`, `FileStorage` |
| `core/src/routing/mod.rs` | Rust | `MeshConfig`, `MeshEvent`, `MeshNode` (routing + store-and-forward) |
| `core/tests/mesh_integration.rs` | Rust | 6 multi-hop, loop, replay, store-and-forward, direct-only, and group tests |
| `core/tests/security_and_perf.rs` | Rust | 250+ packet fuzz tests, 5-node ring loop test, 200 KB latency benchmark |
| `ffi/Cargo.toml` | TOML | `meshchat-ffi` UniFFI 0.28 `cdylib`/`staticlib` + `uniffi-bindgen` binary |
| `ffi/src/lib.rs` | Rust | Thread-safe `MeshEngine`, `MediaKindFfi`, `PeerInfoFfi`, `MeshEventFfi` |
| `ffi/src/bin/uniffi-bindgen.rs` | Rust | CLI entry point generating Kotlin bindings from `libmeshchat_ffi.so` |
| `ffi/tests/ffi_interop.rs` | Rust | 3-phone multi-hop E2E encrypted Text + 64 KB Image + 32 KB Voice test |
| `android/app/build.gradle.kts` | Kotlin DSL | Android SDK 35, Compose BOM, JNA `5.15.0@aar`, ZXing `3.5.3`, ABI filters |
| `android/app/src/main/AndroidManifest.xml` | XML | Bluetooth-only permissions (zero Internet/Wi-Fi), `adjustResize`, Service |
| `android/app/src/main/java/com/meshchat/MainActivity.kt` | Kotlin | Edge-to-edge Activity, `ON_RESUME` BT auto-prompts, `BackHandler`, Navigation |
| `android/app/src/main/java/com/meshchat/bluetooth/BluetoothMeshEngine.kt` | Kotlin | Dual-role BLE GATT Server + Client, 517 MTU, chunk framing & reassembly |
| `android/app/src/main/java/com/meshchat/service/MeshForegroundService.kt` | Kotlin | Persistent `connectedDevice` Foreground Service keeping relay active |
| `android/app/src/main/java/com/meshchat/security/KeystoreIdentityStore.kt` | Kotlin | Hardware-backed Android Keystore `AES-256-GCM` secret bundle wrapper |
| `android/app/src/main/java/com/meshchat/media/ProfileQrAndNotifier.kt` | Kotlin | `QrCodeGenerator` (ZXing) & `MessageNotifier` (`IMPORTANCE_HIGH`) |
| `android/app/src/main/java/com/meshchat/ui/state/MeshViewModel.kt` | Kotlin | MVVM state holder, text chat, 40ms TX pump, 8s sync, and text-profile sync |
| `android/app/src/main/java/com/meshchat/ui/screens/SimpleMeshScreens.kt` | Kotlin | WhatsApp-style Chats, Nearby, ChatThread, Settings + QR modal |
| `android/app/src/main/java/com/meshchat/ui/theme/Theme.kt` | Kotlin | WhatsApp dark mode Material 3 color palette |
| `android/app/src/main/java/uniffi/meshchat_ffi/meshchat_ffi.kt` | Kotlin | Auto-generated UniFFI JNA bindings |
| `android/app/src/main/jniLibs/{arm64-v8a,x86_64}/libmeshchat_ffi.so` | ELF | Stripped release Rust native libraries (`733 KB` / `848 KB`) |
| `android/app/src/main/res/{drawable,mipmap-anydpi-v26}/*` | XML | Adaptive vector launcher icon (`ic_launcher`, `ic_launcher_round`) |
| `site/package.json` / `site/package-lock.json` | JSON | Static landing-page build dependencies and reproducible npm lockfile |
| `site/vite.config.js` | JavaScript | Vite + React + Tailwind build with `/MeshChat/` Pages base path |
| `site/src/App.jsx` | JSX | Responsive black terminal-style landing page, latest-release lookup, APK links, and QR |
| `site/src/components/MeshPhoneMockup.jsx` | JSX | Responsive animated Android chat mockup and interactive feature-step phone |
| `site/src/components/QrDownloadModal.jsx` | JSX | Download QR code and modal |
| `site/src/index.css` | CSS | Dark theme, glass cards, hero glow, and typography |
| `.github/workflows/deploy-pages.yml` | YAML | Builds `site/` and deploys `site/dist/` to GitHub Pages |

### 2.2 Core Dependencies

| Ecosystem | Library | Version | Role |
|---|---|---|---|
| Rust | `chacha20poly1305` | `0.10` | Authenticated encryption (AEAD) |
| Rust | `ed25519-dalek` | `2.1` | Ed25519 digital signatures |
| Rust | `x25519-dalek` | `2.0` | X25519 Diffie-Hellman key agreement |
| Rust | `hkdf` + `sha2` | `0.12` / `0.10` | HKDF-SHA256 directional key derivation & DeviceId hashing |
| Rust | `zeroize` | `1.8` | Automatic RAM zeroing of secret keys on drop |
| Rust | `uniffi` | `0.28` | Rust-to-Kotlin FFI scaffolding & codegen |
| Android | Jetpack Compose BOM | `2024.10.01` | Declarative Material 3 UI |
| Android | `net.java.dev.jna:jna` | `5.15.0@aar` | Native `.so` loader for UniFFI Kotlin bindings |
| Android | `com.google.zxing:core` | `3.5.3` | Pure-Java QR code bitmap generation |

---

## 3. Binary Wire Protocol Specification (`MeshPacket v2`)

Defined in `core/src/packet/mod.rs`. All multi-byte integers are **big-endian (network byte order)**. Maximum payload size is **`524,288` bytes (512 KiB)**; this protocol capacity is retained for backward compatibility and does not imply current Android media support.

### 3.1 Byte-Exact Wire Layout

| Offset | Size | Field | Type | Description |
|---|---|---|---|---|
| `0..2` | 2 B | `magic` | `[u8; 2]` | Constant `0x4D 0x4D` (`"MM"`) |
| `2` | 1 B | `version` | `u8` | Protocol version (`0x02`) |
| `3` | 1 B | `packet_type` | `u8` | `0x01` Announce • `0x02` DirectMessage • `0x03` GroupMessage • `0x04` Ack • `0x05` KeyExchange |
| `4` | 1 B | `ttl` | `u8` | Remaining hop budget (starts at `7`, decremented per relay, dropped at `1` after local delivery) |
| `5` | 1 B | `flags` | `u8` | Bit 0 (`0x01`): `FLAG_ENCRYPTED`; bit 1 (`0x02`): `FLAG_DIRECT_ONLY` (TTL 1; do not relay) |
| `6..14` | 8 B | `sender_id` | `DeviceId` | `SHA-256("MeshChat-DeviceId-v1" \|\| ed25519_pub)[..8]` |
| `14..22` | 8 B | `dest_id` | `DeviceId` | Recipient `DeviceId` or `0xFFFFFFFFFFFFFFFF` (`BROADCAST_ID`) |
| `22..30` | 8 B | `message_id` | `MessageId` | CSPRNG 64-bit random identifier (LRU dedup key with `sender_id`) |
| `30..34` | 4 B | `seq_num` | `u32` | Per-peer strictly increasing sequence number (64-slot replay window) |
| `34..46` | 12 B | `nonce` | `[u8; 12]` | ChaCha20-Poly1305 AEAD nonce (`[4B CSPRNG prefix \|\| 8B monotonic counter]`) |
| `46..50` | 4 B | `payload_len` | `u32` | Payload length `N` (`0..=524288`) |
| `50..50+N` | `N` B | `payload` | `Vec<u8>` | Encrypted `ciphertext \|\| poly1305_tag(16)` or signed `Announce`/`Ack` payload |
| `50+N..114+N` | 64 B | `signature` | `[u8; 64]` | Ed25519 signature by `sender_id` |

### 3.2 Cryptographic Authentication Scope (TTL Exclusion Design)

A critical multi-hop design invariant is that **`ttl` MUST be mutable at each relay hop without breaking end-to-end cryptographic verification**.

```mermaid
flowchart LR
    subgraph IMMUT["Immutable Header (47 Bytes = AEAD AAD)"]
        F1["magic (2B)"]
        F2["version (1B)"]
        F3["packet_type (1B)"]
        F4["flags (1B)"]
        F5["sender_id (8B)"]
        F6["dest_id (8B)"]
        F7["message_id (8B)"]
        F8["seq_num (4B)"]
        F9["nonce (12B)"]
    end

    subgraph MUT["Mutable Per Hop (Excluded from AAD & Sig)"]
        M1["ttl (1B) — Decremented by every relay"]
    end

    subgraph BODY["Authenticated Body"]
        B1["payload_len (4B)"]
        B2["payload (N bytes = ciphertext + 16B Poly1305 tag)"]
    end

    subgraph SIG["Originator Proof"]
        S1["Ed25519 Signature (64B)"]
    end

    IMMUT --> S1
    BODY --> S1
    IMMUT -. "Passed as AEAD AAD" .-> B2
```

### 3.3 Inner Encrypted Media Envelope (`ffi/src/lib.rs`)

Inside the decrypted plaintext of `DirectMessage` packets, `meshchat-ffi` prepends a 1-byte media discriminator. The legacy image and voice-note discriminator values remain in the Rust/FFI wire protocol for backward compatibility; the current Android client only sends text and ignores those legacy message kinds.

| Byte 0 (`tag`) | Enum Variant | Payload Format (`bytes[1..]`) |
|---|---|---|
| `0x01` | `MediaKindFfi::Text` | UTF-8 encoded text string |
| `0x02` | `MediaKindFfi::Image` | Compressed JPEG image bytes (`≤ 80 KB`) |
| `0x03` | `MediaKindFfi::VoiceNote` | AAC/M4A audio bytes (`16 kHz / 24 kbps`) |

---

## 4. Cryptographic Architecture & Key Lifecycle

### 4.1 Identity Generation, Key Agreement & Directional Key Derivation

```mermaid
flowchart TD
    RNG["OS CSPRNG (OsRng)"]
    ED["Ed25519 SigningKey (32B priv / 32B pub)"]
    X["X25519 StaticSecret (32B priv / 32B pub)"]
    ID["DeviceId = SHA-256('MeshChat-DeviceId-v1' || ed25519_pub)[0..8]"]
    KS["Android Keystore AES-256-GCM<br/>(Wraps IdentitySecretBundle JSON at rest)"]

    RNG --> ED
    RNG --> X
    ED --> ID
    ED -. "ZeroizeOnDrop" .-> KS
    X -. "ZeroizeOnDrop" .-> KS

    subgraph ECDH["Per-Peer Session Derivation (SessionKeys::derive)"]
        S1["shared = X25519(local_priv, peer_pub)"]
        S2["salt = min(local_id, peer_id) || max(local_id, peer_id)"]
        S3["PRK = HKDF-SHA256-Extract(salt, shared)"]
        S4["tx_key = HKDF-Expand(PRK, 'MeshChat-v1-aead:' || local_id || peer_id)"]
        S5["rx_key = HKDF-Expand(PRK, 'MeshChat-v1-aead:' || peer_id || local_id)"]
        S1 --> S3
        S2 --> S3
        S3 --> S4
        S3 --> S5
    end

    X --> S1
    ID --> S2
```

### 4.2 Nonce Uniqueness & Replay Protection

- **96-bit Nonce Construction (`NonceGenerator`):**
  ```
  [ 4-byte CSPRNG session prefix ] || [ 8-byte big-endian monotonic counter (1..u64::MAX-1) ]
  ```
  Even if a session transmits billions of packets, a nonce is mathematically guaranteed never to repeat under the same `tx_key`.
- **64-Slot Sliding `ReplayWindow`:**
  - Maintains `highest_seq: u32` and a 64-bit `bitmap: u64` per sender.
  - Bit `0` represents `highest_seq`; bit `k` represents `highest_seq - k`.
  - If `seq == 0` → `Err(CoreError::ReplayDetected)`.
  - If `seq > highest_seq` → shift `bitmap` left by `seq - highest_seq`, set bit 0, update `highest_seq`.
  - If `highest_seq - seq >= 64` or `(bitmap & (1 << diff)) != 0` → `Err(CoreError::ReplayDetected)`.
  - Otherwise mark bit `diff` and accept (gracefully handles out-of-order multi-hop arrival!).

---

## 5. Multi-Hop Routing, Deduplication & Store-and-Forward

### 5.1 Incoming Packet Processing State Machine (`MeshNode::on_receive_packet`)

```mermaid
flowchart TD
    RX["Incoming MeshPacket"] --> SELF{"sender_id == local_id?"}
    SELF -- "Yes" --> DROP1["Drop (Self-Echo)"]
    SELF -- "No" --> DEDUP{"DedupCache.check_and_insert<br/>(sender_id, message_id)"}
    DEDUP -- "Already Seen" --> DROP2["Drop (Loop / Duplicate)"]
    DEDUP -- "New Packet" --> TYPE{"PacketType?"}

    TYPE -- "Announce" --> ANN_CHK["Parse PublicIdentity<br/>Verify device_id == sender_id<br/>Verify Ed25519 Signature"]
    ANN_CHK -- "Valid" --> ANN_ACT["Upsert PeerTable<br/>Emit PeerDiscovered<br/>Flush Store-and-Forward for Peer"]
    ANN_CHK -- "Invalid" --> ERR1["Reject (Never Forward)"]

    TYPE -- "Direct / Group / Ack" --> PEER_CHK["Lookup sender_id in PeerTable<br/>Verify Ed25519 Signature"]
    PEER_CHK -- "Unknown / Invalid Sig" --> ERR2["Reject (Never Forward)"]
    PEER_CHK -- "Valid" --> LOCAL{"dest_id == local_id?"}

    LOCAL -- "Yes (DirectMessage)" --> DEC["Check ReplayWindow(seq_num)<br/>Decrypt ChaCha20-Poly1305<br/>Emit DirectMessageReceived<br/>Enqueue Signed ACK"]
    LOCAL -- "Yes (Ack)" --> ACK_ACT["Remove from store_and_forward<br/>Emit MessageAcknowledged"]
    LOCAL -- "No" --> FWD_CHK

    ANN_ACT --> FWD_CHK{"ttl > 1 AND<br/>(broadcast OR dest != local)?"}
    FWD_CHK -- "Yes" --> FWD["Clone Packet, ttl = ttl - 1<br/>TxScheduler.enqueue_forward (20-80ms)<br/>Emit PacketForwarded"]
    FWD_CHK -- "No" --> DONE["Done"]
    DEC --> DONE
    ACK_ACT --> DONE
    FWD --> DONE
```

### 5.2 Complete 3-Phone Sequence Diagram (Discovery → Encrypted Photo → ACK)

```mermaid
sequenceDiagram
    participant A as Alice (Phone A)
    participant B as Bob (Relay Phone B)
    participant C as Charlie (Phone C)

    Note over A,C: Alice and Charlie are OUT of direct Bluetooth range.<br/>Bob is in range of both.

    A->>B: Announce(Alice_pub, TTL=7, Sig_A)
    Note right of B: Verify Sig_A, add Alice (0 hops)<br/>TTL -> 6, random backoff 20-80ms
    B->>C: Announce(Alice_pub, TTL=6, Sig_A)
    Note right of C: Verify Sig_A (still valid!), add Alice (1 hop)

    C->>B: Announce(Charlie_pub, TTL=7, Sig_C)
    B->>A: Announce(Charlie_pub, TTL=6, Sig_C)
    Note left of A: Verify Sig_C, add Charlie (1 hop)

    A->>B: DirectMessage(dest=Charlie, Enc_AC(Photo), TTL=7, Sig_A)
    Note right of B: Verify Sig_A ✓<br/>dest != Bob (CANNOT DECRYPT)<br/>TTL -> 6, relay to neighbors
    B->>C: DirectMessage(dest=Charlie, Enc_AC(Photo), TTL=6, Sig_A)
    Note right of C: Verify Sig_A ✓, ReplayWindow ✓<br/>Decrypt with X25519(C,A) ✓<br/>Show Photo + High-Priority Notification

    C->>B: Ack(dest=Alice, msg_id, TTL=7, Sig_C)
    B->>A: Ack(dest=Alice, msg_id, TTL=6, Sig_C)
    Note left of A: Mark Delivered (Blue Double-Ticks ✓✓)<br/>Clear from store_and_forward
```

---

## 6. Rust Core (`meshchat-core`) — Complete API Reference

### 6.1 Core Class & Module Diagram

```mermaid
classDiagram
    class MeshNode {
        -DeviceIdentity identity
        -MeshConfig config
        -PeerTable peers
        -DedupCache dedup
        -TxScheduler scheduler
        -HashMap~DeviceId, NonceGenerator~ nonce_generators
        -HashMap~DeviceId, ReplayWindow~ replay_windows
        -Vec~PendingMessage~ store_and_forward
        +announce(now_ms) MessageId
        +send_direct_message(dest, plaintext, now_ms) Result~MessageId~
        +on_receive_packet(pkt, now_ms, snr) Result~Vec~MeshEvent~~
        +pop_next_tx(now_ms) Option~ScheduledTx~
        +expire_peers(now_ms) Vec~DeviceId~
    }

    class DeviceIdentity {
        -DeviceId device_id
        -SigningKey signing_key
        -StaticSecret x25519_secret
        -String display_name
        +generate(name) DeviceIdentity
        +from_secret_bundle(bundle) DeviceIdentity
        +export_secret_bundle() IdentitySecretBundle
        +public_identity() PublicIdentity
    }

    class MeshPacket {
        +u8 version
        +PacketType packet_type
        +u8 ttl
        +u8 flags
        +DeviceId sender_id
        +DeviceId dest_id
        +MessageId message_id
        +u32 seq_num
        +[u8; 12] nonce
        +Vec~u8~ payload
        +[u8; 64] signature
        +associated_data() Vec~u8~
        +signing_bytes() Vec~u8~
        +sign(identity)
        +verify_signature(pub_key) Result
        +to_bytes() Result~Vec~u8~~
        +from_bytes(bytes) Result~MeshPacket~
    }

    class SessionKeys {
        +[u8; 32] tx_key
        +[u8; 32] rx_key
        +derive(local, peer) Result~SessionKeys~
    }

    class DedupCache {
        -usize capacity
        +check_and_insert(sender, msg_id) bool
        +contains(sender, msg_id) bool
    }

    class TxScheduler {
        -Vec~ScheduledTx~ queue
        -BackoffConfig backoff
        +enqueue_immediate(pkt, prio, now_ms)
        +enqueue_forward(pkt, now_ms)
        +enqueue_ack(pkt, now_ms)
        +pop_ready(now_ms) Option~ScheduledTx~
    }

    MeshNode *-- DeviceIdentity
    MeshNode *-- DedupCache
    MeshNode *-- TxScheduler
    MeshNode ..> MeshPacket : serializes / verifies
    MeshNode ..> SessionKeys : derives per peer
```

### 6.2 Module-by-Module Function Summary

- **`core/src/dedup/mod.rs`**: `DedupCache::new(capacity)`, `check_and_insert(sender, msg_id)`, `contains()`, `len()`, `is_empty()`, `clear()`, internal `compact_if_needed()` keeping deque memory bounded at `<= 4 * capacity`.
- **`core/src/peer/mod.rs`**: `PeerTable::new(timeout_ms)`, `upsert(identity, now_ms, snr_db, hop_count) -> bool`, `get(&DeviceId)`, `list()`, `expire_inactive(now_ms) -> Vec<DeviceId>`.
- **`core/src/scheduler/mod.rs`**: Priority order `Ack (5) > DirectMessage (4) > GroupMessage (3) > Announce (2) > Forward (1)`. When queue reaches `max_queue_len` (128), drops the lowest-priority oldest entry rather than failing.
- **`core/src/storage/mod.rs`**: `StorageBackend` trait with `InMemoryStorage` and atomic write-then-rename `FileStorage`.

---

## 7. UniFFI Cross-Language Bridge (`meshchat-ffi`)

`ffi/src/lib.rs` wraps `MeshNode` in a thread-safe `Mutex<MeshNode>` exposed to Kotlin via UniFFI 0.28 proc-macros (`#[derive(uniffi::Object)]`, `#[uniffi::export]`).

| Kotlin Function (Generated in `meshchat_ffi.kt`) | Rust Implementation | Return Type |
|---|---|---|
| `MeshEngine.newRandom(displayName)` | `MeshEngine::new_random` | `MeshEngine` |
| `MeshEngine.fromSecretJson(secretJson)` | `MeshEngine::from_secret_json` | `MeshEngine` |
| `engine.exportSecretJson()` | `MeshEngine::export_secret_json` | `String` |
| `engine.deviceIdHex()` | `MeshEngine::device_id_hex` | `String` (16 hex) |
| `engine.displayName()` | `MeshEngine::display_name` | `String` |
| `engine.ed25519PublicHex()` | `MeshEngine::ed25519_public_hex` | `String` (64 hex) |
| `engine.announce(nowMs)` | `MeshEngine::announce` | `String` (`MessageId` hex) |
| `engine.sendDirectMedia(destHex, kind, data, nowMs)` | `MeshEngine::send_direct_media` | `String` (`MessageId` hex) |
| `engine.pollTxPacket(nowMs)` | `MeshEngine::poll_tx_packet` | `ByteArray?` |
| `engine.onRxPacket(packetBytes, nowMs)` | `MeshEngine::on_rx_packet` | `List<MeshEventFfi>` |
| `engine.listPeers(nowMs)` | `MeshEngine::list_peers` | `List<PeerInfoFfi>` |

---

## 8. Android BLE GATT Dual-Role Mesh Transport

Location: `android/app/src/main/java/com/meshchat/bluetooth/BluetoothMeshEngine.kt`

### 8.1 Why Pure BLE GATT (and NOT Classic RFCOMM over BLE Scan)?
Android randomizes each phone's BLE MAC address via **Resolvable Private Addresses (RPA)** for privacy. Passing a BLE-scanned `BluetoothDevice` (holding an RPA) into Classic `createInsecureRfcommSocketToServiceRecord` fails on Android because Classic RFCOMM expects the hardware BD_ADDR, not the BLE RPA. By running **pure BLE GATT Server + BLE GATT Client (`BluetoothDevice.TRANSPORT_LE`)**, connections succeed directly against the BLE RPA with **zero pairing dialogs**.

### 8.2 BLE GATT UUIDs & Characteristics

| Role | UUID | Properties / Permissions |
|---|---|---|
| Primary Mesh Service | `7d2e4c10-9a8b-4f3c-b5d1-6e0f2a3b4c5d` | `SERVICE_TYPE_PRIMARY` |
| `CHAR_RX_UUID` (Client → Server) | `7d2e4c11-9a8b-4f3c-b5d1-6e0f2a3b4c5d` | `PROPERTY_WRITE \| PROPERTY_WRITE_NO_RESPONSE` |
| `CHAR_TX_UUID` (Server → Client) | `7d2e4c12-9a8b-4f3c-b5d1-6e0f2a3b4c5d` | `PROPERTY_NOTIFY` + CCCD (`00002902-...`) |

### 8.3 BLE Connection & Transfer Sequence

```mermaid
sequenceDiagram
    participant P1 as Phone 1 (GATT Server + Advertiser)
    participant P2 as Phone 2 (GATT Client + Scanner)

    P1->>P2: BLE Advertisement (Service UUID 7d2e4c10-...)
    P2->>P1: connectGatt(TRANSPORT_LE, autoConnect=false)
    P1-->>P2: STATE_CONNECTED
    P2->>P1: requestMtu(517)
    P1-->>P2: onMtuChanged(mtu=517 -> chunkSize=500B)
    P2->>P1: discoverServices()
    P1-->>P2: onServicesDiscovered (Service + CHAR_RX + CHAR_TX)
    P2->>P1: writeDescriptor(CCCD, ENABLE_NOTIFICATION_VALUE)
    P1-->>P2: onDescriptorWriteRequest (Subscribed!)
    Note over P1,P2: Both sides trigger onNewLinkCb() -> immediate signed Announce!
    P2->>P1: writeCharacteristic(CHAR_RX, [0x01, len(4B), chunk0...])
    P2->>P1: writeCharacteristic(CHAR_RX, [0x02, chunk1...])
    P1->>P2: notifyCharacteristicChanged(CHAR_TX, [0x01, len(4B), chunk0...])
```

### 8.4 Fragmentation & `PacketAssembler` State Machine

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Receiving : FRAME_START (0x01)<br/>Read total_len (4B BE)<br/>Validate 1..=550000
    Receiving --> Receiving : FRAME_CONT (0x02)<br/>Append bytes to ByteArrayOutputStream
    Receiving --> Complete : buf.size >= expectedLen
    Complete --> Idle : Emit exact ByteArray to Rust on_rx_packet()<br/>Reset buffer
    Receiving --> Idle : New FRAME_START resets truncated transfer
```

---

## 9. Text Messaging, QR Profile Sharing & Notifications

| Component | File | Exact Specification |
|---|---|---|
| **Text Messaging** | `MeshViewModel.kt` | UTF-8 text, encrypted replies, reactions, edits, deletions, and read receipts. Current Android client exposes no media picker, recorder, or media player. |
| **QR Profile Sharing** | `ProfileQrAndNotifier.kt` (`QrCodeGenerator`) | Encodes `meshchat://profile?id=<id>&name=<name>&bio=<bio>&pub=<ed25519_pub>` into a 560×560 monochrome `Bitmap` via ZXing `QRCodeWriter`. |
| **Message Notifications** | `ProfileQrAndNotifier.kt` (`MessageNotifier`) | Channel `meshchat_incoming_messages` (`IMPORTANCE_HIGH`, vibration ON). Displays sender name and text preview; tap opens `MainActivity`. |

---

## 10. Android Lifecycle, Threading & State Architecture

```mermaid
flowchart TD
    ACT["MainActivity (Main Thread)"]
    LIFE["ON_RESUME Observer + ACTION_STATE_CHANGED Receiver"]
    PERM{"Bluetooth Perms<br/>& BT Enabled?"}
    DLG["System Permission Dialog /<br/>ACTION_REQUEST_ENABLE Dialog"]
    VM["MeshViewModel (viewModelScope)"]
    FG["MeshForegroundService<br/>(Persistent Notification)"]
    TX["TX Pump Coroutine (Dispatchers.IO)<br/>Polls Rust every 40ms + Re-announce every 8s"]
    BT["BluetoothMeshEngine<br/>(BLE Callbacks + GATT IO)"]
    RUST["Rust MeshEngine (Mutex<MeshNode>)"]
    FLOW["StateFlow<MeshUiState> -> Jetpack Compose UI"]

    ACT --> LIFE
    LIFE --> PERM
    PERM -- "No" --> DLG
    PERM -- "Yes" --> VM
    VM --> FG
    VM --> TX
    TX --> RUST
    TX --> BT
    BT -- "Reassembled MeshPacket" --> RUST
    RUST -- "MeshEventFfi" --> VM
    VM --> FLOW
```

---

## 11. WhatsApp-Style UI Design System & Navigation

### 11.1 Color Palette (`Theme.kt`)

| Token | Hex | Usage |
|---|---|---|
| `Background` | `#0B141A` | Main chat canvas & dark background |
| `TopBar` / `CardSurface` | `#1F2C34` | Top app bar, search pill, settings cards, composer pill |
| `OutgoingBubble` | `#005C4B` | Sent message bubbles |
| `IncomingBubble` | `#202C33` | Received message bubbles |
| `PrimaryAccent` | `#00A884` | Action buttons, FAB, mic/send button, active highlights |
| `ReadTickBlue` | `#53BDEB` | Delivered double-ticks (`✓✓`) upon receiving signed ACK |
| `PrimaryText` / `SecondaryText` | `#E9EDEF` / `#8696A0` | Primary typography & timestamps/subtitles |

### 11.2 Navigation & Back-Button State Machine

```mermaid
stateDiagram-v2
    [*] --> WelcomeSetup : !hasIdentity
    [*] --> ChatsTab : hasIdentity
    WelcomeSetup --> ChatsTab : setupIdentity() completes
    ChatsTab --> NearbyTab : BottomBar / FAB
    ChatsTab --> SettingsTab : BottomBar
    NearbyTab --> ChatsTab : BackHandler / BottomBar
    SettingsTab --> ChatsTab : BackHandler / BottomBar
    ChatsTab --> ChatThread : Tap Peer
    NearbyTab --> ChatThread : Tap Peer
    ChatThread --> ChatsTab : BackHandler / TopBar Back Arrow
        SettingsTab --> Profile : Stable device identity
```

- **Keyboard Handling:** `AndroidManifest.xml` sets `android:windowSoftInputMode="adjustResize"`. `ChatThreadScreen` uses `contentWindowInsets = WindowInsets.statusBars` on `Scaffold` and applies `.navigationBarsPadding().imePadding()` strictly to the inner content column so the `TopAppBar` remains pinned while the bottom composer rises cleanly above the IME.

---

## 12. Automated Test & Verification Matrix

Run all 19 Rust tests with `cargo test --workspace`:

| Test Suite | Test Name | What It Verifies |
|---|---|---|
| `core` unit (10) | `identity_generation_and_wire_roundtrip` | Ed25519 + X25519 generation, `PublicIdentity` wire codec, `IdentitySecretBundle` restore |
| `core` unit | `tampered_device_id_fails_self_consistency` | Self-certifying `DeviceId` rejects spoofed IDs |
| `core` unit | `x25519_hkdf_directional_keys_match_across_peers` | `alice.tx == bob.rx`, `alice.rx == bob.tx`, `tx != rx` |
| `core` unit | `chacha20_poly1305_aead_roundtrip_and_tamper_rejection` | AEAD encrypt/decrypt + AAD & ciphertext tamper rejection |
| `core` unit | `ed25519_sign_and_verify` | Signature verification + tamper failure |
| `core` unit | `replay_window_accepts_out_of_order_and_rejects_replays` | `seq=0`, duplicate, out-of-order within 64, and expired `seq` |
| `core` unit | `packet_roundtrip_and_ttl_decrement_preserves_signature` | Binary v2 codec + mutable `ttl` preserves Ed25519 signature |
| `core` unit | `lru_evicts_least_recently_used_entry` | Bounded LRU eviction order |
| `core` unit | `peer_table_tracks_and_expires_inactive_peers` | Peer tracking + inactivity expiry |
| `core` unit | `scheduler_respects_backoff_and_priority` | Randomized backoff + `Ack > Forward` priority |
| `core/tests/mesh_integration.rs` (5) | `three_node_multihop_discovery_encrypted_dm_and_ack` | `Alice ↔ Bob ↔ Charlie` discovery, E2E DM, relay, and ACK |
| `core/tests/mesh_integration.rs` | `triangle_topology_prevents_infinite_loops_and_enforces_ttl` | Zero infinite loops in cycle + `TTL=1` drop |
| `core/tests/mesh_integration.rs` | `rejects_forged_signatures_and_replay_attacks` | Eve forgery rejected pre-forward; replay rejected by `ReplayWindow` |
| `core/tests/mesh_integration.rs` | `store_and_forward_delivers_when_peer_announces_later` | Offline peer queue flushes automatically on late `Announce` |
| `core/tests/mesh_integration.rs` | `encrypted_group_messaging` | Group key decryption + non-member isolation |
| `core/tests/security_and_perf.rs` (3) | `malformed_and_fuzzed_packets_never_panic_or_authenticate` | 250+ random truncations/bit-flips — 0 panics, 0 accepted |
| `core/tests/security_and_perf.rs` | `five_node_ring_mesh_routing_and_duplicate_storm_terminates_cleanly` | 5-node ring floods cleanly in `<= 5` total transmissions |
| `core/tests/security_and_perf.rs` | `bluetooth_large_encrypted_media_packet_latency` | 200 KB encrypted image serialize/encrypt/verify/decrypt benchmark |
| `ffi/tests/ffi_interop.rs` (1) | `three_phone_bluetooth_multihop_text_image_and_voicenote_e2e_encrypted` | Full UniFFI 3-phone relay of Text + 64 KB Image + 32 KB Voice Note; proves relay Bob cannot read plaintext |

---

## 13. Security Threat Model & Attack Mitigation Matrix

| Threat / Attack Vector | Mitigation in MeshChat |
|---|---|
| **Compromised Intermediate Relay Phone** (attacker inspects RAM or Bluetooth traffic on Phone B) | Direct messages, photos, and voice notes are encrypted end-to-end with `ChaCha20-Poly1305` using `X25519(A, C)` + `HKDF-SHA256`. Phone B only sees routing headers and opaque ciphertext. |
| **Passive BLE Sniffing** | All message payloads are encrypted prior to BLE GATT framing; only public `Announce` identities and routing IDs are visible. |
| **Spoofing / Packet Injection / Mesh Flooding** | Every packet is signed with `Ed25519`. Relay nodes verify the sender's signature **before** forwarding; unauthenticated packets are dropped immediately. |
| **Replay Attacks** | Per-peer 64-slot sliding `ReplayWindow` rejects reused or stale `seq_num` values; `DedupCache` drops duplicate `(sender_id, message_id)` pairs. |
| **Reflection Attacks** | `SessionKeys::derive` uses distinct directional HKDF info labels (`local \|\| peer` vs `peer \|\| local`), so `tx_key != rx_key`. |
| **Infinite Routing Loops** | Bounded LRU `DedupCache` + per-hop `TTL` decrement (max 7 hops). |
| **At-Rest Key Extraction** | Private keys use `ZeroizeOnDrop` in Rust and are encrypted at rest via hardware-backed Android Keystore `AES-256-GCM`. |
| **Scope Limitations** | (1) Routing metadata (`sender_id`, `dest_id`, packet size) is visible to relays for forwarding. (2) RF jamming in the 2.4 GHz BLE band cannot be prevented cryptographically. |

---

## 14. Build, Cross-Compilation & Troubleshooting Playbook

### 14.1 Full Build Commands

```bash
# 1. Run all Rust tests
cargo test --workspace

# 2. Regenerate UniFFI Kotlin bindings (only needed when ffi/src/lib.rs changes)
cargo build -p meshchat-ffi
cargo run -p meshchat-ffi --bin uniffi-bindgen -- generate \
  --library target/debug/libmeshchat_ffi.so \
  --language kotlin \
  --out-dir android/app/src/main/java

# 3. Cross-compile stripped release .so libraries for Android (arm64-v8a & x86_64)
NDK_BIN="$ANDROID_HOME/ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK_BIN/aarch64-linux-android26-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$NDK_BIN/x86_64-linux-android26-clang"

cargo build --release -p meshchat-ffi --lib --target aarch64-linux-android
cargo build --release -p meshchat-ffi --lib --target x86_64-linux-android

cp target/aarch64-linux-android/release/libmeshchat_ffi.so android/app/src/main/jniLibs/arm64-v8a/
cp target/x86_64-linux-android/release/libmeshchat_ffi.so android/app/src/main/jniLibs/x86_64/
"$NDK_BIN/llvm-strip" android/app/src/main/jniLibs/*/libmeshchat_ffi.so

# 4. Build Android APK & copy to Desktop
cd android
gradle :app:assembleDebug --no-daemon
cp app/build/outputs/apk/debug/app-debug.apk ~/Desktop/MeshChat.apk
```

### 14.2 Common Android BLE Troubleshooting
- **Phones on Android 8–11 not finding each other:** Android ≤ 11 requires both **Location permission** AND the system **Location (GPS) toggle** to be ON for BLE scanning to return results.
- **Aggressive OEM Battery Killers (Xiaomi/Oppo/Vivo/Samsung):** Disable battery optimization for MeshChat so `MeshForegroundService` can maintain continuous BLE GATT relay links with the screen off.
- **Identity unavailable after reinstall or app-data loss:** identity reset is intentionally not offered in-app because a new key would make the device appear as a different peer. Current Android Keystore ciphertext is installation-local; there is no supported backup/restore flow yet.

---

## 15. Static Landing Page & GitHub Pages Deployment

The public product site is hosted at <https://ben-slates.github.io/MeshChat/>. It is a **static site**: GitHub Pages serves generated HTML, CSS, JavaScript, and QR/brand graphics directly; there is no application server or site-specific backend. The source uses React, Vite, Tailwind CSS, Framer Motion, Lucide, and `qrcode`, then compiles into static assets in `site/dist/`.

### 15.1 Local Development and Build

```bash
cd site
npm ci
npm run dev       # local Vite development server
npm run build     # production files in site/dist/
npm run preview   # preview the production build locally
```

`site/vite.config.js` sets the base URL to `/MeshChat/`, which is required for a project Pages site. Files in `site/public/` are copied to the root of `dist/`. Do not commit `site/node_modules/` or `site/dist/`; they are ignored and the Pages workflow rebuilds `dist/` from source.

### 15.2 Automatic GitHub Pages Workflow

`.github/workflows/deploy-pages.yml` runs on pushes to `main` that change `site/**` or the workflow itself, and can also be started manually with `workflow_dispatch`. It installs Node.js 22 dependencies with `npm ci`, runs `npm run build`, uploads `site/dist/` as the Pages artifact, and deploys it using the `github-pages` environment. The repository's Pages build source must be set to **GitHub Actions**. Subsequent qualifying pushes deploy automatically.

Check workflow and Pages status with GitHub CLI:

```bash
gh workflow list
gh run list --workflow deploy-pages.yml
gh run view <run-id>
gh api repos/ben-slates/MeshChat/pages
```

### 15.3 Release Downloads

The landing page requests `https://api.github.com/repos/ben-slates/MeshChat/releases/latest` to show the current release tag, release page, APK size, and APK asset URL. Download buttons use the latest release APK asset when available, with `https://github.com/ben-slates/MeshChat/releases/latest/download/meshchat.apk` as the fallback. The QR code encodes the direct APK URL. These network requests belong to the website; they do not change the Android app's offline-only permission model.

### 15.4 Troubleshooting

- **Pages shows an old build:** inspect the latest `deploy-pages.yml` run; only `main` pushes touching `site/**` or the workflow trigger automatic deployment.
- **Blank page or missing assets:** preserve `base: '/MeshChat/'` in Vite and use `import.meta.env.BASE_URL` for root-level public assets.
- **APK details are stale:** the page uses GitHub's public latest-release API; if that API is unavailable, the direct latest-download URL remains the fallback. Confirm the latest release contains an `.apk` asset.

---

## 16. Requested Feature Coverage Audit

This table records the Android implementation found in the repository source, not a feature roadmap or a claim that every item in a product wish list is complete. **Implemented** means there is an Android UI and/or execution path; **Partial** means only a subset exists or the Rust protocol is present without a complete Android flow; **Not implemented** means no user-facing implementation was found during the source scan. Recheck this table when the corresponding code changes.

| Area | Requested capability | Source audit status | Current implementation / gap |
|---|---|---|---|
| Core messaging | One-to-one chat, delivery and read receipts | Implemented | BLE direct messages, ACK state, read-receipt control messages, and chat UI. |
| Core messaging | Specific-member encrypted groups and shared public room | Implemented (with limits) | Create a group from discovered peers; a random group key is sent only to selected members in E2E-encrypted direct invitations. All clients also join the public nearby room. Shared keys can be re-shared and cannot be revoked; create a new group if membership must change. The public room is readable by any MeshChat client. |
| Core messaging | Local message history (SQLite/Room) | Partial | Local messages/media/profiles are encrypted with Android Keystore AES-GCM in a JSON index and encrypted files; this is not SQLite/Room. |
| Core messaging | Typing indicator and nearby/online status | Partial | Nearby discovery and peer last-seen/online-ish states exist; no typing-indicator protocol/UI was found. |
| Core messaging | Reply, edit, delete for both devices, emoji reactions | Partial | Text replies, direct-chat edits/deletes, and six emoji reactions are supported; group chat supports text, replies, and reactions. |
| Core messaging | Local message search | Partial | Chat-list filtering exists; no search within a conversation's message history found. |
| Media and sharing | Images and voice notes over Bluetooth | Removed from Android client | The Android UI, picker, encoder, recorder, player, and microphone permission have been removed. Legacy Rust/FFI packet kinds remain for protocol compatibility and are ignored by the current Android client. |
| Media and sharing | Generic files, transfer progress, resume after disconnect | Not implemented | BLE chunks currently provide packet transfer/reassembly; no file-picker transfer, persisted transfer state, progress/resume protocol found. |
| Media and sharing | Image and voice compression | Removed from Android client | No user-facing photo or voice-note media pipeline remains. |
| Media and sharing | Share contact card or saved GPS location pin | Partial | Text-only profile QR sharing exists; no GPS/location-pin sharing flow found. |
| Discovery and connection | Nearby scan shows usernames/avatars instead of MAC | Implemented | Mesh identity/profile metadata is displayed in nearby/chat UI; Bluetooth addresses are transport internals. |
| Discovery and connection | QR code pairing / identity verification | Partial | QR profile payload and QR generation are implemented; the scan-to-verify/pairing flow is not confirmed by the current UI audit. |
| Discovery and connection | Auto-reconnect to known peers | Partial | BLE scan/connect retries and known peer identity exist; no explicit durable reconnect policy or end-to-end device test documented. |
| Discovery and connection | BLE discovery plus Classic Bluetooth transfer | Partial | Dual-role BLE GATT only; no Classic Bluetooth bulk-transfer transport found. |
| Mesh networking | Multi-hop relay, store-and-forward, hop limit, dedup | Implemented | Rust routing core implements TTL-limited relaying, offline queueing, and bounded deduplication. When the destination is a direct BLE neighbor, text and ACK packets use TTL 1 and are not rebroadcast; otherwise normal mesh forwarding applies. |
| Security and privacy | End-to-end encryption (ECDH, AES-GCM) | Partial | Current core uses X25519/HKDF and ChaCha20-Poly1305 for message AEAD (not AES-GCM); AES-GCM is used for local Android Keystore persistence. |
| Security and privacy | Fingerprint or QR identity verification | Partial | Self-certifying device IDs/public keys and profile QR payload exist; explicit fingerprint-confirmation workflow was not found. |
| Security and privacy | Self-destructing messages and anonymous mode | Not implemented | No expiry timer or no-account/anonymous mode found. |
| Security and privacy | App lock with PIN or biometrics | Partial | Biometric/device-credential lock exists; app-specific PIN setup was not found. |
| Security and privacy | Replay/spoofing protection with counters/signatures | Implemented | Signed identities/packets, replay window, and packet deduplication exist in the Rust core. |
| Security and privacy | Block and mute users locally | Partial | A block-shaped control is present in the chat UI; a persistent block/mute policy that filters inbound messages was not confirmed. |
| Quality of life | Foreground service and local notifications | Implemented | Foreground mesh service and message notifications are implemented. |
| Quality of life | Dark mode, themes, profile photo and status | Partial | True-black ASCII-inspired theme and text bio are present; profile images, multiple themes, and a richer status system are not part of the current client. |
| Quality of life | Stable device identity and contact names | Implemented | Cryptographic keys and the verified device name are fixed at setup; no in-app identity reset or own-name editing is exposed. Contacts can have private local nicknames without changing verified identity. Identity backup/restore is not implemented. |
| Quality of life | Battery optimization settings | Not implemented | No user-facing battery-optimization guidance/intent found. |
| Quality of life | Local backup/export or Bluetooth phone transfer | Not implemented | Identity export is internal to Keystore persistence; no user-driven backup/export/import flow found. |
| Extras | Classroom/event announcement channel | Partial | Broadcast/group primitives exist in Rust; no complete Android announcement-channel UI was found. |
| Extras | SOS broadcast | Not implemented | No SOS feature found. |
| Extras | Offline games | Not implemented | No game implementation found. |
| Extras | Signal-strength/distance indicator | Partial | BLE transport has RSSI-capable scan callbacks, but no approximate-distance display was found. |

### 16.1 Conversation Deletion Added

The chat list supports long-press selection and a WhatsApp-style **View contact / Delete chat** menu. Deletion removes that conversation's messages, unread badge, and locally persisted media on this device; it does not send a deletion command to the other person's device. The chat is hidden from the list until a new message arrives. History remains encrypted at rest and the hidden-chat marker is persisted in the encrypted history index.

Text replies and reactions are available from the message action menu. Replies include a quoted text preview and are delivered in an E2E-encrypted control payload; reactions are limited to 👍, ❤️, 😂, 😮, 😢, and 🙏. Private groups are created with random IDs and keys; the key is sent to selected discovered members via direct-message E2E encryption. Group keys are shared secrets rather than revocable member credentials, so an invited member can share the key outside the app. The Nearby Public room intentionally offers no confidentiality: any MeshChat installation can decrypt its messages.
