//! Local persistence abstraction for device identity, known peers, and store-and-forward queue.

use crate::error::CoreError;
use crate::identity::{DeviceId, IdentitySecretBundle, PublicIdentity};
use crate::packet::MessageId;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};

/// A pending outbound direct message held for store-and-forward delivery.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PendingMessage {
    pub message_id: MessageId,
    pub dest_id: DeviceId,
    pub plaintext: Vec<u8>,
    pub created_at_ms: u64,
    pub attempts: u32,
}

/// Abstract storage backend for MeshChat state.
pub trait StorageBackend: Send + Sync {
    fn save_identity(&mut self, bundle: &IdentitySecretBundle) -> Result<(), CoreError>;
    fn load_identity(&self) -> Result<Option<IdentitySecretBundle>, CoreError>;

    fn save_peers(&mut self, peers: &[PublicIdentity]) -> Result<(), CoreError>;
    fn load_peers(&self) -> Result<Vec<PublicIdentity>, CoreError>;

    fn save_pending(&mut self, pending: &[PendingMessage]) -> Result<(), CoreError>;
    fn load_pending(&self) -> Result<Vec<PendingMessage>, CoreError>;
}

/// In-memory storage backend (for tests and ephemeral nodes).
#[derive(Default)]
pub struct InMemoryStorage {
    identity: Option<IdentitySecretBundle>,
    peers: HashMap<DeviceId, PublicIdentity>,
    pending: Vec<PendingMessage>,
}

impl InMemoryStorage {
    pub fn new() -> Self {
        Self::default()
    }
}

impl StorageBackend for InMemoryStorage {
    fn save_identity(&mut self, bundle: &IdentitySecretBundle) -> Result<(), CoreError> {
        self.identity = Some(bundle.clone());
        Ok(())
    }

    fn load_identity(&self) -> Result<Option<IdentitySecretBundle>, CoreError> {
        Ok(self.identity.clone())
    }

    fn save_peers(&mut self, peers: &[PublicIdentity]) -> Result<(), CoreError> {
        self.peers.clear();
        for p in peers {
            self.peers.insert(p.device_id, p.clone());
        }
        Ok(())
    }

    fn load_peers(&self) -> Result<Vec<PublicIdentity>, CoreError> {
        Ok(self.peers.values().cloned().collect())
    }

    fn save_pending(&mut self, pending: &[PendingMessage]) -> Result<(), CoreError> {
        self.pending = pending.to_vec();
        Ok(())
    }

    fn load_pending(&self) -> Result<Vec<PendingMessage>, CoreError> {
        Ok(self.pending.clone())
    }
}

/// Atomic file-based JSON persistence backend for desktop environments.
/// Note: On Android, the identity secret bundle should be wrapped with Android Keystore
/// before writing to disk.
pub struct FileStorage {
    dir: PathBuf,
}

impl FileStorage {
    pub fn new(dir: impl AsRef<Path>) -> Result<Self, CoreError> {
        let path = dir.as_ref().to_path_buf();
        fs::create_dir_all(&path).map_err(|e| CoreError::Storage(e.to_string()))?;
        Ok(Self { dir: path })
    }

    fn write_atomic(&self, filename: &str, bytes: &[u8]) -> Result<(), CoreError> {
        let target = self.dir.join(filename);
        let tmp = self.dir.join(format!("{filename}.tmp"));
        fs::write(&tmp, bytes).map_err(|e| CoreError::Storage(e.to_string()))?;
        fs::rename(&tmp, &target).map_err(|e| CoreError::Storage(e.to_string()))?;
        Ok(())
    }
}

impl StorageBackend for FileStorage {
    fn save_identity(&mut self, bundle: &IdentitySecretBundle) -> Result<(), CoreError> {
        let json = serde_json::to_vec_pretty(bundle)
            .map_err(|e| CoreError::Storage(e.to_string()))?;
        self.write_atomic("identity.json", &json)
    }

    fn load_identity(&self) -> Result<Option<IdentitySecretBundle>, CoreError> {
        let path = self.dir.join("identity.json");
        if !path.exists() {
            return Ok(None);
        }
        let data = fs::read(&path).map_err(|e| CoreError::Storage(e.to_string()))?;
        let bundle = serde_json::from_slice(&data)
            .map_err(|e| CoreError::Storage(e.to_string()))?;
        Ok(Some(bundle))
    }

    fn save_peers(&mut self, peers: &[PublicIdentity]) -> Result<(), CoreError> {
        let json =
            serde_json::to_vec_pretty(peers).map_err(|e| CoreError::Storage(e.to_string()))?;
        self.write_atomic("peers.json", &json)
    }

    fn load_peers(&self) -> Result<Vec<PublicIdentity>, CoreError> {
        let path = self.dir.join("peers.json");
        if !path.exists() {
            return Ok(Vec::new());
        }
        let data = fs::read(&path).map_err(|e| CoreError::Storage(e.to_string()))?;
        serde_json::from_slice(&data).map_err(|e| CoreError::Storage(e.to_string()))
    }

    fn save_pending(&mut self, pending: &[PendingMessage]) -> Result<(), CoreError> {
        let json =
            serde_json::to_vec_pretty(pending).map_err(|e| CoreError::Storage(e.to_string()))?;
        self.write_atomic("pending.json", &json)
    }

    fn load_pending(&self) -> Result<Vec<PendingMessage>, CoreError> {
        let path = self.dir.join("pending.json");
        if !path.exists() {
            return Ok(Vec::new());
        }
        let data = fs::read(&path).map_err(|e| CoreError::Storage(e.to_string()))?;
        serde_json::from_slice(&data).map_err(|e| CoreError::Storage(e.to_string()))
    }
}
