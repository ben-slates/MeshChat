# MeshChat Security Architecture & Threat Model

This document describes the implemented Android BLE mesh. For vulnerability reporting and release support, see the repository-level [`SECURITY.md`](../SECURITY.md).

## Implemented Protections

- **Authenticated encryption:** `ChaCha20-Poly1305` with associated data binding immutable packet-header fields.
- **Identity and signatures:** Static `X25519` device identities derive directional message keys; `Ed25519` signs mesh packets and peer announcements.
- **Key derivation and nonces:** `HKDF-SHA256` derives directional keys. Nonces use a random session prefix and monotonic counter.
- **Replay and duplicate defense:** Per-peer sliding replay windows and bounded LRU packet deduplication.
- **Relay authentication:** Mesh relays verify packet signatures before forwarding, enabled by default.
- **Local storage:** The Android identity bundle and local chat history are encrypted using AES-GCM with keys held by Android Keystore.
- **Direct delivery:** When a destination is a directly discovered BLE neighbor, direct messages and acknowledgements use TTL 1 and are not rebroadcast. Otherwise packets use bounded multi-hop forwarding.

## Threat Model and Limitations

1. **Passive BLE interception:** Direct messages are encrypted end-to-end; relays forward ciphertext and cannot decrypt it. BLE traffic metadata, device identifiers, timing, and packet sizes may still be observable.
2. **Forged packets and replay:** Ed25519 verification, authenticated encryption, replay windows, and deduplication mitigate forged or repeated packets. These controls do not prevent radio jamming or all resource-exhaustion attacks.
3. **Static identity keys:** The current design does not provide a forward-secret ratchet. Compromise of a private identity key may expose messages protected by the corresponding static key agreement. Avoid claiming Signal-style forward secrecy.
4. **Private groups:** Group payloads use a shared secret. Invitations deliver that secret through E2E-encrypted direct messages, but members can re-share it and individual membership cannot be revoked. Creating a new group/key is required to change membership.
5. **Nearby Public room:** Its key is intentionally common to every MeshChat installation. It is not confidential; do not send sensitive information there.
6. **Local identity recovery:** The identity and verified device name are fixed at creation; the identity is Keystore-sealed, cannot be reset in-app, and currently has no supported backup/restore flow. Clearing app data or uninstalling may permanently lose it.
7. **Proximity:** A peer shown in the mesh may be reached through relays. BLE discovery is not proof of physical distance or a person's identity; verify the displayed public-key fingerprint out of band when that matters.
