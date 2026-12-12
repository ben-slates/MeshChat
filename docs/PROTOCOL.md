# MeshChat Protocol Overview

MeshChat uses a two-layer protocol stack:

1. **Acoustic Link Layer** — specified in [protocol/acoustic-protocol.md](../protocol/acoustic-protocol.md).
   Handles physical waveform generation (48 kHz mono Float32 PCM), linear FM chirp synchronization, 4-FSK / 8-FSK modulation, two-stage Reed-Solomon GF(2^8) forward error correction, and CRC-16/CRC-32 integrity validation.
2. **Mesh Network Layer** — specified in [protocol/packet-format.md](../protocol/packet-format.md).
   Handles cryptographic identities, authenticated encryption, Ed25519 packet signing, TTL multi-hop forwarding, LRU deduplication, peer announcements, and acknowledgements.
