# MeshChat Development Guide

## Prerequisites

- **Rust** (stable toolchain via `rustup`, verified on `rustc 1.100.1`)
- **Linux real-audio build (`desktop/audio` / `cpal`)**: requires ALSA development headers (`sudo apt install libasound2-dev pkg-config`)
- **Windows real-audio build**: WASAPI is supported natively via `cpal`
- **Android build (`android/`)**: Android Studio / Android SDK 35 + NDK + `cargo-ndk` (to compile `libmeshchat_ffi.so` for `arm64-v8a` / `armeabi-v7a` / `x86_64`)
- **Desktop UI build (`desktop/app/`)**: JDK 17+ and Gradle 8.x (Compose Multiplatform)

## Building & Testing the Rust Core, Modem, and FFI

```bash
# Run all unit, integration, FFI interop, and Phase 7 security/perf tests
cargo test --workspace --release -- --nocapture

# Run software loopback demo for Profile A (1-8 kHz) and Profile B (17.5-20 kHz)
cargo run --release -p meshchat-modem --example loopback_demo -- "Hello MeshChat!"
```

## Regenerating UniFFI Kotlin Bindings

```bash
cargo build -p meshchat-ffi
cargo run -p meshchat-ffi --bin uniffi-bindgen -- generate \
  --library target/debug/libmeshchat_ffi.so \
  --language kotlin \
  --out-dir android/app/src/main/java

cargo run -p meshchat-ffi --bin uniffi-bindgen -- generate \
  --library target/debug/libmeshchat_ffi.so \
  --language kotlin \
  --out-dir desktop/app/src/main/kotlin
```

## Cross-Compiling Native Android `.so` Libraries

```bash
cargo install cargo-ndk
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o android/app/src/main/jniLibs build --release -p meshchat-ffi
```

## Building the Desktop Real-Audio CLI (`desktop/audio`)

```bash
# Linux: sudo apt install libasound2-dev pkg-config
cargo build --release --manifest-path desktop/audio/Cargo.toml

# List speakers/microphones
cargo run --manifest-path desktop/audio/Cargo.toml -- devices

# Transmit via speakers / receive via microphone
cargo run --manifest-path desktop/audio/Cargo.toml -- tx --profile compat "Hello over air!"
cargo run --manifest-path desktop/audio/Cargo.toml -- rx --profile compat --timeout 30
```
