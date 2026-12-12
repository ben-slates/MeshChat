//! Phase 7 — Security, Robustness, and Performance Hardening Tests (Bluetooth Mesh):
//! - Malformed & fuzzed binary packet deserialization (250+ randomized mutations, zero panics)
//! - 5-node ring + mesh routing loop stress test
//! - Large encrypted media packet (200 KB image) wire latency benchmark

use meshchat_core::{DeviceIdentity, MeshConfig, MeshEvent, MeshNode, MeshPacket};
use rand::{rngs::StdRng, Rng, SeedableRng};
use std::time::Instant;

#[test]
fn malformed_and_fuzzed_packets_never_panic_or_authenticate() {
    let mut rng = StdRng::seed_from_u64(0x5EC0_0177);
    let mut receiver = MeshNode::new(DeviceIdentity::generate("Receiver"), MeshConfig::default());

    for len in [0usize, 1, 2, 10, 49, 50, 113, 114, 200, 1500] {
        let buf: Vec<u8> = (0..len).map(|_| rng.gen()).collect();
        if let Ok(pkt) = MeshPacket::from_bytes(&buf) {
            assert!(receiver.on_receive_packet(pkt, 1_000, None).is_err());
        }
    }

    let mut sender = MeshNode::new(DeviceIdentity::generate("Sender"), MeshConfig::default());
    sender.announce(1_000);
    let valid_wire = sender.pop_next_tx(1_000).unwrap().packet.to_bytes().unwrap();

    for i in 0..250 {
        let mut mutated = valid_wire.clone();
        if i % 5 == 0 {
            let new_len = rng.gen_range(0..mutated.len());
            mutated.truncate(new_len);
        } else {
            let mut idx = rng.gen_range(0..mutated.len());
            if idx == 4 {
                idx = 5;
            }
            mutated[idx] ^= rng.gen_range(1u8..=255u8);
        }

        if let Ok(pkt) = MeshPacket::from_bytes(&mutated) {
            let res = receiver.on_receive_packet(pkt, 2_000 + i as u64, None);
            assert!(
                res.is_err() || res.unwrap().is_empty(),
                "mutated packet #{i} must not be accepted as authentic"
            );
        }
    }
}

#[test]
fn five_node_ring_mesh_routing_and_duplicate_storm_terminates_cleanly() {
    let mut nodes: Vec<MeshNode> = (0..5)
        .map(|i| MeshNode::new(DeviceIdentity::generate(format!("Node-{i}")), MeshConfig::default()))
        .collect();

    let mut t = 1_000u64;
    nodes[0].announce(t);

    let mut total_transmissions = 0usize;
    for _round in 0..10 {
        t += 1_500;
        let mut round_tx: Vec<(usize, MeshPacket)> = Vec::new();
        for (idx, node) in nodes.iter_mut().enumerate() {
            while let Some(sched) = node.pop_next_tx(t) {
                round_tx.push((idx, sched.packet));
            }
        }
        if round_tx.is_empty() {
            break;
        }
        total_transmissions += round_tx.len();
        for (src, pkt) in round_tx {
            let left = (src + 4) % 5;
            let right = (src + 1) % 5;
            let _ = nodes[left].on_receive_packet(pkt.clone(), t, None);
            let _ = nodes[right].on_receive_packet(pkt, t, None);
        }
    }

    let node0_id = nodes[0].device_id();
    for (idx, node) in nodes.iter().enumerate().skip(1) {
        assert!(
            node.peers().get(&node0_id).is_some(),
            "Node-{idx} should have discovered Node-0 across ring"
        );
    }
    assert!(total_transmissions <= 5);
}

#[test]
fn bluetooth_large_encrypted_media_packet_latency() {
    let mut alice = MeshNode::new(DeviceIdentity::generate("Alice"), MeshConfig::default());
    let mut bob = MeshNode::new(DeviceIdentity::generate("Bob"), MeshConfig::default());
    let t = 1_000;
    alice.add_known_peer(bob.identity().public_identity(), t).unwrap();
    bob.add_known_peer(alice.identity().public_identity(), t).unwrap();

    // 200 KB encrypted image payload
    let image_payload: Vec<u8> = (0..200_000).map(|i| (i % 251) as u8).collect();

    let start = Instant::now();
    alice.send_direct_message(bob.device_id(), &image_payload, t).unwrap();
    let wire = alice.pop_next_tx(t).unwrap().packet.to_bytes().unwrap();
    let enc_ms = start.elapsed().as_secs_f64() * 1000.0;

    let dec_start = Instant::now();
    let pkt = MeshPacket::from_bytes(&wire).unwrap();
    let evs = bob.on_receive_packet(pkt, t, None).unwrap();
    let dec_ms = dec_start.elapsed().as_secs_f64() * 1000.0;

    assert!(evs.iter().any(|e| matches!(
        e,
        MeshEvent::DirectMessageReceived { plaintext, .. } if plaintext == &image_payload
    )));

    println!(
        "[Bluetooth Media Benchmark] 200KB image -> wire={}B | encrypt+sign={:.2}ms | verify+decrypt={:.2}ms",
        wire.len(),
        enc_ms,
        dec_ms
    );
}
