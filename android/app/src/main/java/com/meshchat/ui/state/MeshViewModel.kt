package com.meshchat.ui.state

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meshchat.bluetooth.BluetoothMeshEngine
import com.meshchat.media.MessageNotifier
import com.meshchat.security.ChatHistoryStore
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uniffi.meshchat_ffi.MediaKindFfi
import uniffi.meshchat_ffi.MeshEngine
import uniffi.meshchat_ffi.MeshEventFfi

enum class MessageDeliveryState { SENDING, SENT_TO_MESH, DELIVERED, READ, RECEIVED }

enum class MediaKindUi { TEXT, IMAGE, VOICE_NOTE }

data class PeerUiModel(
    val deviceIdHex: String,
    val displayName: String,
    val ed25519PubHex: String = "",
    val lastSeenMs: Long,
    val hopCount: Int,
)

data class PeerProfileUiModel(
    val deviceIdHex: String,
    val displayName: String,
    val bio: String = "",
    val updatedAtMs: Long = 0L,
)

data class GroupRoomUiModel(
    val groupIdHex: String,
    val name: String,
    val secret: String,
    val members: Set<String> = emptySet(),
    val isPublic: Boolean = false,
)

data class ChatMessageUiModel(
    val messageIdHex: String,
    val chatId: String,
    val senderName: String,
    val kind: MediaKindUi,
    val text: String = "",
    val mediaBytes: ByteArray? = null,
    val mediaDurationMs: Long = 0L,
    val isOutgoing: Boolean,
    val isGroup: Boolean,
    val timestampMs: Long,
    val deliveredAtMs: Long = 0L,
    val readAtMs: Long = 0L,
    val isEdited: Boolean = false,
    val isDeleted: Boolean = false,
    val readReceiptSent: Boolean = false,
    val status: MessageDeliveryState,
    val hops: Int = 0,
    val replyToMessageId: String? = null,
    val replyToText: String? = null,
    val replyToSender: String? = null,
    val reactions: Map<String, String> = emptyMap(),
)

data class MeshUiState(
    val hasIdentity: Boolean = false,
    val deviceIdHex: String = "",
    val publicKeyHex: String = "",
    val displayName: String = "",
    val bio: String = "Hey there! I am using MeshChat.",
    val isMeshRunning: Boolean = false,
    val connectedBtNeighbors: Int = 0,
    val relayedPacketsCount: Int = 0,
    val foregroundServiceEnabled: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val peers: List<PeerUiModel> = emptyList(),
    val knownPeerNames: Map<String, String> = emptyMap(),
    val contactAliases: Map<String, String> = emptyMap(),
    val groups: Map<String, GroupRoomUiModel> = emptyMap(),
    val peerProfiles: Map<String, PeerProfileUiModel> = emptyMap(),
    val messages: List<ChatMessageUiModel> = emptyList(),
    val unreadCounts: Map<String, Int> = emptyMap(),
    val hiddenChatIds: Set<String> = emptySet(),
    val activeChatId: String? = null,
    val isAppForeground: Boolean = true,
    val isChatVisible: Boolean = true,
    val statusText: String = "Bluetooth Mesh Ready",
    val setupError: String? = null,
) {
    fun profileQrPayload(): String =
        "meshchat://profile?id=$deviceIdHex&name=${Uri.encode(displayName)}&bio=${Uri.encode(bio)}&pub=$publicKeyHex"

    val totalUnreadCount: Int
        get() = unreadCounts.values.sum()
}

/**
 * Bluetooth-Only Offline Multi-Hop Mesh ViewModel.
 * - Intermediate phones relay raw encrypted packets over BLE GATT without being able
 *   to decrypt direct text messages (ChaCha20-Poly1305 + X25519 + Ed25519).
 */
class MeshViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        const val PUBLIC_ROOM_ID = "0000000000000001"
        private const val PUBLIC_ROOM_SECRET = "meshchat-public-nearby-room-v1"
    }

    private val btMesh = BluetoothMeshEngine(application.applicationContext)
    private val notifier = MessageNotifier(application.applicationContext)
    private val keystore = KeystoreIdentityStore(application.applicationContext)
    private val historyStore = ChatHistoryStore(application.applicationContext)
    private val persistMutex = Mutex()
    private val profilePrefs = application.getSharedPreferences("meshchat_profile", android.content.Context.MODE_PRIVATE)
    private var engine: MeshEngine? = null
    private var txLoopJob: Job? = null
    private val sentProfileRevisions = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val _uiState = MutableStateFlow(
        MeshUiState(
            hasIdentity = keystore.hasStoredIdentity(),
            bio = profilePrefs.getString("bio", "Hey there! I am using MeshChat.") ?: "Hey there! I am using MeshChat.",
            biometricLockEnabled = profilePrefs.getBoolean("biometric_lock", false),
            groups = mapOf(
                PUBLIC_ROOM_ID to GroupRoomUiModel(
                    groupIdHex = PUBLIC_ROOM_ID,
                    name = "Nearby Public",
                    secret = PUBLIC_ROOM_SECRET,
                    isPublic = true,
                ),
            ),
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
                _uiState.update {
                    it.copy(
                        setupError = "Saved identity could not be unlocked. It was preserved; reinstalling or creating a new identity was blocked to protect peer identity consistency.",
                        statusText = "Identity recovery required",
                    )
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = historyStore.load()
            if (loaded.messages.isNotEmpty() ||
                loaded.unreadCounts.isNotEmpty() ||
                loaded.knownPeerNames.isNotEmpty() ||
                loaded.contactAliases.isNotEmpty() ||
                loaded.groups.isNotEmpty() ||
                loaded.peerProfiles.isNotEmpty() ||
                loaded.hiddenChatIds.isNotEmpty()
            ) {
                _uiState.update { cur ->
                    val mergedMessages = (loaded.messages + cur.messages)
                        .distinctBy { it.messageIdHex }
                        .sortedBy { it.timestampMs }
                    val mergedNames = loaded.knownPeerNames + cur.knownPeerNames
                    val mergedAliases = loaded.contactAliases + cur.contactAliases
                    val mergedProfiles = loaded.peerProfiles + cur.peerProfiles
                    val mergedGroups = cur.groups + loaded.groups
                    val mergedUnread = HashMap<String, Int>(loaded.unreadCounts).apply {
                        for ((k, v) in cur.unreadCounts) {
                            this[k] = (this[k] ?: 0) + v
                        }
                        cur.activeChatId?.let { remove(it) }
                    }
                    cur.copy(
                        messages = mergedMessages,
                        knownPeerNames = mergedNames,
                        contactAliases = mergedAliases,
                        groups = mergedGroups,
                        peerProfiles = mergedProfiles,
                        unreadCounts = mergedUnread,
                        hiddenChatIds = loaded.hiddenChatIds + cur.hiddenChatIds,
                    )
                }
                _uiState.value.groups.values.forEach { room ->
                    runCatching { engine?.joinGroup(room.groupIdHex, room.secret) }
                }
            }
        }
    }

    private fun schedulePersistHistory() {
        val snap = _uiState.value
        if (!snap.hasIdentity) return
        viewModelScope.launch(Dispatchers.IO) {
            persistMutex.withLock {
                val cur = _uiState.value
                historyStore.saveIndex(
                    messages = cur.messages,
                    unreadCounts = cur.unreadCounts,
                    knownPeerNames = cur.knownPeerNames,
                    contactAliases = cur.contactAliases,
                    groups = cur.groups,
                    peerProfiles = cur.peerProfiles,
                    hiddenChatIds = cur.hiddenChatIds,
                )
            }
        }
    }

    private fun currentProfileRevision(cur: MeshUiState = _uiState.value): String =
        "${cur.displayName}|${cur.bio}"

    private fun buildProfileSyncBytes(cur: MeshUiState = _uiState.value): ByteArray {
        val obj = org.json.JSONObject().apply {
            put("name", cur.displayName)
            put("bio", cur.bio)
        }
        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    fun syncProfileToPeer(peerIdHex: String, force: Boolean = true) {
        val eng = engine ?: return
        val cur = _uiState.value
        if (!cur.hasIdentity) return
        val rev = currentProfileRevision(cur)
        if (!force && sentProfileRevisions[peerIdHex] == rev) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val payload = buildProfileSyncBytes(cur)
                eng.sendDirectMedia(peerIdHex, MediaKindFfi.PROFILE, payload, System.currentTimeMillis().toULong())
                sentProfileRevisions[peerIdHex] = rev
            }
        }
    }

    private fun syncProfileToAllPeers() {
        val peerIds = _uiState.value.peers.map { it.deviceIdHex }
        for (pid in peerIds) {
            syncProfileToPeer(pid, force = true)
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
        _uiState.value.groups.values.forEach { room ->
            runCatching { meshEngine.joinGroup(room.groupIdHex, room.secret) }
        }
    }

    fun setupIdentity(displayName: String) {
        if (keystore.hasStoredIdentity()) {
            _uiState.update {
                it.copy(
                    hasIdentity = true,
                    setupError = "An identity is already stored on this device. Creating another identity is blocked.",
                )
            }
            return
        }
        val clean = displayName.trim().ifEmpty { "User" }.take(24)
        _uiState.update { it.copy(setupError = null, statusText = "Generating Ed25519 + X25519 keys...") }
        viewModelScope.launch(Dispatchers.Default) {
            runCatching {
                val created = MeshEngine.newRandom(clean)
                keystore.saveSecretBundleJson(created.exportSecretJson())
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

    fun updateChatVisibility(activeChatId: String?, isForeground: Boolean, isUnlocked: Boolean) {
        val visible = isForeground && isUnlocked
        val toAckRead = ArrayList<String>()
        var changed = false

        _uiState.update { cur ->
            val updatedUnread = if (visible && activeChatId != null && cur.unreadCounts.containsKey(activeChatId)) {
                changed = true
                cur.unreadCounts - activeChatId
            } else {
                cur.unreadCounts
            }

            val updatedMessages = if (visible && activeChatId != null) {
                cur.messages.map { m ->
                    if (m.chatId == activeChatId && !m.isOutgoing && !m.readReceiptSent) {
                        toAckRead.add(m.messageIdHex)
                        changed = true
                        m.copy(readReceiptSent = true)
                    } else {
                        m
                    }
                }
            } else {
                cur.messages
            }

            cur.copy(
                activeChatId = activeChatId,
                isAppForeground = isForeground,
                isChatVisible = visible,
                unreadCounts = updatedUnread,
                messages = updatedMessages,
            )
        }

        if (visible && activeChatId != null && toAckRead.isNotEmpty()) {
            sendReadReceipt(activeChatId, toAckRead)
        }
        if (changed || !isForeground) {
            schedulePersistHistory()
        }
    }

    private fun sendControlJson(peerIdHex: String, obj: org.json.JSONObject) {
        val eng = engine ?: return
        val bytes = obj.toString().toByteArray(Charsets.UTF_8)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val now = System.currentTimeMillis().toULong()
                if (_uiState.value.groups.containsKey(peerIdHex)) {
                    eng.sendGroupMedia(peerIdHex, MediaKindFfi.CONTROL, bytes, now)
                } else {
                    eng.sendDirectMedia(peerIdHex, MediaKindFfi.CONTROL, bytes, now)
                }
            }
        }
    }

    private fun sendReadReceipt(peerIdHex: String, messageIds: List<String>) {
        if (messageIds.isEmpty() || _uiState.value.groups.containsKey(peerIdHex)) return
        val arr = org.json.JSONArray()
        for (id in messageIds) arr.put(id)
        val obj = org.json.JSONObject().apply {
            put("op", "read")
            put("ids", arr)
        }
        sendControlJson(peerIdHex, obj)
    }

    fun editMessage(chatId: String, messageIdHex: String, newText: String) {
        if (_uiState.value.groups.containsKey(chatId)) return
        val clean = newText.trim()
        if (clean.isEmpty()) return
        var applied = false
        _uiState.update { cur ->
            val updated = cur.messages.map { m ->
                if (m.messageIdHex == messageIdHex && m.chatId == chatId && m.isOutgoing && !m.isDeleted && m.kind == MediaKindUi.TEXT) {
                    applied = true
                    m.copy(text = clean, isEdited = true)
                } else {
                    m
                }
            }
            cur.copy(messages = updated)
        }
        if (applied) {
            schedulePersistHistory()
            val obj = org.json.JSONObject().apply {
                put("op", "edit")
                put("id", messageIdHex)
                put("text", clean)
            }
            sendControlJson(chatId, obj)
        }
    }

    fun deleteMessageForMe(messageIdHex: String) {
        _uiState.update { cur ->
            cur.copy(messages = cur.messages.filterNot { it.messageIdHex == messageIdHex })
        }
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.deleteMedia(messageIdHex)
        }
        schedulePersistHistory()
    }

    /** Delete this conversation only on this device, including its persisted media and unread badge. */
    fun deleteConversation(chatId: String) {
        val removedMessageIds = _uiState.value.messages
            .filter { it.chatId == chatId }
            .map { it.messageIdHex }
        _uiState.update { cur ->
            cur.copy(
                messages = cur.messages.filterNot { it.chatId == chatId },
                unreadCounts = cur.unreadCounts - chatId,
                hiddenChatIds = cur.hiddenChatIds + chatId,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            removedMessageIds.forEach(historyStore::deleteMedia)
        }
        schedulePersistHistory()
    }

    fun deleteMessageForEveryone(chatId: String, messageIdHex: String) {
        if (_uiState.value.groups.containsKey(chatId)) return
        var applied = false
        _uiState.update { cur ->
            val updated = cur.messages.map { m ->
                if (m.messageIdHex == messageIdHex && m.chatId == chatId && m.isOutgoing && !m.isDeleted) {
                    applied = true
                    m.copy(
                        kind = MediaKindUi.TEXT,
                        text = "You deleted this message",
                        mediaBytes = null,
                        mediaDurationMs = 0L,
                        isEdited = false,
                        isDeleted = true,
                    )
                } else {
                    m
                }
            }
            cur.copy(messages = updated)
        }
        if (applied) {
            viewModelScope.launch(Dispatchers.IO) {
                historyStore.deleteMedia(messageIdHex)
            }
            schedulePersistHistory()
            val obj = org.json.JSONObject().apply {
                put("op", "delete")
                put("id", messageIdHex)
            }
            sendControlJson(chatId, obj)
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
                runCatching { engine?.announce(System.currentTimeMillis().toULong()) }
            },
            onStatus = { status ->
                _uiState.update { it.copy(statusText = status) }
            },
        )

        txLoopJob?.cancel()
        txLoopJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching { engine?.announce(System.currentTimeMillis().toULong()) }
            var lastAnnounceMs = System.currentTimeMillis()
            while (isActive && _uiState.value.isMeshRunning) {
                val eng = engine
                if (eng != null) {
                    val now = System.currentTimeMillis()
                    val hasReadyPath = btMesh.hasReadyDataPath()
                    if (hasReadyPath && now - lastAnnounceMs > 8_000L) {
                        runCatching { eng.announce(now.toULong()) }
                        lastAnnounceMs = now
                    }
                    // Do not pop scheduled packets until GATT characteristics are ready. A
                    // connection-state callback can precede MTU/service/CCCD setup; popping
                    // during that window permanently discarded messages and relay packets.
                    if (hasReadyPath) {
                        while (true) {
                            val pkt = runCatching { eng.pollTxPacket(now.toULong()) }.getOrNull() ?: break
                            btMesh.broadcastPacket(pkt)
                        }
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

    fun sendText(
        chatId: String,
        text: String,
        replyTo: ChatMessageUiModel? = null,
        isGroup: Boolean = false,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (replyTo == null) {
            sendMediaInternal(chatId, MediaKindFfi.TEXT, MediaKindUi.TEXT, clean.toByteArray(Charsets.UTF_8), clean, isGroup = isGroup)
        } else {
            val payload = org.json.JSONObject().apply {
                put("op", "message")
                put("text", clean)
                put("replyToId", replyTo.messageIdHex)
                put("replyToText", replyTo.text.take(240))
                put("replyToSender", replyTo.senderName.take(60))
            }.toString().toByteArray(Charsets.UTF_8)
            sendMediaInternal(
                chatId,
                MediaKindFfi.CONTROL,
                MediaKindUi.TEXT,
                payload,
                clean,
                replyToMessageId = replyTo.messageIdHex,
                replyToText = replyTo.text.take(240),
                replyToSender = replyTo.senderName.take(60),
                isGroup = isGroup,
            )
        }
    }

    fun reactToMessage(chatId: String, messageIdHex: String, emoji: String) {
        if (emoji !in setOf("👍", "❤️", "😂", "😮", "😢", "🙏")) return
        val localId = _uiState.value.deviceIdHex
        if (localId.isBlank()) return
        _uiState.update { cur ->
            cur.copy(messages = cur.messages.map { msg ->
                if (msg.chatId == chatId && msg.messageIdHex == messageIdHex) {
                    msg.copy(reactions = msg.reactions + (localId to emoji))
                } else msg
            })
        }
        schedulePersistHistory()
        sendControlJson(chatId, org.json.JSONObject().apply {
            put("op", "react")
            put("id", messageIdHex)
            put("emoji", emoji)
        })
    }

    private fun sendMediaInternal(
        chatId: String,
        ffiKind: MediaKindFfi,
        uiKind: MediaKindUi,
        data: ByteArray,
        displayText: String,
        durationMs: Long = 0L,
        replyToMessageId: String? = null,
        replyToText: String? = null,
        replyToSender: String? = null,
        isGroup: Boolean = false,
    ) {
        val eng = engine ?: return
        val now = System.currentTimeMillis()
        runCatching {
            val msgId = if (isGroup) {
                eng.sendGroupMedia(chatId, ffiKind, data, now.toULong())
            } else {
                eng.sendDirectMedia(chatId, ffiKind, data, now.toULong())
            }
            if (uiKind != MediaKindUi.TEXT) {
                historyStore.saveMedia(msgId, data)
            }
            val msg = ChatMessageUiModel(
                messageIdHex = msgId,
                chatId = chatId,
                senderName = _uiState.value.displayName,
                kind = uiKind,
                text = displayText,
                mediaBytes = if (uiKind == MediaKindUi.TEXT) null else data,
                mediaDurationMs = durationMs,
                isOutgoing = true,
                isGroup = isGroup,
                timestampMs = now,
                status = if (isGroup) MessageDeliveryState.SENT_TO_MESH else MessageDeliveryState.SENDING,
                replyToMessageId = replyToMessageId,
                replyToText = replyToText,
                replyToSender = replyToSender,
            )
            _uiState.update {
                it.copy(
                    messages = it.messages + msg,
                    hiddenChatIds = it.hiddenChatIds - chatId,
                )
            }
            schedulePersistHistory()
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

    fun updateProfile(newBio: String) {
        val cleanBio = newBio.trim().take(120)
        profilePrefs.edit().putString("bio", cleanBio).apply()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    bio = cleanBio,
                    statusText = "Profile updated",
                )
            }
            syncProfileToAllPeers()
        }
    }

    /** Save a device-local nickname without changing the peer's signed profile or cryptographic ID. */
    fun renameContact(peerIdHex: String, nickname: String) {
        val peerId = peerIdHex.trim()
        if (peerId.isEmpty()) return
        val clean = nickname.trim().take(32)
        _uiState.update { cur ->
            cur.copy(contactAliases = if (clean.isEmpty()) cur.contactAliases - peerId else cur.contactAliases + (peerId to clean))
        }
        schedulePersistHistory()
    }

    fun createGroup(name: String, memberIds: Set<String>) {
        val cleanName = name.trim().take(32)
        if (cleanName.isEmpty()) return
        val eng = engine ?: return
        val invitees = memberIds.filter { id -> _uiState.value.peers.any { it.deviceIdHex == id } }.toSet()
        if (invitees.isEmpty()) {
            _uiState.update { it.copy(statusText = "Select at least one currently discovered group member") }
            return
        }
        var roomId = randomHex(8)
        while (roomId in _uiState.value.groups) roomId = randomHex(8)
        val secret = randomHex(32)
        val members = invitees + _uiState.value.deviceIdHex
        val room = GroupRoomUiModel(roomId, cleanName, secret, members)
        runCatching { eng.joinGroup(roomId, secret) }.onFailure { err ->
            _uiState.update { it.copy(statusText = "Could not create group: ${err.message}") }
            return
        }
        _uiState.update { it.copy(groups = it.groups + (roomId to room), hiddenChatIds = it.hiddenChatIds - roomId, statusText = "Group created • inviting ${invitees.size} member(s)") }
        val invite = org.json.JSONObject().apply {
            put("op", "group_invite")
            put("groupId", roomId)
            put("name", cleanName)
            put("secret", secret)
            put("members", org.json.JSONArray(members.toList()))
        }.toString().toByteArray(Charsets.UTF_8)
        invitees.forEach { peerId ->
            runCatching { eng.sendDirectMedia(peerId, MediaKindFfi.CONTROL, invite, System.currentTimeMillis().toULong()) }
        }
        schedulePersistHistory()
    }

    private fun randomHex(size: Int): String {
        val bytes = ByteArray(size)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun stopAll() {
        txLoopJob?.cancel()
        btMesh.stop()
    }

    private fun handleEvents(eng: MeshEngine, events: List<MeshEventFfi>, nowMs: ULong) {
        val peerList = runCatching { eng.listPeers(nowMs) }.getOrDefault(emptyList()).map { p ->
            PeerUiModel(
                deviceIdHex = p.deviceIdHex,
                displayName = p.displayName,
                ed25519PubHex = p.ed25519PubHex,
                lastSeenMs = p.lastSeenMs.toLong(),
                hopCount = p.hopCount.toInt(),
            )
        }
        val nameById = peerList.associate { it.deviceIdHex to it.displayName }

        // Process profile sync payloads before applying text messages. Legacy image and
        // voice-note packet kinds remain protocol-compatible but are ignored by this client.
        val incomingProfiles = HashMap<String, PeerProfileUiModel>()
        for (ev in events) {
            if (ev is MeshEventFfi.DirectMessageReceived) {
                when (ev.kind) {
                    MediaKindFfi.IMAGE, MediaKindFfi.VOICE_NOTE -> Unit
                    MediaKindFfi.PROFILE -> {
                        runCatching {
                            val obj = org.json.JSONObject(String(ev.data, Charsets.UTF_8))
                            val name = obj.optString("name", "").trim()
                            val bio = obj.optString("bio", "").trim()
                            incomingProfiles[ev.fromHex] = PeerProfileUiModel(
                                deviceIdHex = ev.fromHex,
                                displayName = name.ifEmpty { nameById[ev.fromHex] ?: "Mesh User" },
                                bio = bio,
                                updatedAtMs = System.currentTimeMillis(),
                            )
                        }
                    }
                    MediaKindFfi.TEXT, MediaKindFfi.CONTROL -> Unit
                }
            }
        }

        val immediateReadsToSend = HashMap<String, MutableList<String>>()
        val deletedMediaIds = ArrayList<String>()

        _uiState.update { cur ->
            var msgs = cur.messages
            var unread = cur.unreadCounts
            var hiddenChats = cur.hiddenChatIds
            var names = cur.knownPeerNames + nameById
            var profiles = cur.peerProfiles
            var groups = cur.groups
            for ((pid, prof) in incomingProfiles) {
                profiles = profiles + (pid to prof)
                if (prof.displayName.isNotBlank()) {
                    names = names + (pid to prof.displayName)
                }
            }
            var relayed = cur.relayedPacketsCount
            var status = cur.statusText

            for (ev in events) {
                when (ev) {
                    is MeshEventFfi.PeerDiscovered -> {
                        val hopText = if (ev.hopCount.toInt() == 0) "direct" else "${ev.hopCount} hop(s)"
                        status = "Discovered ${ev.displayName} ($hopText)"
                        names = names + (ev.deviceIdHex to ev.displayName)
                    }
                    is MeshEventFfi.DirectMessageReceived -> {
                        if (ev.kind == MediaKindFfi.PROFILE) continue
                        if (ev.kind == MediaKindFfi.CONTROL) {
                            runCatching {
                                val obj = org.json.JSONObject(String(ev.data, Charsets.UTF_8))
                                val op = obj.optString("op")
                                val now = System.currentTimeMillis()
                                when (op) {
                                    "group_invite" -> {
                                        val groupId = obj.optString("groupId").lowercase()
                                        val groupName = obj.optString("name").trim().take(32)
                                        val secret = obj.optString("secret")
                                        val existing = groups[groupId]
                                        if (groupId.matches(Regex("[0-9a-fA-F]{16}")) &&
                                            groupName.isNotBlank() && secret.matches(Regex("[0-9a-f]{64}")) &&
                                            (existing == null || existing.secret == secret)
                                        ) {
                                            eng.joinGroup(groupId, secret)
                                            val members = buildSet {
                                                val arr = obj.optJSONArray("members") ?: org.json.JSONArray()
                                                for (i in 0 until arr.length()) arr.optString(i).takeIf(String::isNotBlank)?.let(::add)
                                                add(ev.fromHex)
                                                add(_uiState.value.deviceIdHex)
                                            }
                                            groups = groups + (groupId to GroupRoomUiModel(groupId, groupName, secret, members))
                                            status = "Joined invited group: $groupName"
                                        }
                                    }
                                    "message" -> {
                                        val text = obj.optString("text").trim()
                                        if (text.isNotEmpty() && msgs.none { it.messageIdHex == ev.messageIdHex }) {
                                            hiddenChats = hiddenChats - ev.fromHex
                                            val isReadNow = cur.activeChatId == ev.fromHex && cur.isChatVisible
                                            msgs = msgs + ChatMessageUiModel(
                                                messageIdHex = ev.messageIdHex,
                                                chatId = ev.fromHex,
                                                 senderName = cur.contactAliases[ev.fromHex] ?: names[ev.fromHex] ?: "Mesh User",
                                                kind = MediaKindUi.TEXT,
                                                text = text,
                                                isOutgoing = false,
                                                isGroup = false,
                                                timestampMs = now,
                                                readReceiptSent = isReadNow,
                                                status = MessageDeliveryState.RECEIVED,
                                                hops = ev.hops.toInt(),
                                                replyToMessageId = obj.optString("replyToId").takeIf(String::isNotBlank),
                                                replyToText = obj.optString("replyToText").takeIf(String::isNotBlank),
                                                replyToSender = obj.optString("replyToSender").takeIf(String::isNotBlank),
                                            )
                                            if (isReadNow) {
                                                immediateReadsToSend.getOrPut(ev.fromHex) { ArrayList() }.add(ev.messageIdHex)
                                            } else {
                                                unread = unread + (ev.fromHex to ((unread[ev.fromHex] ?: 0) + 1))
                                                 notifier.notifyMessage(cur.contactAliases[ev.fromHex] ?: names[ev.fromHex] ?: "Mesh User", text, ev.messageIdHex.hashCode())
                                            }
                                        }
                                    }
                                    "read" -> {
                                        val idsArr = obj.optJSONArray("ids") ?: org.json.JSONArray()
                                        val readIds = HashSet<String>()
                                        for (i in 0 until idsArr.length()) {
                                            readIds.add(idsArr.optString(i))
                                        }
                                        if (readIds.isNotEmpty()) {
                                            msgs = msgs.map { m ->
                                                if (m.chatId == ev.fromHex && m.isOutgoing && m.messageIdHex in readIds) {
                                                    m.copy(
                                                        status = MessageDeliveryState.READ,
                                                        deliveredAtMs = if (m.deliveredAtMs == 0L) now else m.deliveredAtMs,
                                                        readAtMs = if (m.readAtMs == 0L) now else m.readAtMs,
                                                    )
                                                } else {
                                                    m
                                                }
                                            }
                                        }
                                    }
                                    "edit" -> {
                                        val targetId = obj.optString("id")
                                        val newText = obj.optString("text", "").trim()
                                        if (targetId.isNotEmpty() && newText.isNotEmpty()) {
                                            msgs = msgs.map { m ->
                                                if (m.messageIdHex == targetId && m.chatId == ev.fromHex && !m.isOutgoing && !m.isDeleted && m.kind == MediaKindUi.TEXT) {
                                                    m.copy(text = newText, isEdited = true)
                                                } else {
                                                    m
                                                }
                                            }
                                        }
                                    }
                                    "delete" -> {
                                        val targetId = obj.optString("id")
                                        if (targetId.isNotEmpty()) {
                                            msgs = msgs.map { m ->
                                                if (m.messageIdHex == targetId && m.chatId == ev.fromHex && !m.isOutgoing) {
                                                    deletedMediaIds.add(targetId)
                                                    m.copy(
                                                        kind = MediaKindUi.TEXT,
                                                        text = "This message was deleted",
                                                        mediaBytes = null,
                                                        mediaDurationMs = 0L,
                                                        isEdited = false,
                                                        isDeleted = true,
                                                    )
                                                } else {
                                                    m
                                                }
                                            }
                                        }
                                    }
                                    "react" -> {
                                        val targetId = obj.optString("id")
                                        val emoji = obj.optString("emoji")
                                        if (targetId.isNotEmpty() && emoji in setOf("👍", "❤️", "😂", "😮", "😢", "🙏")) {
                                            msgs = msgs.map { m ->
                                                if (m.messageIdHex == targetId && m.chatId == ev.fromHex && !m.isDeleted) {
                                                    m.copy(reactions = m.reactions + (ev.fromHex to emoji))
                                                } else m
                                            }
                                        }
                                    }
                                }
                            }
                            continue
                        }
                        if (ev.kind != MediaKindFfi.TEXT) continue
                        if (msgs.any { it.messageIdHex == ev.messageIdHex }) continue
                        hiddenChats = hiddenChats - ev.fromHex
                        val sender = cur.contactAliases[ev.fromHex] ?: names[ev.fromHex] ?: "Mesh User"
                        val bodyText = String(ev.data, Charsets.UTF_8)
                        val isReadNow = cur.activeChatId == ev.fromHex && cur.isChatVisible
                        msgs = msgs + ChatMessageUiModel(
                            messageIdHex = ev.messageIdHex,
                            chatId = ev.fromHex,
                            senderName = sender,
                            kind = MediaKindUi.TEXT,
                            text = bodyText,
                            isOutgoing = false,
                            isGroup = false,
                            timestampMs = System.currentTimeMillis(),
                            readReceiptSent = isReadNow,
                            status = MessageDeliveryState.RECEIVED,
                            hops = ev.hops.toInt(),
                        )
                        if (isReadNow) {
                            immediateReadsToSend.getOrPut(ev.fromHex) { ArrayList() }.add(ev.messageIdHex)
                        } else {
                            unread = unread + (ev.fromHex to ((unread[ev.fromHex] ?: 0) + 1))
                            notifier.notifyMessage(sender, bodyText, ev.messageIdHex.hashCode())
                        }
                    }
                    is MeshEventFfi.GroupMessageReceived -> {
                        if (msgs.any { it.messageIdHex == ev.messageIdHex }) continue
                        val group = groups[ev.groupIdHex] ?: continue
                        if (!group.isPublic && ev.fromHex !in group.members) continue
                        val payload = String(ev.data, Charsets.UTF_8)
                        val parsedControl = if (ev.kind == MediaKindFfi.CONTROL) runCatching { org.json.JSONObject(payload) }.getOrNull() else null
                        if (parsedControl?.optString("op") == "react") {
                            val targetId = parsedControl.optString("id")
                            val emoji = parsedControl.optString("emoji")
                            if (targetId.isNotBlank() && emoji in setOf("👍", "❤️", "😂", "😮", "😢", "🙏")) {
                                msgs = msgs.map { msg ->
                                    if (msg.messageIdHex == targetId && msg.chatId == ev.groupIdHex && !msg.isDeleted) {
                                        msg.copy(reactions = msg.reactions + (ev.fromHex to emoji))
                                    } else msg
                                }
                            }
                            continue
                        }
                        val text = if (parsedControl != null) {
                            if (parsedControl.optString("op") == "message") parsedControl.optString("text").trim() else ""
                        } else if (ev.kind == MediaKindFfi.TEXT) payload else ""
                        if (text.isBlank()) continue
                        val replyToId = parsedControl?.optString("replyToId")?.takeIf(String::isNotBlank)
                        val replyText = parsedControl?.optString("replyToText")?.takeIf(String::isNotBlank)
                        val replySender = parsedControl?.optString("replyToSender")?.takeIf(String::isNotBlank)
                        hiddenChats = hiddenChats - ev.groupIdHex
                        val sender = cur.contactAliases[ev.fromHex]
                            ?: names[ev.fromHex]
                            ?: cur.peerProfiles[ev.fromHex]?.displayName
                            ?: "Mesh User"
                        val readNow = cur.activeChatId == ev.groupIdHex && cur.isChatVisible
                        msgs = msgs + ChatMessageUiModel(
                            messageIdHex = ev.messageIdHex,
                            chatId = ev.groupIdHex,
                            senderName = sender,
                            kind = MediaKindUi.TEXT,
                            text = text,
                            isOutgoing = false,
                            isGroup = true,
                            timestampMs = System.currentTimeMillis(),
                            readReceiptSent = readNow,
                            status = MessageDeliveryState.RECEIVED,
                            hops = ev.hops.toInt(),
                            replyToMessageId = replyToId,
                            replyToText = replyText,
                            replyToSender = replySender,
                        )
                        if (!readNow) {
                            unread = unread + (ev.groupIdHex to ((unread[ev.groupIdHex] ?: 0) + 1))
                            notifier.notifyMessage("${group.name} • $sender", text, ev.messageIdHex.hashCode())
                        }
                    }
                    is MeshEventFfi.MessageAcknowledged -> {
                        val now = System.currentTimeMillis()
                        msgs = msgs.map { m ->
                            if (m.messageIdHex == ev.messageIdHex) {
                                m.copy(
                                    status = if (m.status == MessageDeliveryState.READ) MessageDeliveryState.READ else MessageDeliveryState.DELIVERED,
                                    deliveredAtMs = if (m.deliveredAtMs == 0L) now else m.deliveredAtMs,
                                )
                            } else {
                                m
                            }
                        }
                    }
                    is MeshEventFfi.PacketForwarded -> {
                        relayed += 1
                    }
                }
            }
            cur.copy(
                peers = peerList,
                knownPeerNames = names,
                contactAliases = cur.contactAliases,
                peerProfiles = profiles,
                groups = groups,
                messages = msgs,
                unreadCounts = unread,
                hiddenChatIds = hiddenChats,
                relayedPacketsCount = relayed,
                statusText = status,
            )
        }
        for ((pid, ids) in immediateReadsToSend) {
            sendReadReceipt(pid, ids)
        }
        if (deletedMediaIds.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                for (id in deletedMediaIds) historyStore.deleteMedia(id)
            }
        }
        // Automatically sync our E2E encrypted DP + bio to any newly discovered / updated peer
        for (p in peerList) {
            syncProfileToPeer(p.deviceIdHex, force = false)
        }
        if (events.any {
                it is MeshEventFfi.DirectMessageReceived ||
                    it is MeshEventFfi.MessageAcknowledged ||
                    it is MeshEventFfi.PeerDiscovered
            }
        ) {
            schedulePersistHistory()
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopAll()
        engine?.close()
    }
}
