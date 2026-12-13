package com.meshchat.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.window.Popup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoSizeSelectLarge
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import com.meshchat.media.QrCodeGenerator
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.ui.state.ChatMessageUiModel
import com.meshchat.ui.state.MediaKindUi
import com.meshchat.ui.state.MeshUiState
import com.meshchat.ui.state.MeshViewModel
import com.meshchat.ui.state.MessageDeliveryState
import com.meshchat.ui.theme.MeshColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val avatarPalette = listOf(
    Color(0xFF00A884),
    Color(0xFF25D366),
    Color(0xFF34B7F1),
    Color(0xFF7E57C2),
    Color(0xFFFF7043),
    Color(0xFFEC407A),
    Color(0xFF26A69A),
)

private fun avatarColorFor(key: String): Color =
    avatarPalette[abs(key.hashCode()) % avatarPalette.size]

private fun formatTime(ms: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

private fun formatFullTimestamp(ms: Long): String =
    SimpleDateFormat("HH:mm:ss, dd MMM yyyy", Locale.getDefault()).format(Date(ms))

/** WhatsApp 3-state delivery ticks: 1 gray (Sent), 2 gray (Delivered), 2 blue (Read). */
@Composable
fun DeliveryTicksIcon(
    status: MessageDeliveryState,
    sizeDp: Int = 15,
) {
    val icon = when (status) {
        MessageDeliveryState.SENDING -> Icons.Default.Done
        MessageDeliveryState.DELIVERED, MessageDeliveryState.READ -> Icons.Default.DoneAll
        MessageDeliveryState.RECEIVED -> return
    }
    val tint = if (status == MessageDeliveryState.READ) MeshColors.ReadTickBlue else MeshColors.SecondaryText
    Icon(
        imageVector = icon,
        contentDescription = status.name,
        tint = tint,
        modifier = Modifier.size(sizeDp.dp),
    )
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

/** Reusable circular WhatsApp-style avatar with optional photo, initial, or group icon. */
@Composable
fun UserAvatar(
    name: String,
    isGroup: Boolean = false,
    photoBytes: ByteArray? = null,
    sizeDp: Int = 48,
) {
    val bmp = remember(photoBytes) {
        photoBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    val bg = if (isGroup) MeshColors.PrimaryAccent else avatarColorFor(name)
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bmp != null -> {
                Image(
                    bitmap = bmp,
                    contentDescription = "Profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                )
            }
            isGroup -> {
                Icon(Icons.Default.Group, contentDescription = null, tint = Color.White, modifier = Modifier.size((sizeDp * 0.54f).dp))
            }
            else -> {
                Text(
                    text = name.trim().firstOrNull()?.uppercase() ?: "?",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = (sizeDp * 0.42f).sp,
                )
            }
        }
    }
}

/** Warning banner shown at the top whenever Bluetooth permissions are missing or Bluetooth is OFF. */
@Composable
fun BluetoothAlertBanner(
    hasBtPermissions: Boolean,
    isBluetoothOn: Boolean,
    onFixPermissions: () -> Unit,
    onEnableBluetooth: () -> Unit,
) {
    if (!hasBtPermissions) {
        Surface(
            color = MeshColors.Error.copy(alpha = 0.18f),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onFixPermissions),
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.BluetoothDisabled, contentDescription = null, tint = MeshColors.Error, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "Bluetooth permission required — Tap to allow",
                    color = MeshColors.PrimaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else if (!isBluetoothOn) {
        Surface(
            color = MeshColors.Warning.copy(alpha = 0.18f),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onEnableBluetooth),
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.BluetoothDisabled, contentDescription = null, tint = MeshColors.Warning, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "Bluetooth is OFF — Tap to turn ON",
                    color = MeshColors.PrimaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Clean 1-step Welcome Setup */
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
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(84.dp).clip(CircleShape).background(MeshColors.PrimaryAccent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Bluetooth, contentDescription = null, tint = MeshColors.PrimaryAccent, modifier = Modifier.size(44.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text("Welcome to MeshChat", color = MeshColors.PrimaryText, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "End-to-end encrypted offline chat over Bluetooth.\nSend messages, photos & voice notes across nearby phones with zero Wi-Fi or Internet.",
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
                color = MeshColors.Background,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Tab 1 (Default): WhatsApp-style Chats List with long-press conversation selection. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatsTab(
    state: MeshUiState,
    onOpenChat: (chatId: String, title: String, subtitle: String, isGroup: Boolean) -> Unit,
    onOpenContactInfo: (peerIdHex: String) -> Unit,
    onDeleteChat: (chatId: String) -> Unit,
) {
    data class ChatRow(
        val id: String,
        val title: String,
        val subtitle: String,
        val isGroup: Boolean,
        val lastMsg: ChatMessageUiModel?,
        val unreadCount: Int,
    )

    var query by remember { mutableStateOf("") }
    var selectedChatIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var chatsPendingDelete by remember { mutableStateOf<List<ChatRow>?>(null) }

    val peerMap = state.peers.associateBy { it.deviceIdHex }
    val allChatIds = (state.peers.map { it.deviceIdHex } + state.messages.map { it.chatId }).distinct()

    val allRows = allChatIds.map { cid ->
        val peer = peerMap[cid]
        val last = state.messages.lastOrNull { it.chatId == cid }
        val title = peer?.displayName
            ?: state.knownPeerNames[cid]
            ?: last?.takeIf { !it.isOutgoing }?.senderName
            ?: "Mesh User"
        val sub = when {
            peer == null -> "Offline • Store & forward"
            peer.hopCount == 0 -> "Direct Bluetooth"
            else -> "Via ${peer.hopCount} relay phone(s)"
        }
        val unread = state.unreadCounts[cid] ?: 0
        ChatRow(cid, title, sub, false, last, unread)
    }
        .sortedByDescending { it.lastMsg?.timestampMs ?: 0L }
        .filterNot { it.id in state.hiddenChatIds }
        .filter { query.isBlank() || it.title.contains(query, ignoreCase = true) }

    val selectedChats = allRows.filter { it.id in selectedChatIds }

    chatsPendingDelete?.let { chats ->
        AlertDialog(
            onDismissRequest = { chatsPendingDelete = null },
            containerColor = MeshColors.CardSurface,
            title = {
                Text(
                    if (chats.size == 1) "Delete chat with ${chats.first().title}?" else "Delete ${chats.size} chats?",
                    color = MeshColors.PrimaryText,
                )
            },
            text = {
                Text(
                    "This removes the conversation, unread count, and saved photos/voice notes from this device. It does not delete messages on the other person's phone.",
                    color = MeshColors.SecondaryText,
                )
            },
            dismissButton = {
                TextButton(onClick = { chatsPendingDelete = null }) {
                    Text("Cancel", color = MeshColors.SecondaryText)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        chats.forEach { onDeleteChat(it.id) }
                        selectedChatIds = emptySet()
                        chatsPendingDelete = null
                    },
                ) {
                    Text(if (chats.size == 1) "Delete chat" else "Delete chats", color = MeshColors.Error, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MeshColors.Background),
    ) {
        if (selectedChats.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${selectedChats.size} selected", color = MeshColors.PrimaryText, fontSize = 18.sp,
                    modifier = Modifier.weight(1f))
                if (selectedChats.size == 1) {
                    IconButton(onClick = {
                        onOpenContactInfo(selectedChats.single().id)
                        selectedChatIds = emptySet()
                    }) {
                        Icon(Icons.Default.Info, contentDescription = "View selected contact", tint = MeshColors.PrimaryText)
                    }
                }
                IconButton(onClick = { chatsPendingDelete = selectedChats }) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete selected chats", tint = MeshColors.PrimaryText)
                }
                IconButton(onClick = { selectedChatIds = emptySet() }) {
                    Icon(Icons.Default.Close, contentDescription = "Cancel chat selection", tint = MeshColors.PrimaryText)
                }
            }
        }
        // Sleek WhatsApp-style pill search bar
        Surface(
            color = MeshColors.CardSurface,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .height(44.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp),
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = MeshColors.SecondaryText, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("Search chats...", color = MeshColors.SecondaryText, fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = MeshColors.PrimaryText, fontSize = 15.sp),
                        cursorBrush = SolidColor(MeshColors.PrimaryAccent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (allRows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "No chats yet.\nTurn on Bluetooth on nearby phones — discovered people will appear here automatically.",
                    color = MeshColors.SecondaryText,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(allRows, key = { it.id }) { row ->
                val avatarBytes = state.peerProfiles[row.id]?.photoBytes
                val isSelected = row.id in selectedChatIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                if (selectedChatIds.isNotEmpty()) {
                                    selectedChatIds = if (isSelected) selectedChatIds - row.id else selectedChatIds + row.id
                                } else {
                                    onOpenChat(row.id, row.title, row.subtitle, row.isGroup)
                                }
                            },
                            onLongClick = {
                                selectedChatIds = selectedChatIds + row.id
                            },
                        )
                        .background(if (isSelected) MeshColors.PrimaryAccent.copy(alpha = 0.12f) else Color.Transparent)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    UserAvatar(
                            name = row.title,
                            isGroup = row.isGroup,
                            photoBytes = avatarBytes,
                            sizeDp = 50,
                        )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                row.title,
                                color = MeshColors.PrimaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            row.lastMsg?.let { m ->
                                Text(
                                    formatTime(m.timestampMs),
                                    color = if (row.unreadCount > 0) MeshColors.PrimaryAccent else MeshColors.SecondaryText,
                                    fontSize = 12.sp,
                                    fontWeight = if (row.unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val last = row.lastMsg
                            if (last != null && last.isOutgoing && !last.isDeleted) {
                                DeliveryTicksIcon(status = last.status, sizeDp = 15)
                                Spacer(Modifier.width(4.dp))
                            }
                            val preview = when {
                                last == null -> row.subtitle
                                last.isDeleted -> last.text
                                last.kind == MediaKindUi.IMAGE -> "📷 Photo"
                                last.kind == MediaKindUi.VOICE_NOTE -> "🎤 Voice note (${formatDuration(last.mediaDurationMs)})"
                                else -> last.text
                            }
                            Text(
                                preview,
                                color = if (row.unreadCount > 0) MeshColors.PrimaryText else MeshColors.SecondaryText,
                                fontSize = 14.sp,
                                fontWeight = if (row.unreadCount > 0) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (row.unreadCount > 0) {
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(MeshColors.PrimaryAccent)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (row.unreadCount > 99) "99+" else row.unreadCount.toString(),
                                        color = MeshColors.Background,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MeshColors.Divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 80.dp))
            }
        }
        }
    }
}

/** Tab 2: Nearby People & Mesh Status */
@Composable
fun NearbyTab(
    state: MeshUiState,
    onRefresh: () -> Unit,
    onOpenChat: (chatId: String, title: String, subtitle: String, isGroup: Boolean) -> Unit,
    onOpenContactInfo: (peerIdHex: String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MeshColors.Background)
            .padding(16.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MeshColors.CardSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(MeshColors.PrimaryAccent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Bluetooth, contentDescription = null, tint = MeshColors.PrimaryAccent)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(state.statusText, color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        "${state.connectedBtNeighbors} direct BT link(s) • ${state.relayedPacketsCount} packets relayed",
                        color = MeshColors.SecondaryText,
                        fontSize = 12.sp,
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = MeshColors.PrimaryAccent)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            "DISCOVERED PEOPLE (${state.peers.size})",
            color = MeshColors.SecondaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))

        if (state.peers.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Scanning for nearby MeshChat phones over Bluetooth...\nKeep Bluetooth ON on all phones.\nMulti-hop relays connect automatically.",
                    color = MeshColors.SecondaryText,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.peers) { peer ->
                    val sub = if (peer.hopCount == 0) "Direct Bluetooth • E2E Encrypted" else "Via ${peer.hopCount} relay phone(s) • E2E Encrypted"
                    val profile = state.peerProfiles[peer.deviceIdHex]
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MeshColors.CardSurface),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenChat(peer.deviceIdHex, peer.displayName, sub, false) },
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.clickable { onOpenContactInfo(peer.deviceIdHex) }) {
                                UserAvatar(
                                    name = peer.displayName,
                                    photoBytes = profile?.photoBytes,
                                    sizeDp = 46,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(peer.displayName, color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                if (!profile?.bio.isNullOrBlank()) {
                                    Text(
                                        profile!!.bio,
                                        color = MeshColors.SecondaryText,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(sub, color = MeshColors.PrimaryAccent, fontSize = 11.sp)
                            }
                            IconButton(onClick = { onOpenContactInfo(peer.deviceIdHex) }) {
                                Icon(Icons.Default.Info, contentDescription = "View Contact Info", tint = MeshColors.SecondaryText)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** WhatsApp-Style Chat Thread Screen (Text, Photos, Voice Notes, Blue Double-Ticks) */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatThreadScreen(
    chatId: String,
    title: String,
    subtitle: String,
    isGroup: Boolean,
    state: MeshUiState,
    onSendText: (String, ChatMessageUiModel?) -> Unit,
    onReactToMessage: (messageId: String, emoji: String) -> Unit,
    onPickImage: () -> Unit,
    onToggleVoiceRecord: () -> Unit,
    onCancelVoiceRecord: () -> Unit,
    onPlayVoiceNote: (String, ByteArray) -> Unit,
    onEditMessage: (String, String) -> Unit,
    onDeleteForMe: (String) -> Unit,
    onDeleteForEveryone: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenContactInfo: () -> Unit,
    onBack: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var fullScreenImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var actionTargetMsg by remember { mutableStateOf<ChatMessageUiModel?>(null) }
    var infoTargetMsg by remember { mutableStateOf<ChatMessageUiModel?>(null) }
    var editTargetMsg by remember { mutableStateOf<ChatMessageUiModel?>(null) }
    var deleteTargetMsg by remember { mutableStateOf<ChatMessageUiModel?>(null) }
    var replyTargetMsg by remember { mutableStateOf<ChatMessageUiModel?>(null) }
    var selectedMessageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteSelectedTarget by remember { mutableStateOf<List<ChatMessageUiModel>?>(null) }
    var reactionPickerMessageId by remember { mutableStateOf<String?>(null) }
    val threadMessages = state.messages.filter { it.chatId == chatId }
    val selectedMessages = threadMessages.filter { it.messageIdHex in selectedMessageIds }
    val listState = rememberLazyListState()

    LaunchedEffect(threadMessages.size) {
        if (threadMessages.isNotEmpty()) {
            listState.animateScrollToItem(threadMessages.lastIndex)
        }
    }

    // 1. WhatsApp-style Message Action Menu (Click on any message -> Info, Edit, Delete, Copy, View Photo)
    actionTargetMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { actionTargetMsg = null },
            containerColor = MeshColors.CardSurface,
            title = {
                Text(
                    if (msg.isOutgoing) "Your message" else msg.senderName,
                    color = MeshColors.PrimaryText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (msg.kind == MediaKindUi.IMAGE && !msg.isDeleted && msg.mediaBytes != null) {
                        MessageActionRow(Icons.Default.PhotoSizeSelectLarge, "View full photo") {
                            fullScreenImageBytes = msg.mediaBytes
                            actionTargetMsg = null
                        }
                    }
                    if (msg.kind == MediaKindUi.TEXT && !msg.isDeleted) {
                        MessageActionRow(Icons.AutoMirrored.Filled.Reply, "Reply") {
                            replyTargetMsg = msg
                            actionTargetMsg = null
                        }
                        MessageActionRow(Icons.Default.ContentCopy, "Copy") {
                            onCopyText(msg.text)
                            actionTargetMsg = null
                        }
                    }
                    if (!msg.isDeleted) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf("👍", "❤️", "😂", "😮", "😢", "🙏").forEach { emoji ->
                                TextButton(onClick = {
                                    onReactToMessage(msg.messageIdHex, emoji)
                                    actionTargetMsg = null
                                }) {
                                    Text(emoji, fontSize = 20.sp)
                                }
                            }
                        }
                    }
                    MessageActionRow(Icons.Default.Info, "Info") {
                        infoTargetMsg = msg
                        actionTargetMsg = null
                    }
                    if (msg.isOutgoing && msg.kind == MediaKindUi.TEXT && !msg.isDeleted) {
                        MessageActionRow(Icons.Default.Edit, "Edit") {
                            editTargetMsg = msg
                            actionTargetMsg = null
                        }
                    }
                    MessageActionRow(Icons.Default.DeleteOutline, "Delete", tint = MeshColors.Error) {
                        deleteTargetMsg = msg
                        actionTargetMsg = null
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionTargetMsg = null }) {
                    Text("Close", color = MeshColors.SecondaryText)
                }
            },
        )
    }

    // 2. WhatsApp-style Message Info Dialog (Sent / Delivered / Read timestamps & ticks)
    infoTargetMsg?.let { latestId ->
        val liveMsg = threadMessages.firstOrNull { it.messageIdHex == latestId.messageIdHex } ?: latestId
        AlertDialog(
            onDismissRequest = { infoTargetMsg = null },
            containerColor = MeshColors.CardSurface,
            title = {
                Text("Message info", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        color = if (liveMsg.isOutgoing) MeshColors.OutgoingBubble else MeshColors.IncomingBubble,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = when {
                                liveMsg.isDeleted -> liveMsg.text
                                liveMsg.kind == MediaKindUi.IMAGE -> "📷 Photo"
                                liveMsg.kind == MediaKindUi.VOICE_NOTE -> "🎤 Voice note (${formatDuration(liveMsg.mediaDurationMs)})"
                                else -> liveMsg.text
                            },
                            color = MeshColors.PrimaryText,
                            fontSize = 14.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(12.dp),
                        )
                    }

                    if (liveMsg.isOutgoing) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.DoneAll, contentDescription = null, tint = MeshColors.ReadTickBlue, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Read", color = MeshColors.PrimaryText, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text(
                                    if (liveMsg.readAtMs > 0L) formatFullTimestamp(liveMsg.readAtMs) else "Not read yet",
                                    color = MeshColors.SecondaryText,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.DoneAll, contentDescription = null, tint = MeshColors.SecondaryText, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Delivered", color = MeshColors.PrimaryText, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text(
                                    if (liveMsg.deliveredAtMs > 0L) formatFullTimestamp(liveMsg.deliveredAtMs)
                                    else if (liveMsg.status == MessageDeliveryState.DELIVERED || liveMsg.status == MessageDeliveryState.READ) formatFullTimestamp(liveMsg.timestampMs)
                                    else "Pending delivery...",
                                    color = MeshColors.SecondaryText,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Done, contentDescription = null, tint = MeshColors.SecondaryText, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Sent", color = MeshColors.PrimaryText, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text(formatFullTimestamp(liveMsg.timestampMs), color = MeshColors.SecondaryText, fontSize = 12.sp)
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("From: ${liveMsg.senderName}", color = MeshColors.PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("Received: ${formatFullTimestamp(liveMsg.timestampMs)}", color = MeshColors.SecondaryText, fontSize = 12.sp)
                            Text(
                                if (liveMsg.hops == 0) "Route: Direct Bluetooth BLE" else "Route: Relayed via ${liveMsg.hops} Bluetooth hop(s)",
                                color = MeshColors.PrimaryAccent,
                                fontSize = 12.sp,
                            )
                            Text("Security: ChaCha20-Poly1305 E2E Encrypted", color = MeshColors.SecondaryText, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { infoTargetMsg = null }) {
                    Text("OK", color = MeshColors.PrimaryAccent, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    // 3. Edit Message Dialog (updates both sender & recipient over E2E encrypted BLE)
    editTargetMsg?.let { msg ->
        var editedText by remember(msg.messageIdHex) { mutableStateOf(msg.text) }
        AlertDialog(
            onDismissRequest = { editTargetMsg = null },
            containerColor = MeshColors.CardSurface,
            title = { Text("Edit message", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = editedText,
                    onValueChange = { editedText = it },
                    maxLines = 5,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = editedText.isNotBlank(),
                    onClick = {
                        onEditMessage(msg.messageIdHex, editedText)
                        editTargetMsg = null
                    },
                ) {
                    Text("Save", color = MeshColors.PrimaryAccent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editTargetMsg = null }) {
                    Text("Cancel", color = MeshColors.SecondaryText)
                }
            },
        )
    }

    // 4. WhatsApp-style Delete Dialog ("Delete for everyone" & "Delete for me")
    deleteTargetMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { deleteTargetMsg = null },
            containerColor = MeshColors.CardSurface,
            title = { Text("Delete message?", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (msg.isOutgoing && !msg.isDeleted) {
                        TextButton(
                            onClick = {
                                onDeleteForEveryone(msg.messageIdHex)
                                deleteTargetMsg = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Delete for everyone", color = MeshColors.Error, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    TextButton(
                        onClick = {
                            onDeleteForMe(msg.messageIdHex)
                            deleteTargetMsg = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Delete for me", color = MeshColors.PrimaryText, fontWeight = FontWeight.Medium, modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { deleteTargetMsg = null }) {
                    Text("Cancel", color = MeshColors.SecondaryText)
                }
            },
        )
    }

    deleteSelectedTarget?.let { messages ->
        AlertDialog(
            onDismissRequest = { deleteSelectedTarget = null },
            containerColor = MeshColors.CardSurface,
            title = { Text("Delete ${messages.size} selected message${if (messages.size == 1) "" else "s"}?", color = MeshColors.PrimaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (messages.all { it.isOutgoing && !it.isDeleted }) {
                        TextButton(
                            onClick = {
                                messages.forEach { onDeleteForEveryone(it.messageIdHex) }
                                selectedMessageIds = emptySet()
                                deleteSelectedTarget = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Delete for everyone", color = MeshColors.Error, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    TextButton(
                        onClick = {
                            messages.forEach { onDeleteForMe(it.messageIdHex) }
                            selectedMessageIds = emptySet()
                            deleteSelectedTarget = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Delete for me", color = MeshColors.PrimaryText, modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { deleteSelectedTarget = null }) {
                    Text("Cancel", color = MeshColors.SecondaryText)
                }
            },
        )
    }

    fullScreenImageBytes?.let { imgBytes ->
        val fullBmp = remember(imgBytes) {
            BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size)?.asImageBitmap()
        }
        androidx.compose.ui.window.Dialog(onDismissRequest = { fullScreenImageBytes = null }) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black),
            ) {
                if (fullBmp != null) {
                    Image(
                        bitmap = fullBmp,
                        contentDescription = "Full photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 520.dp),
                    )
                }
                IconButton(
                    onClick = { fullScreenImageBytes = null },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.6f)),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                }
            }
        }
    }

    Scaffold(
        containerColor = MeshColors.Background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
                navigationIcon = {
                    if (selectedMessages.isNotEmpty()) {
                        IconButton(onClick = { selectedMessageIds = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear message selection", tint = MeshColors.PrimaryText)
                        }
                    } else {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MeshColors.PrimaryText)
                        }
                    }
                },
                title = {
                    if (selectedMessages.isNotEmpty()) {
                        Text("${selectedMessages.size}", color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold)
                    } else {
                        val peerAvatar = state.peerProfiles[chatId]?.photoBytes
                        val displayTitle = state.peers.firstOrNull { it.deviceIdHex == chatId }?.displayName
                            ?: state.peerProfiles[chatId]?.displayName?.takeIf { it.isNotBlank() }
                            ?: title
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenContactInfo)
                                .padding(vertical = 4.dp),
                        ) {
                            UserAvatar(name = displayTitle, isGroup = isGroup, photoBytes = peerAvatar, sizeDp = 38)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(displayTitle, color = MeshColors.PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text("Tap here for contact info • $subtitle", color = MeshColors.SecondaryText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                },
                actions = {
                    if (selectedMessages.size == 1) {
                        val selected = selectedMessages.single()
                        if (selected.kind == MediaKindUi.TEXT && !selected.isDeleted) {
                            IconButton(onClick = {
                                replyTargetMsg = selected
                                selectedMessageIds = emptySet()
                            }) {
                                Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = "Reply", tint = MeshColors.PrimaryText)
                            }
                        }
                        if (selected.isOutgoing && selected.kind == MediaKindUi.TEXT && !selected.isDeleted) {
                            IconButton(onClick = {
                                editTargetMsg = selected
                                selectedMessageIds = emptySet()
                            }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit", tint = MeshColors.PrimaryText)
                            }
                        }
                        IconButton(onClick = {
                            infoTargetMsg = selected
                            selectedMessageIds = emptySet()
                        }) {
                            Icon(Icons.Default.Info, contentDescription = "Message info", tint = MeshColors.PrimaryText)
                        }
                    }
                    if (selectedMessages.isNotEmpty()) {
                        IconButton(onClick = { deleteSelectedTarget = selectedMessages }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete selected messages", tint = MeshColors.PrimaryText)
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Subtle WhatsApp-style dark dot-grid wallpaper background
            Canvas(modifier = Modifier.fillMaxSize()) {
                val step = 42f
                var y = step / 2f
                while (y < size.height) {
                    var x = step / 2f
                    while (x < size.width) {
                        drawCircle(
                            color = Color(0xFF1A252D),
                            radius = 1.6f,
                            center = Offset(x, y),
                        )
                        x += step
                    }
                    y += step
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = "encryption-notice") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                color = MeshColors.CardSurface.copy(alpha = 0.92f),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.Lock, contentDescription = null, tint = MeshColors.Warning, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "End-to-end encrypted. Relay phones cannot read this chat.",
                                        color = MeshColors.SecondaryText,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                    items(threadMessages, key = { it.messageIdHex }) { msg ->
                        WhatsAppBubble(
                            msg = msg,
                            playback = state.voicePlayback,
                            selected = msg.messageIdHex in selectedMessageIds,
                            showReactionPopup = reactionPickerMessageId == msg.messageIdHex,
                            onDismissReactionPopup = { reactionPickerMessageId = null },
                            onReact = { emoji ->
                                onReactToMessage(msg.messageIdHex, emoji)
                                reactionPickerMessageId = null
                                selectedMessageIds = emptySet()
                            },
                            onBubbleClick = {
                                reactionPickerMessageId = null
                                if (selectedMessageIds.isNotEmpty()) {
                                    selectedMessageIds = if (msg.messageIdHex in selectedMessageIds) {
                                        selectedMessageIds - msg.messageIdHex
                                    } else {
                                        selectedMessageIds + msg.messageIdHex
                                    }
                                } else {
                                    // A normal tap should not open a message menu; long-press selects it.
                                }
                            },
                            onLongPress = {
                                val wasSelected = msg.messageIdHex in selectedMessageIds
                                selectedMessageIds = if (wasSelected) {
                                    selectedMessageIds - msg.messageIdHex
                                } else {
                                    selectedMessageIds + msg.messageIdHex
                                }
                                reactionPickerMessageId = if (wasSelected) null else msg.messageIdHex
                            },
                            onSwipeReply = {
                                reactionPickerMessageId = null
                                if (msg.kind == MediaKindUi.TEXT && !msg.isDeleted) {
                                    replyTargetMsg = msg
                                    selectedMessageIds = emptySet()
                                }
                            },
                            onToggleVoice = { bytes -> onPlayVoiceNote(msg.messageIdHex, bytes) },
                        )
                    }
                }

                if (state.isRecordingVoice) {
                    // WhatsApp-style Live Voice Note Recorder Bar with amplitude waveform, timer, Cancel & Send
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = MeshColors.CardSurface,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .border(0.7.dp, MeshColors.Error.copy(alpha = 0.45f), RoundedCornerShape(24.dp)),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                IconButton(
                                    onClick = onCancelVoiceRecord,
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = "Cancel Recording",
                                        tint = MeshColors.Error,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Box(
                                    Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(MeshColors.Error)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    formatDuration(state.recordingElapsedMs),
                                    color = MeshColors.PrimaryText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.width(10.dp))
                                // Live mic amplitude waveform progress bars
                                Row(
                                    modifier = Modifier.weight(1f).height(26.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val bars = if (state.recordingWaveform.isEmpty()) List(24) { 0.12f } else state.recordingWaveform
                                    for (amp in bars) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height((4f + amp * 20f).dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(MeshColors.PrimaryAccent)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                        }

                        Spacer(Modifier.width(6.dp))

                        IconButton(
                            onClick = onToggleVoiceRecord,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MeshColors.PrimaryAccent),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send Voice Note",
                                tint = Color.White,
                            )
                        }
                    }
                } else {
                    // Sleek WhatsApp-style bottom composer pill
                    replyTargetMsg?.let { replied ->
                        Surface(
                            color = MeshColors.CardSurface,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Row(
                                Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Replying to ${replied.senderName}", color = MeshColors.PrimaryAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    Text(replied.text.ifBlank { if (replied.kind == MediaKindUi.IMAGE) "Photo" else "Voice note" }, color = MeshColors.SecondaryText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { replyTargetMsg = null }) {
                                    Icon(Icons.Default.Close, contentDescription = "Cancel reply", tint = MeshColors.SecondaryText)
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = MeshColors.CardSurface,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 16.dp, end = 4.dp),
                            ) {
                                Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                    if (draft.isEmpty()) {
                                        Text("Message", color = MeshColors.SecondaryText, fontSize = 15.sp)
                                    }
                                    BasicTextField(
                                        value = draft,
                                        onValueChange = { draft = it },
                                        textStyle = TextStyle(color = MeshColors.PrimaryText, fontSize = 15.sp),
                                        cursorBrush = SolidColor(MeshColors.PrimaryAccent),
                                        maxLines = 4,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                IconButton(onClick = onPickImage) {
                                    Icon(Icons.Default.CameraAlt, contentDescription = "Send Photo", tint = MeshColors.SecondaryText)
                                }
                            }
                        }

                        Spacer(Modifier.width(6.dp))

                        val hasText = draft.isNotBlank()
                        IconButton(
                            onClick = {
                                if (hasText) {
                                    onSendText(draft, replyTargetMsg)
                                    draft = ""
                                    replyTargetMsg = null
                                } else {
                                    onToggleVoiceRecord()
                                }
                            },
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(MeshColors.PrimaryAccent),
                        ) {
                            Icon(
                                imageVector = if (hasText) Icons.AutoMirrored.Filled.Send else Icons.Default.Mic,
                                contentDescription = "Send or Voice Note",
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MeshColors.PrimaryText,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WhatsAppBubble(
    msg: ChatMessageUiModel,
    playback: com.meshchat.media.VoicePlaybackSnapshot,
    selected: Boolean,
    showReactionPopup: Boolean,
    onDismissReactionPopup: () -> Unit,
    onReact: (String) -> Unit,
    onBubbleClick: () -> Unit,
    onLongPress: () -> Unit,
    onSwipeReply: () -> Unit,
    onToggleVoice: (ByteArray) -> Unit,
) {
    val bubbleShape = if (msg.isOutgoing) {
        RoundedCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomStart = 14.dp, bottomEnd = 14.dp)
    } else {
        RoundedCornerShape(topStart = 4.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 14.dp)
    }

    val density = LocalDensity.current
    var swipeOffsetPx by remember(msg.messageIdHex) { mutableStateOf(0f) }
    val replySwipeThresholdPx = with(density) { 72.dp.toPx() }
    val maxSwipeOffsetPx = with(density) { 96.dp.toPx() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (msg.isOutgoing) Arrangement.End else Arrangement.Start,
    ) {
        Box {
            Icon(
                Icons.AutoMirrored.Filled.Reply,
                contentDescription = "Swipe right to reply",
                tint = MeshColors.PrimaryAccent.copy(alpha = (swipeOffsetPx / replySwipeThresholdPx).coerceIn(0f, 1f)),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 10.dp)
                    .size(22.dp),
            )
            Surface(
                color = if (msg.isOutgoing) MeshColors.OutgoingBubble else MeshColors.IncomingBubble,
                shape = bubbleShape,
                modifier = Modifier
                    .widthIn(min = 120.dp, max = 290.dp)
                    .offset { IntOffset(swipeOffsetPx.toInt(), 0) }
                    .border(
                        width = if (selected) 2.dp else 0.dp,
                        color = if (selected) MeshColors.PrimaryAccent else Color.Transparent,
                        shape = bubbleShape,
                    )
                    .clip(bubbleShape)
                    .combinedClickable(
                        onClick = onBubbleClick,
                        onLongClick = onLongPress,
                    )
                    .pointerInput(msg.messageIdHex) {
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { change, dragAmount ->
                                swipeOffsetPx = (swipeOffsetPx + dragAmount).coerceIn(0f, maxSwipeOffsetPx)
                                change.consume()
                            },
                            onDragEnd = {
                                val shouldReply = swipeOffsetPx >= replySwipeThresholdPx
                                swipeOffsetPx = 0f
                                if (shouldReply) onSwipeReply()
                            },
                            onDragCancel = { swipeOffsetPx = 0f },
                        )
                    },
            ) {
            Column(Modifier.padding(horizontal = 11.dp, vertical = 7.dp)) {
                if (!msg.isOutgoing && msg.isGroup) {
                    Text(
                        msg.senderName,
                        color = avatarColorFor(msg.senderName),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                }

                if (msg.replyToMessageId != null) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp),
                    ) {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                            Text(msg.replyToSender ?: "Replied message", color = MeshColors.PrimaryAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            Text(msg.replyToText.orEmpty(), color = MeshColors.PrimaryText.copy(alpha = 0.8f), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                if (msg.isDeleted) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Block,
                            contentDescription = null,
                            tint = MeshColors.SecondaryText,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            msg.text,
                            color = MeshColors.SecondaryText,
                            fontSize = 14.sp,
                            fontStyle = FontStyle.Italic,
                        )
                    }
                } else when (msg.kind) {
                    MediaKindUi.TEXT -> {
                        Text(msg.text, color = MeshColors.PrimaryText, fontSize = 15.sp)
                    }
                    MediaKindUi.IMAGE -> {
                        val bmp = remember(msg.messageIdHex) {
                            msg.mediaBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = "Photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 240.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                            )
                        } else {
                            Text(msg.text, color = MeshColors.PrimaryText, fontSize = 14.sp)
                        }
                    }
                    MediaKindUi.VOICE_NOTE -> {
                        val isThisNote = playback.playingMessageId == msg.messageIdHex
                        val isPlaying = isThisNote && playback.isPlaying
                        val totalMs = if (isThisNote && playback.durationMs > 0L) playback.durationMs else msg.mediaDurationMs
                        val posMs = if (isThisNote) playback.positionMs else 0L
                        val progress = if (totalMs > 0L && isThisNote) (posMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f) else 0f
                        val barHeights = listOf(0.35f, 0.7f, 0.5f, 0.9f, 0.6f, 0.4f, 0.85f, 0.95f, 0.55f, 0.75f, 0.45f, 0.85f, 0.65f, 0.35f, 0.75f, 0.5f, 0.8f, 0.4f)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .widthIn(min = 210.dp)
                                .padding(vertical = 4.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MeshColors.PrimaryAccent)
                                    .clickable { msg.mediaBytes?.let(onToggleVoice) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = Color.White,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().height(22.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    barHeights.forEachIndexed { idx, h ->
                                        val frac = (idx + 1).toFloat() / barHeights.size.toFloat()
                                        val filled = frac <= progress
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height((5f + h * 16f).dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(
                                                    if (filled) MeshColors.ReadTickBlue
                                                    else MeshColors.PrimaryText.copy(alpha = 0.35f)
                                                )
                                        )
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = if (isThisNote && totalMs > 0L) {
                                        "${formatDuration(posMs)} / ${formatDuration(totalMs)}"
                                    } else if (totalMs > 0L) {
                                        formatDuration(totalMs)
                                    } else {
                                        "Voice note"
                                    },
                                    color = MeshColors.SecondaryText,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }

                if (msg.reactions.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        msg.reactions.values.groupingBy { it }.eachCount().forEach { (emoji, count) ->
                            Surface(color = Color.Black.copy(alpha = 0.22f), shape = CircleShape) {
                                Text(
                                    if (count > 1) "$emoji $count" else emoji,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(3.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (msg.isEdited && !msg.isDeleted) {
                        Text("Edited • ", color = MeshColors.SecondaryText, fontSize = 10.sp)
                    }
                    if (!msg.isOutgoing && !msg.isDeleted && msg.hops > 0) {
                        Text("Relayed (${msg.hops}h) • ", color = MeshColors.SecondaryText, fontSize = 10.sp)
                    }
                    Text(formatTime(msg.timestampMs), color = MeshColors.SecondaryText, fontSize = 10.sp)
                    if (msg.isOutgoing && !msg.isDeleted) {
                        Spacer(Modifier.width(4.dp))
                        DeliveryTicksIcon(status = msg.status, sizeDp = 14)
                    }
                }
            }
        }
            if (showReactionPopup) {
                Popup(
                    alignment = Alignment.TopCenter,
                    offset = IntOffset(0, (-54f * density.density).toInt()),
                    onDismissRequest = onDismissReactionPopup,
                ) {
                    Surface(
                        color = MeshColors.TopBar,
                        shape = RoundedCornerShape(28.dp),
                        shadowElevation = 12.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf("👍", "❤️", "😂", "😮", "😢", "🙏").forEach { emoji ->
                                Text(
                                    emoji,
                                    modifier = Modifier
                                        .clickable { onReact(emoji) }
                                        .padding(horizontal = 7.dp, vertical = 6.dp),
                                    fontSize = 22.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Tab 3: Flagship WhatsApp-Style Settings Menu (Profile, QR, Fingerprint Lock, Privacy Policy) */
@Composable
fun SimpleSettingsTab(
    state: MeshUiState,
    onOpenEditProfile: () -> Unit,
    onToggleBiometricLock: (Boolean) -> Unit,
    onToggleBackground: (Boolean) -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onReset: () -> Unit,
) {
    var showQrDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }

    if (showQrDialog) {
        val qrBitmap = remember(state.deviceIdHex, state.displayName, state.bio) {
            QrCodeGenerator.generate(state.profileQrPayload(), 560)?.asImageBitmap()
        }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            containerColor = MeshColors.CardSurface,
            title = {
                Text("My Profile QR", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (qrBitmap != null) {
                        Surface(color = Color.White, shape = RoundedCornerShape(16.dp)) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "Profile QR Code",
                                modifier = Modifier.size(230.dp).padding(10.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(state.displayName, color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(state.bio, color = MeshColors.SecondaryText, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrDialog = false }) {
                    Text("Done", color = MeshColors.PrimaryAccent, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = MeshColors.CardSurface,
            title = { Text("Clear Identity & Keys?", color = MeshColors.PrimaryText, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "This wipes your local profile and generates brand-new encryption keys. Existing peers will see you as a new contact.",
                    color = MeshColors.SecondaryText,
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    onReset()
                }) {
                    Text("Clear", color = MeshColors.Error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel", color = MeshColors.SecondaryText)
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MeshColors.Background)
            .verticalScroll(rememberScrollState()),
    ) {
        // WhatsApp-style Profile Header Row (Tap to Edit Profile; QR icon on right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenEditProfile)
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserAvatar(
                name = state.displayName,
                photoBytes = state.profilePhotoBytes,
                sizeDp = 62,
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    state.displayName,
                    color = MeshColors.PrimaryText,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    state.bio,
                    color = MeshColors.SecondaryText,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { showQrDialog = true }) {
                Icon(Icons.Default.QrCode2, contentDescription = "Share QR", tint = MeshColors.PrimaryAccent, modifier = Modifier.size(26.dp))
            }
        }

        HorizontalDivider(color = MeshColors.Divider, thickness = 0.7.dp)
        Spacer(Modifier.height(6.dp))

        SettingsNavRow(
            icon = Icons.Default.Person,
            title = "Profile",
            subtitle = "Edit display name, bio, and profile photo",
            onClick = onOpenEditProfile,
        )

        SettingsToggleRow(
            icon = Icons.Default.Fingerprint,
            title = "Fingerprint Lock",
            subtitle = "Require fingerprint or screen lock when opening MeshChat",
            checked = state.biometricLockEnabled,
            onCheckedChange = onToggleBiometricLock,
        )

        SettingsToggleRow(
            icon = Icons.Default.NotificationsActive,
            title = "Background Mesh Relay",
            subtitle = "Keep Bluetooth relay active with a persistent notification",
            checked = state.foregroundServiceEnabled,
            onCheckedChange = onToggleBackground,
        )

        SettingsNavRow(
            icon = Icons.Default.Policy,
            title = "Privacy Policy",
            subtitle = "Zero servers, zero internet, ChaCha20-Poly1305 E2E encryption",
            onClick = onOpenPrivacyPolicy,
        )

        HorizontalDivider(color = MeshColors.Divider, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))

        // Compact Mesh Telemetry Card
        Surface(
            color = MeshColors.CardSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .border(0.5.dp, MeshColors.CardBorder, RoundedCornerShape(14.dp)),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = MeshColors.PrimaryAccent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        "ChaCha20-Poly1305 • Up to 7 Bluetooth Hops",
                        color = MeshColors.PrimaryText,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                    )
                    Text(
                        "${state.connectedBtNeighbors} direct BT link(s) • ${state.relayedPacketsCount} packet(s) relayed",
                        color = MeshColors.SecondaryText,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showResetConfirm = true }
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MeshColors.Error, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(18.dp))
            Column {
                Text("Clear Identity & Reset Keys", color = MeshColors.Error, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("Wipe local profile and generate new encryption keys", color = MeshColors.SecondaryText, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MeshColors.SecondaryText, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MeshColors.PrimaryText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = MeshColors.SecondaryText, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MeshColors.SecondaryText)
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MeshColors.SecondaryText, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MeshColors.PrimaryText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = MeshColors.SecondaryText, fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MeshColors.PrimaryAccent,
            ),
        )
    }
}
