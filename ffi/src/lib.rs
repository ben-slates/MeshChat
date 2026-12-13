//! MeshChat FFI — UniFFI bridge exposing `meshchat-core` for Android Bluetooth multi-hop
//! end-to-end encrypted messaging (Text, Images, and Voice Notes).

uniffi::setup_scaffolding!();

pub use meshchat_core as core;

use meshchat_core::{
    CoreError, DeviceId, DeviceIdentity, IdentitySecretBundle, MeshConfig, MeshEvent, MeshNode,
    MeshPacket,
};
use std::sync::Mutex;
use thiserror::Error;

const MEDIA_TAG_TEXT: u8 = 0x01;
const MEDIA_TAG_IMAGE: u8 = 0x02;
const MEDIA_TAG_VOICE_NOTE: u8 = 0x03;
const MEDIA_TAG_PROFILE: u8 = 0x04;
const MEDIA_TAG_CONTROL: u8 = 0x05;

/// FFI-safe error type bridged to Kotlin exceptions via UniFFI.
#[derive(Debug, Error, uniffi::Error)]
pub enum FfiError {
    #[error("invalid hex identifier: {msg}")]
    InvalidHex { msg: String },
    #[error("serialization error: {msg}")]
    Serialization { msg: String },
    #[error("mesh core error: {msg}")]
    Core { msg: String },
    #[error("internal lock poisoned")]
    LockPoisoned,
}

impl From<CoreError> for FfiError {
    fn from(e: CoreError) -> Self {
        Self::Core { msg: e.to_string() }
    }
}

/// Media payload type encrypted inside ChaCha20-Poly1305 ciphertext.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum MediaKindFfi {
    Text,
    Image,
    VoiceNote,
    Profile,
    Control,
}

impl MediaKindFfi {
    fn tag(self) -> u8 {
        match self {
            Self::Text => MEDIA_TAG_TEXT,
            Self::Image => MEDIA_TAG_IMAGE,
            Self::VoiceNote => MEDIA_TAG_VOICE_NOTE,
            Self::Profile => MEDIA_TAG_PROFILE,
            Self::Control => MEDIA_TAG_CONTROL,
        }
    }
}

fn wrap_media(kind: MediaKindFfi, data: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(1 + data.len());
    out.push(kind.tag());
    out.extend_from_slice(data);
    out
}

fn unwrap_media(plaintext: &[u8]) -> (MediaKindFfi, Vec<u8>) {
    match plaintext.first().copied() {
        Some(MEDIA_TAG_TEXT) => (MediaKindFfi::Text, plaintext[1..].to_vec()),
        Some(MEDIA_TAG_IMAGE) => (MediaKindFfi::Image, plaintext[1..].to_vec()),
        Some(MEDIA_TAG_VOICE_NOTE) => (MediaKindFfi::VoiceNote, plaintext[1..].to_vec()),
        Some(MEDIA_TAG_PROFILE) => (MediaKindFfi::Profile, plaintext[1..].to_vec()),
        Some(MEDIA_TAG_CONTROL) => (MediaKindFfi::Control, plaintext[1..].to_vec()),
        _ => (MediaKindFfi::Text, plaintext.to_vec()),
    }
}

/// Discovered mesh peer metadata (direct Bluetooth neighbor or multi-hop peer).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct PeerInfoFfi {
    pub device_id_hex: String,
    pub display_name: String,
    pub ed25519_pub_hex: String,
    pub last_seen_ms: u64,
    pub hop_count: u8,
}

/// Mesh events emitted to Android UI when Bluetooth packets arrive.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum MeshEventFfi {
    PeerDiscovered {
        device_id_hex: String,
        display_name: String,
        hop_count: u8,
    },
    DirectMessageReceived {
        from_hex: String,
        message_id_hex: String,
        kind: MediaKindFfi,
        data: Vec<u8>,
        hops: u8,
    },
    GroupMessageReceived {
        group_id_hex: String,
        from_hex: String,
        message_id_hex: String,
        kind: MediaKindFfi,
        data: Vec<u8>,
        hops: u8,
    },
    MessageAcknowledged {
        from_hex: String,
        message_id_hex: String,
    },
    PacketForwarded {
        message_id_hex: String,
        remaining_ttl: u8,
    },
}

