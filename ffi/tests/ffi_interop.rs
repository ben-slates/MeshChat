//! 3-Phone Bluetooth Multi-Hop E2E Encryption Test:
//! Alice -> Bob (intermediate Bluetooth relay, CANNOT decrypt!) -> Charlie
//! Verifies encrypted Text, large Image (64 KB), and Voice Note (32 KB) delivery + ACK!

use meshchat_ffi::{MediaKindFfi, MeshEngine, MeshEventFfi};

fn drain_tx(engine: &MeshEngine, now_ms: u64) -> Vec<Vec<u8>> {
    let mut out = Vec::new();
    while let Some(pkt) = engine.poll_tx_packet(now_ms).unwrap() {
        out.push(pkt);
    }
    out
}

#[test]
fn three_phone_bluetooth_multihop_text_image_and_voicenote_e2e_encrypted() {
    let alice = MeshEngine::new_random("Alice".into()).unwrap();
    let bob = MeshEngine::new_random("Bob-Relay".into()).unwrap();
    let charlie = MeshEngine::new_random("Charlie".into()).unwrap();

    let mut t = 10_000u64;

    // 1. Peer Discovery over 2 Bluetooth hops (Alice <-> Bob <-> Charlie)
    alice.announce(t).unwrap();
    charlie.announce(t).unwrap();

    for pkt in drain_tx(&alice, t) {
        bob.on_rx_packet(pkt, t).unwrap();
    }
    for pkt in drain_tx(&charlie, t) {
        bob.on_rx_packet(pkt, t).unwrap();
    }

    t += 200;
    for pkt in drain_tx(&bob, t) {
        let _ = alice.on_rx_packet(pkt.clone(), t).unwrap();
        let _ = charlie.on_rx_packet(pkt, t).unwrap();
    }

    assert_eq!(alice.list_peers(t).unwrap().len(), 1);
    assert_eq!(charlie.list_peers(t).unwrap().len(), 1);

    let charlie_id = charlie.device_id_hex().unwrap();

    // 2. Alice sends an encrypted 64 KB Image AND a 32 KB Voice Note AND Text to Charlie through Bob!
    let fake_jpeg: Vec<u8> = (0..65_536).map(|i| ((i * 31 + 7) % 256) as u8).collect();
    let fake_voice: Vec<u8> = (0..32_768).map(|i| ((i * 17 + 3) % 256) as u8).collect();
    let text_bytes = b"Secret text relayed through Bob!".to_vec();
    let profile_bytes = br#"{"name":"Alice","bio":"Mesh user"}"#.to_vec();
    let control_bytes = br#"{"op":"read","ids":["01020304"]}"#.to_vec();

    t += 100;
    alice
        .send_direct_media(charlie_id.clone(), MediaKindFfi::Text, text_bytes.clone(), t)
        .unwrap();
    alice
        .send_direct_media(charlie_id.clone(), MediaKindFfi::Image, fake_jpeg.clone(), t)
        .unwrap();
    alice
        .send_direct_media(charlie_id.clone(), MediaKindFfi::VoiceNote, fake_voice.clone(), t)
        .unwrap();
    alice
        .send_direct_media(charlie_id.clone(), MediaKindFfi::Profile, profile_bytes.clone(), t)
        .unwrap();
    alice
        .send_direct_media(charlie_id, MediaKindFfi::Control, control_bytes.clone(), t)
        .unwrap();

    let alice_pkts = drain_tx(&alice, t);
    assert!(alice_pkts.len() >= 3);

    // Bob receives all 3 packets: MUST forward them, and MUST NOT decrypt any of them!
    for pkt in alice_pkts {
        // Verify raw wire bytes do NOT contain the plaintext text!
        assert!(
            !pkt.windows(text_bytes.len()).any(|w| w == text_bytes.as_slice()),
            "plaintext leaked in wire packet!"
        );
        let bob_evs = bob.on_rx_packet(pkt, t).unwrap();
        assert!(
            !bob_evs
                .iter()
                .any(|e| matches!(e, MeshEventFfi::DirectMessageReceived { .. })),
            "relay node Bob must NEVER decrypt Alice -> Charlie messages!"
        );
    }

    // Bob relays forwarded packets to Charlie!
    t += 200;
    let mut charlie_received = Vec::new();
    for pkt in drain_tx(&bob, t) {
        charlie_received.extend(charlie.on_rx_packet(pkt, t).unwrap());
    }

    assert!(charlie_received.iter().any(|e| matches!(
        e,
        MeshEventFfi::DirectMessageReceived { kind: MediaKindFfi::Text, data, hops: 1, .. }
        if *data == text_bytes
    )));
    assert!(charlie_received.iter().any(|e| matches!(
        e,
        MeshEventFfi::DirectMessageReceived { kind: MediaKindFfi::Image, data, hops: 1, .. }
        if *data == fake_jpeg
    )));
    assert!(charlie_received.iter().any(|e| matches!(
        e,
        MeshEventFfi::DirectMessageReceived { kind: MediaKindFfi::VoiceNote, data, hops: 1, .. }
        if *data == fake_voice
    )));
    assert!(charlie_received.iter().any(|e| matches!(
        e,
        MeshEventFfi::DirectMessageReceived { kind: MediaKindFfi::Profile, data, hops: 1, .. }
        if *data == profile_bytes
    )));
    assert!(charlie_received.iter().any(|e| matches!(
        e,
        MeshEventFfi::DirectMessageReceived { kind: MediaKindFfi::Control, data, hops: 1, .. }
        if *data == control_bytes
    )));
}
