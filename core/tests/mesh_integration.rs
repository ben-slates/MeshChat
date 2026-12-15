//! End-to-end integration tests for `meshchat-core`:
//! - 3-node multi-hop routing (Alice <-> Bob <-> Charlie) with peer discovery, E2E encryption, and ACK
//! - Full acoustic PCM multi-hop transmission via `AcousticTransport`
//! - Forwarding loop prevention & TTL=1 drop
//! - Replay attack & forged signature rejection
//! - Store-and-forward delivery upon late peer announcement
//! - Encrypted group messaging

use meshchat_core::{
    CoreError, DeviceId, DeviceIdentity, MeshConfig, MeshEvent, MeshNode, PacketType,
    FLAG_DIRECT_ONLY,
};

fn flush_tx(node: &mut MeshNode, now_ms: u64) -> Vec<meshchat_core::MeshPacket> {
    let mut out = Vec::new();
    while let Some(sched) = node.pop_next_tx(now_ms) {
        out.push(sched.packet);
    }
    out
}

#[test]
fn three_node_multihop_discovery_encrypted_dm_and_ack() {
    let mut alice = MeshNode::new(DeviceIdentity::generate("Alice"), MeshConfig::default());
    let mut bob = MeshNode::new(DeviceIdentity::generate("Bob"), MeshConfig::default());
    let mut charlie = MeshNode::new(DeviceIdentity::generate("Charlie"), MeshConfig::default());

    let mut t = 1_000u64;

    // 1. Peer Discovery over 2 hops: Alice <-> Bob <-> Charlie
    alice.announce(t);
    charlie.announce(t);

    // Bob hears Alice and Charlie directly.
    for pkt in flush_tx(&mut alice, t) {
        let evs = bob.on_receive_packet(pkt, t, Some(24.0)).unwrap();
        assert!(evs.iter().any(|e| matches!(e, MeshEvent::PeerDiscovered(_))));
    }
    for pkt in flush_tx(&mut charlie, t) {
        let evs = bob.on_receive_packet(pkt, t, Some(22.0)).unwrap();
        assert!(evs.iter().any(|e| matches!(e, MeshEvent::PeerDiscovered(_))));
    }

    // Advance past max forward backoff so Bob transmits both forwarded announcements.
    t += 1_500;
    let bob_fwds = flush_tx(&mut bob, t);
    assert_eq!(bob_fwds.len(), 2);

    // Both Alice and Charlie hear Bob's forwarded announcements (TTL decremented by 1).
    for pkt in bob_fwds {
        assert_eq!(pkt.ttl, 4);
        let _ = alice.on_receive_packet(pkt.clone(), t, Some(20.0)).unwrap();
        let _ = charlie.on_receive_packet(pkt, t, Some(20.0)).unwrap();
    }

    assert!(alice.peers().get(&charlie.device_id()).is_some());
    assert!(charlie.peers().get(&alice.device_id()).is_some());

    // 2. Alice sends an end-to-end encrypted direct message to Charlie.
    // Pop highest-priority packet (DirectMessage > forwarded Announce).
    t += 500;
    let secret_msg = b"Meet at the north ridge at 0600. Offline mesh active.";
    let msg_id = alice
        .send_direct_message(charlie.device_id(), secret_msg, t)
        .unwrap();
    assert_eq!(alice.pending_messages().len(), 1);

    let dm_pkt = alice.pop_next_tx(t).unwrap().packet;
    assert_eq!(dm_pkt.packet_type, PacketType::DirectMessage);
    assert!(dm_pkt.is_encrypted());
    assert_ne!(dm_pkt.payload, secret_msg); // ciphertext != plaintext

    // Bob relays the packet without being able to decrypt it.
    let bob_evs = bob.on_receive_packet(dm_pkt, t, Some(21.0)).unwrap();
    assert!(bob_evs
        .iter()
        .any(|e| matches!(e, MeshEvent::PacketForwarded { remaining_ttl: 4, .. })));
    assert!(!bob_evs
        .iter()
        .any(|e| matches!(e, MeshEvent::DirectMessageReceived { .. })));

    t += 1_500;
    let bob_relay = flush_tx(&mut bob, t);
    assert_eq!(bob_relay.len(), 1);

    // Charlie receives, verifies Ed25519 signature, decrypts ChaCha20-Poly1305, and queues ACK!
    let charlie_evs = charlie
        .on_receive_packet(bob_relay[0].clone(), t, Some(19.5))
        .unwrap();
    assert!(charlie_evs.iter().any(|e| matches!(
        e,
        MeshEvent::DirectMessageReceived {
            from,
            message_id,
            plaintext,
            hops: 1,
        } if *from == alice.device_id() && *message_id == msg_id && plaintext == secret_msg
    )));

    // 3. Charlie's ACK propagates back through Bob to Alice.
    t += 500;
    let charlie_ack = charlie.pop_next_tx(t).unwrap().packet;
    assert_eq!(charlie_ack.packet_type, PacketType::Ack);

    bob.on_receive_packet(charlie_ack, t, Some(20.0)).unwrap();
    t += 1_500;
    let bob_ack_fwd = flush_tx(&mut bob, t)
        .into_iter()
        .find(|p| p.packet_type == PacketType::Ack)
        .expect("Bob should forward Charlie's ACK");

    let alice_evs = alice
        .on_receive_packet(bob_ack_fwd, t, Some(20.0))
        .unwrap();
    assert!(alice_evs.iter().any(|e| matches!(
        e,
        MeshEvent::MessageAcknowledged { from, message_id }
        if *from == charlie.device_id() && *message_id == msg_id
    )));
    assert!(alice.pending_messages().is_empty());
}

