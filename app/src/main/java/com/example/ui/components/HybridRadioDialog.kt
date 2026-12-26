package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.hybrid.HybridMode
import com.example.core.hybrid.nearby.NearbyDiscovery
import com.example.domain.TronTalkUiState
import com.example.domain.ConnectionRole
import com.example.domain.ConnectionState
import com.example.viewmodel.TronTalkViewModel

@Composable
fun HybridRadioDialog(state: TronTalkUiState, vm: TronTalkViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(state.hybrid.mode) }
    var endpoint by remember { mutableStateOf("") }
    var room by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var codec by remember { mutableStateOf("adpcm") }
    var localName by remember { mutableStateOf("LAN-01") }
    var localCode by remember { mutableStateOf("") }
    var peers by remember { mutableStateOf(emptyList<NearbyDiscovery.Peer>()) }
    var scanStatus by remember { mutableStateOf("Discovery belum diaktifkan") }
    var selected by remember { mutableStateOf(NearbyDiscovery.Transport.BLE) }
    var caps by remember { mutableStateOf(NearbyDiscovery.capabilities(context)) }
    var actionAfterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val discovery = remember {
        NearbyDiscovery(context, object : NearbyDiscovery.Listener {
            override fun onPeer(peer: NearbyDiscovery.Peer) {
                peers = (peers.filterNot { it.identifier == peer.identifier } + peer).takeLast(24)
            }
            override fun onStatus(transport: NearbyDiscovery.Transport, status: String) { scanStatus = status }
        })
    }
    DisposableEffect(discovery) { onDispose { discovery.close(); vm.clearLocation() } }
    val nearPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        caps = NearbyDiscovery.capabilities(context)
        if (discovery.missingPermissions(selected).isEmpty() &&
            (selected != NearbyDiscovery.Transport.WIFI_DIRECT || Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED)) {
            actionAfterPermission?.invoke()
        } else scanStatus = "Izin discovery/jaringan belum diberikan."
        actionAfterPermission = null
    }
    fun nearAction(transport: NearbyDiscovery.Transport, action: () -> Unit) {
        selected = transport
        val missing = discovery.missingPermissions(transport).toMutableList()
        if (transport == NearbyDiscovery.Transport.WIFI_DIRECT && Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED) missing.add("android.permission.ACCESS_LOCAL_NETWORK")
        if (missing.isEmpty()) action()
        else { actionAfterPermission = action; nearPermissions.launch(missing.toTypedArray()) }
    }
    val backgroundPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.setBackgroundEnabled(true)
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.previewLocation() else vm.reportHybridStatus("Izin lokasi tidak diberikan.")
    }
    val lanPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED) {
            vm.startLanHost(localName, localCode)
        } else vm.reportHybridStatus("Izin jaringan lokal tidak diberikan.")
    }

    var relayManual by remember { mutableStateOf(false) }
    var relayAutoPending by remember { mutableStateOf(false) }
    val relayPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.isNotEmpty() && granted.values.all { it }) {
            if (relayAutoPending) vm.setAutoRelayEnabled(true) else vm.startVoiceRelay(relayManual)
        } else vm.reportHybridStatus("Izin Wi-Fi/jaringan lokal diperlukan untuk relay.")
        relayAutoPending = false
    }
    fun requestRelay(manual: Boolean, automatic: Boolean = false) {
        relayManual = manual
        relayAutoPending = automatic
        val needed = buildList {
            if (!manual) {
                val wifiPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
                if (ContextCompat.checkSelfPermission(context, wifiPermission) != PackageManager.PERMISSION_GRANTED) add(wifiPermission)
            }
            if (Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED) add("android.permission.ACCESS_LOCAL_NETWORK")
        }
        if (needed.isEmpty()) {
            if (automatic) vm.setAutoRelayEnabled(true) else vm.startVoiceRelay(manual)
            relayAutoPending = false
        } else relayPermissions.launch(needed.toTypedArray())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("HYBRID RADIO 2.0 · UJI") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(state.hybrid.status, color = MaterialTheme.colorScheme.primary)
                Text("TRANSPORT", style = MaterialTheme.typography.titleMedium)
                HybridMode.entries.forEach { m ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioButton(selected = m == mode, onClick = { mode = m })
                        Text(when(m) { HybridMode.LOCAL_ONLY -> "Offline / lokal saja"; HybridMode.AUTO -> "Otomatis: lokal → online terkonfigurasi"; HybridMode.ONLINE_ONLY -> "Online (relay WSS)" }, Modifier.padding(top = 12.dp))
                    }
                }
                if (mode != HybridMode.LOCAL_ONLY) {
                    OutlinedTextField(endpoint, { endpoint = it }, Modifier.fillMaxWidth(), label = { Text("wss://server-anda/radio") }, singleLine = true)
                    OutlinedTextField(room, { room = it }, Modifier.fillMaxWidth(), label = { Text("ID ruangan") }, singleLine = true)
                    OutlinedTextField(invite, { invite = it }, Modifier.fillMaxWidth(), label = { Text("Token undangan ≥43 karakter") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = codec == "adpcm", onClick = { codec = "adpcm" }, label = { Text("ADPCM") })
                        FilterChip(selected = codec == "opus", onClick = { codec = "opus" }, enabled = state.opusHardwareAvailable, label = { Text("Opus native") })
                    }
                    Text("Codec harus sama dengan konfigurasi server. Undangan hanya di memori; tidak ada server publik bawaan.", style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { vm.configureHybrid(mode, endpoint, room, invite, codec); invite = "" }, modifier = Modifier.fillMaxWidth()) { Text("Terapkan mode") }
                if (state.hybrid.onlineConfigured) {
                    OutlinedButton(onClick = vm::connectConfiguredOnline, modifier = Modifier.fillMaxWidth()) { Text("Hubungkan Online") }
                }
                OutlinedButton(onClick = vm::returnToLocal, modifier = Modifier.fillMaxWidth()) { Text("Kembali ke Host Lokal") }
                HorizontalDivider()
                Text("CONNECT & FORGET · UJI", style = MaterialTheme.typography.titleMedium)
                val auto = state.trustedAuto
                Text(auto.status, color = if (auto.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = auto.enabled, enabled = auto.verified || auto.enabled,
                        onCheckedChange = vm::setTrustedAuto)
                    Text("Sambung ulang otomatis ke ruang ini", Modifier.padding(top = 12.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = auto.relayEnabled, enabled = auto.enabled,
                        onCheckedChange = { if (it) requestRelay(false, true) else vm.setAutoRelayEnabled(false) })
                    Text("Aktifkan relay otomatis jika Wi-Fi + AP mendukung", Modifier.padding(top = 12.dp))
                }
                Text("Pairing awal dan pilihan Wi-Fi tetap oleh pengguna. Hanya ruang Host Alpha04 yang terverifikasi; tidak memindai atau bergabung ke ruang acak. Aktif selama aplikasi hidup (latar hanya dengan layanan radio aktif). STOP membatalkan.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("RELAY SUARA MULTI-HOP · UJI", style = MaterialTheme.typography.titleMedium)
                val relay = state.voiceRelay
                Text(relay.status, color = if (relay.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                if (relay.active) {
                    Text("Upstream: ${relay.upstreamIp} · hop ${relay.hopDepth} · anggota lewat relay: ${relay.members}")
                    if (relay.ssid.isNotBlank()) Text("Wi-Fi downstream: ${relay.ssid}\nSandi: ${relay.passphrase}")
                    else Text("Anggota sambungkan ke hotspot manual HP ini.")
                    Text("IP Host untuk anggota: ${relay.downstreamIp}:45678\nKode ruangan: ${relay.roomCode}")
                    Text("PTT tetap diputuskan oleh Host paling awal. Radio HP ini juga tetap anggota.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("A memulai Host; B bergabung ke A, lalu aktifkan relay di sini; C bergabung ke hotspot B dengan IP di atas dan kode ruang yang sama. Tidak perlu internet.")
                    Text("Perlu Wi-Fi klien + hotspot bersamaan dan subnet berbeda; beberapa HP tidak mendukungnya. Bukan mesh otomatis universal.", style = MaterialTheme.typography.bodySmall)
                }
                if (relay.active || relay.starting) {
                    OutlinedButton(onClick = { vm.stopVoiceRelay() }, modifier = Modifier.fillMaxWidth()) { Text("Hentikan relay") }
                } else {
                    val joined = state.connectionRole == ConnectionRole.CLIENT && state.connectionState == ConnectionState.CONNECTED
                    Button(onClick = { requestRelay(false) }, modifier = Modifier.fillMaxWidth(), enabled = joined) { Text("Aktifkan relay & hotspot") }
                    OutlinedButton(onClick = { requestRelay(true) }, modifier = Modifier.fillMaxWidth(), enabled = joined) { Text("Relay via hotspot manual aktif") }
                    if (!joined) Text("Hubungkan ke Host lokal dahulu.", style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                Text("EXTENDED LAN", style = MaterialTheme.typography.titleMedium)
                Text("Gunakan Wi-Fi/router/repeater/mesh tanpa internet. Host tidak membuat hotspot baru.")
                OutlinedTextField(localName, { localName = it }, Modifier.fillMaxWidth(), label = { Text("Nama ruangan LAN") }, singleLine = true)
                OutlinedTextField(localCode, { localCode = it }, Modifier.fillMaxWidth(), label = { Text("Kode ruangan (opsional untuk Host)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                OutlinedButton(onClick = {
                    if (Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED) {
                        lanPermissions.launch(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"))
                    } else vm.startLanHost(localName, localCode)
                }, modifier = Modifier.fillMaxWidth()) { Text("Mulai Host pada Wi-Fi sekarang") }
                Text("HOTSPOT MANUAL", style = MaterialTheme.typography.titleMedium)
                Text("Hentikan Host aplikasi terlebih dahulu, lalu nyalakan hotspot dari Pengaturan HP. Anggota harus bergabung ke SSID hotspot tersebut.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { vm.startManualHotspotHost(localName, localCode) }, modifier = Modifier.fillMaxWidth()) { Text("Mulai Host hotspot manual") }
                HorizontalDivider()
                Text("NEARBY · PENEMUAN PERANGKAT UJI", style = MaterialTheme.typography.titleMedium)
                Text("BLE: " + (if(caps.bleSupported) "tersedia" else "tidak didukung") +
                    " · NAN: " + (if(caps.wifiAwareAvailable) "tersedia" else if(caps.wifiAwareSupported) "tidak aktif" else "tidak didukung") +
                    " · Direct: " + (if(caps.wifiDirectSupported) "tersedia" else "tidak didukung"))
                NearbyDiscovery.Transport.values().forEach { transport ->
                    OutlinedButton(onClick = {
                        peers = emptyList()
                        nearAction(transport) { discovery.start(transport) }
                    }, modifier = Modifier.fillMaxWidth(), enabled = caps.supports(transport)) {
                        Text("Cari " + when(transport) {
                            NearbyDiscovery.Transport.BLE -> "BLE"
                            NearbyDiscovery.Transport.AWARE -> "Wi-Fi Aware / NAN"
                            NearbyDiscovery.Transport.WIFI_DIRECT -> "Wi-Fi Direct"
                        })
                    }
                }
                OutlinedButton(onClick = { discovery.stop(); peers = emptyList() }, modifier = Modifier.fillMaxWidth()) { Text("Hentikan discovery") }
                Text(scanStatus, style = MaterialTheme.typography.bodySmall)
                peers.forEach { p ->
                    Text("• " + p.displayName + " · " + p.transport.name +
                        if(p.tronTalkAdvertised) " · Tron Talk" else " · perangkat sekitar",
                        style = MaterialTheme.typography.bodySmall)
                    if (p.transport == NearbyDiscovery.Transport.WIFI_DIRECT) {
                        TextButton(onClick = {
                            discovery.stop()
                            nearAction(NearbyDiscovery.Transport.WIFI_DIRECT) { vm.joinWifiDirect(p.identifier, localCode) }
                        }) { Text("Gabung Direct · " + p.displayName) }
                    }
                }
                OutlinedButton(onClick = {
                    discovery.stop(); nearAction(NearbyDiscovery.Transport.WIFI_DIRECT) { vm.hostWifiDirect(localName, localCode) }
                }, modifier = Modifier.fillMaxWidth(), enabled = caps.wifiDirectSupported) { Text("Buat grup Wi-Fi Direct (uji)") }
                OutlinedButton(onClick = vm::disconnectWifiDirect, modifier = Modifier.fillMaxWidth()) { Text("Putus grup Direct milik aplikasi") }
                Text("NAN/BLE saat ini hanya discovery. Relay suara menggunakan dua jalur Wi-Fi yang kompatibel, bukan audio BLE/NAN.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("BACKGROUND & PTT FISIK", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Switch(state.hybrid.backgroundActive, onCheckedChange = { enable ->
                        if (!enable) vm.setBackgroundEnabled(false) else {
                            val needed = buildList {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            if (needed.isEmpty()) vm.setBackgroundEnabled(true) else backgroundPermissions.launch(needed.toTypedArray())
                        }
                    })
                    Text("Terima radio saat layar terkunci (notifikasi aktif)", Modifier.padding(top = 7.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Switch(state.hybrid.volumePtt, onCheckedChange = vm::setVolumePtt)
                    Text("Volume+ / headset kompatibel sebagai PTT (tab Radio terbuka)", Modifier.padding(top = 7.dp))
                }
                Text("PTT fisik dilepas saat layar kehilangan fokus. Android membatasi tombol volume ketika aplikasi di latar.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("LOKASI OPSIONAL", style = MaterialTheme.typography.titleMedium)
                Text("Lokasi perkiraan satu kali, tanpa pelacakan terus-menerus. Tekan bagikan hanya jika ingin terlihat anggota channel.")
                OutlinedButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) vm.previewLocation()
                    else locationPermission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                }, modifier = Modifier.fillMaxWidth()) { Text("Pratinjau lokasi saya") }
                state.hybrid.locationText?.let { loc ->
                    Text("Perkiraan: $loc")
                    OutlinedButton(onClick = vm::sharePreviewLocation, modifier = Modifier.fillMaxWidth()) { Text("Bagikan lokasi ke channel") }
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + loc.replace(" ", "") + "?q=" + Uri.encode(loc)))) }
                            .onFailure { vm.reportHybridStatus("Aplikasi peta tidak tersedia") }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Buka pratinjau di aplikasi peta") }
                    TextButton(onClick = vm::clearLocation) { Text("Hapus pratinjau") }
                }
                Text("Pengujian hardware, lokasi dan komunikasi antarperangkat masih diperlukan.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}
