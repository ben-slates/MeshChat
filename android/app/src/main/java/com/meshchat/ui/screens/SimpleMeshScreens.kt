package com.meshchat.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.media.QrCodeGenerator
import com.meshchat.ui.components.*
import com.meshchat.ui.state.*
import com.meshchat.ui.theme.AppThemeMode
import com.meshchat.ui.theme.MeshColors

/** 1-Step Welcome Setup */
@Composable
fun WelcomeSetupScreen(
    hasBtPermissions: Boolean,
    isBluetoothOn: Boolean,
    errorMessage: String?,
    onStart: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MeshColors.Background)
            .imePadding()
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(84.dp).clip(CircleShape).background(MeshColors.AccentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Bluetooth, contentDescription = null, tint = MeshColors.PrimaryAccent, modifier = Modifier.size(44.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text("Welcome to MeshChat", color = MeshColors.PrimaryText, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Private offline Bluetooth mesh messaging.\nSend encrypted messages, photos, files & voice notes with zero internet.",
            color = MeshColors.SecondaryText,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { if (it.length <= 24) name = it },
            label = { Text("Enter your name") },
            placeholder = { Text("e.g. Alex") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(errorMessage, color = MeshColors.Error, fontSize = 13.sp)
        }
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = { onStart(name.ifBlank { "User" }) },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(26.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MeshColors.PrimaryAccent),
        ) {
            Text(
                when {
                    !hasBtPermissions -> "Allow Bluetooth & Continue"
                    !isBluetoothOn -> "Turn On Bluetooth & Continue"
                    else -> "Continue"
                },
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Screen 1: Chats Tab — Recent Conversations (Direct + Groups), Unread Badges, Search */
@Composable
fun ChatsTab(
    state: MeshUiState,
    onOpenChat: (chatId: String, title: String, subtitle: String, isGroup: Boolean) -> Unit,
) {
    var query by remember { mutableStateOf("") }

    data class ConvItem(
        val id: String,
        val title: String,
        val subtitle: String,
        val isGroup: Boolean,
        val isOnline: Boolean,
        val isMultiHop: Boolean,
        val lastMsg: ChatMessageUiModel?,
        val unread: Int,
    )

    val peerMap = state.peers.associateBy { it.deviceIdHex }
    val convIds = LinkedHashSet<String>()
    state.peers.forEach { convIds.add(it.deviceIdHex) }
    state.savedContacts.forEach { convIds.add(it.deviceIdHex) }
    state.groups.forEach { convIds.add(it.groupIdHex) }

    val itemsList = convIds.mapNotNull { id ->
        val group = state.groups.firstOrNull { it.groupIdHex == id }
        val last = state.messages.lastOrNull { it.chatId == id }
        val unread = state.unreadCounts[id] ?: 0
        if (group != null) {
            val preview = last?.let { "${it.senderName}: ${it.text}" } ?: "${group.memberIds.size} member(s) • Encrypted group"
            ConvItem(group.groupIdHex, group.name, preview, true, state.connectedBtNeighbors > 0, false, last, unread)
        } else {
            val peer = peerMap[id]
            val saved = state.savedContacts.firstOrNull { it.deviceIdHex == id }
            val name = peer?.displayName ?: saved?.displayName ?: return@mapNotNull null
            val defaultSub = when {
                peer == null -> "Offline • Store-and-forward ready"
                peer.hopCount == 0 -> "Direct Bluetooth • Nearby"
                else -> "Via ${peer.hopCount} relay phone(s)"
            }
            val preview = when (last?.kind) {
                null -> defaultSub
                MediaKindUi.IMAGE -> "📷 Photo"
                MediaKindUi.VOICE_NOTE -> "🎤 Voice note"
                MediaKindUi.FILE -> "📎 ${last.fileName ?: "File"}"
                MediaKindUi.TEXT -> last.text
            }
            ConvItem(id, name, preview, false, peer != null, (peer?.hopCount ?: 0) > 0, last, unread)
        }
    }
        .filter { query.isBlank() || it.title.contains(query, ignoreCase = true) }
        .sortedByDescending { it.lastMsg?.timestampMs ?: if (it.isOnline) 1L else 0L }

    Column(modifier = Modifier.fillMaxSize().background(MeshColors.Background)) {
        SearchPill(query = query, placeholder = "Search conversations...", onQueryChange = { query = it })

        if (itemsList.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "No conversations yet.\nTurn on Bluetooth on nearby MeshChat devices or create an encrypted group in the Groups tab.",
                    color = MeshColors.SecondaryText,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(itemsList, key = { it.id }) { item ->
                    val headerSub = when {
                        item.isGroup -> "Encrypted Mesh Group"
                        !item.isOnline -> "Offline • Messages will queue"
                        item.isMultiHop -> "Multi-hop Bluetooth • Encrypted"
                        else -> "Direct Bluetooth • Online"
                    }
                    ChatListItem(
                        title = item.title,
                        subtitle = item.subtitle,
                        timestampMs = item.lastMsg?.timestampMs,
                        unreadCount = item.unread,
                        isOnline = item.isOnline,
                        isMultiHop = item.isMultiHop,
                        isGroup = item.isGroup,
                        isOutgoingLast = item.lastMsg?.isOutgoing == true,
                        lastStatus = item.lastMsg?.status,
                        onClick = { onOpenChat(item.id, item.title, headerSub, item.isGroup) },
                    )
                }
            }
        }
    }
}

/** Screen 2: Groups Tab — Create, Join & Manage Encrypted Multi-Hop Groups */
@Composable
fun GroupsTab(
    state: MeshUiState,
    onCreateGroup: (name: String, passphrase: String, members: List<String>) -> Unit,
    onJoinGroup: (idHex: String, name: String, passphrase: String) -> Unit,
    onOpenGroup: (MeshGroup) -> Unit,
) {
    var showCreate by remember { mutableStateOf(false) }
    var showJoin by remember { mutableStateOf(false) }

    if (showCreate) {
        var gName by remember { mutableStateOf("") }
        var gPass by remember { mutableStateOf("") }
        val selected = remember { mutableStateListOf<String>() }
        AlertDialog(
            onDismissRequest = { showCreate = false },
            containerColor = MeshColors.CardSurface,
            title = { Text("Create Encrypted Group", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = gName, onValueChange = { gName = it }, label = { Text("Group Name") }, singleLine = true)
                    OutlinedTextField(value = gPass, onValueChange = { gPass = it }, label = { Text("Shared Group Passphrase") }, singleLine = true)
                    if (state.peers.isNotEmpty()) {
                        Text("Add nearby members:", color = MeshColors.SecondaryText, fontSize = 12.sp)
                        state.peers.forEach { p ->
                            val checked = p.deviceIdHex in selected
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    if (checked) selected.remove(p.deviceIdHex) else selected.add(p.deviceIdHex)
                                },
                            ) {
                                Checkbox(checked = checked, onCheckedChange = {
                                    if (it) selected.add(p.deviceIdHex) else selected.remove(p.deviceIdHex)
                                })
                                Text(p.displayName, color = MeshColors.PrimaryText, fontSize = 14.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCreateGroup(gName, gPass, selected.toList())
                    showCreate = false
                }) { Text("Create", color = MeshColors.PrimaryAccent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel", color = MeshColors.SecondaryText) } },
        )
    }

    if (showJoin) {
        var gId by remember { mutableStateOf("") }
        var gName by remember { mutableStateOf("") }
        var gPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoin = false },
            containerColor = MeshColors.CardSurface,
            title = { Text("Join Group by ID", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = gId, onValueChange = { gId = it }, label = { Text("Group ID (16 hex)") }, singleLine = true)
                    OutlinedTextField(value = gName, onValueChange = { gName = it }, label = { Text("Group Name") }, singleLine = true)
                    OutlinedTextField(value = gPass, onValueChange = { gPass = it }, label = { Text("Shared Passphrase") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onJoinGroup(gId, gName, gPass)
                    showJoin = false
                }) { Text("Join", color = MeshColors.PrimaryAccent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showJoin = false }) { Text("Cancel", color = MeshColors.SecondaryText) } },
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(MeshColors.Background).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { showCreate = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MeshColors.PrimaryAccent),
            ) {
                Icon(Icons.Default.GroupAdd, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New Group", color = Color.White, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { showJoin = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = MeshColors.PrimaryAccent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Join by ID", color = MeshColors.PrimaryAccent)
            }
        }

        Spacer(Modifier.height(16.dp))
        if (state.groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No groups yet.\nCreate an encrypted Bluetooth mesh group and share its Group ID + passphrase with members.",
                    color = MeshColors.SecondaryText,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.groups, key = { it.groupIdHex }) { g ->
                    val last = state.messages.lastOrNull { it.chatId == g.groupIdHex }
                    ChatListItem(
                        title = g.name,
                        subtitle = last?.text ?: "${g.memberIds.size} member(s) • ID: ${g.groupIdHex.take(8)}",
                        timestampMs = last?.timestampMs,
                        unreadCount = state.unreadCounts[g.groupIdHex] ?: 0,
                        isOnline = state.connectedBtNeighbors > 0,
                        isGroup = true,
                        onClick = { onOpenGroup(g) },
                    )
                }
            }
        }
    }
}

/** Screen 3: Contacts Tab — Live Bluetooth Discovery + Saved Contacts with Add/Remove & Search */
@Composable
fun ContactsTab(
    state: MeshUiState,
    onRefresh: () -> Unit,
    onAddContact: (PeerUiModel) -> Unit,
    onRemoveContact: (String) -> Unit,
    onOpenChat: (chatId: String, title: String, subtitle: String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val savedIds = remember(state.savedContacts) { state.savedContacts.map { it.deviceIdHex }.toSet() }
    val onlineMap = remember(state.peers) { state.peers.associateBy { it.deviceIdHex } }

    val filteredNearby = state.peers.filter { query.isBlank() || it.displayName.contains(query, ignoreCase = true) }
    val filteredSaved = state.savedContacts.filter { query.isBlank() || it.displayName.contains(query, ignoreCase = true) }

    Column(modifier = Modifier.fillMaxSize().background(MeshColors.Background)) {
        SearchPill(query = query, placeholder = "Search contacts & nearby devices...", onQueryChange = { query = it })

        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("NEARBY VIA BLUETOOTH (${filteredNearby.size})", color = MeshColors.PrimaryAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Scan", tint = MeshColors.PrimaryAccent, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (filteredNearby.isEmpty()) {
                item {
                    Text(
                        "Scanning for nearby MeshChat phones (${state.connectedBtNeighbors} BLE link(s), ${state.relayedPacketsCount} relayed)...",
                        color = MeshColors.SecondaryText,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            } else {
                items(filteredNearby, key = { "nearby_${it.deviceIdHex}" }) { peer ->
                    val isSaved = peer.deviceIdHex in savedIds
                    val sub = if (peer.hopCount == 0) "Direct Bluetooth • Available" else "Multi-hop (${peer.hopCount} relay) • Available"
                    Surface(
                        color = MeshColors.CardSurface,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onOpenChat(peer.deviceIdHex, peer.displayName, sub) },
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(contentAlignment = Alignment.BottomEnd) {
                                ContactAvatar(name = peer.displayName, sizeDp = 44)
                                OnlineIndicator(isOnline = true, isMultiHop = peer.hopCount > 0, sizeDp = 12)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(peer.displayName, color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(sub, color = MeshColors.PrimaryAccent, fontSize = 12.sp)
                            }
                            IconButton(onClick = { if (isSaved) onRemoveContact(peer.deviceIdHex) else onAddContact(peer) }) {
                                Icon(
                                    if (isSaved) Icons.Default.PersonRemove else Icons.Default.PersonAdd,
                                    contentDescription = if (isSaved) "Remove contact" else "Add contact",
                                    tint = if (isSaved) MeshColors.Error else MeshColors.PrimaryAccent,
                                )
                            }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(10.dp))
                Text("SAVED CONTACTS (${filteredSaved.size})", color = MeshColors.SecondaryText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            if (filteredSaved.isEmpty()) {
                item {
                    Text("Tap the + icon on any nearby device to save them as a contact.", color = MeshColors.SecondaryText, fontSize = 13.sp)
                }
            } else {
                items(filteredSaved, key = { "saved_${it.deviceIdHex}" }) { contact ->
                    val peer = onlineMap[contact.deviceIdHex]
                    val online = peer != null
                    val sub = when {
                        peer == null -> "Offline • Store-and-forward"
                        peer.hopCount == 0 -> "Direct Bluetooth • Online"
                        else -> "Via ${peer.hopCount} relay phone(s)"
                    }
                    Surface(
                        color = MeshColors.CardSurface,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onOpenChat(contact.deviceIdHex, contact.displayName, sub) },
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(contentAlignment = Alignment.BottomEnd) {
                                ContactAvatar(name = contact.displayName, sizeDp = 44)
                                OnlineIndicator(isOnline = online, isMultiHop = (peer?.hopCount ?: 0) > 0, sizeDp = 12)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(contact.displayName, color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(sub, color = MeshColors.SecondaryText, fontSize = 12.sp)
                            }
                            IconButton(onClick = { onRemoveContact(contact.deviceIdHex) }) {
                                Icon(Icons.Default.PersonRemove, contentDescription = "Remove", tint = MeshColors.Error)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Screen 4: Calls Tab — Honest Transport Architecture Notice (Zero Fake Calling UI!) */
@Composable
fun CallsTab(onGoToChats: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(MeshColors.Background).padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(84.dp).clip(CircleShape).background(MeshColors.CardSurface).border(1.dp, MeshColors.CardBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Call, contentDescription = null, tint = MeshColors.SecondaryText, modifier = Modifier.size(38.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text("Voice & Video Calls Unavailable", color = MeshColors.PrimaryText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(
            "MeshChat runs strictly over offline Bluetooth Low Energy (BLE GATT) multi-hop mesh without Wi-Fi or Internet. BLE GATT does not provide the real-time low-latency bandwidth required for live voice or video calling.",
            color = MeshColors.SecondaryText,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onGoToChats,
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MeshColors.PrimaryAccent),
        ) {
            Icon(Icons.Default.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Send Encrypted Voice Note Instead", color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Individual & Group Chat Thread Screen (Reply, Forward, Copy, Delete, Photo, File, Voice Note) */
@Composable
fun ChatThreadScreen(
    chatId: String,
    title: String,
    subtitle: String,
    isGroup: Boolean,
    groupMemberCount: Int,
    isOnline: Boolean,
    isMultiHop: Boolean,
    state: MeshUiState,
    onSendText: (text: String, replyPreview: String?) -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onToggleVoiceRecord: () -> Unit,
    onPlayVoiceNote: (ByteArray) -> Unit,
    onCopyMessage: (ChatMessageUiModel) -> Unit,
    onDeleteMessage: (ChatMessageUiModel) -> Unit,
    onForwardMessage: (msg: ChatMessageUiModel, targetId: String, targetIsGroup: Boolean) -> Unit,
    onOpenGroupInfo: () -> Unit,
    onBack: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var replyTarget by remember { mutableStateOf<ChatMessageUiModel?>(null) }
    var forwardTargetMsg by remember { mutableStateOf<ChatMessageUiModel?>(null) }
    var showAttachmentSheet by remember { mutableStateOf(false) }

    val threadMessages = state.messages.filter { it.chatId == chatId }
    val dotColor = MeshColors.WallpaperDot

    if (showAttachmentSheet) {
        AttachmentPicker(
            onDismiss = { showAttachmentSheet = false },
            onPickImage = onPickImage,
            onPickFile = onPickFile,
            onRecordVoice = onToggleVoiceRecord,
        )
    }

    val fwdMsg = forwardTargetMsg
    if (fwdMsg != null) {
        AlertDialog(
            onDismissRequest = { forwardTargetMsg = null },
            containerColor = MeshColors.CardSurface,
            title = { Text("Forward Message To", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.peers.forEach { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                onForwardMessage(fwdMsg, p.deviceIdHex, false)
                                forwardTargetMsg = null
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ContactAvatar(name = p.displayName, sizeDp = 34)
                            Spacer(Modifier.width(10.dp))
                            Text(p.displayName, color = MeshColors.PrimaryText, fontSize = 15.sp)
                        }
                    }
                    state.groups.forEach { g ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                onForwardMessage(fwdMsg, g.groupIdHex, true)
                                forwardTargetMsg = null
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ContactAvatar(name = g.name, isGroup = true, sizeDp = 34)
                            Spacer(Modifier.width(10.dp))
                            Text("${g.name} (Group)", color = MeshColors.PrimaryText, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { forwardTargetMsg = null }) { Text("Cancel", color = MeshColors.SecondaryText) } },
        )
    }

    Scaffold(
        containerColor = MeshColors.Background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            if (isGroup) {
                GroupHeader(
                    groupName = title,
                    memberCount = groupMemberCount,
                    onOpenGroupInfo = onOpenGroupInfo,
                    onBack = onBack,
                )
            } else {
                ConversationHeader(
                    title = title,
                    subtitle = subtitle,
                    isOnline = isOnline,
                    isMultiHop = isMultiHop,
                    onBack = onBack,
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val step = 42f
                var y = step / 2f
                while (y < size.height) {
                    var x = step / 2f
                    while (x < size.width) {
                        drawCircle(color = dotColor, radius = 1.5f, center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }

            Column(modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Surface(color = MeshColors.CardSurface.copy(alpha = 0.94f), shape = RoundedCornerShape(10.dp)) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = MeshColors.Warning, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("End-to-end encrypted with ChaCha20-Poly1305", color = MeshColors.SecondaryText, fontSize = 11.sp)
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(threadMessages, key = { it.messageIdHex }) { msg ->
                        MessageBubble(
                            msg = msg,
                            onPlayVoice = onPlayVoiceNote,
                            onReply = { replyTarget = it },
                            onForward = { forwardTargetMsg = it },
                            onCopy = onCopyMessage,
                            onDelete = onDeleteMessage,
                        )
                    }
                }

                MessageInput(
                    draft = draft,
                    onDraftChange = { draft = it },
                    replyTarget = replyTarget,
                    onCancelReply = { replyTarget = null },
                    isRecordingVoice = state.isRecordingVoice,
                    onOpenAttachments = { showAttachmentSheet = true },
                    onPickImage = onPickImage,
                    onSendText = {
                        onSendText(draft, replyTarget?.text)
                        draft = ""
                        replyTarget = null
                    },
                    onToggleVoiceRecord = onToggleVoiceRecord,
                )
            }
        }
    }
}

/** Screen 5: Settings Tab — Complete Settings Menu */
@Composable
fun SimpleSettingsTab(
    state: MeshUiState,
    onOpenEditProfile: () -> Unit,
    onToggleBiometricLock: (Boolean) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onToggleBackground: (Boolean) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onOpenStorage: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenAbout: () -> Unit,
    onReset: () -> Unit,
) {
    var showQrDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }

    if (showQrDialog) {
        val qrBitmap = remember(state.deviceIdHex, state.displayName, state.bio) {
            QrCodeGenerator.generate(state.profileQrPayload(), 560)?.asImageBitmap()
        }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            containerColor = MeshColors.CardSurface,
            title = { Text("My Profile QR", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    if (qrBitmap != null) {
                        Surface(color = Color.White, shape = RoundedCornerShape(16.dp)) {
                            Image(bitmap = qrBitmap, contentDescription = "Profile QR", modifier = Modifier.size(230.dp).padding(10.dp))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(state.displayName, color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text(state.bio, color = MeshColors.SecondaryText, fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showQrDialog = false }) { Text("Done", color = MeshColors.PrimaryAccent) } },
        )
    }

    if (showThemeDialog) {
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            containerColor = MeshColors.CardSurface,
            title = { Text("Choose Theme", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    AppThemeMode.entries.forEach { mode ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                onSelectTheme(mode)
                                showThemeDialog = false
                            }.padding(vertical = 8.dp),
                        ) {
                            RadioButton(selected = state.themeMode == mode, onClick = {
                                onSelectTheme(mode)
                                showThemeDialog = false
                            })
                            Spacer(Modifier.width(8.dp))
                            Text(mode.label, color = MeshColors.PrimaryText, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showThemeDialog = false }) { Text("Close", color = MeshColors.SecondaryText) } },
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = MeshColors.CardSurface,
            title = { Text("Clear Identity & Keys?", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = { Text("This wipes your local profile and generates brand-new encryption keys.", color = MeshColors.SecondaryText) },
            confirmButton = { TextButton(onClick = { showResetConfirm = false; onReset() }) { Text("Clear", color = MeshColors.Error, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { showResetConfirm = false }) { Text("Cancel", color = MeshColors.SecondaryText) } },
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(MeshColors.Background).verticalScroll(rememberScrollState())) {
        ProfileCard(
            displayName = state.displayName,
            bio = state.bio,
            photoBytes = state.profilePhotoBytes,
            onEditProfile = onOpenEditProfile,
            onShowQr = { showQrDialog = true },
        )
        HorizontalDivider(color = MeshColors.Divider, thickness = 0.7.dp)

        SettingsTile(Icons.Default.Person, "Profile", "Name, bio, and profile picture", onClick = onOpenEditProfile)
        SettingsTile(Icons.Default.Fingerprint, "Fingerprint Lock", "Require biometric or PIN to open MeshChat", checked = state.biometricLockEnabled) {
            onToggleBiometricLock(!state.biometricLockEnabled)
        }
        SettingsTile(Icons.Default.Notifications, "Message Notifications", "Alert with sound & vibration on incoming messages", checked = state.notificationsEnabled) {
            onToggleNotifications(!state.notificationsEnabled)
        }
        SettingsTile(Icons.Default.NotificationsActive, "Bluetooth Mesh Relay", "Persistent foreground service • ${state.connectedBtNeighbors} link(s)", checked = state.foregroundServiceEnabled) {
            onToggleBackground(!state.foregroundServiceEnabled)
        }
        SettingsTile(Icons.Default.DarkMode, "Theme", state.themeMode.label, onClick = { showThemeDialog = true })
        SettingsTile(Icons.Default.Storage, "Storage & Data", "${state.messages.size} messages • ${state.cacheSizeKb} KB cache", onClick = onOpenStorage)
        SettingsTile(Icons.Default.Policy, "Privacy Policy", "Zero servers, zero internet, ChaCha20-Poly1305", onClick = onOpenPrivacyPolicy)
        SettingsTile(Icons.Default.Info, "About MeshChat", "v0.1.0 • Bluetooth Multi-Hop Mesh (TTL 7)", onClick = onOpenAbout)

        HorizontalDivider(color = MeshColors.Divider, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 6.dp))
        SettingsTile(
            icon = Icons.Default.DeleteOutline,
            title = "Clear Identity & Reset Keys",
            subtitle = "Wipe local profile and generate new encryption keys",
            tint = MeshColors.Error,
            onClick = { showResetConfirm = true },
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SearchPill(query: String, placeholder: String, onQueryChange: (String) -> Unit) {
    Surface(
        color = MeshColors.CardSurface,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).height(44.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp)) {
            Icon(Icons.Default.Search, contentDescription = null, tint = MeshColors.SecondaryText, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(placeholder, color = MeshColors.SecondaryText, fontSize = 15.sp)
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = MeshColors.PrimaryText, fontSize = 15.sp),
                    cursorBrush = SolidColor(MeshColors.PrimaryAccent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
