//! Bounded LRU packet deduplication cache to prevent forwarding loops and duplicate processing.

use crate::identity::DeviceId;
use crate::packet::MessageId;
use std::collections::{hash_map::Entry, HashMap, VecDeque};

/// Cache key combining sender and message ID so one sender cannot shadow another's message IDs.
pub type DedupKey = (DeviceId, MessageId);

/// Bounded LRU deduplication cache.
#[derive(Debug, Clone)]
pub struct DedupCache {
    capacity: usize,
    order: VecDeque<DedupKey>,
    index: HashMap<DedupKey, u64>,
    generation: u64,
}

impl DedupCache {
    /// Create a deduplication cache holding up to `capacity` distinct packet keys.
    pub fn new(capacity: usize) -> Self {
        let cap = capacity.max(1);
        Self {
            capacity: cap,
            order: VecDeque::with_capacity(cap),
            index: HashMap::with_capacity(cap),
            generation: 0,
        }
    }

    /// Check whether `key` has already been seen; if not, insert it and return `false`.
    /// If already present, refreshes its recency (LRU) and returns `true`.
    pub fn check_and_insert(&mut self, sender_id: DeviceId, message_id: MessageId) -> bool {
        let key = (sender_id, message_id);
        self.generation = self.generation.wrapping_add(1);
        let gen = self.generation;

        if let Entry::Occupied(mut entry) = self.index.entry(key) {
            // Refresh recency by updating generation and pushing a fresh marker.
            entry.insert(gen);
            self.order.push_back(key);
            self.compact_if_needed();
            return true;
        }

        // Evict least-recently-used key if at capacity.
        while self.index.len() >= self.capacity {
            if let Some(oldest) = self.order.pop_front() {
                if let Some(&stored_gen) = self.index.get(&oldest) {
                    // Only evict if no newer refresh exists later in the deque.
                    let has_newer = self.order.iter().any(|k| k == &oldest);
                    if !has_newer {
                        let _ = stored_gen;
                        self.index.remove(&oldest);
                    }
                }
            } else {
                break;
            }
        }

        self.index.insert(key, gen);
        self.order.push_back(key);
        false
    }

    /// Returns `true` if `(sender_id, message_id)` is currently in the cache without mutating it.
    pub fn contains(&self, sender_id: DeviceId, message_id: MessageId) -> bool {
        self.index.contains_key(&(sender_id, message_id))
    }

    /// Number of unique keys currently cached.
    pub fn len(&self) -> usize {
        self.index.len()
    }

    /// True if cache is empty.
    pub fn is_empty(&self) -> bool {
        self.index.is_empty()
    }

    /// Clear all cached entries.
    pub fn clear(&mut self) {
        self.order.clear();
        self.index.clear();
    }

    fn compact_if_needed(&mut self) {
        if self.order.len() > self.capacity * 4 {
            let mut seen = HashMap::with_capacity(self.index.len());
            let mut compacted = VecDeque::with_capacity(self.index.len());
            for key in self.order.iter().rev() {
                if self.index.contains_key(key) && seen.insert(*key, ()).is_none() {
                    compacted.push_front(*key);
                }
            }
            self.order = compacted;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lru_evicts_least_recently_used_entry() {
        let mut cache = DedupCache::new(2);
        let d = DeviceId([1; 8]);
        let m1 = MessageId([1; 8]);
        let m2 = MessageId([2; 8]);
        let m3 = MessageId([3; 8]);

        assert!(!cache.check_and_insert(d, m1));
        assert!(!cache.check_and_insert(d, m2));
        // Touch m1 so m2 becomes least recently used.
        assert!(cache.check_and_insert(d, m1));
        // Inserting m3 should evict m2, keeping m1 and m3.
        assert!(!cache.check_and_insert(d, m3));
        assert!(cache.contains(d, m1));
        assert!(!cache.contains(d, m2));
        assert!(cache.contains(d, m3));
    }
}
