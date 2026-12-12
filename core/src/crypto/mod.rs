//! Authenticated cryptography for MeshChat:
//! - X25519 ECDH key agreement
//! - HKDF-SHA256 directional session key derivation
//! - ChaCha20-Poly1305 AEAD encryption/decryption with Associated Data (AAD)
//! - Nonce generator guaranteeing zero nonce reuse under the same key
//! - Ed25519 digital signatures
//! - Per-peer sliding replay-protection window

use crate::error::CoreError;
use crate::identity::{DeviceId, DeviceIdentity, PublicIdentity};
use chacha20poly1305::{
    aead::{Aead, KeyInit, Payload},
    ChaCha20Poly1305, Key, Nonce,
};
use ed25519_dalek::{Signature, Signer, Verifier, VerifyingKey};
use hkdf::Hkdf;
use rand_core::{OsRng, RngCore};
use sha2::Sha256;
use zeroize::{Zeroize, ZeroizeOnDrop};

/// Size of ChaCha20-Poly1305 nonce in bytes (96 bits).
pub const AEAD_NONCE_LEN: usize = 12;

/// Size of Poly1305 authentication tag in bytes (128 bits).
pub const AEAD_TAG_LEN: usize = 16;

/// Size of Ed25519 signature in bytes.
pub const SIGNATURE_LEN: usize = 64;

/// Directional ChaCha20-Poly1305 session keys established via X25519 + HKDF-SHA256.
///
/// Separate keys are derived for `tx_key` (local -> peer) and `rx_key` (peer -> local)
/// so that reflection attacks cannot replay a node's own ciphertext back to it.
#[derive(Clone, Zeroize, ZeroizeOnDrop)]
pub struct SessionKeys {
    pub tx_key: [u8; 32],
    pub rx_key: [u8; 32],
}

impl SessionKeys {
    /// Derive directional session keys between `local` and `peer`.
    pub fn derive(local: &DeviceIdentity, peer: &PublicIdentity) -> Result<Self, CoreError> {
        peer.verify_self_consistency()?;
        let shared = local.x25519_secret().diffie_hellman(&peer.x25519_key());

        // Sort device IDs for canonical HKDF salt so both sides derive the exact same PRK.
        let local_id = local.device_id();
        let peer_id = peer.device_id;
        let mut salt = [0u8; 16];
        if local_id <= peer_id {
            salt[..8].copy_from_slice(local_id.as_bytes());
            salt[8..].copy_from_slice(peer_id.as_bytes());
        } else {
            salt[..8].copy_from_slice(peer_id.as_bytes());
            salt[8..].copy_from_slice(local_id.as_bytes());
        }

        let hk = Hkdf::<Sha256>::new(Some(&salt), shared.as_bytes());

        let mut tx_info = Vec::with_capacity(32);
        tx_info.extend_from_slice(b"MeshChat-v1-aead:");
        tx_info.extend_from_slice(local_id.as_bytes());
        tx_info.extend_from_slice(peer_id.as_bytes());

        let mut rx_info = Vec::with_capacity(32);
        rx_info.extend_from_slice(b"MeshChat-v1-aead:");
        rx_info.extend_from_slice(peer_id.as_bytes());
        rx_info.extend_from_slice(local_id.as_bytes());

        let mut tx_key = [0u8; 32];
        let mut rx_key = [0u8; 32];
        hk.expand(&tx_info, &mut tx_key)
            .map_err(|_| CoreError::EncryptionFailed)?;
        hk.expand(&rx_info, &mut rx_key)
            .map_err(|_| CoreError::EncryptionFailed)?;

        Ok(Self { tx_key, rx_key })
    }
}

/// Nonce generator combining a 32-bit CSPRNG session prefix with a strictly monotonic
/// 64-bit counter (`[prefix(4) || counter_be(8)]`), guaranteeing no nonce is ever reused
/// with the same key.
#[derive(Debug, Clone)]
pub struct NonceGenerator {
    prefix: [u8; 4],
    counter: u64,
}