fn parse_device_id_hex(hex: &str) -> Result<DeviceId, FfiError> {
    let trimmed = hex.trim();
    if trimmed.len() != 16 {
        return Err(FfiError::InvalidHex {
            msg: format!("expected 16 hex chars for DeviceId, got {}", trimmed.len()),
        });
    }
    let mut bytes = [0u8; 8];
    for i in 0..8 {
        bytes[i] = u8::from_str_radix(&trimmed[i * 2..i * 2 + 2], 16).map_err(|e| {
            FfiError::InvalidHex {
                msg: format!("invalid hex byte at {i}: {e}"),
            }
        })?;
    }
    Ok(DeviceId(bytes))
}

fn bytes_to_hex(bytes: &[u8]) -> String {
    let mut s = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        use std::fmt::Write;
        let _ = write!(&mut s, "{b:02x}");
    }
    s
}

/// Thread-safe UniFFI Bluetooth Mesh engine wrapping `MeshNode`.
///
/// Intermediate phones relay opaque binary `MeshPacket` bytes without being able to
/// decrypt `DirectMessage` payloads (end-to-end ChaCha20-Poly1305 with X25519 + HKDF).
#[derive(uniffi::Object)]
pub struct MeshEngine {
    node: Mutex<MeshNode>,
}

#[uniffi::export]
impl MeshEngine {
    /// Create a new MeshChat node with a freshly generated Ed25519 + X25519 identity.
    #[uniffi::constructor]
    pub fn new_random(display_name: String) -> Result<Self, FfiError> {
        let identity = DeviceIdentity::generate(display_name);
        let mut cfg = MeshConfig {
            default_ttl: 7,
            ..MeshConfig::default()
        };
        // Fast backoff for high-speed Bluetooth links (20–80 ms).
        cfg.backoff.min_forward_backoff_ms = 20;
        cfg.backoff.max_forward_backoff_ms = 80;
        cfg.backoff.min_ack_backoff_ms = 10;
        cfg.backoff.max_ack_backoff_ms = 40;
        Ok(Self {
            node: Mutex::new(MeshNode::new(identity, cfg)),
        })
    }

    /// Restore a MeshChat node from an encrypted-at-rest `IdentitySecretBundle` JSON string.
    #[uniffi::constructor]
    pub fn from_secret_json(secret_json: String) -> Result<Self, FfiError> {
        let bundle: IdentitySecretBundle =
            serde_json::from_str(&secret_json).map_err(|e| FfiError::Serialization {
                msg: e.to_string(),
            })?;
        let identity = DeviceIdentity::from_secret_bundle(&bundle);
        let mut cfg = MeshConfig {
            default_ttl: 7,
            ..MeshConfig::default()
        };
        cfg.backoff.min_forward_backoff_ms = 20;
        cfg.backoff.max_forward_backoff_ms = 80;
        cfg.backoff.min_ack_backoff_ms = 10;
        cfg.backoff.max_ack_backoff_ms = 40;
        Ok(Self {
            node: Mutex::new(MeshNode::new(identity, cfg)),
        })
    }

    /// Export private identity bundle as JSON for Android Keystore storage.
    pub fn export_secret_json(&self) -> Result<String, FfiError> {
        let guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        let bundle = guard.identity().export_secret_bundle();
        serde_json::to_string(&bundle).map_err(|e| FfiError::Serialization { msg: e.to_string() })
    }

    pub fn device_id_hex(&self) -> Result<String, FfiError> {
        let guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        Ok(guard.device_id().to_hex())
    }

    pub fn display_name(&self) -> Result<String, FfiError> {
        let guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        Ok(guard.identity().display_name().to_string())
    }

    pub fn ed25519_public_hex(&self) -> Result<String, FfiError> {
        let guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        Ok(bytes_to_hex(
            &guard.identity().public_identity().ed25519_public,
        ))
    }

    /// Queue a signed peer announcement packet for Bluetooth broadcast & multi-hop flooding.
    pub fn announce(&self, now_ms: u64) -> Result<String, FfiError> {
        let mut guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        Ok(guard.announce(now_ms).to_hex())
    }

    /// Join an encrypted group channel.
    pub fn join_group(&self, group_id_hex: String, passphrase: String) -> Result<(), FfiError> {
        let gid = parse_device_id_hex(&group_id_hex)?;
        let mut guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        guard.join_group(gid, passphrase.as_bytes());
        Ok(())
    }

    /// Send an E2E encrypted direct message (Text, Image JPEG, or VoiceNote M4A).
    pub fn send_direct_media(
        &self,
        dest_id_hex: String,
        kind: MediaKindFfi,
        data: Vec<u8>,
        now_ms: u64,
    ) -> Result<String, FfiError> {
        let dest = parse_device_id_hex(&dest_id_hex)?;
        let wrapped = wrap_media(kind, &data);
        let mut guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        let msg_id = guard.send_direct_message(dest, &wrapped, now_ms)?;
        Ok(msg_id.to_hex())
    }

