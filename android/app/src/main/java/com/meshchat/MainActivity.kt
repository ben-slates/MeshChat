package com.meshchat

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meshchat.security.BiometricLockHelper
import com.meshchat.ui.screens.*
import com.meshchat.ui.state.MeshViewModel
import com.meshchat.ui.theme.MeshChatTheme
import com.meshchat.ui.theme.MeshColors

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#131E26")),
                navigationBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#0E171E")),
            )
        }
        setContent {
            MeshChatTheme {
                MeshChatRoot(activity = this)
            }
        }
    }
}

private fun requiredBluetoothPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
        add(Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
}.toTypedArray()

private data class ActiveChatTarget(
    val id: String,
    val title: String,
    val subtitle: String,
    val isGroup: Boolean,
)

private enum class SettingsSubScreen { NONE, EDIT_PROFILE, PRIVACY_POLICY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeshChatRoot(
    activity: FragmentActivity,
    vm: MeshViewModel = viewModel(),
) {
    val state by vm.uiState.collectAsState()
    var selectedTab by remember { mutableStateOf(0) }
    var activeChat by remember { mutableStateOf<ActiveChatTarget?>(null) }
    var contactInfoPeerId by remember { mutableStateOf<String?>(null) }
    var subScreen by remember { mutableStateOf(SettingsSubScreen.NONE) }

    // Biometric App Lock & visibility state
    var isUnlocked by remember { mutableStateOf(!state.biometricLockEnabled) }
    var isAppForeground by remember { mutableStateOf(true) }
    var biometricError by remember { mutableStateOf<String?>(null) }
    // Avoid re-locking when briefly leaving for our own system pickers/permission dialogs
    var suppressNextRelock by remember { mutableStateOf(false) }

    val btManager = remember { activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager }
    val btPerms = remember { requiredBluetoothPermissions() }

    fun checkBtPerms(): Boolean = btPerms.all {
        ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED
    }

    fun checkBtEnabled(): Boolean = btManager?.adapter?.isEnabled == true

    var hasBtPermissions by remember { mutableStateOf(checkBtPerms()) }
    var isBluetoothOn by remember { mutableStateOf(checkBtEnabled()) }
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val enableBtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        isBluetoothOn = checkBtEnabled()
        if (hasBtPermissions && isBluetoothOn && state.hasIdentity) {
            vm.ensureBluetoothMeshStarted()
        }
    }