impl NonceGenerator {
    /// Create a new nonce generator with a fresh CSPRNG prefix.
    pub fn new() -> Self {
        let mut prefix = [0u8; 4];
        OsRng.fill_bytes(&mut prefix);
        Self { prefix, counter: 1 }
    }

    /// Generate the next unique 12-byte AEAD nonce.
    pub fn next_nonce(&mut self) -> Result<[u8; AEAD_NONCE_LEN], CoreError> {
        if self.counter == u64::MAX {
            return Err(CoreError::NonceExhausted);
        }
        let mut nonce = [0u8; AEAD_NONCE_LEN];
        nonce[0..4].copy_from_slice(&self.prefix);
        nonce[4..12].copy_from_slice(&self.counter.to_be_bytes());
        self.counter += 1;
        Ok(nonce)
    }
}

impl Default for NonceGenerator {
    fn default() -> Self {
        Self::new()
    }
}

/// Encrypt `plaintext` with ChaCha20-Poly1305 using `key`, `nonce`, and associated data `aad`.
/// Returns `ciphertext || poly1305_tag(16)`.
pub fn encrypt_aead(
    key: &[u8; 32],
    nonce: &[u8; AEAD_NONCE_LEN],
    plaintext: &[u8],
    aad: &[u8],
) -> Result<Vec<u8>, CoreError> {
    let cipher = ChaCha20Poly1305::new(Key::from_slice(key));
    cipher
        .encrypt(
            Nonce::from_slice(nonce),
            Payload {
                msg: plaintext,
                aad,
            },
        )
        .map_err(|_| CoreError::EncryptionFailed)
}

/// Decrypt `ciphertext_and_tag` with ChaCha20-Poly1305 using `key`, `nonce`, and `aad`.
pub fn decrypt_aead(
    key: &[u8; 32],
    nonce: &[u8; AEAD_NONCE_LEN],
    ciphertext_and_tag: &[u8],
    aad: &[u8],
) -> Result<Vec<u8>, CoreError> {
    if ciphertext_and_tag.len() < AEAD_TAG_LEN {
        return Err(CoreError::DecryptionFailed);
    }
    let cipher = ChaCha20Poly1305::new(Key::from_slice(key));
    cipher
        .decrypt(
            Nonce::from_slice(nonce),
            Payload {
                msg: ciphertext_and_tag,
                aad,
            },
        )
        .map_err(|_| CoreError::DecryptionFailed)
}

/// Sign `message` with the device's Ed25519 private key.
pub fn sign_bytes(identity: &DeviceIdentity, message: &[u8]) -> [u8; SIGNATURE_LEN] {
    identity.signing_key().sign(message).to_bytes()
}

/// Verify an Ed25519 signature using a 32-byte public key.
pub fn verify_signature(
    ed25519_public: &[u8; 32],
    message: &[u8],
    signature_bytes: &[u8; SIGNATURE_LEN],
) -> Result<(), CoreError> {
    let verifying_key = VerifyingKey::from_bytes(ed25519_public)
        .map_err(|e| CoreError::InvalidKey(e.to_string()))?;
    let sig = Signature::from_bytes(signature_bytes);
    verifying_key
        .verify(message, &sig)
        .map_err(|_| CoreError::InvalidSignature)
}

/// Derive a 32-byte symmetric ChaCha20-Poly1305 key from a group passphrase/secret via HKDF-SHA256.
pub fn derive_group_key(group_id: DeviceId, shared_secret: &[u8]) -> [u8; 32] {
    let hk = Hkdf::<Sha256>::new(Some(group_id.as_bytes()), shared_secret);
    let mut key = [0u8; 32];
    hk.expand(b"MeshChat-v1-group-aead", &mut key)
        .expect("32 bytes is valid HKDF-SHA256 output length");
    key
}

/// 64-slot sliding replay-protection window for per-peer sequence numbers (1-based).
///
/// Accepts strictly newer sequence numbers and unseen out-of-order packets within the
/// last 64 sequence numbers; rejects duplicates (`seq == 0`, already seen, or older than window).
#[derive(Debug, Clone, Default)]
pub struct ReplayWindow {
    highest_seq: u32,
    bitmap: u64,
}

