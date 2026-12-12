package com.meshchat.ui.state

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meshchat.bluetooth.BluetoothMeshEngine
import com.meshchat.media.ImageCompressor
import com.meshchat.media.MessageNotifier
import com.meshchat.media.VoiceNoteManager
import com.meshchat.security.KeystoreIdentityStore
import com.meshchat.service.MeshForegroundService
import com.meshchat.ui.theme.AppThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import uniffi.meshchat_ffi.MediaKindFfi
import uniffi.meshchat_ffi.MeshEngine
import uniffi.meshchat_ffi.MeshEventFfi
import java.io.File
import java.security.SecureRandom

enum class MessageDeliveryState { SENDING, DELIVERED, RECEIVED }

enum class MediaKindUi { TEXT, IMAGE, VOICE_NOTE, FILE }

data class PeerUiModel(
    val deviceIdHex: String,
    val displayName: String,
    val lastSeenMs: Long,
    val hopCount: Int,
)

data class SavedContact(
    val deviceIdHex: String,
    val displayName: String,
)

data class MeshGroup(
    val groupIdHex: String,
    val name: String,
    val passphrase: String,
    val memberIds: List<String>,
)

data class ChatMessageUiModel(
    val messageIdHex: String,
    val chatId: String,
    val senderName: String,
    val kind: MediaKindUi,
    val text: String = "",
    val replyPreview: String? = null,
    val fileName: String? = null,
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
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val notificationsEnabled: Boolean = true,
    val biometricLockEnabled: Boolean = false,
    val foregroundServiceEnabled: Boolean = false,
    val isMeshRunning: Boolean = false,
    val connectedBtNeighbors: Int = 0,
    val relayedPacketsCount: Int = 0,
    val isRecordingVoice: Boolean = false,
    val peers: List<PeerUiModel> = emptyList(),
    val savedContacts: List<SavedContact> = emptyList(),
    val groups: List<MeshGroup> = emptyList(),
    val messages: List<ChatMessageUiModel> = emptyList(),
    val unreadCounts: Map<String, Int> = emptyMap(),
    val activeOpenChatId: String? = null,
    val cacheSizeKb: Long = 0L,
    val statusText: String = "Bluetooth Mesh Ready",
    val setupError: String? = null,
) {
    fun profileQrPayload(): String =
        "meshchat://profile?id=$deviceIdHex&name=${Uri.encode(displayName)}&bio=${Uri.encode(bio)}&pub=$publicKeyHex"
}

class MeshViewModel(application: Application) : AndroidViewModel(application) {

    private val btMesh = BluetoothMeshEngine(application.applicationContext)
    private val voiceNotes = VoiceNoteManager(application.applicationContext)
    private val notifier = MessageNotifier(application.applicationContext)
    private val keystore = KeystoreIdentityStore(application.applicationContext)
    private val prefs = application.getSharedPreferences("meshchat_profile", Context.MODE_PRIVATE)
    private val avatarFile = File(application.filesDir, "profile_avatar.jpg")

    private var engine: MeshEngine? = null
    private var txLoopJob: Job? = null

