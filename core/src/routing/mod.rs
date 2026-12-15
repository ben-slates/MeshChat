//! Multi-hop mesh routing engine (`MeshNode`):
//! - Acoustic peer discovery & self-certifying `Announce` handling
//! - End-to-end encrypted direct messaging (X25519 + HKDF + ChaCha20-Poly1305 + Ed25519)
//! - Encrypted group messaging
//! - Multi-hop TTL-decrementing forwarding with LRU deduplication (loop prevention)
//! - Per-peer sliding replay-window protection
//! - Delivery acknowledgements (ACK)
//! - Store-and-forward queue for offline / out-of-range peers
//! - Randomized backoff scheduling for half-duplex acoustic channels

use crate::crypto::{
    decrypt_aead, derive_group_key, encrypt_aead, NonceGenerator, ReplayWindow, SessionKeys,
    AEAD_NONCE_LEN, SIGNATURE_LEN,
};
use crate::dedup::DedupCache;
use crate::error::CoreError;
use crate::identity::{DeviceId, DeviceIdentity, PublicIdentity, BROADCAST_ID};
use crate::packet::{
    MeshPacket, MessageId, PacketType, DEFAULT_TTL, FLAG_DIRECT_ONLY, FLAG_ENCRYPTED, MESH_VERSION,
};
use crate::peer::{PeerTable, DEFAULT_PEER_TIMEOUT_MS};
use crate::scheduler::{BackoffConfig, ScheduledTx, TxPriority, TxScheduler};
use crate::storage::PendingMessage;
use std::collections::HashMap;

/// Configuration parameters for a `MeshNode`.
#[derive(Debug, Clone)]
pub struct MeshConfig {
    pub default_ttl: u8,
    pub dedup_capacity: usize,
    pub peer_timeout_ms: u64,
    pub backoff: BackoffConfig,
    pub max_tx_queue: usize,
    /// When `true`, packets from unknown senders (except self-certifying `Announce`)
    /// are rejected rather than forwarded, preventing unauthenticated mesh flooding.
    pub require_verified_sender_to_forward: bool,
}

impl Default for MeshConfig {
    fn default() -> Self {
        Self {
            default_ttl: DEFAULT_TTL,
            dedup_capacity: 2048,
            peer_timeout_ms: DEFAULT_PEER_TIMEOUT_MS,
            backoff: BackoffConfig::default(),
            max_tx_queue: 128,
            require_verified_sender_to_forward: true,
        }
    }
}

/// High-level events emitted by `MeshNode` when packets are processed.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MeshEvent {
    PeerDiscovered(PublicIdentity),
    DirectMessageReceived {
        from: DeviceId,
        message_id: MessageId,
        plaintext: Vec<u8>,
        hops: u8,
    },
    GroupMessageReceived {
        group_id: DeviceId,
        from: DeviceId,
        message_id: MessageId,
        plaintext: Vec<u8>,
        hops: u8,
    },
    MessageAcknowledged {
        from: DeviceId,
        message_id: MessageId,
    },
    PacketForwarded {
        message_id: MessageId,
        remaining_ttl: u8,
    },
}

/// Core MeshChat node coordinating identity, crypto, peer discovery, deduplication,
/// multi-hop routing, store-and-forward, and acoustic TX scheduling.
pub struct MeshNode {
    identity: DeviceIdentity,
    config: MeshConfig,
    peers: PeerTable,
    dedup: DedupCache,
    scheduler: TxScheduler,
    nonce_generators: HashMap<DeviceId, NonceGenerator>,
    outbound_seq: HashMap<DeviceId, u32>,
    replay_windows: HashMap<DeviceId, ReplayWindow>,
    group_keys: HashMap<DeviceId, [u8; 32]>,
    store_and_forward: Vec<PendingMessage>,
    local_seq: u32,
}

impl MeshNode {
    /// Create a new `MeshNode` with the given `DeviceIdentity` and `MeshConfig`.
    pub fn new(identity: DeviceIdentity, config: MeshConfig) -> Self {
        let peers = PeerTable::new(config.peer_timeout_ms);
        let dedup = DedupCache::new(config.dedup_capacity);
        let scheduler = TxScheduler::new(config.backoff, config.max_tx_queue);
        Self {
            identity,
            config,
            peers,
            dedup,
            scheduler,
            nonce_generators: HashMap::new(),
            outbound_seq: HashMap::new(),
            replay_windows: HashMap::new(),
            group_keys: HashMap::new(),
            store_and_forward: Vec::new(),
            local_seq: 0,
        }
    }

    /// Borrow the local device identity.
    pub fn identity(&self) -> &DeviceIdentity {
        &self.identity
    }

    /// Local device ID.
    pub fn device_id(&self) -> DeviceId {
        self.identity.device_id()
    }

