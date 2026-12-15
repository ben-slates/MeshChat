# Security Policy

## Reporting a Vulnerability

Please report suspected vulnerabilities privately through the repository's **GitHub Security Advisories** page: <https://github.com/ben-slates/MeshChat/security/advisories/new>. Include the affected release, Android version/device where relevant, reproduction steps, and security impact. Do not include another person's private messages, keys, or personal data in a report.

Please allow the maintainers reasonable time to investigate and prepare a fix before public disclosure. Do not use MeshChat to test against people or devices without their permission.

## Supported Releases

The latest release published on the [GitHub Releases page](https://github.com/ben-slates/MeshChat/releases) is the supported release. Update to the latest APK before reporting an issue; older builds may lack fixes and protocol improvements.

## Security Design and Limitations

- MeshChat is an offline Android application. It uses Bluetooth Low Energy for discovery and transport and does not require an account or application server.
- Direct messages use X25519-derived keys, ChaCha20-Poly1305 authenticated encryption, and Ed25519-signed mesh packets. Intermediate relays forward opaque packets. A direct BLE neighbor is sent a TTL-1 packet; farther peers use the multi-hop route.
- The app's cryptographic identity and verified device name are created once and are not changeable/resettable from Settings. Its private identity bundle is encrypted at rest using Android Keystore-backed AES-GCM. There is currently no supported identity backup/restore flow; reinstalling or clearing app data can make the identity unrecoverable. Do not uninstall or clear data if you need to retain that identity.
- Contact nicknames are local display labels. They do not alter the contact's verified public identity.
- Private group invitations carry a shared group key inside an end-to-end encrypted direct message to selected peers. The application does not provide per-member key revocation or prevent an invited member from sharing that key. To change group membership, create a new group and invite the intended members.
- **Nearby Public is public.** The room key is intentionally shared by all MeshChat installations; do not send private, sensitive, or identifying information there.
- Bluetooth range is not an authentication boundary. Mesh peers may be reached through relays, and reported proximity should not be treated as proof of physical location.

## Security Issues vs. Feature Requests

Use GitHub Issues for non-sensitive bugs and feature requests. Do not publish exploit details, private keys, decrypted messages, or unredacted device data in a public issue.
