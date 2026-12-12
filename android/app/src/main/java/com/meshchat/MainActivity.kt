package com.meshchat

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meshchat.ui.screens.*
import com.meshchat.ui.state.MeshViewModel
import com.meshchat.ui.theme.MeshChatTheme
import com.meshchat.ui.theme.MeshColors

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#1F2C34")),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#0B141A")),
        )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeshChatRoot(
    activity: ComponentActivity,
    vm: MeshViewModel = viewModel(),
) {
    val state by vm.uiState.collectAsState()
    var selectedTab by remember { mutableStateOf(0) } // 0 = Chats (WhatsApp default), 1 = Nearby, 2 = Settings
    var activeChat by remember { mutableStateOf<ActiveChatTarget?>(null) }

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
        runCatching {
            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        hasBtPermissions = results.values.all { it }
        isBluetoothOn = checkBtEnabled()
        if (hasBtPermissions) {
            if (!isBluetoothOn) {
                promptEnableBluetooth()
            } else if (state.hasIdentity) {
                vm.ensureBluetoothMeshStarted()
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicPermission = granted
        val open = activeChat
        if (granted && open != null) {
            vm.toggleVoiceRecording(open.id)
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val open = activeChat
        if (uri != null && open != null) {
            vm.sendImageUri(open.id, uri)
        }
    }

    val profilePhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            vm.updateProfilePhoto(uri)
        }
    }

    // Listen to live Bluetooth ON/OFF system broadcasts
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
        activity.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        onDispose { runCatching { activity.unregisterReceiver(receiver) } }
    }

    // EVERY TIME the app opens or resumes: check Bluetooth permissions AND Bluetooth ON state!
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasBtPermissions = checkBtPerms()
                isBluetoothOn = checkBtEnabled()
                if (!hasBtPermissions) {
                    btPermLauncher.launch(btPerms)
                } else if (!isBluetoothOn) {
                    promptEnableBluetooth()
                } else if (state.hasIdentity) {
                    vm.ensureBluetoothMeshStarted()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.hasIdentity, hasBtPermissions, isBluetoothOn) {
        if (state.hasIdentity && hasBtPermissions && isBluetoothOn) {
            vm.ensureBluetoothMeshStarted()
        }
    }

    if (!state.hasIdentity) {
        WelcomeSetupScreen(
            hasBtPermissions = hasBtPermissions,
            isBluetoothOn = isBluetoothOn,
            errorMessage = state.setupError,
            onStart = { name ->
                vm.setupIdentity(name)
                if (!hasBtPermissions) {
                    btPermLauncher.launch(btPerms)
                } else if (!isBluetoothOn) {
                    promptEnableBluetooth()
                }
            },
        )
        return
    }

    // Handle Android Back button/gesture cleanly: inside chat -> back to Chats; on other tab -> Chats
    BackHandler(enabled = activeChat != null) {
        activeChat = null
    }
    BackHandler(enabled = activeChat == null && selectedTab != 0) {
        selectedTab = 0
    }

    val openChat = activeChat
    if (openChat != null) {
        ChatThreadScreen(
            chatId = openChat.id,
            title = openChat.title,
            subtitle = openChat.subtitle,
            isGroup = openChat.isGroup,
            state = state,
            onSendText = { text -> vm.sendText(openChat.id, text) },
            onPickImage = {
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onToggleVoiceRecord = {
                if (hasMicPermission) {
                    vm.toggleVoiceRecording(openChat.id)
                } else {
                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onPlayVoiceNote = vm::playVoiceNote,
            onBack = { activeChat = null },
        )
        return
    }

    Scaffold(
        containerColor = MeshColors.Background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeshColors.TopBar),
                title = {
                    Text(
                        "MeshChat",
                        color = MeshColors.PrimaryText,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                    )
                },
                actions = {
                    IconButton(onClick = {
                        if (!hasBtPermissions) {
                            btPermLauncher.launch(btPerms)
                        } else if (!isBluetoothOn) {
                            promptEnableBluetooth()
                        } else {
                            vm.refreshDiscovery()
                        }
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
            NavigationBar(containerColor = MeshColors.TopBar) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "Chats") },
                    label = { Text("Chats") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.People, contentDescription = "Nearby") },
                    label = { Text("Nearby (${state.peers.size})") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") },
                )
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
                )
                1 -> NearbyTab(
                    state = state,
                    onRefresh = vm::refreshDiscovery,
                    onOpenChat = { id, title, sub, isGroup ->
                        activeChat = ActiveChatTarget(id, title, sub, isGroup)
                    },
                )
                else -> SimpleSettingsTab(
                    state = state,
                    onUpdateProfile = vm::updateProfile,
                    onPickProfilePhoto = {
                        profilePhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onToggleBackground = vm::toggleForegroundService,
                    onReset = vm::resetIdentity,
                )
            }
        }
    }
}