    /// Borrow the discovered peer table.
    pub fn peers(&self) -> &PeerTable {
        &self.peers
    }

    /// Borrow pending store-and-forward messages awaiting delivery/ACK.
    pub fn pending_messages(&self) -> &[PendingMessage] {
        &self.store_and_forward
    }

    /// Join or register a shared-secret encrypted group channel.
    pub fn join_group(&mut self, group_id: DeviceId, shared_secret: &[u8]) {
        let key = derive_group_key(group_id, shared_secret);
        self.group_keys.insert(group_id, key);
    }

    /// Manually register a trusted peer public identity (e.g. restored from local storage).
    pub fn add_known_peer(&mut self, peer: PublicIdentity, now_ms: u64) -> Result<(), CoreError> {
        peer.verify_self_consistency()?;
        self.peers.upsert(peer, now_ms, None, 0);
        Ok(())
    }

    /// Expire inactive peers from the peer table.
    pub fn expire_peers(&mut self, now_ms: u64) -> Vec<DeviceId> {
        self.peers.expire_inactive(now_ms)
    }

    /// Build and enqueue a signed acoustic peer presence announcement (`PacketType::Announce`).
    pub fn announce(&mut self, now_ms: u64) -> MessageId {
        self.local_seq = self.local_seq.wrapping_add(1).max(1);
        let msg_id = MessageId::random();
        let mut pkt = MeshPacket {
            version: MESH_VERSION,
            packet_type: PacketType::Announce,
            ttl: self.config.default_ttl,
            flags: 0,
            sender_id: self.identity.device_id(),
            dest_id: BROADCAST_ID,
            message_id: msg_id,
            seq_num: self.local_seq,
            nonce: [0u8; AEAD_NONCE_LEN],
            payload: self.identity.public_identity().to_wire_bytes(),
            signature: [0u8; SIGNATURE_LEN],
        };
        pkt.sign(&self.identity);
        self.dedup.check_and_insert(pkt.sender_id, pkt.message_id);
        self.scheduler
            .enqueue_immediate(pkt, TxPriority::Announce, now_ms);
        msg_id
    }

    /// Send an end-to-end encrypted direct message to `dest_id`.
    ///
    /// - If `dest_id` is already known in `PeerTable`, encrypts immediately with X25519+HKDF+ChaCha20-Poly1305,
    ///   signs with Ed25519, schedules for TX, and tracks in `store_and_forward` until ACKed.
    /// - If `dest_id` is not yet discovered, queues in `store_and_forward` and transmits automatically
    ///   when `dest_id` announces presence on the mesh.
    pub fn send_direct_message(
        &mut self,
        dest_id: DeviceId,
        plaintext: &[u8],
        now_ms: u64,
    ) -> Result<MessageId, CoreError> {
        let msg_id = MessageId::random();
        let pending = PendingMessage {
            message_id: msg_id,
            dest_id,
            plaintext: plaintext.to_vec(),
            created_at_ms: now_ms,
            attempts: 0,
        };

        if self.peers.get(&dest_id).is_some() {
            let pkt = self.build_direct_packet(dest_id, msg_id, plaintext)?;
            self.dedup.check_and_insert(pkt.sender_id, pkt.message_id);
            self.scheduler
                .enqueue_immediate(pkt, TxPriority::DirectMessage, now_ms);
            let mut tracked = pending;
            tracked.attempts = 1;
            self.store_and_forward.push(tracked);
        } else {
            // Peer currently unknown/offline: hold for store-and-forward delivery.
            self.store_and_forward.push(pending);
        }

        Ok(msg_id)
    }

    /// Send a signed, encrypted group message to `group_id`.
    pub fn send_group_message(
        &mut self,
        group_id: DeviceId,
        plaintext: &[u8],
        now_ms: u64,
    ) -> Result<MessageId, CoreError> {
        let group_key = *self
            .group_keys
            .get(&group_id)
            .ok_or_else(|| CoreError::UnknownPeer(format!("group {group_id}")))?;
        let msg_id = MessageId::random();
        let seq = self.next_outbound_seq(group_id);
        let nonce = self
            .nonce_generators
            .entry(group_id)
            .or_default()
            .next_nonce()?;

        let mut pkt = MeshPacket {
            version: MESH_VERSION,
            packet_type: PacketType::GroupMessage,
            ttl: self.config.default_ttl,
            flags: FLAG_ENCRYPTED,
            sender_id: self.identity.device_id(),
            dest_id: group_id,
            message_id: msg_id,
            seq_num: seq,
            nonce,
            payload: Vec::new(),
            signature: [0u8; SIGNATURE_LEN],
        };
        let aad = pkt.associated_data();
        pkt.payload = encrypt_aead(&group_key, &nonce, plaintext, &aad)?;
        pkt.sign(&self.identity);

        self.dedup.check_and_insert(pkt.sender_id, pkt.message_id);
        self.scheduler
            .enqueue_immediate(pkt, TxPriority::GroupMessage, now_ms);
        Ok(msg_id)
    }