impl ReplayWindow {
    /// Create an empty replay window.
    pub fn new() -> Self {
        Self::default()
    }

    /// Check and record `seq`. Returns `Ok(())` if fresh, or `Err(CoreError::ReplayDetected)` if replayed.
    pub fn check_and_record(&mut self, seq: u32) -> Result<(), CoreError> {
        if seq == 0 {
            return Err(CoreError::ReplayDetected {
                seq,
                highest: self.highest_seq,
            });
        }
        if seq > self.highest_seq {
            let shift = seq - self.highest_seq;
            if shift >= 64 {
                self.bitmap = 1;
            } else {
                self.bitmap = (self.bitmap << shift) | 1;
            }
            self.highest_seq = seq;
            Ok(())
        } else {
            let diff = self.highest_seq - seq;
            if diff >= 64 {
                return Err(CoreError::ReplayDetected {
                    seq,
                    highest: self.highest_seq,
                });
            }
            let mask = 1u64 << diff;
            if (self.bitmap & mask) != 0 {
                return Err(CoreError::ReplayDetected {
                    seq,
                    highest: self.highest_seq,
                });
            }
            self.bitmap |= mask;
            Ok(())
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn x25519_hkdf_directional_keys_match_across_peers() {
        let alice = DeviceIdentity::generate("Alice");
        let bob = DeviceIdentity::generate("Bob");

        let alice_sess = SessionKeys::derive(&alice, &bob.public_identity()).unwrap();
        let bob_sess = SessionKeys::derive(&bob, &alice.public_identity()).unwrap();

        assert_eq!(alice_sess.tx_key, bob_sess.rx_key);
        assert_eq!(alice_sess.rx_key, bob_sess.tx_key);
        assert_ne!(alice_sess.tx_key, alice_sess.rx_key);
    }

    #[test]
    fn chacha20_poly1305_aead_roundtrip_and_tamper_rejection() {
        let alice = DeviceIdentity::generate("Alice");
        let bob = DeviceIdentity::generate("Bob");
        let alice_sess = SessionKeys::derive(&alice, &bob.public_identity()).unwrap();
        let bob_sess = SessionKeys::derive(&bob, &alice.public_identity()).unwrap();

        let mut nonces = NonceGenerator::new();
        let nonce = nonces.next_nonce().unwrap();
        let aad = b"mesh-header-aad";
        let plaintext = b"Secret offline acoustic message";

        let mut ct = encrypt_aead(&alice_sess.tx_key, &nonce, plaintext, aad).unwrap();
        let pt = decrypt_aead(&bob_sess.rx_key, &nonce, &ct, aad).unwrap();
        assert_eq!(pt, plaintext);

        // Tampering with AAD fails authentication.
        assert!(decrypt_aead(&bob_sess.rx_key, &nonce, &ct, b"wrong-aad").is_err());

        // Tampering with ciphertext fails authentication.
        ct[0] ^= 0x01;
        assert!(decrypt_aead(&bob_sess.rx_key, &nonce, &ct, aad).is_err());
    }

    #[test]
    fn ed25519_sign_and_verify() {
        let alice = DeviceIdentity::generate("Alice");
        let msg = b"packet bytes to authenticate";
        let sig = sign_bytes(&alice, msg);
        assert!(verify_signature(&alice.public_identity().ed25519_public, msg, &sig).is_ok());

        let mut tampered = msg.to_vec();
        tampered[0] ^= 0xFF;
        assert!(verify_signature(&alice.public_identity().ed25519_public, &tampered, &sig).is_err());
    }

    #[test]
    fn replay_window_accepts_out_of_order_and_rejects_replays() {
        let mut rw = ReplayWindow::new();
        assert!(rw.check_and_record(0).is_err());
        assert!(rw.check_and_record(5).is_ok());
        assert!(rw.check_and_record(3).is_ok()); // out-of-order within window
        assert!(rw.check_and_record(5).is_err()); // duplicate
        assert!(rw.check_and_record(3).is_err()); // duplicate
        assert!(rw.check_and_record(70).is_ok());
        assert!(rw.check_and_record(4).is_err()); // outside 64-packet window
    }
}
