package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.network.Protocol
import com.example.core.network.QrCodeHelper
import com.example.domain.DiscoveredHost
import com.example.domain.ConnectionRole
import com.example.domain.ConnectionState
import com.example.domain.HotspotInfo
import com.example.domain.TronTalkUiState
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.LcdMonoFontFamily
import com.example.ui.theme.LocalTronPalette

@Composable
fun ConnectionHubScreen(
    state: TronTalkUiState,
    onStartHost: (roomName: String, roomCode: String) -> Unit,
    onStopAll: () -> Unit,
    onScanLan: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onConnectToHost: (ip: String, port: Int, code: String) -> Unit,
    onRefreshIps: () -> Unit,
    onRequestWifiPermission: () -> Unit,
    onToggleSimulation: (Boolean) -> Unit,
    onOpenGuide: () -> Unit,
    onOpenHybrid: () -> Unit = {},
    onStartHotspot: (roomName: String, roomCode: String) -> Unit = { _, _ -> },
    onSmartConnect: () -> Unit = onScanLan,
    onNearbyInvite: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalTronPalette.current
    val clipboard = LocalClipboardManager.current

    var advanced by remember { mutableStateOf(false) }
    var chosenHost by remember { mutableStateOf<DiscoveredHost?>(null) }
    var chosenCode by remember { mutableStateOf("") }
    val canScan = state.permissions.hasNearbyWifiOrLocation &&
        state.connectionState in listOf(ConnectionState.DISCONNECTED, ConnectionState.HOST_LOST, ConnectionState.ERROR)
    LaunchedEffect(canScan) { if (canScan) onScanLan() }
    var roomNameInput by remember { mutableStateOf("POSKO-01") }
    var hostRoomCodeInput by remember { mutableStateOf("") }
    var clientIpInput by remember(state.settings.lastHostIp) { mutableStateOf(state.settings.lastHostIp) }
    var clientPortInput by remember { mutableStateOf(HotspotInfo.DEFAULT_CONTROL_PORT.toString()) }
    var clientRoomCodeInput by remember(state.settings.lastRoomCode) { mutableStateOf(state.settings.lastRoomCode) }

    chosenHost?.let { host ->
        AlertDialog(onDismissRequest = { chosenHost = null }, title = { Text("Gabung ${host.name}") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Untuk pertama kali, scan QR atau Nearby dari Host agar tidak perlu mengetik kode.")
                OutlinedButton(onClick = { chosenHost = null; onOpenQrScanner() }, modifier = Modifier.fillMaxWidth()) { Text("Scan undangan QR") }
                OutlinedButton(onClick = { chosenHost = null; onNearbyInvite() }, modifier = Modifier.fillMaxWidth()) { Text("Undangan Nearby") }
                OutlinedTextField(chosenCode, { chosenCode = it.take(8) }, label = { Text("Atau kode ruang") }, singleLine = true)
            } },
            confirmButton = { Button(enabled = chosenCode.isNotBlank(), onClick = {
                chosenHost = null; onConnectToHost(host.ip, host.controlPort, chosenCode)
            }) { Text("Konek") } },
            dismissButton = { TextButton(onClick = { chosenHost = null }) { Text("Batal") } })
    }
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_mesh_banner)
    } else {
        null
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onOpenHybrid, modifier = Modifier.fillMaxWidth().testTag("hybrid_radio_connect")) {
                Text("HYBRID RADIO 2.0 · " + state.hybrid.mode.name +
                    (if (state.trustedAuto.enabled) " · AUTO" else "") + (if (state.voiceRelay.active) " · RELAY AKTIF" else ""))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onStartHost(roomNameInput, hostRoomCodeInput) },
                    enabled = state.connectionState in listOf(ConnectionState.DISCONNECTED, ConnectionState.HOST_LOST, ConnectionState.ERROR),
                    modifier = Modifier.weight(1f).height(48.dp)) { Text("BUAT RUANG") }
                Button(onClick = onSmartConnect, enabled = canScan, modifier = Modifier.weight(1f).height(48.dp)
                    .testTag("smart_connect")) { Text("KONEK") }
            }
            TextButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
                Text(if (advanced) "Sembunyikan teknis" else "Pengaturan koneksi lanjutan")
            }
            // Hero Banner Card with generated wireless HT illustration
            Surface(
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, palette.chassisBorder),
                color = palette.chassisBody,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 7.5f),
                ) {
                    AsyncImage(
                        model = R.drawable.img_mesh_banner,
                        contentDescription = stringResource(R.string.cd_mesh_banner),
                        placeholder = previewPainter,
                        error = previewPainter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0x330C0F12),
                                        Color(0xDE0C0F12),
                                    ),
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(14.dp),
                    ) {
                        Text(
                            text = "JARINGAN WI-FI LOKAL",
                            fontFamily = DisplayFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = Color.White,
                        )
                        Text(
                            text = state.connectionMessage,
                            fontFamily = LcdMonoFontFamily,
                            fontSize = 11.sp,
                            color = if (state.simulationEnabled) palette.accentCall else palette.accentRx,
                        )
                    }
                    IconButton(
                        onClick = onOpenGuide,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .testTag("open_guide_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = stringResource(R.string.action_guide),
                            tint = Color.White,
                        )
                    }
                }
            }

            // Permissions Check Strip
            if (!state.permissions.hasNearbyWifiOrLocation) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.accentBusy.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, palette.accentBusy),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.wifi_permission_needed),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onRequestWifiPermission,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accentBusy),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("grant_wifi_permission_button"),
                        ) {
                            Text("IZIN", color = Color(0xFF1F1400), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                }
            }

            // HOST / AP PANEL
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.chassisBody,
                border = BorderStroke(1.dp, palette.chassisBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Router,
                                contentDescription = null,
                                tint = palette.accentPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "MODE HOST / HOTSPOT AP",
                                fontFamily = DisplayFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = palette.textPrimary,
                            )
                        }
                        IconButton(onClick = onRefreshIps) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.cd_refresh),
                                tint = palette.textMuted,
                            )
                        }
                    }

                    if (state.connectionRole == ConnectionRole.HOST && state.hotspotInfo.active) {
                        val info = state.hotspotInfo
                        val qrPayload = remember(info) { Protocol.buildQrPayload(info) }
                        val qrBitmap = remember(qrPayload) { QrCodeHelper.generateQrBitmap(qrPayload, 420) }

                        Text(
                            text = if (info.existingLan) {
                                "HOST WI-FI / LAN AKTIF · tanpa hotspot baru"
                            } else if (info.isLocalOnlyHotspot) {
                                "LocalOnlyHotspot aktif (tanpa internet)."
                            } else {
                                "Mode Host / Hotspot Manual aktif."
                            },
                            fontFamily = LcdMonoFontFamily,
                            fontSize = 11.sp,
                            color = palette.accentRx,
                        )

                        info.fallbackNote?.let { note ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.accentBusy.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, palette.accentBusy),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textPrimary,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }

                        if (info.ssid.isNotBlank()) {
                            InfoCopyRow("SSID HOTSPOT", info.ssid) {
                                clipboard.setText(AnnotatedString(info.ssid))
                            }
                        }
                        if (info.passphrase.isNotBlank()) {
                            InfoCopyRow("SANDI WI-FI", info.passphrase) {
                                clipboard.setText(AnnotatedString(info.passphrase))
                            }
                        }
                        InfoCopyRow(if (info.existingLan) "IP HOST WI-FI / LAN" else "IP HOST HOTSPOT", info.hostIp.ifBlank { "Nyalakan hotspot dulu" }) {
                            if (info.hostIp.isNotBlank()) clipboard.setText(AnnotatedString(info.hostIp))
                        }
                        InfoCopyRow("KODE RUANGAN", info.roomCode) {
                            clipboard.setText(AnnotatedString(info.roomCode))
                        }

                        OutlinedButton(onClick = onNearbyInvite, modifier = Modifier.fillMaxWidth()) { Text("Bagikan undangan Nearby") }
                        if (qrBitmap != null && info.hostIp.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(188.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White)
                                        .padding(10.dp),
                                ) {
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = stringResource(R.string.cd_qr_code),
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Scan QR ini dari HP Client untuk langsung gabung",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted,
                                )
                            }
                        }

                        Button(
                            onClick = onStopAll,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accentError),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("stop_host_button"),
                        ) {
                            Icon(Icons.Rounded.StopCircle, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_host_stop), fontWeight = FontWeight.Bold)
                        }
                    } else {
                        if (advanced) {
                        OutlinedTextField(
                            value = roomNameInput,
                            onValueChange = { roomNameInput = it.take(16) },
                            label = { Text("Nama Ruangan") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("host_room_name_input"),
                        )
                        OutlinedTextField(
                            value = hostRoomCodeInput,
                            onValueChange = { hostRoomCodeInput = it.take(8) },
                            label = { Text("Kode Ruangan (kosong = otomatis)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("host_room_code_input"),
                        )
                        if (state.localIpCandidates.isNotEmpty()) {
                            Text(
                                text = "IP Wi-Fi/LAN terdeteksi: ${state.localIpCandidates.joinToString(", ")}",
                                fontFamily = LcdMonoFontFamily,
                                fontSize = 10.sp,
                                color = palette.textMuted,
                            )
                        }
                        }
                        Button(
                            onClick = { onStartHost(roomNameInput, hostRoomCodeInput) },
                            enabled = state.connectionState != ConnectionState.STARTING_HOST,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("start_host_button"),
                        ) {
                            Icon(Icons.Rounded.Wifi, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (state.localIpCandidates.isNotEmpty()) "Mulai Host Wi-Fi / LAN" else "Mulai Host otomatis", fontWeight = FontWeight.Bold)
                        }
                        if (advanced) OutlinedButton(
                            onClick = { onStartHotspot(roomNameInput, hostRoomCodeInput) },
                            enabled = state.connectionState != ConnectionState.STARTING_HOST,
                            modifier = Modifier.fillMaxWidth().height(44.dp).testTag("start_hotspot_button"),
                        ) {
                            Text("Buat hotspot baru (opsional)")
                        }
                    }
                }
            }

            // CLIENT PANEL
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.chassisBody,
                border = BorderStroke(1.dp, palette.chassisBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Radar,
                            contentDescription = null,
                            tint = palette.accentPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "ROOM RADAR · RUANG SEKITAR",
                            fontFamily = DisplayFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = palette.textPrimary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onScanLan,
                            enabled = !state.isScanningLan,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("scan_lan_button"),
                        ) {
                            if (state.isScanningLan) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_scan_lan), fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onOpenQrScanner,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("scan_qr_button"),
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Smart QR + Auto", fontSize = 12.sp)
                        }
                    }

                    Text("Pilih ruang atau terima undangan QR/Nearby untuk koneksi otomatis.")
                    OutlinedButton(onClick = onNearbyInvite, modifier = Modifier.fillMaxWidth()) { Text(if (state.voiceRelay.active) "Bagikan undangan relay Nearby" else "Nearby Connect") }
                    if (state.discoveredHosts.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "HOST DITEMUKAN DI JARINGAN LOKAL:",
                                fontFamily = LcdMonoFontFamily,
                                fontSize = 10.sp,
                                color = palette.accentPrimary,
                            )
                            state.discoveredHosts.forEach { host ->
                                Surface(
                                    onClick = {
                                        if (state.trustedAuto.verified && state.hotspotInfo.hostIp == host.ip) onSmartConnect()
                                        else { chosenCode = ""; chosenHost = host }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = palette.chassisRaised,
                                    border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text(
                                                text = host.name,
                                                fontFamily = DisplayFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.textPrimary,
                                            )
                                            Text(
                                                text = if (advanced) "${host.ip}:${host.controlPort} • ${host.source}" else "Jaringan lokal · ketuk untuk gabung",
                                                fontFamily = LcdMonoFontFamily,
                                                fontSize = 10.sp,
                                                color = palette.textMuted,
                                            )
                                        }
                                        Text(
                                            text = "${host.memberCount} UNIT",
                                            fontFamily = LcdMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            color = palette.accentPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (advanced) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = clientIpInput,
                            onValueChange = { clientIpInput = it.trim() },
                            label = { Text("IP Host") },
                            placeholder = { Text("mis. dari layar Host") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1.7f)
                                .testTag("client_ip_input"),
                        )
                        OutlinedTextField(
                            value = clientPortInput,
                            onValueChange = { clientPortInput = it.filter(Char::isDigit).take(5) },
                            label = { Text("Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier
                                .weight(0.9f)
                                .testTag("client_port_input"),
                        )
                    }

                    OutlinedTextField(
                        value = clientRoomCodeInput,
                        onValueChange = { clientRoomCodeInput = it.trim().take(8) },
                        label = { Text("Kode Ruangan") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("client_room_code_input"),
                    )

                    }
                    if (state.connectionRole == ConnectionRole.CLIENT &&
                        (state.connectionState == ConnectionState.CONNECTED || state.connectionState == ConnectionState.CONNECTING)
                    ) {
                        Button(
                            onClick = onStopAll,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accentError),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("disconnect_client_button"),
                        ) {
                            Text(stringResource(R.string.action_disconnect), fontWeight = FontWeight.Bold)
                        }
                    } else if (advanced) {
                        Button(
                            onClick = {
                                val port = clientPortInput.toIntOrNull() ?: HotspotInfo.DEFAULT_CONTROL_PORT
                                onConnectToHost(clientIpInput, port, clientRoomCodeInput)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("connect_client_button"),
                        ) {
                            Text(stringResource(R.string.action_connect), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // SIMULATION QUICK CARD
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.accentCall.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, palette.accentCall.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Science,
                                contentDescription = null,
                                tint = palette.accentCall,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "MODE UJI SIMULASI",
                                fontFamily = DisplayFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = palette.accentCall,
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "Demo UI dengan anggota fiktif (tidak mengirim suara ke jaringan nyata).",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onToggleSimulation(!state.simulationEnabled) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.simulationEnabled) palette.accentError else palette.accentCall,
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("toggle_sim_connect_button"),
                    ) {
                        Text(
                            text = if (state.simulationEnabled) "STOP" else "MULAI",
                            color = if (state.simulationEnabled) Color.White else Color(0xFF1F1400),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun InfoCopyRow(label: String, value: String, onCopy: () -> Unit) {
    val palette = LocalTronPalette.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = palette.chassisRaised,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    fontFamily = LcdMonoFontFamily,
                    fontSize = 9.sp,
                    color = palette.textMuted,
                )
                Text(
                    text = value,
                    fontFamily = LcdMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.accentPrimary,
                )
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = stringResource(R.string.action_copy),
                    tint = palette.textPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