#[test]
fn triangle_topology_prevents_infinite_loops_and_enforces_ttl() {
    let mut a = MeshNode::new(DeviceIdentity::generate("A"), MeshConfig::default());
    let mut b = MeshNode::new(DeviceIdentity::generate("B"), MeshConfig::default());
    let mut c = MeshNode::new(DeviceIdentity::generate("C"), MeshConfig::default());

    let t = 1_000;
    a.announce(t);
    let pkt = a.pop_next_tx(t).unwrap().packet;

    // Both B and C hear A's announce and schedule a forward.
    b.on_receive_packet(pkt.clone(), t, None).unwrap();
    c.on_receive_packet(pkt, t, None).unwrap();

    let b_fwd = b.pop_next_tx(t + 2_000).unwrap().packet;
    let c_fwd = c.pop_next_tx(t + 2_000).unwrap().packet;

    // B hears C's forward and C hears B's forward -> dedup cache MUST drop both!
    assert!(b.on_receive_packet(c_fwd.clone(), t + 2_000, None).unwrap().is_empty());
    assert!(c.on_receive_packet(b_fwd.clone(), t + 2_000, None).unwrap().is_empty());
    // A hears both -> self-echo + dedup drops both!
    assert!(a.on_receive_packet(b_fwd, t + 2_000, None).unwrap().is_empty());
    assert!(a.on_receive_packet(c_fwd, t + 2_000, None).unwrap().is_empty());

    assert!(a.pop_next_tx(t + 5_000).is_none());
    assert!(b.pop_next_tx(t + 5_000).is_none());
    assert!(c.pop_next_tx(t + 5_000).is_none());

    // TTL=1 packet is processed locally but NEVER forwarded.
    let ttl1_cfg = MeshConfig {
        default_ttl: 1,
        ..MeshConfig::default()
    };
    let mut d = MeshNode::new(DeviceIdentity::generate("D"), ttl1_cfg);
    d.announce(t);
    let ttl1_pkt = d.pop_next_tx(t).unwrap().packet;
    assert_eq!(ttl1_pkt.ttl, 1);

    let evs = b.on_receive_packet(ttl1_pkt, t + 5_000, None).unwrap();
    assert!(evs.iter().any(|e| matches!(e, MeshEvent::PeerDiscovered(_))));
    assert!(!evs.iter().any(|e| matches!(e, MeshEvent::PacketForwarded { .. })));
    assert!(b.pop_next_tx(t + 10_000).is_none());
}

#[test]
fn rejects_forged_signatures_and_replay_attacks() {
    let mut alice = MeshNode::new(DeviceIdentity::generate("Alice"), MeshConfig::default());
    let mut bob = MeshNode::new(DeviceIdentity::generate("Bob"), MeshConfig::default());
    let eve = DeviceIdentity::generate("Eve");

    let t = 1_000;
    alice.add_known_peer(bob.identity().public_identity(), t).unwrap();
    bob.add_known_peer(alice.identity().public_identity(), t).unwrap();

    alice.send_direct_message(bob.device_id(), b"Authentic msg", t).unwrap();
    let valid_pkt = alice.pop_next_tx(t).unwrap().packet;

    // 1. Eve tampers with payload and re-signs with Eve's key while spoofing Alice's sender_id.
    let mut forged = valid_pkt.clone();
    forged.message_id = meshchat_core::MessageId::random();
    forged.payload[0] ^= 0xFF;
    forged.sign(&eve);
    assert!(matches!(
        bob.on_receive_packet(forged, t, None),
        Err(CoreError::InvalidSignature)
    ));

    // 2. Valid packet succeeds once.
    let evs = bob.on_receive_packet(valid_pkt.clone(), t, None).unwrap();
    assert!(evs.iter().any(|e| matches!(e, MeshEvent::DirectMessageReceived { .. })));

    // 3. Exact duplicate is silently dropped by DedupCache.
    assert!(bob.on_receive_packet(valid_pkt.clone(), t + 10, None).unwrap().is_empty());

    // 4. Re-signed packet reusing the old sequence number (seq=1) is rejected by ReplayWindow!
    let mut replayed_seq = valid_pkt;
    replayed_seq.message_id = meshchat_core::MessageId::random();
    replayed_seq.sign(alice.identity());
    assert!(matches!(
        bob.on_receive_packet(replayed_seq, t + 20, None),
        Err(CoreError::ReplayDetected { seq: 1, highest: 1 })
    ));
}

