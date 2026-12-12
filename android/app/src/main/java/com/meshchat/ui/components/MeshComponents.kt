package com.meshchat.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.ui.state.ChatMessageUiModel
import com.meshchat.ui.state.MediaKindUi
import com.meshchat.ui.state.MessageDeliveryState
import com.meshchat.ui.theme.MeshColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val avatarPalette = listOf(
    Color(0xFF00A884),
    Color(0xFF1D9BF0),
    Color(0xFF7E57C2),
    Color(0xFFFF7043),
    Color(0xFFEC407A),
    Color(0xFF26A69A),
    Color(0xFF5C6BC0),
)

fun avatarColorFor(key: String): Color =
    avatarPalette[abs(key.hashCode()) % avatarPalette.size]

fun formatTimestamp(ms: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

/** 1. ContactAvatar — circular contact or group avatar with optional photo. */
@Composable
fun ContactAvatar(
    name: String,
    isGroup: Boolean = false,
    photoBytes: ByteArray? = null,
    sizeDp: Int = 48,
    modifier: Modifier = Modifier,
) {
    val bmp = remember(photoBytes) {
        photoBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    val bg = if (isGroup) MeshColors.PrimaryAccent else avatarColorFor(name)
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bmp != null -> Image(
                bitmap = bmp,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
            isGroup -> Icon(
                Icons.Default.Group,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size((sizeDp * 0.54f).dp),
            )
            else -> Text(
                text = name.trim().firstOrNull()?.uppercase() ?: "?",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (sizeDp * 0.42f).sp,
            )
        }
    }
}

/** 2. OnlineIndicator — status dot showing Direct BLE (green), Multi-Hop (blue), or Offline (grey). */
@Composable
fun OnlineIndicator(
    isOnline: Boolean,
    isMultiHop: Boolean = false,
    sizeDp: Int = 12,
    modifier: Modifier = Modifier,
) {
    val color = when {
        isOnline && !isMultiHop -> MeshColors.Success
        isOnline && isMultiHop -> MeshColors.ReadTickBlue
        else -> MeshColors.SecondaryText.copy(alpha = 0.5f)
    }
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(color)
            .border(1.5.dp, MeshColors.Background, CircleShape),
    )
}

