# MeshChat Android Application

Native Android Kotlin + Jetpack Compose application implementing:
- **11 Compose Screens** (`app/src/main/java/com/meshchat/ui/screens/`): Splash, Onboarding (mic rationale), Device Identity Setup, Home Dashboard, Nearby Devices, Private Conversations, Group Conversations, Message Details, Audio Configuration, Security Settings, Application Settings
- **Native 48 kHz Float32 Audio Engine** (`audio/src/main/java/com/meshchat/audio/AcousticAudioEngine.kt`) using `AudioRecord` + `AudioTrack` with half-duplex TX gating and hardware device selection
- **Android Foreground Service** (`MeshForegroundService.kt`) for continuous acoustic listening
- **Android Keystore AES-256-GCM** (`KeystoreIdentityStore.kt`) protecting `IdentitySecretBundle` at rest
- **Generated UniFFI Kotlin Bindings** (`app/src/main/java/uniffi/meshchat_ffi/meshchat_ffi.kt`)
- **Zero Radio Permissions**: `AndroidManifest.xml` requests ONLY `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, and `POST_NOTIFICATIONS`
