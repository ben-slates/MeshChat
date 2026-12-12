//! Cryptographic device identity management (Ed25519 signing + X25519 key agreement).
//!
//! Private key material is never transmitted over the acoustic channel and is zeroized
//! when dropped or exported via `IdentitySecretBytes`.

use crate::error::CoreError;
use ed25519_dalek::{SigningKey, VerifyingKey};
use rand_core::OsRng;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fmt;
use x25519_dalek::{PublicKey as X25519PublicKey, StaticSecret};
use zeroize::{Zeroize, ZeroizeOnDrop};

/// 8-byte self-certifying device identifier derived from SHA-256 of the Ed25519 public key.
#[derive(Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, Deserialize)]
pub struct DeviceId(pub [u8; 8]);

/// Broadcast destination ID (`0xFFFFFFFFFFFFFFFF`).
pub const BROADCAST_ID: DeviceId = DeviceId([0xFF; 8]);

/// Maximum display name length in bytes for compact acoustic announcements.
pub const MAX_DISPLAY_NAME_BYTES: usize = 32;

impl DeviceId {
    /// Derive a self-certifying `DeviceId` from an Ed25519 public key.
    pub fn from_ed25519_public(pub_key: &[u8; 32]) -> Self {
        let mut hasher = Sha256::new();
        hasher.update(b"MeshChat-DeviceId-v1");
        hasher.update(pub_key);
        let hash = hasher.finalize();
        let mut id = [0u8; 8];
        id.copy_from_slice(&hash[..8]);
        Self(id)
    }

    /// True if this ID is the broadcast address.
    pub const fn is_broadcast(&self) -> bool {
        matches!(self.0, [0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF])
    }

    /// Raw 8-byte representation.
    pub const fn as_bytes(&self) -> &[u8; 8] {
        &self.0
    }

    /// Hex string representation (16 lowercase hex chars).
    pub fn to_hex(&self) -> String {
        let mut s = String::with_capacity(16);
        for b in &self.0 {
            use fmt::Write;
            let _ = write!(&mut s, "{b:02x}");
        }
        s
    }
}

impl fmt::Display for DeviceId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.to_hex())
    }
}

impl fmt::Debug for DeviceId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "DeviceId({})", self.to_hex())
    }
}

/// Public identity exchanged during acoustic peer discovery.
/// Contains NO private key material.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PublicIdentity {
    pub device_id: DeviceId,
    pub ed25519_public: [u8; 32],
    pub x25519_public: [u8; 32],
    pub display_name: String,
}

impl PublicIdentity {
    /// Verify that `device_id` matches `ed25519_public` and that the public key is valid.
    pub fn verify_self_consistency(&self) -> Result<VerifyingKey, CoreError> {
        let expected = DeviceId::from_ed25519_public(&self.ed25519_public);
        if self.device_id != expected {
            return Err(CoreError::IdentityMismatch);
        }
        VerifyingKey::from_bytes(&self.ed25519_public)
            .map_err(|e| CoreError::InvalidKey(e.to_string()))
    }

    /// Compact binary encoding for acoustic `Announce` payloads:
    /// `[ed25519_pub(32) || x25519_pub(32) || name_len(1) || name_utf8(0..=32)]`.
    pub fn to_wire_bytes(&self) -> Vec<u8> {
        let name_bytes = self.display_name.as_bytes();
        let name_len = name_bytes.len().min(MAX_DISPLAY_NAME_BYTES);
        let mut out = Vec::with_capacity(65 + name_len);
        out.extend_from_slice(&self.ed25519_public);
        out.extend_from_slice(&self.x25519_public);
        out.push(name_len as u8);
        out.extend_from_slice(&name_bytes[..name_len]);
        out
    }

    /// Decode a `PublicIdentity` from compact wire bytes and derive its self-certifying `DeviceId`.
    pub fn from_wire_bytes(bytes: &[u8]) -> Result<Self, CoreError> {
        if bytes.len() < 65 {
            return Err(CoreError::MalformedPacket(format!(
                "announce payload too short: {} bytes (minimum 65)",
                bytes.len()
            )));
        }
        let mut ed25519_public = [0u8; 32];
        ed25519_public.copy_from_slice(&bytes[0..32]);
        let mut x25519_public = [0u8; 32];
        x25519_public.copy_from_slice(&bytes[32..64]);
        let name_len = bytes[64] as usize;
        if name_len > MAX_DISPLAY_NAME_BYTES || bytes.len() != 65 + name_len {
            return Err(CoreError::MalformedPacket(format!(
                "invalid announce display_name length {name_len} for {} total bytes",
                bytes.len()
            )));
        }
        let display_name = String::from_utf8(bytes[65..65 + name_len].to_vec())
            .map_err(|e| CoreError::MalformedPacket(format!("invalid UTF-8 name: {e}")))?;

        let device_id = DeviceId::from_ed25519_public(&ed25519_public);
        let identity = Self {
            device_id,
            ed25519_public,
            x25519_public,
            display_name,
        };
        identity.verify_self_consistency()?;
        Ok(identity)
    }

