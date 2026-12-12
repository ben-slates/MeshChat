# MeshChat Development Status (Bluetooth-Only Android Mesh)

**Last Updated:** 2026-12-12  
**Status:** Pure Bluetooth-Only Offline Multi-Hop Mesh (All acoustic/sound modem and desktop code removed)

## Active Modules
- `core/` (`meshchat-core`): Ed25519 + X25519 + HKDF-SHA256 + ChaCha20-Poly1305 AEAD, v2 binary packets (up to 512 KB for photos & voice notes), LRU dedup, 64-slot replay window, multi-hop TTL routing, store-and-forward.
- `ffi/` (`meshchat-ffi`): UniFFI 0.28 Kotlin bindings (`MeshEngine` + `MediaKindFfi::Text/Image/VoiceNote`).
- `android/`: Pure Bluetooth-Only Android app (`BluetoothMeshEngine.kt`, `MeshForegroundService.kt`, `MediaHelpers.kt`, `KeystoreIdentityStore.kt`, 3-tab Jetpack Compose UI, adaptive vector/SVG icon).
- Output APK: `/home/ben/Desktop/MeshChat.apk`
