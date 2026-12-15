//! Compact versioned binary mesh packet format, serialization, deserialization,
//! AAD construction, and Ed25519 signing/verification.
//!
//! Wire layout (big-endian):
//! - `[0..2]`   magic (`"MM"` = `[0x4D, 0x4D]`)
//! - `[2]`      version (`2`)
//! - `[3]`      packet_type (`1..=5`)
//! - `[4]`      ttl (mutable per hop; excluded from AAD and Ed25519 signature)
//! - `[5]`      flags (`0x01` = encrypted payload with 16-byte Poly1305 tag)
//! - `[6..14]`  sender_id (8 bytes)
//! - `[14..22]` dest_id (8 bytes)
//! - `[22..30]` message_id (8 bytes)
//! - `[30..34]` seq_num (u32)
//! - `[34..46]` nonce (12 bytes)
//! - `[46..50]` payload_len (u32, up to 512 KB for images & voice notes over Bluetooth)
//! - `[50..50+N]` payload (for encrypted packets: ciphertext || 16-byte Poly1305 tag)
//! - `[50+N..114+N]` ed25519 signature (64 bytes)

use crate::crypto::{sign_bytes, verify_signature, AEAD_NONCE_LEN, AEAD_TAG_LEN, SIGNATURE_LEN};
use crate::error::CoreError;
use crate::identity::{DeviceId, DeviceIdentity};
use rand_core::{OsRng, RngCore};
use serde::{Deserialize, Serialize};
use std::fmt;

/// Mesh packet magic bytes ("MM").
pub const MESH_MAGIC: [u8; 2] = [0x4D, 0x4D];

/// Mesh packet protocol version 2 (u32 payload length supporting encrypted images & voice notes).
pub const MESH_VERSION: u8 = 2;

/// Fixed header size in bytes (before payload and signature).
pub const MESH_HEADER_LEN: usize = 50;

/// Maximum payload length in bytes (512 KiB — supports compressed images & voice notes over Bluetooth).
pub const MAX_MESH_PAYLOAD_BYTES: usize = 512 * 1024;

/// Packet flag indicating payload is ChaCha20-Poly1305 encrypted (`ciphertext || 16B tag`).
pub const FLAG_ENCRYPTED: u8 = 0x01;
/// Direct-only delivery: packet TTL is one and relays must not rebroadcast it.
pub const FLAG_DIRECT_ONLY: u8 = 0x02;

/// Default multi-hop TTL.
pub const DEFAULT_TTL: u8 = 5;

/// 8-byte globally unique random message identifier.
#[derive(Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, Deserialize)]
pub struct MessageId(pub [u8; 8]);

impl MessageId {
    /// Generate a cryptographically random 64-bit message ID.
    pub fn random() -> Self {
        let mut bytes = [0u8; 8];
        OsRng.fill_bytes(&mut bytes);
        Self(bytes)
    }

    pub const fn as_bytes(&self) -> &[u8; 8] {
        &self.0
    }

    pub fn to_hex(&self) -> String {
        let mut s = String::with_capacity(16);
        for b in &self.0 {
            use fmt::Write;
            let _ = write!(&mut s, "{b:02x}");
        }
        s
    }
}

impl fmt::Display for MessageId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.to_hex())
    }
}

impl fmt::Debug for MessageId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "MessageId({})", self.to_hex())
    }
}

/// Mesh packet types.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum PacketType {
    /// Acoustic peer presence announcement carrying `PublicIdentity`.
    Announce = 0x01,
    /// End-to-end encrypted direct message between two peers.
    DirectMessage = 0x02,
    /// Group message encrypted with a shared group key.
    GroupMessage = 0x03,
    /// Delivery acknowledgement carrying the acknowledged `MessageId` (8 bytes).
    Ack = 0x04,
    /// Explicit key-exchange / session refresh handshake.
    KeyExchange = 0x05,
}

impl PacketType {
    pub fn from_u8(v: u8) -> Result<Self, CoreError> {
        match v {
            0x01 => Ok(Self::Announce),
            0x02 => Ok(Self::DirectMessage),
            0x03 => Ok(Self::GroupMessage),
            0x04 => Ok(Self::Ack),
            0x05 => Ok(Self::KeyExchange),
            other => Err(CoreError::UnknownPacketType(other)),
        }
    }
}

