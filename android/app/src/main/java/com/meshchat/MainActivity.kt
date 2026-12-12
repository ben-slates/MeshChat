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
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.meshchat.ui.components.BluetoothStatus
import com.meshchat.ui.screens.*
import com.meshchat.ui.state.MeshViewModel
import com.meshchat.ui.theme.AppThemeMode
import com.meshchat.ui.theme.MeshChatTheme
import com.meshchat.ui.theme.MeshColors

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#131E26")),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#0E171E")),
        )
        setContent {
            val vm: MeshViewModel = viewModel()
            val state by vm.uiState.collectAsState()
            MeshChatTheme(mode = state.themeMode) {
                MeshChatRoot(activity = this, vm = vm)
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

private enum class SubScreen { NONE, EDIT_PROFILE, PRIVACY_POLICY, STORAGE, ABOUT, GROUP_INFO }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeshChatRoot(
    activity: FragmentActivity,
    vm: MeshViewModel,
) {
    val state by vm.uiState.collectAsState()
    var selectedTab by remember { mutableStateOf(0) } // 0=Chats, 1=Groups, 2=Contacts, 3=Calls, 4=Settings
    var activeChat by remember { mutableStateOf<ActiveChatTarget?>(null) }
    var subScreen by remember { mutableStateOf(SubScreen.NONE) }

    var isUnlocked by remember { mutableStateOf(!state.biometricLockEnabled) }
    var biometricError by remember { mutableStateOf<String?>(null) }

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

    val enableBtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isBluetoothOn = checkBtEnabled()
        if (hasBtPermissions && isBluetoothOn && state.hasIdentity) vm.ensureBluetoothMeshStarted()
    }
    fun promptEnableBluetooth() {
        runCatching { enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
    }

    val btPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        hasBtPermissions = results.values.all { it }
        isBluetoothOn = checkBtEnabled()
        if (hasBtPermissions) {
            if (!isBluetoothOn) promptEnableBluetooth()
            else if (state.hasIdentity) vm.ensureBluetoothMeshStarted()
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMicPermission = granted
        val open = activeChat
        if (granted && open != null) vm.toggleVoiceRecording(open.id, open.isGroup)
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val open = activeChat
        if (uri != null && open != null) vm.sendImageUri(open.id, uri, open.isGroup)
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val open = activeChat
        if (uri != null && open != null) vm.sendFileUri(open.id, uri, open.isGroup)
    }

    val profilePhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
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

    LaunchedEffect(activeChat) {
        vm.setOpenChat(activeChat?.id)
    }

    DisposableEffect(activity) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                    val on = checkBtEnabled()
                    isBluetoothOn = on
                    if (on && checkBtPerms() && state.hasIdentity) vm.ensureBluetoothMeshStarted()
                }
            }
        }
        activity.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        onDispose { runCatching { activity.unregisterReceiver(receiver) } }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, state.biometricLockEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasBtPermissions = checkBtPerms()
                isBluetoothOn = checkBtEnabled()
                if (!hasBtPermissions) btPermLauncher.launch(btPerms)
                else if (!isBluetoothOn) promptEnableBluetooth()
                else if (state.hasIdentity) vm.ensureBluetoothMeshStarted()
                if (state.biometricLockEnabled && !isUnlocked) triggerBiometricUnlock()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.hasIdentity, hasBtPermissions, isBluetoothOn) {
        if (state.hasIdentity && hasBtPermissions && isBluetoothOn) vm.ensureBluetoothMeshStarted()
    }

    if (state.hasIdentity && state.biometricLockEnabled && !isUnlocked) {
        BiometricLockScreen(errorText = biometricError, onUnlockClick = { triggerBiometricUnlock() })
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

    BackHandler(enabled = subScreen != SubScreen.NONE) { subScreen = SubScreen.NONE }
    BackHandler(enabled = subScreen == SubScreen.NONE && activeChat != null) { activeChat = null }
    BackHandler(enabled = subScreen == SubScreen.NONE && activeChat == null && selectedTab != 0) { selectedTab = 0 }

    when (subScreen) {
        SubScreen.EDIT_PROFILE -> {
            EditProfileScreen(
                state = state,
                onPickPhoto = { profilePhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onSave = vm::updateProfile,
                onBack = { subScreen = SubScreen.NONE },
            )
            return
        }
        SubScreen.PRIVACY_POLICY -> {
            PrivacyPolicyScreen(onBack = { subScreen = SubScreen.NONE })
            return
        }
        SubScreen.STORAGE -> {
            StorageSettingsScreen(
                state = state,
                onClearCache = vm::clearMediaCache,
                onClearMessages = vm::clearAllMessages,
                onBack = { subScreen = SubScreen.NONE },
            )
            return
        }
        SubScreen.ABOUT -> {
            AboutMeshChatScreen(state = state, onBack = { subScreen = SubScreen.NONE })
            return
        }
        SubScreen.GROUP_INFO -> {
            val open = activeChat
            val group = state.groups.firstOrNull { it.groupIdHex == open?.id }
            if (group != null) {
                GroupInfoScreen(
                    group = group,
                    state = state,
                    onAddMember = { vm.addGroupMember(group.groupIdHex, it) },
                    onRemoveMember = { vm.removeGroupMember(group.groupIdHex, it) },
                    onDeleteGroup = {
                        vm.deleteGroup(group.groupIdHex)
                        subScreen = SubScreen.NONE
                        activeChat = null
                    },
                    onBack = { subScreen = SubScreen.NONE },
                )
                return
            } else {
                subScreen = SubScreen.NONE
            }
        }
        SubScreen.NONE -> Unit
    }

    val openChat = activeChat
    if (openChat != null) {
        val livePeer = state.peers.firstOrNull { it.deviceIdHex == openChat.id }
        val liveGroup = state.groups.firstOrNull { it.groupIdHex == openChat.id }
        ChatThreadScreen(
            chatId = openChat.id,
            title = liveGroup?.name ?: livePeer?.displayName ?: openChat.title,
            subtitle = openChat.subtitle,
            isGroup = openChat.isGroup,
            groupMemberCount = liveGroup?.memberIds?.size ?: 0,
            isOnline = livePeer != null,
            isMultiHop = (livePeer?.hopCount ?: 0) > 0,
            state = state,
            onSendText = { text, reply -> vm.sendText(openChat.id, text, openChat.isGroup, reply) },
            onPickImage = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onPickFile = { filePicker.launch(arrayOf("*/*")) },
            onToggleVoiceRecord = {
                if (hasMicPermission) vm.toggleVoiceRecording(openChat.id, openChat.isGroup)
                else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onPlayVoiceNote = vm::playVoiceNote,
            onCopyMessage = { msg ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("MeshChat", msg.text))
                Toast.makeText(activity, "Copied", Toast.LENGTH_SHORT).show()
            },
            onDeleteMessage = { msg -> vm.deleteMessage(msg.messageIdHex) },
            onForwardMessage = { msg, targetId, targetIsGroup ->
                vm.forwardMessage(msg, targetId, targetIsGroup)
                Toast.makeText(activity, "Forwarded", Toast.LENGTH_SHORT).show()
            },
            onOpenGroupInfo = { subScreen = SubScreen.GROUP_INFO },
            onBack = { activeChat = null },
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
                            when (selectedTab) {
                                0 -> "MeshChat"
                                1 -> "Groups"
                                2 -> "Contacts"
                                3 -> "Calls"
                                else -> "Settings"
                            },
                            color = MeshColors.PrimaryText,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.size(8.dp).clip(CircleShape).background(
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
        bottomBar = {
            Column {
                HorizontalDivider(color = MeshColors.Divider, thickness = 0.7.dp)
                NavigationBar(containerColor = MeshColors.BottomBar, tonalElevation = 0.dp) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "Chats") },
                        label = { Text("Chats", fontSize = 11.sp) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Default.Groups, contentDescription = "Groups") },
                        label = { Text("Groups", fontSize = 11.sp) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Default.People, contentDescription = "Contacts") },
                        label = { Text("Contacts", fontSize = 11.sp) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = { Icon(Icons.Default.Call, contentDescription = "Calls") },
                        label = { Text("Calls", fontSize = 11.sp) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 4,
                        onClick = { selectedTab = 4 },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                        label = { Text("Settings", fontSize = 11.sp) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            BluetoothStatus(
                hasBtPermissions = hasBtPermissions,
                isBluetoothOn = isBluetoothOn,
                connectedLinks = state.connectedBtNeighbors,
                onFixPermissions = { btPermLauncher.launch(btPerms) },
                onEnableBluetooth = { promptEnableBluetooth() },
            )
            when (selectedTab) {
                0 -> ChatsTab(
                    state = state,
                    onOpenChat = { id, title, sub, isGroup -> activeChat = ActiveChatTarget(id, title, sub, isGroup) },
                )
                1 -> GroupsTab(
                    state = state,
                    onCreateGroup = vm::createGroup,
                    onJoinGroup = vm::joinExistingGroup,
                    onOpenGroup = { g ->
                        activeChat = ActiveChatTarget(g.groupIdHex, g.name, "${g.memberIds.size} member(s)", isGroup = true)
                    },
                )
                2 -> ContactsTab(
                    state = state,
                    onRefresh = vm::refreshDiscovery,
                    onAddContact = vm::addContact,
                    onRemoveContact = vm::removeContact,
                    onOpenChat = { id, title, sub -> activeChat = ActiveChatTarget(id, title, sub, isGroup = false) },
                )
                3 -> CallsTab(onGoToChats = { selectedTab = 0 })
                else -> SimpleSettingsTab(
                    state = state,
                    onOpenEditProfile = { subScreen = SubScreen.EDIT_PROFILE },
                    onToggleBiometricLock = { enable ->
                        if (enable && BiometricLockHelper.canAuthenticate(activity)) {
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
                            isUnlocked = true
                        }
                    },
                    onToggleNotifications = vm::setNotificationsEnabled,
                    onToggleBackground = vm::toggleForegroundService,
                    onSelectTheme = vm::setThemeMode,
                    onOpenStorage = { subScreen = SubScreen.STORAGE },
                    onOpenPrivacyPolicy = { subScreen = SubScreen.PRIVACY_POLICY },
                    onOpenAbout = { subScreen = SubScreen.ABOUT },
                    onReset = vm::resetIdentity,
                )
            }
        }
    }
}
