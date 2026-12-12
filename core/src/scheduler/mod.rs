//! Half-duplex acoustic transmission scheduler with priority ordering and randomized backoff.
//!
//! Randomized backoff prevents simultaneous acoustic collisions when multiple neighboring
//! devices receive and forward the same broadcast or multi-hop packet.

use crate::packet::MeshPacket;
use rand::Rng;

/// Transmission priority (higher value = transmitted earlier once ready).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum TxPriority {
    Forward = 1,
    Announce = 2,
    GroupMessage = 3,
    DirectMessage = 4,
    Ack = 5,
}

/// A packet queued for acoustic transmission at or after `ready_at_ms`.
#[derive(Debug, Clone)]
pub struct ScheduledTx {
    pub packet: MeshPacket,
    pub priority: TxPriority,
    pub ready_at_ms: u64,
}

/// Backoff window configuration in milliseconds.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BackoffConfig {
    pub min_forward_backoff_ms: u64,
    pub max_forward_backoff_ms: u64,
    pub min_ack_backoff_ms: u64,
    pub max_ack_backoff_ms: u64,
}

impl Default for BackoffConfig {
    fn default() -> Self {
        Self {
            min_forward_backoff_ms: 150,
            max_forward_backoff_ms: 900,
            min_ack_backoff_ms: 50,
            max_ack_backoff_ms: 250,
        }
    }
}

/// Priority transmission queue with randomized backoff scheduling.
#[derive(Debug, Clone)]
pub struct TxScheduler {
    queue: Vec<ScheduledTx>,
    backoff: BackoffConfig,
    max_queue_len: usize,
}

impl TxScheduler {
    /// Create a scheduler with the given backoff settings and maximum queue size.
    pub fn new(backoff: BackoffConfig, max_queue_len: usize) -> Self {
        Self {
            queue: Vec::new(),
            backoff,
            max_queue_len: max_queue_len.max(1),
        }
    }

    /// Schedule a packet for immediate transmission (zero backoff).
    pub fn enqueue_immediate(&mut self, packet: MeshPacket, priority: TxPriority, now_ms: u64) {
        self.push_item(ScheduledTx {
            packet,
            priority,
            ready_at_ms: now_ms,
        });
    }

    /// Schedule a forwarded packet with randomized backoff in `[min_forward, max_forward]`.
    pub fn enqueue_forward(&mut self, packet: MeshPacket, now_ms: u64) {
        let delay = if self.backoff.max_forward_backoff_ms > self.backoff.min_forward_backoff_ms {
            rand::thread_rng()
                .gen_range(self.backoff.min_forward_backoff_ms..=self.backoff.max_forward_backoff_ms)
        } else {
            self.backoff.min_forward_backoff_ms
        };
        self.push_item(ScheduledTx {
            packet,
            priority: TxPriority::Forward,
            ready_at_ms: now_ms.saturating_add(delay),
        });
    }

    /// Schedule an ACK with short randomized backoff.
    pub fn enqueue_ack(&mut self, packet: MeshPacket, now_ms: u64) {
        let delay = if self.backoff.max_ack_backoff_ms > self.backoff.min_ack_backoff_ms {
            rand::thread_rng()
                .gen_range(self.backoff.min_ack_backoff_ms..=self.backoff.max_ack_backoff_ms)
        } else {
            self.backoff.min_ack_backoff_ms
        };
        self.push_item(ScheduledTx {
            packet,
            priority: TxPriority::Ack,
            ready_at_ms: now_ms.saturating_add(delay),
        });
    }

    /// Pop the highest-priority packet whose `ready_at_ms <= now_ms`.
    pub fn pop_ready(&mut self, now_ms: u64) -> Option<ScheduledTx> {
        let best_idx = self
            .queue
            .iter()
            .enumerate()
            .filter(|(_, item)| item.ready_at_ms <= now_ms)
            .max_by(|(_, a), (_, b)| {
                a.priority
                    .cmp(&b.priority)
                    .then_with(|| b.ready_at_ms.cmp(&a.ready_at_ms))
            })
            .map(|(i, _)| i)?;
        Some(self.queue.remove(best_idx))
    }

    /// Earliest timestamp when the next queued packet becomes ready.
    pub fn next_ready_ms(&self) -> Option<u64> {
        self.queue.iter().map(|i| i.ready_at_ms).min()
    }

    /// Number of queued packets.
    pub fn len(&self) -> usize {
        self.queue.len()
    }

    /// True if no packets are queued.
    pub fn is_empty(&self) -> bool {
        self.queue.is_empty()
    }

    fn push_item(&mut self, item: ScheduledTx) {
        if self.queue.len() >= self.max_queue_len {
            // Drop the lowest-priority oldest entry to make room.
            if let Some((drop_idx, _)) = self
                .queue
                .iter()
                .enumerate()
                .min_by_key(|(_, x)| (x.priority, x.ready_at_ms))
            {
                if item.priority >= self.queue[drop_idx].priority {
                    self.queue.remove(drop_idx);
                } else {
                    return;
                }
            }
        }
        self.queue.push(item);
    }
}

impl Default for TxScheduler {
    fn default() -> Self {
        Self::new(BackoffConfig::default(), 128)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::crypto::{AEAD_NONCE_LEN, SIGNATURE_LEN};
    use crate::identity::{DeviceId, BROADCAST_ID};
    use crate::packet::{MessageId, PacketType, MESH_VERSION};

    fn dummy_pkt(pt: PacketType) -> MeshPacket {
        MeshPacket {
            version: MESH_VERSION,
            packet_type: pt,
            ttl: 3,
            flags: 0,
            sender_id: DeviceId([1; 8]),
            dest_id: BROADCAST_ID,
            message_id: MessageId::random(),
            seq_num: 1,
            nonce: [0; AEAD_NONCE_LEN],
            payload: vec![],
            signature: [0; SIGNATURE_LEN],
        }
    }

    #[test]
    fn scheduler_respects_backoff_and_priority() {
        let mut sched = TxScheduler::new(
            BackoffConfig {
                min_forward_backoff_ms: 200,
                max_forward_backoff_ms: 400,
                min_ack_backoff_ms: 50,
                max_ack_backoff_ms: 100,
            },
            16,
        );

        sched.enqueue_forward(dummy_pkt(PacketType::DirectMessage), 1_000);
        sched.enqueue_ack(dummy_pkt(PacketType::Ack), 1_000);

        // Nothing ready at t = 1_000.
        assert!(sched.pop_ready(1_000).is_none());
        // At t = 1_100, ACK is ready, forward is still backing off.
        let first = sched.pop_ready(1_100).unwrap();
        assert_eq!(first.priority, TxPriority::Ack);
        assert!(sched.pop_ready(1_100).is_none());
        // At t = 1_500, forward is ready.
        let second = sched.pop_ready(1_500).unwrap();
        assert_eq!(second.priority, TxPriority::Forward);
    }
}
