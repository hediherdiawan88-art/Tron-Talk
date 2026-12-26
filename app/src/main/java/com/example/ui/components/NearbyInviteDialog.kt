package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.network.Protocol
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy

/** Explicitly confirmed Nearby invitation exchange, not a replacement audio transport. */
@Composable
fun NearbyInviteDialog(roomName: String, invite: String?, onInvite: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val received by rememberUpdatedState(onInvite)
    val dismiss by rememberUpdatedState(onDismiss)
    val host = invite != null
    val available = remember {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
    }
    val client = remember { Nearby.getConnectionsClient(context) }
    val endpoints = remember { mutableStateOf<Map<String,String>>(emptyMap()) }
    var status by remember { mutableStateOf(if (available) "Tekan mulai untuk memasangkan perangkat." else "Google Play Services tidak tersedia. Gunakan QR/LAN.") }
    var started by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var token by remember { mutableStateOf("") }
    var approved by remember { mutableStateOf<String?>(null) }
    var remoteName by remember { mutableStateOf("") }
    var active by remember { mutableStateOf(true) }
    // Stable invitation protocol across release and debug builds; do not append .debug.
    val serviceId = "id.my.hediherdiawan.trontalk.invite.v1"
    fun stop() {
        client.stopDiscovery()
        client.stopAdvertising()
        client.stopAllEndpoints()
    }
    DisposableEffect(client) { onDispose { active = false; runCatching { stop() } } }
    val payload = remember {
        object : PayloadCallback() {
            override fun onPayloadReceived(endpointId: String, data: Payload) {
                if (!active || host || approved != endpointId || data.type != Payload.Type.BYTES) return
                val bytes = data.asBytes() ?: return
                if (bytes.size !in 1..2048) return
                val raw = bytes.toString(Charsets.UTF_8)
                if (Protocol.parseQrPayload(raw) == null) { status = "Undangan tidak valid."; return }
                approved = null
                stop()
                dismiss()
                received(raw)
            }
            override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
                if (!active || approved != endpointId) return
                if (host && update.status == PayloadTransferUpdate.Status.SUCCESS) {
                    status = "Undangan terkirim. HP anggota akan meminta koneksi Wi-Fi bila perlu."
                    stop()
                    approved = null
                    started = false
                }
            }
        }
    }
    val lifecycle = remember {
        object : ConnectionLifecycleCallback() {
            override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
                if (!active || pending != null || approved != null) { client.rejectConnection(id); return }
                client.stopDiscovery()
                client.stopAdvertising()
                pending = id
                token = info.authenticationDigits
                remoteName = info.endpointName.take(32)
                status = "Bandingkan kode dengan perangkat lain. Jangan setujui jika berbeda."
            }
            override fun onConnectionResult(id: String, result: ConnectionResolution) {
                if (!active || id != approved) return
                if (result.status.statusCode == CommonStatusCodes.SUCCESS) {
                    status = if (host) "Mengirim undangan terenkripsi." else "Menunggu undangan Host."
                    if (host) {
                        val raw = invite ?: return
                        client.sendPayload(id, Payload.fromBytes(raw.toByteArray(Charsets.UTF_8)))
                            .addOnFailureListener { if (active) status = "Undangan gagal dikirim. Coba lagi." }
                    }
                } else {
                    status = "Pemasangan ditolak/gagal. Mulai ulang."
                    approved = null
                    started = false
                    stop()
                }
            }
            override fun onDisconnected(id: String) {
                if (active && id == approved) {
                    approved = null; started = false
                    status = "Perangkat terputus. Coba mulai kembali."
                }
            }
        }
    }
    val discovery = remember {
        object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
                if (active) endpoints.value = endpoints.value + (id to info.endpointName.take(32))
            }
            override fun onEndpointLost(id: String) {
                if (active) endpoints.value = endpoints.value - id
            }
        }
    }
    fun start() {
        if (!available || started) return
        started = true
        status = if (host) "Host siap ditemukan; tunggu permintaan anggota." else "Mencari Host Nearby…"
        val task = if (host) client.startAdvertising(roomName.take(24), serviceId, lifecycle,
            AdvertisingOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
        else client.startDiscovery(serviceId, discovery, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
        task.addOnFailureListener { if (active) { started = false; status = "Nearby tidak tersedia/izin ditolak. QR/LAN tetap bisa dipakai."; stop() } }
    }
    val required = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= 31) addAll(listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE))
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            else addAll(listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            if (Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (required.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) start()
        else status = "Izin Nearby belum diberikan. Gunakan QR atau LAN."
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (host) "Bagikan undangan Nearby" else "Konek Nearby") },
        text = {
            Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(status)
                Text("Nearby opsional memakai Google Play Services dan pemeriksaan kode kedua HP. SDK dapat mengumpulkan diagnostik penggunaan sesuai pengaturan Google. Suara tetap melalui jalur radio Wi-Fi.")
                if (!started && pending == null && approved == null) Button(enabled = available, onClick = {
                    val missing = required.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                    if (missing.isEmpty()) start() else permissions.launch(missing.toTypedArray())
                }, modifier = Modifier.fillMaxWidth()) { Text("Mulai") }
                if (!host && pending == null && approved == null && started) endpoints.value.forEach { (id,name) ->
                    OutlinedButton(onClick = {
                        client.stopDiscovery()
                        client.requestConnection("TRON-UNIT", id, lifecycle).addOnFailureListener {
                            if (active) { started = false; status = "Gagal meminta undangan. Coba ulang."; stop() }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Konek ke $name") }
                }
                pending?.let { id ->
                    Text("$remoteName · kode $token")
                    Button(onClick = {
                        approved = id; pending = null
                        client.acceptConnection(id, payload).addOnFailureListener {
                            if (active) { approved = null; started = false; status = "Konfirmasi gagal."; stop() }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Kode sama · setujui") }
                    TextButton(onClick = { pending = null; approved = null; client.rejectConnection(id); stop(); started = false }) { Text("Tolak") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}
