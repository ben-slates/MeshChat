//! Error types for the MeshChat core mesh engine and cryptography layer.

use thiserror::Error;

/// Errors returned by `meshchat-core` subsystems.
#[derive(Debug, Error)]
pub enum CoreError {
    #[error("invalid packet magic: expected {expected:?}, got {actual:?}")]
    InvalidMagic { expected: [u8; 2], actual: [u8; 2] },

    #[error("unsupported mesh packet version: {0}")]
    UnsupportedVersion(u8),

    #[error("unknown packet type: 0x{0:02x}")]
    UnknownPacketType(u8),

    #[error("malformed packet: {0}")]
    MalformedPacket(String),

    #[error("packet payload too large: {size} bytes exceeds maximum {max} bytes")]
    PayloadTooLarge { size: usize, max: usize },

    #[error("invalid cryptographic key: {0}")]
    InvalidKey(String),

    #[error("digital signature verification failed")]
    InvalidSignature,

    #[error("authenticated decryption failed (tampered or wrong key)")]
    DecryptionFailed,

    #[error("authenticated encryption failed")]
    EncryptionFailed,

    #[error("AEAD nonce counter exhausted; session key rotation required")]
    NonceExhausted,

    #[error("replayed packet detected (seq={seq}, highest={highest})")]
    ReplayDetected { seq: u32, highest: u32 },

    #[error("unknown peer identity: {0}")]
    UnknownPeer(String),

    #[error("identity mismatch: sender_id does not match Ed25519 public key")]
    IdentityMismatch,

    #[error("storage error: {0}")]
    Storage(String),
}
