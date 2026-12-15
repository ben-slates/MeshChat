//! MeshChat Core — Shared Rust Bluetooth multi-hop mesh networking, identity, and cryptography engine.

pub mod crypto;
pub mod dedup;
pub mod error;
pub mod identity;
pub mod packet;
pub mod peer;
pub mod routing;
pub mod scheduler;
pub mod storage;

pub use error::CoreError;
pub use identity::{DeviceId, DeviceIdentity, IdentitySecretBundle, PublicIdentity, BROADCAST_ID};
pub use packet::{
    MeshPacket, MessageId, PacketType, DEFAULT_TTL, FLAG_DIRECT_ONLY, FLAG_ENCRYPTED, MESH_VERSION,
};
pub use routing::{MeshConfig, MeshEvent, MeshNode};
