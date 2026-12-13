package com.meshchat.ui.state

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meshchat.bluetooth.BluetoothMeshEngine
import com.meshchat.media.ImageCompressor
import com.meshchat.media.MessageNotifier
import com.meshchat.media.VoiceNoteManager
import com.meshchat.security.KeystoreIdentityStore
import com.meshchat.service.MeshForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.meshchat_ffi.MediaKindFfi
import uniffi.meshchat_ffi.MeshEngine
import uniffi.meshchat_ffi.MeshEventFfi

enum class MessageDeliveryState { SENDING, DELIVERED, RECEIVED }

enum class MediaKindUi { TEXT, IMAGE, VOICE_NOTE }

data class PeerUiModel(
    val deviceIdHex: String,
    val displayName: String,
    val lastSeenMs: Long,
    val hopCount: Int,
)

data class ChatMessageUiModel(
    val messageIdHex: String,
    val chatId: String,
    val senderName: String,
    val kind: MediaKindUi,
    val text: String = "",
    val mediaBytes: ByteArray? = null,
    val isOutgoing: Boolean,
    val isGroup: Boolean,
    val timestampMs: Long,
    val status: MessageDeliveryState,
    val hops: Int = 0,
)

data class MeshUiState(
    val hasIdentity: Boolean = false,
    val deviceIdHex: String = "",
    val publicKeyHex: String = "",
    val displayName: String = "",
    val bio: String = "Hey there! I am using MeshChat.",
    val profilePhotoBytes: ByteArray? = null,
    val isMeshRunning: Boolean = false,
    val connectedBtNeighbors: Int = 0,
    val relayedPacketsCount: Int = 0,
    val isRecordingVoice: Boolean = false,
    val foregroundServiceEnabled: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val peers: List<PeerUiModel> = emptyList(),
    val messages: List<ChatMessageUiModel> = emptyList(),
    val statusText: String = "Bluetooth Mesh Ready",
    val setupError: String? = null,
) {
    fun profileQrPayload(): String =
        "meshchat://profile?id=$deviceIdHex&name=${Uri.encode(displayName)}&bio=${Uri.encode(bio)}&pub=$publicKeyHex"
}

/**
 * Bluetooth-Only Offline Multi-Hop Mesh ViewModel.
 * - Intermediate phones relay raw encrypted packets over Bluetooth RFCOMM without being able
 *   to decrypt direct messages, images, or voice notes (ChaCha20-Poly1305 + X25519 + Ed25519).
 */
class MeshViewModel(application: Application) : AndroidViewModel(application) {

    private val btMesh = BluetoothMeshEngine(application.applicationContext)
    private val voiceNotes = VoiceNoteManager(application.applicationContext)
    private val notifier = MessageNotifier(application.applicationContext)
    private val keystore = KeystoreIdentityStore(application.applicationContext)
    private val profilePrefs = application.getSharedPreferences("meshchat_profile", android.content.Context.MODE_PRIVATE)
    private val avatarFile = java.io.File(application.filesDir, "profile_avatar.jpg")
    private var engine: MeshEngine? = null
    private var txLoopJob: Job? = null

    private val _uiState = MutableStateFlow(
        MeshUiState(
            hasIdentity = keystore.hasStoredIdentity(),
            bio = profilePrefs.getString("bio", "Hey there! I am using MeshChat.") ?: "Hey there! I am using MeshChat.",
            profilePhotoBytes = if (avatarFile.exists()) runCatching { avatarFile.readBytes() }.getOrNull() else null,
            biometricLockEnabled = profilePrefs.getBoolean("biometric_lock", false),
        )
    )
    val uiState: StateFlow<MeshUiState> = _uiState.asStateFlow()

    init {
        if (keystore.hasStoredIdentity()) {
            val restored = runCatching {
                keystore.loadSecretBundleJson()?.let { secret ->
                    MeshEngine.fromSecretJson(secret)
                }
            }.getOrNull()
            if (restored != null) {
                attachEngine(restored)
            } else {
                runCatching { keystore.clearIdentity() }
                _uiState.update { it.copy(hasIdentity = false) }
            }
        }
    }

