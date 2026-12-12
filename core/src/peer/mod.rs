//! Acoustic peer discovery table with expiration of inactive peers.

use crate::identity::{DeviceId, PublicIdentity};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// Default peer inactivity expiration timeout (5 minutes).
pub const DEFAULT_PEER_TIMEOUT_MS: u64 = 5 * 60 * 1_000;

/// Metadata tracked for a discovered nearby or multi-hop peer.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PeerRecord {
    pub identity: PublicIdentity,
    /// Monotonic or epoch timestamp in milliseconds when this peer was last heard.
    pub last_seen_ms: u64,
    /// Last measured acoustic SNR in dB (if received directly over acoustic link).
    pub last_snr_db: Option<f32>,
    /// Estimated hop distance (`0` = direct acoustic neighbor).
    pub hop_count: u8,
}

/// Table of discovered peers with automatic expiration of stale entries.
#[derive(Debug, Clone)]
pub struct PeerTable {
    peers: HashMap<DeviceId, PeerRecord>,
    timeout_ms: u64,
}

impl PeerTable {
    /// Create a peer table with the specified inactivity expiration timeout in milliseconds.
    pub fn new(timeout_ms: u64) -> Self {
        Self {
            peers: HashMap::new(),
            timeout_ms,
        }
    }

    /// Insert or refresh a verified peer identity.
    /// Returns `true` if this peer was newly discovered (not previously in the table).
    pub fn upsert(
        &mut self,
        identity: PublicIdentity,
        now_ms: u64,
        snr_db: Option<f32>,
        hop_count: u8,
    ) -> bool {
        let id = identity.device_id;
        let is_new = !self.peers.contains_key(&id);
        self.peers.insert(
            id,
            PeerRecord {
                identity,
                last_seen_ms: now_ms,
                last_snr_db: snr_db,
                hop_count,
            },
        );
        is_new
    }

    /// Look up a peer by `DeviceId`.
    pub fn get(&self, id: &DeviceId) -> Option<&PeerRecord> {
        self.peers.get(id)
    }

    /// List all currently tracked peers.
    pub fn list(&self) -> Vec<&PeerRecord> {
        self.peers.values().collect()
    }

    /// Remove peers whose `last_seen_ms` is older than `now_ms - timeout_ms`.
    /// Returns the list of expired `DeviceId`s.
    pub fn expire_inactive(&mut self, now_ms: u64) -> Vec<DeviceId> {
        let timeout = self.timeout_ms;
        let expired: Vec<DeviceId> = self
            .peers
            .iter()
            .filter(|(_, rec)| now_ms.saturating_sub(rec.last_seen_ms) > timeout)
            .map(|(id, _)| *id)
            .collect();
        for id in &expired {
            self.peers.remove(id);
        }
        expired
    }

    /// Number of known peers.
    pub fn len(&self) -> usize {
        self.peers.len()
    }

    /// True if no peers are currently known.
    pub fn is_empty(&self) -> bool {
        self.peers.is_empty()
    }
}

impl Default for PeerTable {
    fn default() -> Self {
        Self::new(DEFAULT_PEER_TIMEOUT_MS)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::identity::DeviceIdentity;

    #[test]
    fn peer_table_tracks_and_expires_inactive_peers() {
        let mut table = PeerTable::new(10_000);
        let alice = DeviceIdentity::generate("Alice").public_identity();
        let bob = DeviceIdentity::generate("Bob").public_identity();

        assert!(table.upsert(alice.clone(), 1_000, Some(22.5), 0));
        assert!(table.upsert(bob.clone(), 8_000, Some(15.0), 1));
        assert_eq!(table.len(), 2);

        // At t = 15_000, Alice (last_seen=1_000) is expired (>10_000ms), Bob (8_000) stays.
        let expired = table.expire_inactive(15_000);
        assert_eq!(expired, vec![alice.device_id]);
        assert!(table.get(&alice.device_id).is_none());
        assert!(table.get(&bob.device_id).is_some());
    }
}
