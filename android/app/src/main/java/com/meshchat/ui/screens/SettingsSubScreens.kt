package com.meshchat.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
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
                UserAvatar(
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

/** WhatsApp-style Contact Info Screen (View full-screen DP, Bio/About, Username, and Encryption details) */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeerProfileScreen(
    peerIdHex: String,
    state: MeshUiState,
    onOpenChat: () -> Unit,
    onRefreshProfile: () -> Unit,
    onBack: () -> Unit,
) {
    val livePeer = state.peers.firstOrNull { it.deviceIdHex == peerIdHex }
    val profile = state.peerProfiles[peerIdHex]
    val displayName = livePeer?.displayName
        ?: profile?.displayName?.takeIf { it.isNotBlank() }
        ?: state.knownPeerNames[peerIdHex]
        ?: "Mesh User"
    val bio = profile?.bio?.takeIf { it.isNotBlank() }
        ?: if (livePeer != null) "Hey there! I am using MeshChat." else "No bio shared yet"
    val photoBytes = profile?.photoBytes
    var showFullDp by remember { mutableStateOf(false) }

    if (showFullDp && photoBytes != null) {
        val fullBmp = remember(photoBytes) {
            BitmapFactory.decodeByteArray(photoBytes, 0, photoBytes.size)?.asImageBitmap()
        }
        Dialog(onDismissRequest = { showFullDp = false }) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black),
            ) {
                if (fullBmp != null) {
                    Image(
                        bitmap = fullBmp,
                        contentDescription = "$displayName profile photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 260.dp, max = 500.dp),
                    )
                }
                IconButton(
                    onClick = { showFullDp = false },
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
                title = { Text("Contact info", color = MeshColors.PrimaryText, fontWeight = FontWeight.SemiBold) },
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
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier.clickable(enabled = photoBytes != null) { showFullDp = true },
                contentAlignment = Alignment.Center,
            ) {
                UserAvatar(
                    name = displayName,
                    photoBytes = photoBytes,
                    sizeDp = 136,
                )
            }
            if (photoBytes != null) {
                Spacer(Modifier.height(6.dp))
                Text("Tap photo to view full size", color = MeshColors.PrimaryAccent, fontSize = 12.sp)
            }

            Spacer(Modifier.height(14.dp))
            Text(
                displayName,
                color = MeshColors.PrimaryText,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "@$peerIdHex",
                color = MeshColors.SecondaryText,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
            )

            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = onOpenChat,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(23.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MeshColors.PrimaryAccent),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, tint = MeshColors.Background, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Message", color = MeshColors.Background, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onRefreshProfile,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(23.dp),
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = MeshColors.PrimaryAccent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sync Profile", color = MeshColors.PrimaryAccent, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(22.dp))
            // About / Bio section
            Surface(
                color = MeshColors.CardSurface,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, MeshColors.CardBorder, RoundedCornerShape(14.dp)),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("About", color = MeshColors.SecondaryText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(bio, color = MeshColors.PrimaryText, fontSize = 15.sp, lineHeight = 21.sp)
                }
            }

            Spacer(Modifier.height(12.dp))
            // Connection & E2E Encryption section
            val routeText = when {
                livePeer == null -> "Offline • Messages queued via store-and-forward"
                livePeer.hopCount == 0 -> "Connected directly over Bluetooth BLE"
                else -> "Connected via ${livePeer.hopCount} Bluetooth relay phone(s)"
            }
            Surface(
                color = MeshColors.CardSurface,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, MeshColors.CardBorder, RoundedCornerShape(14.dp)),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Bluetooth, contentDescription = null, tint = MeshColors.PrimaryAccent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Bluetooth Mesh Route", color = MeshColors.PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(routeText, color = MeshColors.SecondaryText, fontSize = 12.sp)
                        }
                    }
                    HorizontalDivider(color = MeshColors.Divider, thickness = 0.6.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = MeshColors.PrimaryAccent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Encryption", color = MeshColors.PrimaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Messages, photos, voice notes, and profile DPs are end-to-end encrypted with ChaCha20-Poly1305 & X25519.",
                                color = MeshColors.SecondaryText,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                    if (livePeer != null && livePeer.ed25519PubHex.isNotBlank()) {
                        HorizontalDivider(color = MeshColors.Divider, thickness = 0.6.dp)
                        Text("Ed25519 Public Key", color = MeshColors.SecondaryText, fontSize = 12.sp)
                        Text(
                            livePeer.ed25519PubHex.chunked(8).joinToString(" "),
                            color = MeshColors.PrimaryText.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