    private val _uiState = MutableStateFlow(
        MeshUiState(
            hasIdentity = keystore.hasStoredIdentity(),
            bio = prefs.getString("bio", "Hey there! I am using MeshChat.") ?: "Hey there! I am using MeshChat.",
            profilePhotoBytes = if (avatarFile.exists()) runCatching { avatarFile.readBytes() }.getOrNull() else null,
            themeMode = runCatching {
                AppThemeMode.valueOf(prefs.getString("theme_mode", AppThemeMode.DARK.name) ?: AppThemeMode.DARK.name)
            }.getOrDefault(AppThemeMode.DARK),
            notificationsEnabled = prefs.getBoolean("notifications_enabled", true),
            biometricLockEnabled = prefs.getBoolean("biometric_lock", false),
            savedContacts = loadSavedContacts(),
            groups = loadSavedGroups(),
            cacheSizeKb = computeCacheSizeKb(),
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
        // Re-join all persisted encrypted groups in the Rust core
        for (g in _uiState.value.groups) {
            runCatching { meshEngine.joinGroup(g.groupIdHex, g.passphrase) }
        }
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
        _uiState.update { it.copy(setupError = null, statusText = "Generating encryption keys...") }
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
        runCatching { toggleForegroundService(true) }

        btMesh.start(
            scope = viewModelScope,
            onPacketReceived = { packetBytes ->
                val eng = engine ?: return@start
                val now = System.currentTimeMillis().toULong()
                runCatching {
                    val events = eng.onRxPacket(packetBytes, now)
                    if (events.isNotEmpty()) handleEvents(eng, events, now)
                }
            },
            onNeighborCountChanged = { count ->
                _uiState.update {
                    it.copy(
                        connectedBtNeighbors = count,
                        statusText = if (count > 0) "Bluetooth Mesh • $count direct link(s)" else "Bluetooth Mesh • Scanning...",
                    )
                }
            },
            onNewLinkConnected = {
                runCatching { engine?.announce(System.currentTimeMillis().toULong()) }
            },
            onStatus = { status -> _uiState.update { it.copy(statusText = status) } },
        )

        txLoopJob?.cancel()
        txLoopJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching { engine?.announce(System.currentTimeMillis().toULong()) }
            var lastAnnounceMs = System.currentTimeMillis()
            while (isActive && _uiState.value.isMeshRunning) {
                val eng = engine
                if (eng != null) {
                    val now = System.currentTimeMillis()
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
        if (!_uiState.value.isMeshRunning) ensureBluetoothMeshStarted()
        runCatching {
            eng.announce(System.currentTimeMillis().toULong())
            _uiState.update { it.copy(statusText = "Scanning nearby Bluetooth mesh...") }
        }
    }

    fun setOpenChat(chatId: String?) {
        _uiState.update { cur ->
            val updatedUnread = if (chatId != null) cur.unreadCounts - chatId else cur.unreadCounts
            cur.copy(activeOpenChatId = chatId, unreadCounts = updatedUnread)
        }
    }

    // --- Contacts Management ---

    fun addContact(peer: PeerUiModel) {
        _uiState.update { cur ->
            if (cur.savedContacts.any { it.deviceIdHex == peer.deviceIdHex }) return@update cur
            val next = cur.savedContacts + SavedContact(peer.deviceIdHex, peer.displayName)
            saveContacts(next)
            cur.copy(savedContacts = next)
        }
    }

    fun removeContact(deviceIdHex: String) {
        _uiState.update { cur ->
            val next = cur.savedContacts.filterNot { it.deviceIdHex == deviceIdHex }
            saveContacts(next)
            cur.copy(savedContacts = next)
        }
    }

    // --- Groups Management ---

    fun createGroup(name: String, passphrase: String, initialMembers: List<String>) {
        val cleanName = name.trim().ifEmpty { "Mesh Group" }.take(32)
        val cleanSecret = passphrase.trim().ifEmpty { "meshchat-group-${System.currentTimeMillis()}" }
        val groupId = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val group = MeshGroup(groupId, cleanName, cleanSecret, initialMembers.distinct())
        runCatching { engine?.joinGroup(group.groupIdHex, group.passphrase) }
        _uiState.update { cur ->
            val next = cur.groups + group
            saveGroups(next)
            cur.copy(groups = next)
        }
    }

    fun joinExistingGroup(groupIdHex: String, name: String, passphrase: String) {
        val cleanId = groupIdHex.trim().lowercase()
        if (cleanId.length != 16 || passphrase.isBlank()) return
        val group = MeshGroup(cleanId, name.trim().ifEmpty { "Group ${cleanId.take(6)}" }, passphrase.trim(), emptyList())
        runCatching { engine?.joinGroup(group.groupIdHex, group.passphrase) }
        _uiState.update { cur ->
            val next = cur.groups.filterNot { it.groupIdHex == cleanId } + group
            saveGroups(next)
            cur.copy(groups = next)
        }
    }

    fun addGroupMember(groupIdHex: String, memberIdHex: String) {
        _uiState.update { cur ->
            val next = cur.groups.map { g ->
                if (g.groupIdHex == groupIdHex && memberIdHex !in g.memberIds) {
                    g.copy(memberIds = g.memberIds + memberIdHex)
                } else g
            }
            saveGroups(next)
            cur.copy(groups = next)
        }
    }

    fun removeGroupMember(groupIdHex: String, memberIdHex: String) {
        _uiState.update { cur ->
            val next = cur.groups.map { g ->
                if (g.groupIdHex == groupIdHex) g.copy(memberIds = g.memberIds - memberIdHex) else g
            }
            saveGroups(next)
            cur.copy(groups = next)
        }
    }

    fun deleteGroup(groupIdHex: String) {
        _uiState.update { cur ->
            val next = cur.groups.filterNot { it.groupIdHex == groupIdHex }
            saveGroups(next)
            cur.copy(groups = next)
        }
    }

    // --- Messaging & Media ---

    fun sendText(chatId: String, text: String, isGroup: Boolean, replyPreview: String? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val wireText = if (!replyPreview.isNullOrBlank()) "↩ $replyPreview\n$clean" else clean
        sendMediaInternal(
            chatId = chatId,
            isGroup = isGroup,
            ffiKind = MediaKindFfi.TEXT,
            uiKind = MediaKindUi.TEXT,
            data = wireText.toByteArray(Charsets.UTF_8),
            displayText = clean,
            replyPreview = replyPreview,
        )
    }

    fun sendImageUri(chatId: String, uri: Uri, isGroup: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val jpeg = ImageCompressor.compressUriToJpeg(getApplication(), uri) ?: return@launch
            sendMediaInternal(chatId, isGroup, MediaKindFfi.IMAGE, MediaKindUi.IMAGE, jpeg, "📷 Photo (${jpeg.size / 1024} KB)")
        }
    }

    fun sendFileUri(chatId: String, uri: Uri, isGroup: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val fileName = resolveFileName(app, uri).take(60)
            val raw = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@launch
            if (raw.isEmpty() || raw.size > 400_000) {
                _uiState.update { it.copy(statusText = "File too large for BLE mesh (max 400 KB)") }
                return@launch
            }
            val nameBytes = fileName.toByteArray(Charsets.UTF_8)
            val packed = ByteArray(1 + nameBytes.size + raw.size)
            packed[0] = nameBytes.size.toByte()
            System.arraycopy(nameBytes, 0, packed, 1, nameBytes.size)
            System.arraycopy(raw, 0, packed, 1 + nameBytes.size, raw.size)
            sendMediaInternal(
                chatId = chatId,
                isGroup = isGroup,
                ffiKind = MediaKindFfi.FILE,
                uiKind = MediaKindUi.FILE,
                data = packed,
                displayText = fileName,
                fileName = fileName,
            )
        }
    }

    fun toggleVoiceRecording(chatId: String, isGroup: Boolean) {
        if (!_uiState.value.isRecordingVoice) {
            if (voiceNotes.startRecording()) {
                _uiState.update { it.copy(isRecordingVoice = true) }
            }
        } else {
            _uiState.update { it.copy(isRecordingVoice = false) }
            viewModelScope.launch(Dispatchers.IO) {
                val audioBytes = voiceNotes.stopRecordingAndReadBytes() ?: return@launch
                sendMediaInternal(
                    chatId = chatId,
                    isGroup = isGroup,
                    ffiKind = MediaKindFfi.VOICE_NOTE,
                    uiKind = MediaKindUi.VOICE_NOTE,
                    data = audioBytes,
                    displayText = "🎤 Voice note (${audioBytes.size / 1024} KB)",
                )
            }
        }
    }

    fun forwardMessage(msg: ChatMessageUiModel, targetChatId: String, targetIsGroup: Boolean) {
        when (msg.kind) {
            MediaKindUi.TEXT -> sendText(targetChatId, msg.text, targetIsGroup)
            MediaKindUi.IMAGE -> msg.mediaBytes?.let {
                sendMediaInternal(targetChatId, targetIsGroup, MediaKindFfi.IMAGE, MediaKindUi.IMAGE, it, msg.text)
            }
            MediaKindUi.VOICE_NOTE -> msg.mediaBytes?.let {
                sendMediaInternal(targetChatId, targetIsGroup, MediaKindFfi.VOICE_NOTE, MediaKindUi.VOICE_NOTE, it, msg.text)
            }
            MediaKindUi.FILE -> msg.mediaBytes?.let {
                sendMediaInternal(targetChatId, targetIsGroup, MediaKindFfi.FILE, MediaKindUi.FILE, it, msg.text, fileName = msg.fileName)
            }
        }
    }

    fun deleteMessage(messageIdHex: String) {
        _uiState.update { cur -> cur.copy(messages = cur.messages.filterNot { it.messageIdHex == messageIdHex }) }
    }

    fun playVoiceNote(bytes: ByteArray) {
        voiceNotes.playVoiceBytes(bytes)
    }

    private fun sendMediaInternal(
        chatId: String,
        isGroup: Boolean,
        ffiKind: MediaKindFfi,
        uiKind: MediaKindUi,
        data: ByteArray,
        displayText: String,
        replyPreview: String? = null,
        fileName: String? = null,
    ) {
        val eng = engine ?: return
        val now = System.currentTimeMillis()
        runCatching {
            val msgId = if (isGroup) {
                eng.sendGroupMedia(chatId, ffiKind, data, now.toULong())
            } else {
                eng.sendDirectMedia(chatId, ffiKind, data, now.toULong())
            }
            val msg = ChatMessageUiModel(
                messageIdHex = msgId,
                chatId = chatId,
                senderName = _uiState.value.displayName,
                kind = uiKind,
                text = displayText,
                replyPreview = replyPreview,
                fileName = fileName,
                mediaBytes = if (uiKind == MediaKindUi.TEXT) null else data,
                isOutgoing = true,
                isGroup = isGroup,
                timestampMs = now,
                status = MessageDeliveryState.SENDING,
            )
            _uiState.update { it.copy(messages = it.messages + msg) }
        }.onFailure { err ->
            _uiState.update { it.copy(statusText = "Send failed: ${err.message}") }
        }
    }

    // --- Profile, Theme, Storage & Security Settings ---

    fun setThemeMode(mode: AppThemeMode) {
        prefs.edit().putString("theme_mode", mode.name).apply()
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("notifications_enabled", enabled).apply()
        _uiState.update { it.copy(notificationsEnabled = enabled) }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("biometric_lock", enabled).apply()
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
        prefs.edit().putString("bio", cleanBio).apply()
        viewModelScope.launch(Dispatchers.Default) {
            runCatching {
                val secretJson = keystore.loadSecretBundleJson()
                if (secretJson != null) {
                    val obj = JSONObject(secretJson)
                    obj.put("display_name", cleanName)
                    val updatedJson = obj.toString()
                    keystore.saveSecretBundleJson(updatedJson)
                    val updatedEngine = MeshEngine.fromSecretJson(updatedJson)
                    for (g in _uiState.value.groups) {
                        runCatching { updatedEngine.joinGroup(g.groupIdHex, g.passphrase) }
                    }
                    engine?.close()
                    engine = updatedEngine
                    updatedEngine.announce(System.currentTimeMillis().toULong())
                }
            }
            _uiState.update { it.copy(displayName = cleanName, bio = cleanBio, statusText = "Profile updated") }
        }
    }

    fun updateProfilePhoto(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val jpeg = ImageCompressor.compressUriToJpeg(getApplication(), uri, maxDim = 320, maxBytes = 60_000)
            if (jpeg != null) {
                runCatching { avatarFile.writeBytes(jpeg) }
                _uiState.update { it.copy(profilePhotoBytes = jpeg, cacheSizeKb = computeCacheSizeKb()) }
            }
        }
    }