    /// Pop the next ready outbound packet from the backoff scheduler.
    pub fn pop_next_tx(&mut self, now_ms: u64) -> Option<ScheduledTx> {
        self.scheduler.pop_ready(now_ms)
    }

    /// Earliest timestamp (ms) when a queued outbound packet will become ready.
    pub fn next_tx_ready_ms(&self) -> Option<u64> {
        self.scheduler.next_ready_ms()
    }

    /// Process an incoming deserialized `MeshPacket` received at `now_ms`.
    pub fn on_receive_packet(
        &mut self,
        pkt: MeshPacket,
        now_ms: u64,
        snr_db: Option<f32>,
    ) -> Result<Vec<MeshEvent>, CoreError> {
        // 1. Ignore our own echoed packets.
        if pkt.sender_id == self.identity.device_id() {
            return Ok(Vec::new());
        }

        // 2. Deduplication gate — drop already-seen packets before any processing or forwarding.
        if self.dedup.check_and_insert(pkt.sender_id, pkt.message_id) {
            return Ok(Vec::new());
        }

        let mut events = Vec::new();
        let hops = if pkt.flags & FLAG_DIRECT_ONLY != 0 {
            0
        } else {
            self.config.default_ttl.saturating_sub(pkt.ttl)
        };

        // 3. Authenticate sender signature BEFORE processing or forwarding.
        match pkt.packet_type {
            PacketType::Announce => {
                let pub_id = PublicIdentity::from_wire_bytes(&pkt.payload)?;
                if pub_id.device_id != pkt.sender_id {
                    return Err(CoreError::IdentityMismatch);
                }
                pkt.verify_signature(&pub_id.ed25519_public)?;

                self.peers.upsert(pub_id.clone(), now_ms, snr_db, hops);
                events.push(MeshEvent::PeerDiscovered(pub_id.clone()));

                // Flush any store-and-forward messages waiting for this peer!
                self.flush_store_and_forward_for(pub_id.device_id, now_ms)?;
            }
            PacketType::DirectMessage
            | PacketType::GroupMessage
            | PacketType::Ack
            | PacketType::KeyExchange => {
                let sender_pub = self.peers.get(&pkt.sender_id).map(|r| r.identity.clone());

                match sender_pub {
                    Some(peer_id) => {
                        pkt.verify_signature(&peer_id.ed25519_public)?;
                        // Refresh peer liveness on any authenticated packet.
                        self.peers.upsert(peer_id.clone(), now_ms, snr_db, hops);

                        // Local delivery handling.
                        if pkt.packet_type == PacketType::DirectMessage
                            && pkt.dest_id == self.identity.device_id()
                        {
                            self.replay_windows
                                .entry(pkt.sender_id)
                                .or_default()
                                .check_and_record(pkt.seq_num)?;

                            let keys = SessionKeys::derive(&self.identity, &peer_id)?;
                            let aad = pkt.associated_data();
                            let plaintext =
                                decrypt_aead(&keys.rx_key, &pkt.nonce, &pkt.payload, &aad)?;

                            events.push(MeshEvent::DirectMessageReceived {
                                from: pkt.sender_id,
                                message_id: pkt.message_id,
                                plaintext,
                                hops,
                            });

                            // Send signed delivery ACK back to sender.
                            self.enqueue_ack(pkt.sender_id, pkt.message_id, now_ms);
                        } else if pkt.packet_type == PacketType::GroupMessage {
                            if let Some(&group_key) = self.group_keys.get(&pkt.dest_id) {
                                let replay_key = pkt.sender_id;
                                self.replay_windows
                                    .entry(replay_key)
                                    .or_default()
                                    .check_and_record(pkt.seq_num)?;

                                let aad = pkt.associated_data();
                                let plaintext =
                                    decrypt_aead(&group_key, &pkt.nonce, &pkt.payload, &aad)?;
                                events.push(MeshEvent::GroupMessageReceived {
                                    group_id: pkt.dest_id,
                                    from: pkt.sender_id,
                                    message_id: pkt.message_id,
                                    plaintext,
                                    hops,
                                });
                            }
                        } else if pkt.packet_type == PacketType::Ack
                            && pkt.dest_id == self.identity.device_id()
                        {
                            if pkt.payload.len() != 8 {
                                return Err(CoreError::MalformedPacket(
                                    "ACK payload must be 8-byte MessageId".into(),
                                ));
                            }
                            let mut ack_id_bytes = [0u8; 8];
                            ack_id_bytes.copy_from_slice(&pkt.payload);
                            let acked_id = MessageId(ack_id_bytes);
                            self.store_and_forward.retain(|m| m.message_id != acked_id);
                            events.push(MeshEvent::MessageAcknowledged {
                                from: pkt.sender_id,
                                message_id: acked_id,
                            });
                        }
                    }
                    None => {
                        if self.config.require_verified_sender_to_forward
                            || pkt.dest_id == self.identity.device_id()
                        {
                            return Err(CoreError::UnknownPeer(pkt.sender_id.to_hex()));
                        }
                    }
                }
            }
        }

        // 4. Multi-hop forwarding: decrement TTL and schedule with randomized backoff.
        let should_forward = pkt.ttl > 1
            && (pkt.dest_id != self.identity.device_id()
                || pkt.dest_id.is_broadcast()
                || pkt.packet_type == PacketType::GroupMessage);

        if should_forward {
            let mut fwd = pkt;
            fwd.ttl -= 1;
            let remaining_ttl = fwd.ttl;
            let msg_id = fwd.message_id;
            self.scheduler.enqueue_forward(fwd, now_ms);
            events.push(MeshEvent::PacketForwarded {
                message_id: msg_id,
                remaining_ttl,
            });
        }

        Ok(events)
    }