/// Versioned MeshChat network packet.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MeshPacket {
    pub version: u8,
    pub packet_type: PacketType,
    pub ttl: u8,
    pub flags: u8,
    pub sender_id: DeviceId,
    pub dest_id: DeviceId,
    pub message_id: MessageId,
    pub seq_num: u32,
    pub nonce: [u8; AEAD_NONCE_LEN],
    /// For encrypted packets (`flags & FLAG_ENCRYPTED != 0`), holds `ciphertext || poly1305_tag(16)`.
    pub payload: Vec<u8>,
    pub signature: [u8; SIGNATURE_LEN],
}

impl MeshPacket {
    /// True if `FLAG_ENCRYPTED` is set on this packet.
    pub const fn is_encrypted(&self) -> bool {
        (self.flags & FLAG_ENCRYPTED) != 0
    }

    /// Build the canonical immutable header bytes used as ChaCha20-Poly1305 AAD.
    /// Excludes mutable `ttl` so multi-hop TTL decrements preserve AEAD integrity.
    pub fn associated_data(&self) -> Vec<u8> {
        let mut aad = Vec::with_capacity(47);
        aad.extend_from_slice(&MESH_MAGIC);
        aad.push(self.version);
        aad.push(self.packet_type as u8);
        aad.push(self.flags);
        aad.extend_from_slice(self.sender_id.as_bytes());
        aad.extend_from_slice(self.dest_id.as_bytes());
        aad.extend_from_slice(self.message_id.as_bytes());
        aad.extend_from_slice(&self.seq_num.to_be_bytes());
        aad.extend_from_slice(&self.nonce);
        aad
    }

    /// Build the exact byte string signed by Ed25519:
    /// `associated_data() || payload_len_be(4) || payload`.
    /// Excludes mutable `ttl` so intermediate hops can decrement `ttl` without invalidating
    /// the originator's digital signature.
    pub fn signing_bytes(&self) -> Vec<u8> {
        let aad = self.associated_data();
        let mut buf = Vec::with_capacity(aad.len() + 4 + self.payload.len());
        buf.extend_from_slice(&aad);
        buf.extend_from_slice(&(self.payload.len() as u32).to_be_bytes());
        buf.extend_from_slice(&self.payload);
        buf
    }

    /// Sign this packet in place with `identity`'s Ed25519 private key.
    pub fn sign(&mut self, identity: &DeviceIdentity) {
        let msg = self.signing_bytes();
        self.signature = sign_bytes(identity, &msg);
    }

    /// Verify this packet's Ed25519 signature against `ed25519_public`.
    pub fn verify_signature(&self, ed25519_public: &[u8; 32]) -> Result<(), CoreError> {
        let msg = self.signing_bytes();
        verify_signature(ed25519_public, &msg, &self.signature)
    }

    /// Serialize packet to compact binary wire bytes.
    pub fn to_bytes(&self) -> Result<Vec<u8>, CoreError> {
        if self.payload.len() > MAX_MESH_PAYLOAD_BYTES {
            return Err(CoreError::PayloadTooLarge {
                size: self.payload.len(),
                max: MAX_MESH_PAYLOAD_BYTES,
            });
        }
        if self.is_encrypted() && self.payload.len() < AEAD_TAG_LEN {
            return Err(CoreError::MalformedPacket(
                "encrypted packet payload shorter than 16-byte authentication tag".into(),
            ));
        }

        let mut out = Vec::with_capacity(MESH_HEADER_LEN + self.payload.len() + SIGNATURE_LEN);
        out.extend_from_slice(&MESH_MAGIC);
        out.push(self.version);
        out.push(self.packet_type as u8);
        out.push(self.ttl);
        out.push(self.flags);
        out.extend_from_slice(self.sender_id.as_bytes());
        out.extend_from_slice(self.dest_id.as_bytes());
        out.extend_from_slice(self.message_id.as_bytes());
        out.extend_from_slice(&self.seq_num.to_be_bytes());
        out.extend_from_slice(&self.nonce);
        out.extend_from_slice(&(self.payload.len() as u32).to_be_bytes());
        out.extend_from_slice(&self.payload);
        out.extend_from_slice(&self.signature);
        Ok(out)
    }