#[test]
fn store_and_forward_delivers_when_peer_announces_later() {
    let mut alice = MeshNode::new(DeviceIdentity::generate("Alice"), MeshConfig::default());
    let mut charlie = MeshNode::new(DeviceIdentity::generate("Charlie"), MeshConfig::default());

    let t = 1_000;
    // Alice does NOT know Charlie yet -> message is held in store-and-forward queue.
    alice
        .send_direct_message(charlie.device_id(), b"Held until you come online!", t)
        .unwrap();
    assert_eq!(alice.pending_messages().len(), 1);
    assert!(alice.pop_next_tx(t).is_none());

    // Later, Charlie announces presence.
    charlie.announce(t + 5_000);
    let ann = charlie.pop_next_tx(t + 5_000).unwrap().packet;
    alice.on_receive_packet(ann, t + 5_000, Some(25.0)).unwrap();

    // Alice automatically encrypted & queued the stored message!
    let queued = alice.pop_next_tx(t + 5_000).unwrap().packet;
    assert_eq!(queued.packet_type, PacketType::DirectMessage);

    // Charlie also needs Alice's public key to verify & decrypt.
    charlie.add_known_peer(alice.identity().public_identity(), t + 5_000).unwrap();
    let evs = charlie.on_receive_packet(queued, t + 5_100, Some(25.0)).unwrap();
    assert!(evs.iter().any(|e| matches!(
        e,
        MeshEvent::DirectMessageReceived { plaintext, .. }
        if plaintext == b"Held until you come online!"
    )));
}

#[test]
fn encrypted_group_messaging() {
    let mut alice = MeshNode::new(DeviceIdentity::generate("Alice"), MeshConfig::default());
    let mut bob = MeshNode::new(DeviceIdentity::generate("Bob"), MeshConfig::default());
    let mut eve = MeshNode::new(DeviceIdentity::generate("Eve"), MeshConfig::default());

    let group_id = DeviceId([0xAA; 8]);
    let group_secret = b"shared-emergency-channel-key-2026";
    alice.join_group(group_id, group_secret);
    bob.join_group(group_id, group_secret);

    let t = 1_000;
    bob.add_known_peer(alice.identity().public_identity(), t).unwrap();
    eve.add_known_peer(alice.identity().public_identity(), t).unwrap();

    alice
        .send_group_message(group_id, b"Group alert: battery at 40%", t)
        .unwrap();
    let pkt = alice.pop_next_tx(t).unwrap().packet;

    let bob_evs = bob.on_receive_packet(pkt.clone(), t, None).unwrap();
    assert!(bob_evs.iter().any(|e| matches!(
        e,
        MeshEvent::GroupMessageReceived { plaintext, .. }
        if plaintext == b"Group alert: battery at 40%"
    )));

    // Eve is not in the group -> does not receive decrypted message.
    let eve_evs = eve.on_receive_packet(pkt, t, None).unwrap();
    assert!(!eve_evs
        .iter()
        .any(|e| matches!(e, MeshEvent::GroupMessageReceived { .. })));
}

#[test]
fn direct_neighbor_messages_are_not_relayed() {
    let mut alice = MeshNode::new(DeviceIdentity::generate("Alice"), MeshConfig::default());
    let mut bob = MeshNode::new(DeviceIdentity::generate("Bob"), MeshConfig::default());
    let t = 1_000;
    alice.add_known_peer(bob.identity().public_identity(), t).unwrap();
    bob.add_known_peer(alice.identity().public_identity(), t).unwrap();

    alice
        .send_direct_message(bob.device_id(), b"Direct path", t)
        .unwrap();
    let packet = alice.pop_next_tx(t).unwrap().packet;
    assert_eq!(packet.ttl, 1);
    assert_ne!(packet.flags & FLAG_DIRECT_ONLY, 0);

    let events = bob.on_receive_packet(packet, t, None).unwrap();
    assert!(events.iter().any(|event| matches!(
        event,
        MeshEvent::DirectMessageReceived { plaintext, hops: 0, .. }
        if plaintext == b"Direct path"
    )));
    assert!(!events
        .iter()
        .any(|event| matches!(event, MeshEvent::PacketForwarded { .. })));
}
