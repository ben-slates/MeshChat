# MeshChat Architecture

MeshChat is an offline acoustic mesh messaging system built around a strict separation between DSP, mesh networking, UniFFI bindings, and platform applications.

```
+-------------------------------------------------------------------+
|                           UI LAYER                                |
|  Android (android/: Kotlin + Jetpack Compose, 11 screens)         |
|  Desktop (desktop/app/: Compose Multiplatform, Linux + Windows)   |
+-------------------------------------------------------------------+
|                         UNIFFI FFI LAYER                          |
|  ffi/ (meshchat-ffi: MeshEngine + uniffi-bindgen -> Kotlin JNA)   |
+-------------------------------------------------------------------+
|                       SHARED MESH CORE                            |
|  core/ (meshchat-core: identity, crypto, packet, dedup, peer,     |
|         scheduler, storage, routing, AcousticTransport)           |
+-------------------------------------------------------------------+
|                        ACOUSTIC MODEM                             |
|  modem/ (meshchat-modem: 48 kHz Float32 PCM, chirp matched        |
|          filter, 4-FSK/8-FSK, RS GF(2^8) FEC, CRC-16/CRC-32)      |
+-------------------------------------------------------------------+
|                        AUDIO BACKENDS                             |
|  Android: android/audio (AudioRecord + AudioTrack 48 kHz Float32) |
|  Desktop: desktop/audio (Rust cpal non-blocking TX/RX + CLI)      |
+-------------------------------------------------------------------+
```

## Module Responsibilities

- **`modem/` (`meshchat-modem`)**: Pure Rust, zero-OS-dependency DSP library. Encodes/decodes 48 kHz mono Float32 PCM with Profile A (1–8 kHz) and Profile B (17.5–20 kHz), O(N) streaming synchronization, and Reed-Solomon FEC.
- **`core/` (`meshchat-core`)**: Mesh engine implementing Ed25519/X25519/ChaCha20-Poly1305/HKDF, compact binary versioned packets (excluding mutable TTL from AAD/signatures), LRU deduplication, sliding replay windows, multi-hop TTL forwarding, randomized backoff, acoustic peer discovery, and store-and-forward.
- **`ffi/` (`meshchat-ffi`)**: Thread-safe UniFFI `MeshEngine` object + `uniffi-bindgen` binary generating Kotlin bindings (`meshchat_ffi.kt`) for both `android/app/` and `desktop/app/`.
- **`desktop/audio/` (`meshchat-audio`)**: Native Linux/Windows speaker & microphone I/O via `cpal` with non-blocking callbacks and automatic sample-rate adaptation.
- **`android/`**: Native Android app with `KeystoreIdentityStore` (AES-256-GCM), `MeshForegroundService`, `AcousticAudioEngine`, and all 11 Jetpack Compose screens (zero Wi-Fi/Bluetooth/Internet permissions).
- **`desktop/app/`**: Compose Multiplatform Desktop app for Linux and Windows with matching dark UI, audio device diagnostics, encrypted messaging, and live logs.