    private fun attachEngine(meshEngine: MeshEngine) {
        engine = meshEngine
        _uiState.update {
            it.copy(
                hasIdentity = true,
                setupError = null,
                deviceIdHex = meshEngine.deviceIdHex(),
                publicKeyHex = meshEngine.ed25519PublicHex(),
                displayName = meshEngine.displayName(),
                statusText = "Bluetooth Mesh Ready",
            )
        }
    }

    fun setupIdentity(displayName: String) {
        val clean = displayName.trim().ifEmpty { "User" }.take(24)
        _uiState.update { it.copy(setupError = null, statusText = "Generating Ed25519 + X25519 keys...") }
        viewModelScope.launch(Dispatchers.Default) {
            runCatching {
                val created = MeshEngine.newRandom(clean)
                runCatching { keystore.saveSecretBundleJson(created.exportSecretJson()) }
                attachEngine(created)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        setupError = "Could not start engine: ${err.javaClass.simpleName}: ${err.message}",
                        statusText = "Setup failed",
                    )
                }
            }
        }
    }

    fun ensureBluetoothMeshStarted() {
        if (_uiState.value.isMeshRunning || engine == null) return
        if (!btMesh.isBluetoothEnabled()) {
            _uiState.update { it.copy(statusText = "Please turn ON Bluetooth") }
            return
        }

        _uiState.update { it.copy(isMeshRunning = true, statusText = "Bluetooth Mesh Active • Scanning...") }
        // Automatically start persistent Foreground Service so the mesh relay stays alive in background.
        runCatching { toggleForegroundService(true) }

        btMesh.start(
            scope = viewModelScope,
            onPacketReceived = { packetBytes ->
                val eng = engine ?: return@start
                val now = System.currentTimeMillis().toULong()
                runCatching {
                    val events = eng.onRxPacket(packetBytes, now)
                    if (events.isNotEmpty()) {
                        handleEvents(eng, events, now)
                    }
                }
            },
            onNeighborCountChanged = { count ->
                _uiState.update {
                    it.copy(
                        connectedBtNeighbors = count,
                        statusText = if (count > 0) {
                            "Bluetooth Mesh Active • $count direct link(s)"
                        } else {
                            "Bluetooth Mesh Active • Scanning nearby..."
                        },
                    )
                }
            },
            onNewLinkConnected = {
                // Immediately announce our public keys so both sides & multi-hop peers discover each other!
                runCatching { engine?.announce(System.currentTimeMillis().toULong()) }
            },
            onStatus = { status ->
                _uiState.update { it.copy(statusText = status) }
            },
        )

        // High-speed Bluetooth TX pump (drains own messages, ACKs, Announces, AND multi-hop forwards!)
        txLoopJob?.cancel()
        txLoopJob = viewModelScope.launch(Dispatchers.IO) {
            // Initial announcement
            runCatching { engine?.announce(System.currentTimeMillis().toULong()) }
            var lastAnnounceMs = System.currentTimeMillis()
            while (isActive && _uiState.value.isMeshRunning) {
                val eng = engine
                if (eng != null) {
                    val now = System.currentTimeMillis()
                    // Re-announce every 8s when neighbors are connected so multi-hop peers behind relays discover each other fast!
                    if (btMesh.connectedNeighborCount() > 0 && now - lastAnnounceMs > 8_000L) {
                        runCatching { eng.announce(now.toULong()) }
                        lastAnnounceMs = now
                    }
                    while (true) {
                        val pkt = runCatching { eng.pollTxPacket(now.toULong()) }.getOrNull() ?: break
                        btMesh.broadcastPacket(pkt)
                    }
                }
                delay(40)
            }
        }
    }

    fun refreshDiscovery() {
        val eng = engine ?: return
        if (!_uiState.value.isMeshRunning) {
            ensureBluetoothMeshStarted()
        }
        runCatching {
            eng.announce(System.currentTimeMillis().toULong())
            _uiState.update { it.copy(statusText = "Refreshing Bluetooth mesh peers...") }
        }
    }

    fun sendText(chatId: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        sendMediaInternal(chatId, MediaKindFfi.TEXT, MediaKindUi.TEXT, clean.toByteArray(Charsets.UTF_8), clean)
    }

    fun sendImageUri(chatId: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val jpeg = ImageCompressor.compressUriToJpeg(getApplication(), uri)
            if (jpeg == null) {
                _uiState.update { it.copy(statusText = "Failed to load image") }
                return@launch
            }
            sendMediaInternal(chatId, MediaKindFfi.IMAGE, MediaKindUi.IMAGE, jpeg, "Photo (${jpeg.size / 1024} KB)")
        }
    }

    fun toggleVoiceRecording(chatId: String) {
        if (!_uiState.value.isRecordingVoice) {
            if (voiceNotes.startRecording()) {
                _uiState.update { it.copy(isRecordingVoice = true) }
            } else {
                _uiState.update { it.copy(statusText = "Mic unavailable for voice note") }
            }
        } else {
            _uiState.update { it.copy(isRecordingVoice = false) }
            viewModelScope.launch(Dispatchers.IO) {
                val audioBytes = voiceNotes.stopRecordingAndReadBytes()
                if (audioBytes != null) {
                    sendMediaInternal(
                        chatId,
                        MediaKindFfi.VOICE_NOTE,
                        MediaKindUi.VOICE_NOTE,
                        audioBytes,
                        "Voice note (${audioBytes.size / 1024} KB)",
                    )
                }
            }
        }
    }

    fun playVoiceNote(bytes: ByteArray) {
        voiceNotes.playVoiceBytes(bytes)
    }

    private fun sendMediaInternal(
        chatId: String,
        ffiKind: MediaKindFfi,
        uiKind: MediaKindUi,
        data: ByteArray,
        displayText: String,
    ) {
        val eng = engine ?: return
        val now = System.currentTimeMillis()
        runCatching {
            val msgId = eng.sendDirectMedia(chatId, ffiKind, data, now.toULong())
            val msg = ChatMessageUiModel(
                messageIdHex = msgId,
                chatId = chatId,
                senderName = _uiState.value.displayName,
                kind = uiKind,
                text = displayText,
                mediaBytes = if (uiKind == MediaKindUi.TEXT) null else data,
                isOutgoing = true,
                isGroup = false,
                timestampMs = now,
                status = MessageDeliveryState.SENDING,
            )
            _uiState.update { it.copy(messages = it.messages + msg) }
        }.onFailure { err ->
            _uiState.update { it.copy(statusText = "Send failed: ${err.message}") }
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        profilePrefs.edit().putBoolean("biometric_lock", enabled).apply()
        _uiState.update { it.copy(biometricLockEnabled = enabled) }
    }

    fun toggleForegroundService(enabled: Boolean) {
        val ctx = getApplication<Application>().applicationContext
        val intent = Intent(ctx, MeshForegroundService::class.java).apply {
            action = if (enabled) MeshForegroundService.ACTION_START else MeshForegroundService.ACTION_STOP
        }
        if (enabled) ctx.startForegroundService(intent) else ctx.startService(intent)
        _uiState.update { it.copy(foregroundServiceEnabled = enabled) }
    }

    fun updateProfile(newName: String, newBio: String) {
        val cleanName = newName.trim().ifEmpty { _uiState.value.displayName.ifEmpty { "User" } }.take(24)
        val cleanBio = newBio.trim().take(120)
        profilePrefs.edit().putString("bio", cleanBio).apply()

        // Update Rust identity display_name while preserving existing Ed25519 + X25519 keys!
        viewModelScope.launch(Dispatchers.Default) {
            runCatching {
                val secretJson = keystore.loadSecretBundleJson()
                if (secretJson != null) {
                    val obj = org.json.JSONObject(secretJson)
                    obj.put("display_name", cleanName)
                    val updatedJson = obj.toString()
                    keystore.saveSecretBundleJson(updatedJson)
                    val updatedEngine = MeshEngine.fromSecretJson(updatedJson)
                    engine?.close()
                    engine = updatedEngine
                    updatedEngine.announce(System.currentTimeMillis().toULong())
                }
            }
            _uiState.update {
                it.copy(
                    displayName = cleanName,
                    bio = cleanBio,
                    statusText = "Profile updated",
                )
            }
        }
    }

    fun updateProfilePhoto(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val jpeg = ImageCompressor.compressUriToJpeg(getApplication(), uri, maxDim = 320, maxBytes = 60_000)
            if (jpeg != null) {
                runCatching { avatarFile.writeBytes(jpeg) }
                _uiState.update { it.copy(profilePhotoBytes = jpeg, statusText = "Profile photo updated") }
            }
        }
    }

    fun resetIdentity() {
        stopAll()
        engine = null
        runCatching { keystore.clearIdentity() }
        runCatching { avatarFile.delete() }
        profilePrefs.edit().clear().apply()
        _uiState.update { MeshUiState(hasIdentity = false) }
    }

    private fun stopAll() {
        txLoopJob?.cancel()
        btMesh.stop()
        voiceNotes.stopPlayback()
        voiceNotes.stopRecordingAndReadBytes()
    }

    private fun handleEvents(eng: MeshEngine, events: List<MeshEventFfi>, nowMs: ULong) {
        val peerList = runCatching { eng.listPeers(nowMs) }.getOrDefault(emptyList()).map { p ->
            PeerUiModel(
                deviceIdHex = p.deviceIdHex,
                displayName = p.displayName,
                lastSeenMs = p.lastSeenMs.toLong(),
                hopCount = p.hopCount.toInt(),
            )
        }
        val nameById = peerList.associate { it.deviceIdHex to it.displayName }

        _uiState.update { cur ->
            var msgs = cur.messages
            var relayed = cur.relayedPacketsCount
            var status = cur.statusText

            for (ev in events) {
                when (ev) {
                    is MeshEventFfi.PeerDiscovered -> {
                        val hopText = if (ev.hopCount.toInt() == 0) "direct" else "${ev.hopCount} hop(s)"
                        status = "Discovered ${ev.displayName} ($hopText)"
                    }
                    is MeshEventFfi.DirectMessageReceived -> {
                        val uiKind = ev.kind.toUi()
                        val sender = nameById[ev.fromHex] ?: "Mesh User"
                        val bodyText = if (uiKind == MediaKindUi.TEXT) {
                            String(ev.data, Charsets.UTF_8)
                        } else if (uiKind == MediaKindUi.IMAGE) {
                            "📷 Photo"
                        } else {
                            "🎤 Voice note"
                        }
                        msgs = msgs + ChatMessageUiModel(
                            messageIdHex = ev.messageIdHex,
                            chatId = ev.fromHex,
                            senderName = sender,
                            kind = uiKind,
                            text = bodyText,
                            mediaBytes = if (uiKind == MediaKindUi.TEXT) null else ev.data,
                            isOutgoing = false,
                            isGroup = false,
                            timestampMs = System.currentTimeMillis(),
                            status = MessageDeliveryState.RECEIVED,
                            hops = ev.hops.toInt(),
                        )
                        notifier.notifyMessage(sender, bodyText, ev.messageIdHex.hashCode())
                    }
                    is MeshEventFfi.GroupMessageReceived -> {
                        // Broadcast group channel removed; direct E2E chats only.
                    }
                    is MeshEventFfi.MessageAcknowledged -> {
                        msgs = msgs.map { m ->
                            if (m.messageIdHex == ev.messageIdHex) m.copy(status = MessageDeliveryState.DELIVERED) else m
                        }
                    }
                    is MeshEventFfi.PacketForwarded -> {
                        // Intermediate node relayed encrypted bytes without decrypting!
                        relayed += 1
                    }
                }
            }
            cur.copy(
                peers = peerList,
                messages = msgs,
                relayedPacketsCount = relayed,
                statusText = status,
            )
        }
    }

    private fun MediaKindFfi.toUi(): MediaKindUi = when (this) {
        MediaKindFfi.TEXT -> MediaKindUi.TEXT
        MediaKindFfi.IMAGE -> MediaKindUi.IMAGE
        MediaKindFfi.VOICE_NOTE -> MediaKindUi.VOICE_NOTE
    }

    override fun onCleared() {
        super.onCleared()
        stopAll()
        engine?.close()
    }
}