/** 3. BluetoothStatus — live warning/status bar for Bluetooth permissions and radio state. */
@Composable
fun BluetoothStatus(
    hasBtPermissions: Boolean,
    isBluetoothOn: Boolean,
    connectedLinks: Int,
    onFixPermissions: () -> Unit,
    onEnableBluetooth: () -> Unit,
) {
    if (!hasBtPermissions) {
        Surface(
            color = MeshColors.Error.copy(alpha = 0.16f),
            modifier = Modifier.fillMaxWidth().clickable(onClick = onFixPermissions),
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.BluetoothDisabled, contentDescription = null, tint = MeshColors.Error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text("Bluetooth permission required — Tap to grant", color = MeshColors.PrimaryText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    } else if (!isBluetoothOn) {
        Surface(
            color = MeshColors.Warning.copy(alpha = 0.16f),
            modifier = Modifier.fillMaxWidth().clickable(onClick = onEnableBluetooth),
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.BluetoothDisabled, contentDescription = null, tint = MeshColors.Warning, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text("Bluetooth is OFF — Tap to turn ON", color = MeshColors.PrimaryText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    } else if (connectedLinks > 0) {
        Surface(
            color = MeshColors.AccentSoft,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Bluetooth, contentDescription = null, tint = MeshColors.PrimaryAccent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "Mesh active • $connectedLinks direct BLE link(s)",
                    color = MeshColors.PrimaryAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/** 4. ChatListItem — conversation row with avatar, online dot, preview, timestamp, unread count & ticks. */
@Composable
fun ChatListItem(
    title: String,
    subtitle: String,
    timestampMs: Long?,
    unreadCount: Int,
    isOnline: Boolean,
    isMultiHop: Boolean = false,
    isGroup: Boolean = false,
    isOutgoingLast: Boolean = false,
    lastStatus: MessageDeliveryState? = null,
    onClick: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.BottomEnd) {
                ContactAvatar(name = title, isGroup = isGroup, sizeDp = 52)
                if (!isGroup) {
                    OnlineIndicator(isOnline = isOnline, isMultiHop = isMultiHop, sizeDp = 13)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        color = MeshColors.PrimaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (timestampMs != null) {
                        Text(
                            text = formatTimestamp(timestampMs),
                            color = if (unreadCount > 0) MeshColors.PrimaryAccent else MeshColors.SecondaryText,
                            fontSize = 12.sp,
                            fontWeight = if (unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (isOutgoingLast && lastStatus != null) {
                        Icon(
                            imageVector = if (lastStatus == MessageDeliveryState.DELIVERED) Icons.Default.DoneAll else Icons.Default.Done,
                            contentDescription = null,
                            tint = if (lastStatus == MessageDeliveryState.DELIVERED) MeshColors.ReadTickBlue else MeshColors.SecondaryText,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = subtitle,
                        color = MeshColors.SecondaryText,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (unreadCount > 0) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                                .clip(CircleShape)
                                .background(MeshColors.PrimaryAccent)
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = MeshColors.Divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 82.dp))
    }
}

/** 5. MessageBubble — supports Text, Photos, Voice Notes, Files, Reply Quote, and Long-Press Context Actions. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    msg: ChatMessageUiModel,
    onPlayVoice: (ByteArray) -> Unit,
    onReply: (ChatMessageUiModel) -> Unit,
    onForward: (ChatMessageUiModel) -> Unit,
    onCopy: (ChatMessageUiModel) -> Unit,
    onDelete: (ChatMessageUiModel) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val bubbleShape = if (msg.isOutgoing) {
        RoundedCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomStart = 14.dp, bottomEnd = 14.dp)
    } else {
        RoundedCornerShape(topStart = 4.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 14.dp)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (msg.isOutgoing) Arrangement.End else Arrangement.Start,
    ) {
        Box {
            Surface(
                color = if (msg.isOutgoing) MeshColors.OutgoingBubble else MeshColors.IncomingBubble,
                shape = bubbleShape,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .widthIn(min = 96.dp, max = 296.dp)
                    .combinedClickable(
                        onClick = {
                            if (msg.kind == MediaKindUi.VOICE_NOTE) {
                                msg.mediaBytes?.let(onPlayVoice)
                            }
                        },
                        onLongClick = { menuExpanded = true },
                    ),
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

                    if (!msg.replyPreview.isNullOrBlank()) {
                        Surface(
                            color = MeshColors.Background.copy(alpha = 0.28f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp),
                        ) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                                Box(Modifier.width(3.dp).height(28.dp).background(MeshColors.PrimaryAccent))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    msg.replyPreview,
                                    color = MeshColors.SecondaryText,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    when (msg.kind) {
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
                                        .heightIn(max = 230.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                            } else {
                                Text(msg.text, color = MeshColors.PrimaryText, fontSize = 14.sp)
                            }
                        }
                        MediaKindUi.VOICE_NOTE -> {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape).background(MeshColors.PrimaryAccent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = Color.White)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(msg.text, color = MeshColors.PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("Tap to play voice note", color = MeshColors.SecondaryText, fontSize = 11.sp)
                                }
                            }
                        }
                        MediaKindUi.FILE -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MeshColors.Background.copy(alpha = 0.25f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Default.Description, contentDescription = "File", tint = MeshColors.PrimaryAccent, modifier = Modifier.size(24.dp))
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(msg.fileName ?: msg.text, color = MeshColors.PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${(msg.mediaBytes?.size ?: 0) / 1024} KB • Encrypted File", color = MeshColors.SecondaryText, fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(3.dp))
                    Row(modifier = Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        if (!msg.isOutgoing && msg.hops > 0) {
                            Text("Relayed (${msg.hops}h) • ", color = MeshColors.SecondaryText, fontSize = 10.sp)
                        }
                        Text(formatTimestamp(msg.timestampMs), color = MeshColors.SecondaryText, fontSize = 10.sp)
                        if (msg.isOutgoing) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = if (msg.status == MessageDeliveryState.DELIVERED) Icons.Default.DoneAll else Icons.Default.Done,
                                contentDescription = null,
                                tint = if (msg.status == MessageDeliveryState.DELIVERED) MeshColors.ReadTickBlue else MeshColors.SecondaryText,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = MeshColors.CardSurface,
            ) {
                DropdownMenuItem(
                    text = { Text("Reply", color = MeshColors.PrimaryText) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, tint = MeshColors.PrimaryAccent) },
                    onClick = { menuExpanded = false; onReply(msg) },
                )
                DropdownMenuItem(
                    text = { Text("Forward", color = MeshColors.PrimaryText) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, tint = MeshColors.PrimaryAccent) },
                    onClick = { menuExpanded = false; onForward(msg) },
                )
                if (msg.kind == MediaKindUi.TEXT) {
                    DropdownMenuItem(
                        text = { Text("Copy", color = MeshColors.PrimaryText) },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null, tint = MeshColors.SecondaryText) },
                        onClick = { menuExpanded = false; onCopy(msg) },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Delete", color = MeshColors.Error) },
                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MeshColors.Error) },
                    onClick = { menuExpanded = false; onDelete(msg) },
                )
            }
        }
    }
}

/** 6. MessageInput — bottom composer with reply banner, attachment trigger, camera, and dynamic Mic/Send button. */
@Composable
fun MessageInput(
    draft: String,
    onDraftChange: (String) -> Unit,
    replyTarget: ChatMessageUiModel?,
    onCancelReply: () -> Unit,
    isRecordingVoice: Boolean,
    onOpenAttachments: () -> Unit,
    onPickImage: () -> Unit,
    onSendText: () -> Unit,
    onToggleVoiceRecord: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        if (replyTarget != null) {
            Surface(
                color = MeshColors.CardSurface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(3.dp).height(30.dp).background(MeshColors.PrimaryAccent))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Replying to ${replyTarget.senderName}", color = MeshColors.PrimaryAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(replyTarget.text, color = MeshColors.SecondaryText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onCancelReply, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel Reply", tint = MeshColors.SecondaryText, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                color = MeshColors.CardSurface,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.weight(1f).heightIn(min = 46.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 6.dp, end = 4.dp),
                ) {
                    IconButton(onClick = onOpenAttachments) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Attach", tint = MeshColors.SecondaryText)
                    }
                    Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        if (draft.isEmpty()) {
                            Text(
                                if (isRecordingVoice) "Recording voice note..." else "Message",
                                color = if (isRecordingVoice) MeshColors.Error else MeshColors.SecondaryText,
                                fontSize = 15.sp,
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = onDraftChange,
                            textStyle = TextStyle(color = MeshColors.PrimaryText, fontSize = 15.sp),
                            cursorBrush = SolidColor(MeshColors.PrimaryAccent),
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    IconButton(onClick = onPickImage) {
                        Icon(Icons.Default.CameraAlt, contentDescription = "Photo", tint = MeshColors.SecondaryText)
                    }
                }
            }

            Spacer(Modifier.width(6.dp))

            val hasText = draft.isNotBlank()
            IconButton(
                onClick = { if (hasText) onSendText() else onToggleVoiceRecord() },
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(if (isRecordingVoice) MeshColors.Error else MeshColors.PrimaryAccent),
            ) {
                Icon(
                    imageVector = when {
                        isRecordingVoice -> Icons.Default.Stop
                        hasText -> Icons.AutoMirrored.Filled.Send
                        else -> Icons.Default.Mic
                    },
                    contentDescription = "Send or Voice Note",
                    tint = Color.White,
                )
            }
        }
    }
}

/** 7. AttachmentPicker — clean bottom sheet for Photo, File, and Voice Note. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentPicker(
    onDismiss: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onRecordVoice: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MeshColors.CardSurface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            AttachmentOption(Icons.Default.Image, "Photo", Color(0xFF7E57C2)) { onDismiss(); onPickImage() }
            AttachmentOption(Icons.Default.Description, "File", Color(0xFF1D9BF0)) { onDismiss(); onPickFile() }
            AttachmentOption(Icons.Default.Mic, "Voice", MeshColors.PrimaryAccent) { onDismiss(); onRecordVoice() }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun AttachmentOption(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(color.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = MeshColors.PrimaryText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** 8. ConversationHeader — top bar for 1-to-1 encrypted chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationHeader(
    title: String,
    subtitle: String,
    isOnline: Boolean,
    isMultiHop: Boolean,
    onBack: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MeshColors.PrimaryText)
            }
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    ContactAvatar(name = title, sizeDp = 38)
                    OnlineIndicator(isOnline = isOnline, isMultiHop = isMultiHop, sizeDp = 11)
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(title, color = MeshColors.PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(subtitle, color = MeshColors.SecondaryText, fontSize = 12.sp, maxLines = 1)
                }
            }
        },
    )
}

/** 9. GroupHeader — top bar for encrypted group conversations with tap-to-open Group Info. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupHeader(
    groupName: String,
    memberCount: Int,
    onOpenGroupInfo: () -> Unit,
    onBack: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MeshColors.PrimaryText)
            }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenGroupInfo),
            ) {
                ContactAvatar(name = groupName, isGroup = true, sizeDp = 38)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(groupName, color = MeshColors.PrimaryText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("$memberCount member(s) • Tap for group info", color = MeshColors.SecondaryText, fontSize = 12.sp, maxLines = 1)
                }
            }
        },
    )
}

/** 10. ProfileCard — top profile row in Settings with avatar, name, bio, and QR shortcut. */
@Composable
fun ProfileCard(
    displayName: String,
    bio: String,
    photoBytes: ByteArray?,
    onEditProfile: () -> Unit,
    onShowQr: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEditProfile)
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ContactAvatar(name = displayName, photoBytes = photoBytes, sizeDp = 62)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(displayName, color = MeshColors.PrimaryText, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(bio, color = MeshColors.SecondaryText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onShowQr) {
            Icon(Icons.Default.QrCode2, contentDescription = "Share QR", tint = MeshColors.PrimaryAccent, modifier = Modifier.size(26.dp))
        }
    }
}

/** 11. SettingsTile — reusable row for navigation or toggle settings. */
@Composable
fun SettingsTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean? = null,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint ?: MeshColors.SecondaryText, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = tint ?: MeshColors.PrimaryText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = MeshColors.SecondaryText, fontSize = 12.sp)
        }
        if (checked != null) {
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = checked,
                onCheckedChange = { onClick() },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = MeshColors.PrimaryAccent,
                ),
            )
        } else {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MeshColors.SecondaryText)
        }
    }
}