    /// Deserialize a `MeshPacket` from compact binary wire bytes.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, CoreError> {
        let min_len = MESH_HEADER_LEN + SIGNATURE_LEN;
        if bytes.len() < min_len {
            return Err(CoreError::MalformedPacket(format!(
                "packet too short: {} bytes (minimum {min_len})",
                bytes.len()
            )));
        }

        let magic = [bytes[0], bytes[1]];
        if magic != MESH_MAGIC {
            return Err(CoreError::InvalidMagic {
                expected: MESH_MAGIC,
                actual: magic,
            });
        }

        let version = bytes[2];
        if version != MESH_VERSION {
            return Err(CoreError::UnsupportedVersion(version));
        }

        let packet_type = PacketType::from_u8(bytes[3])?;
        let ttl = bytes[4];
        let flags = bytes[5];

        let mut sender_id = [0u8; 8];
        sender_id.copy_from_slice(&bytes[6..14]);
        let mut dest_id = [0u8; 8];
        dest_id.copy_from_slice(&bytes[14..22]);
        let mut message_id = [0u8; 8];
        message_id.copy_from_slice(&bytes[22..30]);
        let seq_num = u32::from_be_bytes([bytes[30], bytes[31], bytes[32], bytes[33]]);
        let mut nonce = [0u8; AEAD_NONCE_LEN];
        nonce.copy_from_slice(&bytes[34..46]);
        let payload_len = u32::from_be_bytes([bytes[46], bytes[47], bytes[48], bytes[49]]) as usize;

        if payload_len > MAX_MESH_PAYLOAD_BYTES {
            return Err(CoreError::PayloadTooLarge {
                size: payload_len,
                max: MAX_MESH_PAYLOAD_BYTES,
            });
        }

        let expected_total = MESH_HEADER_LEN + payload_len + SIGNATURE_LEN;
        if bytes.len() != expected_total {
            return Err(CoreError::MalformedPacket(format!(
                "packet length mismatch: header declares {expected_total} bytes, got {}",
                bytes.len()
            )));
        }

        let payload = bytes[50..50 + payload_len].to_vec();
        let mut signature = [0u8; SIGNATURE_LEN];
        signature.copy_from_slice(&bytes[50 + payload_len..expected_total]);

        let pkt = Self {
            version,
            packet_type,
            ttl,
            flags,
            sender_id: DeviceId(sender_id),
            dest_id: DeviceId(dest_id),
            message_id: MessageId(message_id),
            seq_num,
            nonce,
            payload,
            signature,
        };

        if pkt.is_encrypted() && pkt.payload.len() < AEAD_TAG_LEN {
            return Err(CoreError::MalformedPacket(
                "encrypted flag set but payload shorter than 16-byte Poly1305 tag".into(),
            ));
        }

        Ok(pkt)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::identity::BROADCAST_ID;

    #[test]
    fn packet_roundtrip_and_ttl_decrement_preserves_signature() {
        let alice = DeviceIdentity::generate("Alice");
        let mut pkt = MeshPacket {
            version: MESH_VERSION,
            packet_type: PacketType::Announce,
            ttl: 5,
            flags: 0,
            sender_id: alice.device_id(),
            dest_id: BROADCAST_ID,
            message_id: MessageId::random(),
            seq_num: 1,
            nonce: [0u8; AEAD_NONCE_LEN],
            payload: alice.public_identity().to_wire_bytes(),
            signature: [0u8; SIGNATURE_LEN],
        };
        pkt.sign(&alice);

        let wire = pkt.to_bytes().unwrap();
        let mut decoded = MeshPacket::from_bytes(&wire).unwrap();
        assert_eq!(decoded, pkt);
        assert!(decoded
            .verify_signature(&alice.public_identity().ed25519_public)
            .is_ok());

        // Intermediate hop decrements TTL — signature MUST still verify!
        decoded.ttl -= 1;
        assert!(decoded
            .verify_signature(&alice.public_identity().ed25519_public)
            .is_ok());

        // Tampering with destination invalidates signature.
        decoded.dest_id.0[0] ^= 0x01;
        assert!(decoded
            .verify_signature(&alice.public_identity().ed25519_public)
            .is_err());
    }
}
