# MeshChat Mesh Layer Packet Format (v1 — Implemented)

The acoustic link layer ([acoustic-protocol.md](acoustic-protocol.md)) transports opaque binary payloads up to 1,024 bytes. The MeshChat mesh engine (`core/src/packet/mod.rs`) serializes and authenticates versioned binary packets carried inside that payload.

## Versioned Mesh Packet Layout (v1, Big-Endian)

| Offset | Size | Field | Description |
|---|---|---|---|
| 0 | 2 B | `magic` | `0x4D 0x4D` (`"MM"` — MeshChat Mesh) |
| 2 | 1 B | `version` | Protocol version (`0x01`) |
| 3 | 1 B | `packet_type` | `0x01` Announce, `0x02` DirectMessage, `0x03` GroupMessage, `0x04` Ack, `0x05` KeyExchange |
| 4 | 1 B | `ttl` | Remaining hop count (decremented at each forwarder; dropped at `0`) |
| 5 | 1 B | `flags` | Bit 0 (`0x01`): `FLAG_ENCRYPTED` (payload ends with 16-byte Poly1305 tag) |
| 6 | 8 B | `sender_id` | Self-certifying device ID: `SHA-256("MeshChat-DeviceId-v1" \|\| ed25519_pub)[..8]` |
| 14 | 8 B | `dest_id` | Destination `DeviceId`, Group ID, or `0xFFFFFFFFFFFFFFFF` for broadcast |
| 22 | 8 B | `message_id` | Globally unique random 64-bit message ID (LRU deduplication key with `sender_id`) |
| 30 | 4 B | `seq_num` | Per-peer/per-group monotonic sequence number (64-slot sliding replay window) |
| 34 | 12 B | `nonce` | ChaCha20-Poly1305 AEAD nonce (`[4-byte CSPRNG prefix \|\| 8-byte monotonic counter]`) |
| 46 | 2 B | `payload_len` | Length `N` of `payload` in bytes (max 912 bytes so total packet ≤ 1,024 bytes) |
| 48 | `N` B | `payload` | Ciphertext + 16-byte Poly1305 tag (when `FLAG_ENCRYPTED`), or signed control payload |
| `48 + N` | 64 B | `signature` | Ed25519 digital signature by `sender_id` |

## Cryptographic Scope (TTL Exclusion)

Intermediate relay nodes decrement `ttl` by 1 before forwarding. To preserve end-to-end authenticity across multiple hops:

- **ChaCha20-Poly1305 AAD** covers immutable header fields:
  `magic || version || packet_type || flags || sender_id || dest_id || message_id || seq_num || nonce` (47 bytes; excludes mutable `ttl`).
- **Ed25519 Signature** covers:
  `AAD || payload_len_be(2) || payload` (excludes mutable `ttl`).

## Directional Session Key Derivation (X25519 + HKDF-SHA256)

For direct messages between device `A` and device `B`:
1. `shared_secret = X25519(A_priv, B_pub)`
2. `salt = min(A_id, B_id) || max(A_id, B_id)`
3. `A_to_B_key = HKDF-SHA256(salt, shared_secret, "MeshChat-v1-aead:" || A_id || B_id)`
4. `B_to_A_key = HKDF-SHA256(salt, shared_secret, "MeshChat-v1-aead:" || B_id || A_id)`

Distinct directional keys prevent reflection attacks.