    /// Return the X25519 public key wrapper.
    pub fn x25519_key(&self) -> X25519PublicKey {
        X25519PublicKey::from(self.x25519_public)
    }
}

/// Zeroizing container for exporting/importing a device's private identity for local encrypted storage.
#[derive(Clone, Serialize, Deserialize, Zeroize, ZeroizeOnDrop)]
pub struct IdentitySecretBundle {
    pub ed25519_secret: [u8; 32],
    pub x25519_secret: [u8; 32],
    #[zeroize(skip)]
    pub display_name: String,
}

/// Local device cryptographic identity (holds private signing and DH keys).
pub struct DeviceIdentity {
    device_id: DeviceId,
    signing_key: SigningKey,
    x25519_secret: StaticSecret,
    display_name: String,
}

impl DeviceIdentity {
    /// Generate a fresh random device identity using OS CSPRNG (`OsRng`).
    pub fn generate(display_name: impl Into<String>) -> Self {
        let signing_key = SigningKey::generate(&mut OsRng);
        let x25519_secret = StaticSecret::random_from_rng(OsRng);
        let device_id = DeviceId::from_ed25519_public(&signing_key.verifying_key().to_bytes());
        let mut name = display_name.into();
        name.truncate(MAX_DISPLAY_NAME_BYTES);
        Self {
            device_id,
            signing_key,
            x25519_secret,
            display_name: name,
        }
    }

    /// Restore a `DeviceIdentity` from a locally stored `IdentitySecretBundle`.
    pub fn from_secret_bundle(bundle: &IdentitySecretBundle) -> Self {
        let signing_key = SigningKey::from_bytes(&bundle.ed25519_secret);
        let x25519_secret = StaticSecret::from(bundle.x25519_secret);
        let device_id = DeviceId::from_ed25519_public(&signing_key.verifying_key().to_bytes());
        let mut name = bundle.display_name.clone();
        name.truncate(MAX_DISPLAY_NAME_BYTES);
        Self {
            device_id,
            signing_key,
            x25519_secret,
            display_name: name,
        }
    }

    /// Export private key bytes for secure local persistence (e.g. Android Keystore / OS keyring).
    /// NEVER transmit this over the network.
    pub fn export_secret_bundle(&self) -> IdentitySecretBundle {
        IdentitySecretBundle {
            ed25519_secret: self.signing_key.to_bytes(),
            x25519_secret: self.x25519_secret.to_bytes(),
            display_name: self.display_name.clone(),
        }
    }

    /// Local device ID.
    pub const fn device_id(&self) -> DeviceId {
        self.device_id
    }

    /// Public identity safe for acoustic broadcast.
    pub fn public_identity(&self) -> PublicIdentity {
        let x25519_pub = X25519PublicKey::from(&self.x25519_secret);
        PublicIdentity {
            device_id: self.device_id,
            ed25519_public: self.signing_key.verifying_key().to_bytes(),
            x25519_public: x25519_pub.to_bytes(),
            display_name: self.display_name.clone(),
        }
    }

    /// Borrow the Ed25519 signing key.
    pub fn signing_key(&self) -> &SigningKey {
        &self.signing_key
    }

    /// Borrow the X25519 static secret.
    pub fn x25519_secret(&self) -> &StaticSecret {
        &self.x25519_secret
    }

    /// Display name.
    pub fn display_name(&self) -> &str {
        &self.display_name
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn identity_generation_and_wire_roundtrip() {
        let alice = DeviceIdentity::generate("Alice");
        let pub_id = alice.public_identity();
        assert!(pub_id.verify_self_consistency().is_ok());

        let wire = pub_id.to_wire_bytes();
        let parsed = PublicIdentity::from_wire_bytes(&wire).unwrap();
        assert_eq!(parsed, pub_id);

        // Export and restore preserves exact keys and DeviceId.
        let bundle = alice.export_secret_bundle();
        let restored = DeviceIdentity::from_secret_bundle(&bundle);
        assert_eq!(restored.device_id(), alice.device_id());
        assert_eq!(restored.public_identity(), pub_id);
    }

    #[test]
    fn tampered_device_id_fails_self_consistency() {
        let bob = DeviceIdentity::generate("Bob");
        let mut pub_id = bob.public_identity();
        pub_id.device_id.0[0] ^= 0xFF;
        assert!(pub_id.verify_self_consistency().is_err());
    }
}
