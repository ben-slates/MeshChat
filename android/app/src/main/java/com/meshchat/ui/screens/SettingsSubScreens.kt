package com.meshchat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.ui.components.ContactAvatar
import com.meshchat.ui.state.MeshGroup
import com.meshchat.ui.state.MeshUiState
import com.meshchat.ui.theme.MeshColors

/** Full-screen Fingerprint / Biometric Lock Gate */
@Composable
fun BiometricLockScreen(
    errorText: String?,
    onUnlockClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MeshColors.Background)
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(MeshColors.AccentSoft)
                .border(1.dp, MeshColors.PrimaryAccent.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Fingerprint,
                contentDescription = "Locked",
                tint = MeshColors.PrimaryAccent,
                modifier = Modifier.size(48.dp),
            )
        }
        Spacer(Modifier.height(22.dp))
        Text("MeshChat Locked", color = MeshColors.PrimaryText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Verify your fingerprint or screen lock to open your encrypted chats.",
            color = MeshColors.SecondaryText,
            fontSize = 14.sp,
        )
        if (!errorText.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(errorText, color = MeshColors.Error, fontSize = 13.sp)
        }
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onUnlockClick,
            shape = RoundedCornerShape(26.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MeshColors.PrimaryAccent),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Icon(Icons.Default.Lock, contentDescription = null, tint = MeshColors.Background, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Unlock with Fingerprint", color = MeshColors.Background, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

/** Dedicated WhatsApp-style Edit Profile Screen (Photo, Name, Bio) */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditProfileScreen(
    state: MeshUiState,
    onPickPhoto: () -> Unit,
    onSave: (String, String) -> Unit,
    onBack: () -> Unit,
) {
    var nameInput by remember(state.displayName) { mutableStateOf(state.displayName) }
    var bioInput by remember(state.bio) { mutableStateOf(state.bio) }

    Scaffold(
        containerColor = MeshColors.Background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
                title = { Text("Profile", color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MeshColors.PrimaryText)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier.clickable(onClick = onPickPhoto),
                contentAlignment = Alignment.BottomEnd,
            ) {
                ContactAvatar(
                    name = state.displayName,
                    photoBytes = state.profilePhotoBytes,
                    sizeDp = 128,
                )
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MeshColors.PrimaryAccent)
                        .border(2.dp, MeshColors.Background, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = "Change Photo", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Tap photo to update", color = MeshColors.PrimaryAccent, fontSize = 13.sp, fontWeight = FontWeight.Medium)

            Spacer(Modifier.height(28.dp))
            OutlinedTextField(
                value = nameInput,
                onValueChange = { if (it.length <= 24) nameInput = it },
                label = { Text("Name") },
                supportingText = { Text("Visible to nearby & multi-hop mesh peers", color = MeshColors.SecondaryText) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = bioInput,
                onValueChange = { if (it.length <= 120) bioInput = it },
                label = { Text("About / Bio") },
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    onSave(nameInput, bioInput)
                    onBack()
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(25.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MeshColors.PrimaryAccent),
            ) {
                Text("Save Changes", color = MeshColors.Background, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }
}

/** Dedicated In-App Privacy Policy Viewer */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    Scaffold(
        containerColor = MeshColors.Background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
                title = { Text("Privacy Policy", color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MeshColors.PrimaryText)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PolicySection(
                title = "1. Zero Servers & Zero Internet",
                body = "MeshChat operates 100% offline over Bluetooth Low Energy (BLE). The app requests zero Internet or Wi-Fi permissions, connects to no cloud servers, collects no analytics, and tracks no phone numbers or accounts.",
            )
            PolicySection(
                title = "2. End-to-End Encryption",
                body = "All private messages, photos, and voice notes are encrypted end-to-end with ChaCha20-Poly1305 before leaving your device. When messages hop through intermediate Bluetooth relay phones to reach someone out of direct range, relay phones only handle opaque encrypted bytes and cannot read, view, or decrypt your chats.",
            )
            PolicySection(
                title = "3. On-Device Key Storage & Biometric Lock",
                body = "Your cryptographic private keys are generated locally on your phone and protected at rest using hardware-backed Android Keystore (AES-256-GCM). Enabling Fingerprint Lock protects app access using Android's native BiometricPrompt.",
            )
            PolicySection(
                title = "4. Permissions Used",
                body = "• Bluetooth (Scan, Advertise, Connect): Used exclusively to discover nearby MeshChat devices and relay encrypted packets.\n• Microphone: Used ONLY when you explicitly tap the mic button to record a voice note.\n• Notifications: Used to keep the background Bluetooth relay active and alert you of incoming messages.",
            )
            PolicySection(
                title = "5. Data Control & Instant Wipe",
                body = "All profile details and keys remain strictly on your device. You can permanently wipe your identity and regenerate fresh cryptographic keys at any time from Settings → Clear Identity & Reset Keys.",
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PolicySection(title: String, body: String) {
    Surface(
        color = MeshColors.CardSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(0.5.dp, MeshColors.CardBorder, RoundedCornerShape(14.dp)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = MeshColors.PrimaryAccent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(body, color = MeshColors.PrimaryText.copy(alpha = 0.9f), fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}

/** Storage Management Screen */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageSettingsScreen(
    state: MeshUiState,
    onClearCache: () -> Unit,
    onClearMessages: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        containerColor = MeshColors.Background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
                title = { Text("Storage & Data", color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MeshColors.PrimaryText)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).navigationBarsPadding().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PolicySection(
                title = "Local Storage Summary",
                body = "• Cached media & temp files: ${state.cacheSizeKb} KB\n• Messages in active session: ${state.messages.size}\n• Saved contacts: ${state.savedContacts.size}\n• Encrypted groups: ${state.groups.size}",
            )
            Button(
                onClick = onClearCache,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MeshColors.PrimaryAccent),
            ) {
                Text("Clear Media Cache", color = Color.White, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onClearMessages,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MeshColors.Error),
            ) {
                Text("Clear All Messages")
            }
        }
    }
}

/** About MeshChat Screen */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutMeshChatScreen(state: MeshUiState, onBack: () -> Unit) {
    Scaffold(
        containerColor = MeshColors.Background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
                title = { Text("About MeshChat", color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MeshColors.PrimaryText)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).navigationBarsPadding().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PolicySection(
                title = "MeshChat v0.1.0",
                body = "Offline Bluetooth Low Energy (BLE) multi-hop encrypted messaging platform powered by a shared Rust core.\n\n• Encryption: ChaCha20-Poly1305\n• Max Hop Depth: 7 Bluetooth relays\n• Direct BLE Links: ${state.connectedBtNeighbors}\n• Packets Relayed: ${state.relayedPacketsCount}\n• Device ID: ${state.deviceIdHex}",
            )
        }
    }
}

/** Group Information & Member Management Screen */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoScreen(
    group: MeshGroup,
    state: MeshUiState,
    onAddMember: (String) -> Unit,
    onRemoveMember: (String) -> Unit,
    onDeleteGroup: () -> Unit,
    onBack: () -> Unit,
) {
    val peerMap = state.peers.associateBy { it.deviceIdHex }
    Scaffold(
        containerColor = MeshColors.Background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
                title = { Text("Group Info", color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MeshColors.PrimaryText)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                ContactAvatar(name = group.name, isGroup = true, sizeDp = 86)
                Spacer(Modifier.height(10.dp))
                Text(group.name, color = MeshColors.PrimaryText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Group ID: ${group.groupIdHex}", color = MeshColors.PrimaryAccent, fontSize = 12.sp)
            }

            PolicySection(
                title = "Members (${group.memberIds.size})",
                body = if (group.memberIds.isEmpty()) "No members added yet. Share the Group ID & passphrase or add nearby peers below."
                else group.memberIds.joinToString("\n") { id -> "• ${peerMap[id]?.displayName ?: id.take(8)}" },
            )

            if (state.peers.isNotEmpty()) {
                Text("MANAGE NEARBY PEERS", color = MeshColors.SecondaryText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                state.peers.forEach { p ->
                    val inGroup = p.deviceIdHex in group.memberIds
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(p.displayName, color = MeshColors.PrimaryText, fontSize = 15.sp)
                        TextButton(onClick = { if (inGroup) onRemoveMember(p.deviceIdHex) else onAddMember(p.deviceIdHex) }) {
                            Text(if (inGroup) "Remove" else "Add", color = if (inGroup) MeshColors.Error else MeshColors.PrimaryAccent)
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onDeleteGroup,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MeshColors.Error),
            ) {
                Text("Leave & Delete Group")
            }
        }
    }
}
