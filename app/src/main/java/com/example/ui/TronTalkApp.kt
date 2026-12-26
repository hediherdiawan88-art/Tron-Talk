package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SettingsInputAntenna
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsInputAntenna
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.AppTab
import com.example.domain.AudioOutputMode
import com.example.ui.components.ChassisBackdrop
import com.example.ui.components.GuideAndArchitectureDialog
import com.example.ui.components.HybridRadioDialog
import com.example.ui.components.MemberMapDialog
import com.example.ui.components.NearbyInviteDialog
import com.example.core.network.Protocol
import com.example.domain.HotspotInfo
import com.example.ui.components.QrScannerDialog
import com.example.ui.screens.ConnectionHubScreen
import com.example.ui.screens.RadioConsoleScreen
import com.example.ui.screens.RosterScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.LocalTronPalette
import com.example.ui.theme.TronTalkTheme
import com.example.viewmodel.TronTalkViewModel

private data class NavDestination(
    val tab: AppTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

private val NAV_ITEMS = listOf(
    NavDestination(
        tab = AppTab.RADIO,
        labelRes = R.string.tab_radio,
        selectedIcon = Icons.Rounded.SettingsInputAntenna,
        unselectedIcon = Icons.Outlined.SettingsInputAntenna,
        testTag = "nav_radio",
    ),
    NavDestination(
        tab = AppTab.CONNECT,
        labelRes = R.string.tab_connect,
        selectedIcon = Icons.Rounded.Wifi,
        unselectedIcon = Icons.Outlined.Wifi,
        testTag = "nav_connect",
    ),
    NavDestination(
        tab = AppTab.ROSTER,
        labelRes = R.string.tab_roster,
        selectedIcon = Icons.Rounded.Group,
        unselectedIcon = Icons.Outlined.Group,
        testTag = "nav_roster",
    ),
    NavDestination(
        tab = AppTab.SETTINGS,
        labelRes = R.string.tab_settings,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings",
    ),
)

@Composable
fun TronTalkApp(viewModel: TronTalkViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showHybrid by remember { mutableStateOf(false) }
    var showMap by remember { mutableStateOf(false) }
    var showNearby by remember { mutableStateOf(false) }

    fun syncPermissions() {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        val hasNearby = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.NEARBY_WIFI_DEVICES,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
        }
        val local = Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED
        viewModel.updatePermissions(hasMic, hasCam, hasNearby && local)
    }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { syncPermissions() }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { syncPermissions() }

    val wifiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { syncPermissions() }

    LaunchedEffect(Unit) { syncPermissions() }

    // Keep screen on toggle
    LaunchedEffect(state.settings.keepScreenOn) {
        val activity = context as? Activity ?: return@LaunchedEffect
        if (state.settings.keepScreenOn) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Stop microphone immediately whenever app leaves foreground
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                viewModel.onAppPaused()
            } else if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
                syncPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) viewModel.onAppResumed()
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); viewModel.onAppPaused() }
    }

    LaunchedEffect(state.snackbarEvent) {
        val msg = state.snackbarEvent ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeSnackbar()
    }

    // Custom back handling for secondary tabs returns to RADIO console
    BackHandler(enabled = state.currentTab != AppTab.RADIO) {
        viewModel.selectTab(AppTab.RADIO)
    }

    TronTalkTheme(
        darkTheme = state.settings.isDarkTheme,
        lcdColor = state.settings.lcdColor,
    ) {
        val palette = LocalTronPalette.current

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 700.dp

            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = palette.chassisBody,
                            contentColor = palette.textPrimary,
                            tonalElevation = 8.dp,
                        ) {
                            NAV_ITEMS.forEach { item ->
                                val selected = state.currentTab == item.tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(item.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = stringResource(item.labelRes),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(item.labelRes),
                                            fontFamily = DisplayFontFamily,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color(0xFF0A140E),
                                        selectedTextColor = palette.accentPrimary,
                                        indicatorColor = palette.accentPrimary,
                                        unselectedIconColor = palette.textMuted,
                                        unselectedTextColor = palette.textMuted,
                                    ),
                                    modifier = Modifier.testTag(item.testTag),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize()) {
                    ChassisBackdrop()

                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (useRail) {
                            NavigationRail(
                                containerColor = palette.chassisBody,
                                contentColor = palette.textPrimary,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .windowInsetsPadding(WindowInsets(0.dp)),
                            ) {
                                Spacer(modifier = Modifier.weight(1f))
                                NAV_ITEMS.forEach { item ->
                                    val selected = state.currentTab == item.tab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(item.tab) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                                contentDescription = stringResource(item.labelRes),
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(item.labelRes),
                                                fontFamily = DisplayFontFamily,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = Color(0xFF0A140E),
                                            selectedTextColor = palette.accentPrimary,
                                            indicatorColor = palette.accentPrimary,
                                            unselectedIconColor = palette.textMuted,
                                            unselectedTextColor = palette.textMuted,
                                        ),
                                        modifier = Modifier.testTag(item.testTag),
                                    )
                                }
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            when (state.currentTab) {
                                AppTab.RADIO -> RadioConsoleScreen(
                                    state = state,
                                    onPrevChannel = viewModel::prevChannel,
                                    onNextChannel = viewModel::nextChannel,
                                    onPressPtt = viewModel::pressPtt,
                                    onReleasePtt = viewModel::releasePtt,
                                    onCallAlert = viewModel::sendCallAlert,
                                    onVolumeChange = viewModel::setVolume,
                                    onToggleOutputMode = {
                                        val next = if (state.settings.audioOutput == AudioOutputMode.SPEAKER) {
                                            AudioOutputMode.EARPIECE
                                        } else {
                                            AudioOutputMode.SPEAKER
                                        }
                                        viewModel.setAudioOutput(next)
                                    },
                                    onOpenCallSignDialog = { viewModel.showCallSignDialog(true) },
                                    onRequestMicPermission = {
                                        micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    },
                                    onStartSimQuick = { viewModel.setSimulationMode(true) },
                                    onOpenConnectTab = { viewModel.selectTab(AppTab.CONNECT) },
                                    onTriggerSimBusy = viewModel::triggerSimBusyDemo,
                                    onDismissHostAlert = viewModel::dismissHostDisconnectAlert,
                                )

                                AppTab.CONNECT -> ConnectionHubScreen(
                                    state = state,
                                    onStartHost = viewModel::startHostMode,
                                    onStartHotspot = viewModel::startHostHotspot,
                                    onSmartConnect = viewModel::smartConnect,
                                    onNearbyInvite = { showNearby = true },
                                    onStopAll = viewModel::stopAllConnections,
                                    onScanLan = viewModel::scanLocalHosts,
                                    onOpenQrScanner = { viewModel.showQrScanner(true) },
                                    onConnectToHost = viewModel::connectToHost,
                                    onRefreshIps = viewModel::refreshLocalIps,
                                    onRequestWifiPermission = {
                                        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            arrayOf(
                                                Manifest.permission.NEARBY_WIFI_DEVICES,
                                            )
                                        } else {
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                            )
                                        }
                                        wifiLauncher.launch(if (Build.VERSION.SDK_INT >= 37) perms + "android.permission.ACCESS_LOCAL_NETWORK" else perms)
                                    },
                                    onToggleSimulation = viewModel::setSimulationMode,
                                    onOpenGuide = { viewModel.showGuideDialog(true) },
                                    onOpenHybrid = { showHybrid = true },
                                )

                                AppTab.ROSTER -> RosterScreen(
                                    state = state,
                                    onSelectChannel = viewModel::setChannel,
                                    onOpenCallSignDialog = { viewModel.showCallSignDialog(true) },
                                    onSendMessage = viewModel::sendLocalMessage,
                                    onOpenMap = { showMap = true },
                                )

                                AppTab.SETTINGS -> SettingsScreen(
                                    state = state,
                                    onVolumeChange = viewModel::setVolume,
                                    onMicSensitivityChange = viewModel::setMicSensitivity,
                                    onToggleNoiseSuppression = viewModel::toggleNoiseSuppression,
                                    onSetAudioOutput = viewModel::setAudioOutput,
                                    onToggleRogerBeep = viewModel::toggleRogerBeep,
                                    onToggleHaptics = viewModel::toggleHaptics,
                                    onSetLcdColor = viewModel::setLcdColor,
                                    onToggleDarkTheme = viewModel::toggleDarkTheme,
                                    onToggleBatterySaver = viewModel::toggleBatterySaver,
                                    onToggleKeepScreenOn = viewModel::toggleKeepScreenOn,
                                    onToggleAutoReconnect = viewModel::toggleAutoReconnect,
                                    onToggleSimulation = viewModel::setSimulationMode,
                                    onOpenGuide = { viewModel.showGuideDialog(true) },
                                    onOpenHybrid = { showHybrid = true },
                                )
                            }
                        }
                    }
                }
            }

            if (showNearby) {
                val info = when {
                    state.hotspotInfo.active -> state.hotspotInfo
                    state.voiceRelay.active -> HotspotInfo(active = true, hostIp = state.voiceRelay.downstreamIp,
                        roomCode = state.voiceRelay.roomCode, ssid = state.voiceRelay.ssid,
                        passphrase = state.voiceRelay.passphrase, roomName = state.hotspotInfo.roomName)
                    else -> null
                }
                NearbyInviteDialog(roomName = info?.roomName ?: "TRON", invite = info?.let { Protocol.buildQrPayload(it) },
                    onInvite = viewModel::handleQrScanned, onDismiss = { showNearby = false })
            }
            if (showHybrid) HybridRadioDialog(state, viewModel, onDismiss = { showHybrid = false }, onOpenMap = { showHybrid = false; showMap = true })
            if (showMap) MemberMapDialog(viewModel.memberMaps, onDismiss = { showMap = false })

            if (state.showGuideDialog) {
                GuideAndArchitectureDialog(onDismiss = { viewModel.showGuideDialog(false) })
            }

            if (state.showQrScanner) {
                QrScannerDialog(
                    hasCameraPermission = state.permissions.hasCamera,
                    onRequestCameraPermission = { cameraLauncher.launch(Manifest.permission.CAMERA) },
                    onQrDecoded = viewModel::handleQrScanned,
                    onDismiss = { viewModel.showQrScanner(false) },
                )
            }

            if (state.showCallSignDialog) {
                CallSignDialog(
                    initial = state.settings.callSign,
                    onConfirm = viewModel::setCallSign,
                    onDismiss = { viewModel.showCallSignDialog(false) },
                )
            }
        }
    }
}

@Composable
private fun CallSignDialog(
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ubah Call Sign") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.uppercase().take(12) },
                label = { Text("Nama panggilan (maks. 12)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("callsign_dialog_input"),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(input) },
                modifier = Modifier.testTag("callsign_save_button"),
            ) {
                Text("Simpan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
