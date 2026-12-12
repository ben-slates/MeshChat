# MeshChat Security Architecture & Threat Model

## Implemented Cryptographic Primitives (`core/src/crypto/` & `core/src/identity/`)
- **Authenticated Encryption:** `ChaCha20-Poly1305` (`chacha20poly1305` 0.10) with Associated Data (AAD covering all immutable header fields)
- **Digital Signatures:** `Ed25519` (`ed25519-dalek` 2.1) covering immutable header + payload length + ciphertext/payload
- **Key Agreement:** `X25519` (`x25519-dalek` 2.0) static Diffie-Hellman between self-certifying device identities
- **Key Derivation:** `HKDF-SHA256` (`hkdf` 0.12 + `sha2` 0.10) deriving distinct directional `tx_key` and `rx_key` per peer pair to prevent reflection attacks
- **Nonce Uniqueness:** `NonceGenerator` combines a 32-bit OS CSPRNG session prefix with a strictly monotonic 64-bit counter (`[prefix(4) || counter_be(8)]`), guaranteeing no nonce is ever reused under the same key
- **Memory Hygiene:** `ZeroizeOnDrop` on `SessionKeys` and `IdentitySecretBundle`; private keys are never serialized in `PublicIdentity` or wire packets
- **Replay Protection:** Per-peer 64-slot sliding `ReplayWindow` (`seq_num`) plus bounded LRU `DedupCache` keyed by `(sender_id, message_id)`
- **Pre-Forward Authentication:** Relay nodes verify the sender's Ed25519 signature before forwarding packets across the mesh (configurable via `MeshConfig::require_verified_sender_to_forward`, enabled by default)

## Threat Model & Acoustic-Specific Limitations
1. **Passive Eavesdropping:** Acoustic transmissions propagate omnidirectionally through air. Direct messages are encrypted end-to-end with ChaCha20-Poly1305; intermediate relays cannot read message contents.
2. **Active Injection & Replay:** An attacker with a speaker can replay recorded waveforms or inject forged frames. Defended by Ed25519 signatures, AAD binding, per-peer sliding replay windows, and LRU deduplication.
3. **Denial of Service (Acoustic Jamming):** Sound channels are inherently susceptible to loud broadband or in-band noise. Reed-Solomon FEC mitigates transient noise bursts, while sustained jamming cannot be prevented cryptographically.
4. **Forward Secrecy:** Current v1 sessions use static X25519 identity keys for zero-RTT offline acoustic messaging (critical when acoustic round-trips take several seconds). Future protocol versions can layer ephemeral ratchet handshakes (`PacketType::KeyExchange`) for post-compromise forward secrecy.
5. **Local Key Storage:** `IdentitySecretBundle` should be wrapped with Android Keystore on Android and OS keyring / encrypted disk storage on Desktop.