    fun clearMediaCache() {
        viewModelScope.launch(Dispatchers.IO) {
            getApplication<Application>().cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
            _uiState.update { it.copy(cacheSizeKb = computeCacheSizeKb(), statusText = "Cache cleared") }
        }
    }

    fun clearAllMessages() {
        _uiState.update { it.copy(messages = emptyList(), unreadCounts = emptyMap(), statusText = "Message history cleared") }
    }

    fun resetIdentity() {
        stopAll()
        engine = null
        runCatching { keystore.clearIdentity() }
        runCatching { avatarFile.delete() }
        prefs.edit().clear().apply()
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
            PeerUiModel(p.deviceIdHex, p.displayName, p.lastSeenMs.toLong(), p.hopCount.toInt())
        }
        val nameById = peerList.associate { it.deviceIdHex to it.displayName }

        _uiState.update { cur ->
            var msgs = cur.messages
            var unread = cur.unreadCounts
            var relayed = cur.relayedPacketsCount
            var status = cur.statusText

            for (ev in events) {
                when (ev) {
                    is MeshEventFfi.PeerDiscovered -> {
                        val hopText = if (ev.hopCount.toInt() == 0) "direct" else "${ev.hopCount} hop(s)"
                        status = "Discovered ${ev.displayName} ($hopText)"
                    }
                    is MeshEventFfi.DirectMessageReceived -> {
                        val parsed = decodeIncomingMedia(ev.kind, ev.data)
                        val sender = nameById[ev.fromHex] ?: "Mesh User"
                        msgs = msgs + ChatMessageUiModel(
                            messageIdHex = ev.messageIdHex,
                            chatId = ev.fromHex,
                            senderName = sender,
                            kind = parsed.kind,
                            text = parsed.displayText,
                            replyPreview = parsed.replyPreview,
                            fileName = parsed.fileName,
                            mediaBytes = parsed.mediaBytes,
                            isOutgoing = false,
                            isGroup = false,
                            timestampMs = System.currentTimeMillis(),
                            status = MessageDeliveryState.RECEIVED,
                            hops = ev.hops.toInt(),
                        )
                        if (cur.activeOpenChatId != ev.fromHex) {
                            unread = unread + (ev.fromHex to ((unread[ev.fromHex] ?: 0) + 1))
                        }
                        if (cur.notificationsEnabled) {
                            notifier.notifyMessage(sender, parsed.displayText, ev.messageIdHex.hashCode())
                        }
                    }
                    is MeshEventFfi.GroupMessageReceived -> {
                        val parsed = decodeIncomingMedia(ev.kind, ev.data)
                        val sender = nameById[ev.fromHex] ?: "Mesh User"
                        val groupName = cur.groups.firstOrNull { it.groupIdHex == ev.groupIdHex }?.name ?: "Group"
                        msgs = msgs + ChatMessageUiModel(
                            messageIdHex = ev.messageIdHex,
                            chatId = ev.groupIdHex,
                            senderName = sender,
                            kind = parsed.kind,
                            text = parsed.displayText,
                            replyPreview = parsed.replyPreview,
                            fileName = parsed.fileName,
                            mediaBytes = parsed.mediaBytes,
                            isOutgoing = false,
                            isGroup = true,
                            timestampMs = System.currentTimeMillis(),
                            status = MessageDeliveryState.RECEIVED,
                            hops = ev.hops.toInt(),
                        )
                        if (cur.activeOpenChatId != ev.groupIdHex) {
                            unread = unread + (ev.groupIdHex to ((unread[ev.groupIdHex] ?: 0) + 1))
                        }
                        if (cur.notificationsEnabled) {
                            notifier.notifyMessage("$sender ($groupName)", parsed.displayText, ev.messageIdHex.hashCode())
                        }
                    }
                    is MeshEventFfi.MessageAcknowledged -> {
                        msgs = msgs.map { m ->
                            if (m.messageIdHex == ev.messageIdHex) m.copy(status = MessageDeliveryState.DELIVERED) else m
                        }
                    }
                    is MeshEventFfi.PacketForwarded -> relayed += 1
                }
            }
            cur.copy(
                peers = peerList,
                messages = msgs,
                unreadCounts = unread,
                relayedPacketsCount = relayed,
                statusText = status,
            )
        }
    }

    private data class DecodedMedia(
        val kind: MediaKindUi,
        val displayText: String,
        val replyPreview: String? = null,
        val fileName: String? = null,
        val mediaBytes: ByteArray? = null,
    )

    private fun decodeIncomingMedia(kind: MediaKindFfi, data: ByteArray): DecodedMedia = when (kind) {
        MediaKindFfi.TEXT -> {
            val raw = String(data, Charsets.UTF_8)
            if (raw.startsWith("↩ ") && raw.contains('\n')) {
                val idx = raw.indexOf('\n')
                DecodedMedia(MediaKindUi.TEXT, raw.substring(idx + 1), replyPreview = raw.substring(2, idx))
            } else {
                DecodedMedia(MediaKindUi.TEXT, raw)
            }
        }
        MediaKindFfi.IMAGE -> DecodedMedia(MediaKindUi.IMAGE, "📷 Photo", mediaBytes = data)
        MediaKindFfi.VOICE_NOTE -> DecodedMedia(MediaKindUi.VOICE_NOTE, "🎤 Voice note", mediaBytes = data)
        MediaKindFfi.FILE -> {
            if (data.size > 2) {
                val nLen = (data[0].toInt() and 0xFF).coerceAtMost(data.size - 1)
                val name = String(data, 1, nLen, Charsets.UTF_8)
                val body = data.copyOfRange(1 + nLen, data.size)
                DecodedMedia(MediaKindUi.FILE, name, fileName = name, mediaBytes = body)
            } else {
                DecodedMedia(MediaKindUi.FILE, "File", fileName = "file.bin", mediaBytes = data)
            }
        }
    }

    private fun resolveFileName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx) ?: "attachment"
        }
        return uri.lastPathSegment ?: "attachment"
    }

    private fun computeCacheSizeKb(): Long {
        val cacheBytes = getApplication<Application>().cacheDir.listFiles()?.sumOf { it.length() } ?: 0L
        val avatarBytes = if (avatarFile.exists()) avatarFile.length() else 0L
        return (cacheBytes + avatarBytes) / 1024L
    }

    private fun saveContacts(list: List<SavedContact>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(JSONObject().put("id", c.deviceIdHex).put("name", c.displayName))
        }
        prefs.edit().putString("contacts_json", arr.toString()).apply()
    }

    private fun loadSavedContacts(): List<SavedContact> = runCatching {
        val raw = prefs.getString("contacts_json", null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SavedContact(o.getString("id"), o.getString("name"))
        }
    }.getOrDefault(emptyList())

    private fun saveGroups(list: List<MeshGroup>) {
        val arr = JSONArray()
        for (g in list) {
            val members = JSONArray()
            g.memberIds.forEach { members.put(it) }
            arr.put(
                JSONObject()
                    .put("id", g.groupIdHex)
                    .put("name", g.name)
                    .put("pass", g.passphrase)
                    .put("members", members)
            )
        }
        prefs.edit().putString("groups_json", arr.toString()).apply()
    }

    private fun loadSavedGroups(): List<MeshGroup> = runCatching {
        val raw = prefs.getString("groups_json", null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val mArr = o.optJSONArray("members") ?: JSONArray()
            val members = (0 until mArr.length()).map { j -> mArr.getString(j) }
            MeshGroup(o.getString("id"), o.getString("name"), o.getString("pass"), members)
        }
    }.getOrDefault(emptyList())

    override fun onCleared() {
        super.onCleared()
        stopAll()
        engine?.close()
    }
}