    /// Send an encrypted group message (Text, Image JPEG, or VoiceNote M4A).
    pub fn send_group_media(
        &self,
        group_id_hex: String,
        kind: MediaKindFfi,
        data: Vec<u8>,
        now_ms: u64,
    ) -> Result<String, FfiError> {
        let gid = parse_device_id_hex(&group_id_hex)?;
        let wrapped = wrap_media(kind, &data);
        let mut guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        let msg_id = guard.send_group_message(gid, &wrapped, now_ms)?;
        Ok(msg_id.to_hex())
    }

    /// Pop the next ready outbound binary `MeshPacket` (own message, ACK, Announce, or
    /// multi-hop forwarded packet) to transmit over Bluetooth RFCOMM.
    pub fn poll_tx_packet(&self, now_ms: u64) -> Result<Option<Vec<u8>>, FfiError> {
        let mut guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        let Some(sched) = guard.pop_next_tx(now_ms) else {
            return Ok(None);
        };
        Ok(Some(sched.packet.to_bytes()?))
    }

    /// Feed a raw binary `MeshPacket` received over Bluetooth RFCOMM into the mesh engine.
    ///
    /// - Verifies Ed25519 signature and LRU deduplication
    /// - Decrypts locally if addressed to us (and queues signed ACK)
    /// - Decrements TTL and queues for multi-hop Bluetooth relay if addressed to another node
    pub fn on_rx_packet(
        &self,
        packet_bytes: Vec<u8>,
        now_ms: u64,
    ) -> Result<Vec<MeshEventFfi>, FfiError> {
        let pkt = MeshPacket::from_bytes(&packet_bytes)?;
        let mut guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        let events = guard.on_receive_packet(pkt, now_ms, None)?;
        let mut out = Vec::with_capacity(events.len());
        for ev in events {
            match ev {
                MeshEvent::PeerDiscovered(id) => {
                    let hop_count = guard
                        .peers()
                        .get(&id.device_id)
                        .map(|p| p.hop_count)
                        .unwrap_or(0);
                    out.push(MeshEventFfi::PeerDiscovered {
                        device_id_hex: id.device_id.to_hex(),
                        display_name: id.display_name,
                        hop_count,
                    });
                }
                MeshEvent::DirectMessageReceived {
                    from,
                    message_id,
                    plaintext,
                    hops,
                } => {
                    let (kind, data) = unwrap_media(&plaintext);
                    out.push(MeshEventFfi::DirectMessageReceived {
                        from_hex: from.to_hex(),
                        message_id_hex: message_id.to_hex(),
                        kind,
                        data,
                        hops,
                    });
                }
                MeshEvent::GroupMessageReceived {
                    group_id,
                    from,
                    message_id,
                    plaintext,
                    hops,
                } => {
                    let (kind, data) = unwrap_media(&plaintext);
                    out.push(MeshEventFfi::GroupMessageReceived {
                        group_id_hex: group_id.to_hex(),
                        from_hex: from.to_hex(),
                        message_id_hex: message_id.to_hex(),
                        kind,
                        data,
                        hops,
                    });
                }
                MeshEvent::MessageAcknowledged { from, message_id } => {
                    out.push(MeshEventFfi::MessageAcknowledged {
                        from_hex: from.to_hex(),
                        message_id_hex: message_id.to_hex(),
                    });
                }
                MeshEvent::PacketForwarded {
                    message_id,
                    remaining_ttl,
                } => {
                    out.push(MeshEventFfi::PacketForwarded {
                        message_id_hex: message_id.to_hex(),
                        remaining_ttl,
                    });
                }
            }
        }
        Ok(out)
    }

    /// List all discovered peers (direct and multi-hop).
    pub fn list_peers(&self, now_ms: u64) -> Result<Vec<PeerInfoFfi>, FfiError> {
        let mut guard = self.node.lock().map_err(|_| FfiError::LockPoisoned)?;
        guard.expire_peers(now_ms);
        Ok(guard
            .peers()
            .list()
            .into_iter()
            .map(|r| PeerInfoFfi {
                device_id_hex: r.identity.device_id.to_hex(),
                display_name: r.identity.display_name.clone(),
                ed25519_pub_hex: bytes_to_hex(&r.identity.ed25519_public),
                last_seen_ms: r.last_seen_ms,
                hop_count: r.hop_count,
            })
            .collect())
    }
}