    fn next_outbound_seq(&mut self, peer: DeviceId) -> u32 {
        let entry = self.outbound_seq.entry(peer).or_insert(0);
        *entry = entry.wrapping_add(1).max(1);
        *entry
    }

    fn build_direct_packet(
        &mut self,
        dest_id: DeviceId,
        msg_id: MessageId,
        plaintext: &[u8],
    ) -> Result<MeshPacket, CoreError> {
        let peer = self
            .peers
            .get(&dest_id)
            .ok_or_else(|| CoreError::UnknownPeer(dest_id.to_hex()))?;
        let direct_only = peer.hop_count == 0;
        let peer_pub = peer.identity.clone();
        let keys = SessionKeys::derive(&self.identity, &peer_pub)?;
        let seq = self.next_outbound_seq(dest_id);
        let nonce = self
            .nonce_generators
            .entry(dest_id)
            .or_default()
            .next_nonce()?;

        let mut pkt = MeshPacket {
            version: MESH_VERSION,
            packet_type: PacketType::DirectMessage,
            ttl: if direct_only {
                1
            } else {
                self.config.default_ttl
            },
            flags: FLAG_ENCRYPTED | if direct_only { FLAG_DIRECT_ONLY } else { 0 },
            sender_id: self.identity.device_id(),
            dest_id,
            message_id: msg_id,
            seq_num: seq,
            nonce,
            payload: Vec::new(),
            signature: [0u8; SIGNATURE_LEN],
        };
        let aad = pkt.associated_data();
        pkt.payload = encrypt_aead(&keys.tx_key, &nonce, plaintext, &aad)?;
        pkt.sign(&self.identity);
        Ok(pkt)
    }

    fn enqueue_ack(&mut self, dest_id: DeviceId, acked_msg_id: MessageId, now_ms: u64) {
        let seq = self.next_outbound_seq(dest_id);
        let direct_only = self
            .peers
            .get(&dest_id)
            .is_some_and(|peer| peer.hop_count == 0);
        let mut pkt = MeshPacket {
            version: MESH_VERSION,
            packet_type: PacketType::Ack,
            ttl: if direct_only {
                1
            } else {
                self.config.default_ttl
            },
            flags: if direct_only { FLAG_DIRECT_ONLY } else { 0 },
            sender_id: self.identity.device_id(),
            dest_id,
            message_id: MessageId::random(),
            seq_num: seq,
            nonce: [0u8; AEAD_NONCE_LEN],
            payload: acked_msg_id.as_bytes().to_vec(),
            signature: [0u8; SIGNATURE_LEN],
        };
        pkt.sign(&self.identity);
        self.dedup.check_and_insert(pkt.sender_id, pkt.message_id);
        self.scheduler.enqueue_ack(pkt, now_ms);
    }

    fn flush_store_and_forward_for(
        &mut self,
        dest_id: DeviceId,
        now_ms: u64,
    ) -> Result<(), CoreError> {
        let indices: Vec<usize> = self
            .store_and_forward
            .iter()
            .enumerate()
            .filter(|(_, m)| m.dest_id == dest_id && m.attempts == 0)
            .map(|(i, _)| i)
            .collect();

        for idx in indices {
            let msg_id = self.store_and_forward[idx].message_id;
            let plaintext = self.store_and_forward[idx].plaintext.clone();
            let pkt = self.build_direct_packet(dest_id, msg_id, &plaintext)?;
            self.dedup.check_and_insert(pkt.sender_id, pkt.message_id);
            self.scheduler
                .enqueue_immediate(pkt, TxPriority::DirectMessage, now_ms);
            self.store_and_forward[idx].attempts += 1;
        }
        Ok(())
    }
}