    fun promptEnableBluetooth() {
        suppressNextRelock = true
        runCatching { enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        hasBtPermissions = results.values.all { it }
        isBluetoothOn = checkBtEnabled()
        if (hasBtPermissions) {
            if (!isBluetoothOn) promptEnableBluetooth()
            else if (state.hasIdentity) vm.ensureBluetoothMeshStarted()
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicPermission = granted
        val open = activeChat
        if (granted && open != null) vm.toggleVoiceRecording(open.id)
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        val targetChatId = vm.consumePendingImageChat()
        if (uri != null && targetChatId != null) {
            vm.sendImageUri(targetChatId, uri) { err ->
                Toast.makeText(activity, err, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val profilePhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) vm.updateProfilePhoto(uri)
    }

    fun triggerBiometricUnlock() {
        biometricError = null
        BiometricLockHelper.authenticate(
            activity = activity,
            onSuccess = { isUnlocked = true },
            onError = { err -> biometricError = err },
        )
    }

    // Live Bluetooth ON/OFF state receiver
    DisposableEffect(activity) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                    val on = checkBtEnabled()
                    isBluetoothOn = on
                    if (on && checkBtPerms() && state.hasIdentity) {
                        vm.ensureBluetoothMeshStarted()
                    }
                }
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                activity,
                receiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        onDispose { runCatching { activity.unregisterReceiver(receiver) } }
    }

    // Re-lock immediately on minimize (ON_STOP) and prompt for fingerprint on reopen (ON_RESUME)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, state.biometricLockEnabled, state.hasIdentity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    isAppForeground = false
                    if (state.hasIdentity && state.biometricLockEnabled && !suppressNextRelock) {
                        isUnlocked = false
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    isAppForeground = true
                    suppressNextRelock = false
                    hasBtPermissions = checkBtPerms()
                    isBluetoothOn = checkBtEnabled()
                    if (!hasBtPermissions) {
                        suppressNextRelock = true
                        btPermLauncher.launch(btPerms)
                    } else if (!isBluetoothOn) {
                        promptEnableBluetooth()
                    } else if (state.hasIdentity) {
                        vm.ensureBluetoothMeshStarted()
                    }
                    if (state.hasIdentity && state.biometricLockEnabled && !isUnlocked) {
                        triggerBiometricUnlock()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(activeChat, contactInfoPeerId, subScreen, isAppForeground, isUnlocked) {
        val visibleChatId = if (contactInfoPeerId == null && subScreen == SettingsSubScreen.NONE) activeChat?.id else null
        vm.updateChatVisibility(visibleChatId, isAppForeground, isUnlocked)
    }

    LaunchedEffect(state.hasIdentity, hasBtPermissions, isBluetoothOn) {
        if (state.hasIdentity && hasBtPermissions && isBluetoothOn) {
            vm.ensureBluetoothMeshStarted()
        }
    }

    // Fingerprint Lock Gate
    if (state.hasIdentity && state.biometricLockEnabled && !isUnlocked) {
        BiometricLockScreen(
            errorText = biometricError,
            onUnlockClick = { triggerBiometricUnlock() },
        )
        return
    }

    if (!state.hasIdentity) {
        WelcomeSetupScreen(
            hasBtPermissions = hasBtPermissions,
            isBluetoothOn = isBluetoothOn,
            errorMessage = state.setupError,
            onStart = { name ->
                vm.setupIdentity(name)
                if (!hasBtPermissions) btPermLauncher.launch(btPerms)
                else if (!isBluetoothOn) promptEnableBluetooth()
            },
        )
        return
    }

    // Clean Android Back navigation across sub-screens, contact info, chat threads, and tabs
    BackHandler(enabled = subScreen != SettingsSubScreen.NONE) { subScreen = SettingsSubScreen.NONE }
    BackHandler(enabled = subScreen == SettingsSubScreen.NONE && contactInfoPeerId != null) { contactInfoPeerId = null }
    BackHandler(enabled = subScreen == SettingsSubScreen.NONE && contactInfoPeerId == null && activeChat != null) {
        vm.cancelVoiceRecording()
        activeChat = null
    }
    BackHandler(enabled = subScreen == SettingsSubScreen.NONE && contactInfoPeerId == null && activeChat == null && selectedTab != 0) {
        selectedTab = 0
    }

    when (subScreen) {
        SettingsSubScreen.EDIT_PROFILE -> {
            EditProfileScreen(
                state = state,
                onPickPhoto = {
                    suppressNextRelock = true
                    profilePhotoPicker.launch("image/*")
                },
                onSave = vm::updateProfile,
                onBack = { subScreen = SettingsSubScreen.NONE },
            )
            return
        }
        SettingsSubScreen.PRIVACY_POLICY -> {
            PrivacyPolicyScreen(onBack = { subScreen = SettingsSubScreen.NONE })
            return
        }
        SettingsSubScreen.NONE -> Unit
    }

    val openProfilePeerId = contactInfoPeerId
    if (openProfilePeerId != null) {
        PeerProfileScreen(
            peerIdHex = openProfilePeerId,
            state = state,
            onOpenChat = {
                val peer = state.peers.firstOrNull { it.deviceIdHex == openProfilePeerId }
                val prof = state.peerProfiles[openProfilePeerId]
                val title = peer?.displayName
                    ?: prof?.displayName?.takeIf { it.isNotBlank() }
                    ?: state.knownPeerNames[openProfilePeerId]
                    ?: "Mesh User"
                val sub = when {
                    peer == null -> "Offline • Store & forward"
                    peer.hopCount == 0 -> "Direct Bluetooth"
                    else -> "Via ${peer.hopCount} relay phone(s)"
                }
                activeChat = ActiveChatTarget(openProfilePeerId, title, sub, false)
                contactInfoPeerId = null
            },
            onRefreshProfile = {
                vm.syncProfileToPeer(openProfilePeerId, force = true)
                Toast.makeText(activity, "Profile sync packet queued", Toast.LENGTH_SHORT).show()
            },
            onBack = { contactInfoPeerId = null },
        )
        return
    }

    val openChat = activeChat
    if (openChat != null) {
        ChatThreadScreen(
            chatId = openChat.id,
            title = openChat.title,
            subtitle = openChat.subtitle,
            isGroup = openChat.isGroup,
            state = state,
            onSendText = { text, replyTo -> vm.sendText(openChat.id, text, replyTo) },
            onReactToMessage = { messageId, emoji -> vm.reactToMessage(openChat.id, messageId, emoji) },
            onPickImage = {
                suppressNextRelock = true
                vm.setPendingImageChat(openChat.id)
                imagePicker.launch("image/*")
            },
            onToggleVoiceRecord = {
                if (hasMicPermission) vm.toggleVoiceRecording(openChat.id)
                else {
                    suppressNextRelock = true
                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onCancelVoiceRecord = vm::cancelVoiceRecording,
            onPlayVoiceNote = vm::togglePlayVoiceNote,
            onEditMessage = { msgId, newText -> vm.editMessage(openChat.id, msgId, newText) },
            onDeleteForMe = vm::deleteMessageForMe,
            onDeleteForEveryone = { msgId -> vm.deleteMessageForEveryone(openChat.id, msgId) },
            onCopyText = { text ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("MeshChat", text))
                Toast.makeText(activity, "Message copied", Toast.LENGTH_SHORT).show()
            },
            onOpenContactInfo = { contactInfoPeerId = openChat.id },
            onBack = {
                vm.cancelVoiceRecording()
                activeChat = null
            },
        )
        return
    }

    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MeshColors.PrimaryAccent,
        selectedTextColor = MeshColors.PrimaryText,
        indicatorColor = MeshColors.AccentSoft,
        unselectedIconColor = MeshColors.SecondaryText,
        unselectedTextColor = MeshColors.SecondaryText,
    )

    Scaffold(
        containerColor = MeshColors.Background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "MeshChat",
                            color = MeshColors.PrimaryText,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isBluetoothOn && hasBtPermissions) MeshColors.Success else MeshColors.Warning
                                )
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        if (!hasBtPermissions) btPermLauncher.launch(btPerms)
                        else if (!isBluetoothOn) promptEnableBluetooth()
                        else vm.refreshDiscovery()
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Scan", tint = MeshColors.PrimaryText)
                    }
                },
            )
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                FloatingActionButton(
                    onClick = {
                        selectedTab = 1
                        vm.refreshDiscovery()
                    },
                    containerColor = MeshColors.PrimaryAccent,
                    contentColor = Color.White,
                ) {
                    Icon(Icons.Default.Bluetooth, contentDescription = "Nearby People")
                }
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(color = MeshColors.Divider, thickness = 0.7.dp)
                NavigationBar(containerColor = MeshColors.BottomBar, tonalElevation = 0.dp) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (state.totalUnreadCount > 0) {
                                        Badge(containerColor = MeshColors.PrimaryAccent, contentColor = MeshColors.Background) {
                                            Text(
                                                if (state.totalUnreadCount > 99) "99+" else state.totalUnreadCount.toString(),
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "Chats")
                            }
                        },
                        label = { Text("Chats", fontWeight = FontWeight.Medium) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Default.People, contentDescription = "Nearby") },
                        label = { Text("Nearby (${state.peers.size})", fontWeight = FontWeight.Medium) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                        label = { Text("Settings", fontWeight = FontWeight.Medium) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            BluetoothAlertBanner(
                hasBtPermissions = hasBtPermissions,
                isBluetoothOn = isBluetoothOn,
                onFixPermissions = { btPermLauncher.launch(btPerms) },
                onEnableBluetooth = { promptEnableBluetooth() },
            )
            when (selectedTab) {
                0 -> ChatsTab(
                    state = state,
                    onOpenChat = { id, title, sub, isGroup ->
                        activeChat = ActiveChatTarget(id, title, sub, isGroup)
                    },
                    onOpenContactInfo = { peerId -> contactInfoPeerId = peerId },
                    onDeleteChat = vm::deleteConversation,
                )
                1 -> NearbyTab(
                    state = state,
                    onRefresh = vm::refreshDiscovery,
                    onOpenChat = { id, title, sub, isGroup ->
                        activeChat = ActiveChatTarget(id, title, sub, isGroup)
                    },
                    onOpenContactInfo = { peerId -> contactInfoPeerId = peerId },
                )
                else -> SimpleSettingsTab(
                    state = state,
                    onOpenEditProfile = { subScreen = SettingsSubScreen.EDIT_PROFILE },
                    onToggleBiometricLock = { enable ->
                        if (enable) {
                            if (BiometricLockHelper.canAuthenticate(activity)) {
                                BiometricLockHelper.authenticate(
                                    activity = activity,
                                    title = "Enable Fingerprint Lock",
                                    subtitle = "Confirm your fingerprint or screen lock",
                                    onSuccess = {
                                        vm.setBiometricLockEnabled(true)
                                        isUnlocked = true
                                    },
                                )
                            } else {
                                vm.setBiometricLockEnabled(false)
                            }
                        } else {
                            vm.setBiometricLockEnabled(false)
                            isUnlocked = true
                        }
                    },
                    onToggleBackground = vm::toggleForegroundService,
                    onOpenPrivacyPolicy = { subScreen = SettingsSubScreen.PRIVACY_POLICY },
                    onReset = vm::resetIdentity,
                )
            }
        }
    }
}
