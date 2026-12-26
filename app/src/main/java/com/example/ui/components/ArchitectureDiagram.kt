package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.LcdMonoFontFamily
import com.example.ui.theme.LocalTronPalette

@Composable
fun GuideAndArchitectureDialog(onDismiss: () -> Unit) {
    val palette = LocalTronPalette.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(20.dp),
            color = palette.chassisBody,
            border = BorderStroke(1.5.dp, palette.chassisBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "ARSITEKTUR & UJI MULTI-HP",
                            fontFamily = DisplayFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = palette.textPrimary,
                        )
                        Text(
                            text = "Offline Wi-Fi Hotspot • Zero Cloud",
                            fontFamily = LcdMonoFontFamily,
                            fontSize = 11.sp,
                            color = palette.accentPrimary,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_close),
                            tint = palette.textPrimary,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Vector Architecture Diagram
                HostClientArchitectureCanvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp),
                )

                Spacer(modifier = Modifier.height(14.dp))

                SectionCard(
                    title = "1. Protokol & Keamanan Lokal",
                    body = "• Control TCP (45678): Autentikasi challenge-response HMAC-SHA256 dari Kode Ruangan, arbitrase half-duplex per channel (mencegah tabrakan TX), roster, CALL, dan pesan teks.\n" +
                        "• Audio UDP (45679): IMA-ADPCM 4:1 (16 kHz mono, 20 ms frame) terenkripsi AES-256-GCM tanpa menyimpan audio ke penyimpanan.\n" +
                        "• Discovery (45677 + NSD mDNS): Pencarian Host otomatis dengan cadangan QR code & input IP dinamis (tanpa IP hardcoded).",
                )

                Spacer(modifier = Modifier.height(10.dp))

                SectionCard(
                    title = "2. Skenario Uji 2+ HP Tanpa Internet",
                    body = "1. Matikan data seluler pada semua HP (atau aktifkan Mode Pesawat lalu nyalakan Wi-Fi saja).\n" +
                        "2. HP A (Host): Buka tab KONEKSI → tekan 'Mulai Host'. Jika LocalOnlyHotspot ditolak OEM, nyalakan Hotspot Seluler manual di Pengaturan HP A.\n" +
                        "3. HP B & C (Client): Hubungkan Wi-Fi ke hotspot HP A (bisa tanpa akses internet). Buka TRON TALK → tab KONEKSI.\n" +
                        "4. Tekan 'Pindai LAN', 'Scan QR' dari layar Host, atau masukkan IP dinamis Host & Kode Ruangan.\n" +
                        "5. Pilih channel sama (mis. CH 01). Tahan PUSH TO TALK di HP B untuk bicara — HP C akan menyala hijau (RX). Saat HP B masih bicara, tekan PTT di HP C untuk memverifikasi peringatan CHANNEL BUSY.\n" +
                        "6. Tekan 'Stop Host' di HP A untuk memverifikasi transmisi otomatis berhenti & peringatan Host terputus muncul di Client.",
                )

                Spacer(modifier = Modifier.height(10.dp))

                SectionCard(
                    title = "3. Build APK Native",
                    body = "Ekspor proyek Android Studio → buka terminal di root proyek → jalankan:\n" +
                        "./gradlew :app:assembleDebug\n" +
                        "APK tersedia di app/build/outputs/apk/debug/app-debug.apk.\n" +
                        "Antarmuka AudioCodec sudah modular sehingga backend native libopus JNI dapat dipasang kapan saja tanpa mengubah protokol jaringan.",
                )
            }
        }
    }
}

@Composable
private fun HostClientArchitectureCanvas(modifier: Modifier = Modifier) {
    val palette = LocalTronPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(palette.chassisDeep)
            .padding(10.dp),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val hostW = 112.dp.toPx()
            val hostH = 54.dp.toPx()
            val hostPos = Offset((w - hostW) / 2f, 10.dp.toPx())

            val clientW = 86.dp.toPx()
            val clientH = 44.dp.toPx()
            val clientY = h - clientH - 12.dp.toPx()
            val c1 = Offset(8.dp.toPx(), clientY)
            val c2 = Offset((w - clientW) / 2f, clientY)
            val c3 = Offset(w - clientW - 8.dp.toPx(), clientY)

            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            val hostBottom = Offset(hostPos.x + hostW / 2f, hostPos.y + hostH)

            listOf(c1, c2, c3).forEachIndexed { idx, pos ->
                val targetTop = Offset(pos.x + clientW / 2f, pos.y)
                drawLine(
                    color = if (idx == 0) palette.accentTx else palette.accentRx,
                    start = hostBottom,
                    end = targetTop,
                    strokeWidth = 2.4.dp.toPx(),
                    pathEffect = if (idx == 0) null else dash,
                )
            }

            // Host box
            drawRoundRect(
                color = palette.chassisRaised,
                topLeft = hostPos,
                size = Size(hostW, hostH),
                cornerRadius = CornerRadius(10.dp.toPx()),
            )
            drawRoundRect(
                color = palette.accentPrimary,
                topLeft = hostPos,
                size = Size(hostW, hostH),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(2.dp.toPx()),
            )

            // Client boxes
            listOf(c1, c2, c3).forEachIndexed { idx, pos ->
                drawRoundRect(
                    color = palette.chassisBezel,
                    topLeft = pos,
                    size = Size(clientW, clientH),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                )
                drawRoundRect(
                    color = if (idx == 0) palette.accentTx else palette.accentRx.copy(alpha = 0.8f),
                    topLeft = pos,
                    size = Size(clientW, clientH),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        }

        Column(
            modifier = Modifier.matchParentSize(),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.padding(top = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "HOST / AP",
                    fontFamily = LcdMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.accentPrimary,
                )
                Text(
                    text = "TCP 45678 • UDP 45679",
                    fontFamily = LcdMonoFontFamily,
                    fontSize = 8.sp,
                    color = palette.textMuted,
                )
            }

            Text(
                text = "TX (AES-GCM)  ⇄  Half-Duplex Relay  ⇄  RX",
                fontFamily = LcdMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 9.sp,
                color = palette.textPrimary,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ClientNodeLabel("CLIENT A", "TX AUDIO", palette.accentTx)
                ClientNodeLabel("CLIENT B", "RX LISTEN", palette.accentRx)
                ClientNodeLabel("CLIENT C", "RX LISTEN", palette.accentRx)
            }
        }
    }
}

@Composable
private fun ClientNodeLabel(title: String, sub: String, color: androidx.compose.ui.graphics.Color) {
    Column(
        modifier = Modifier.width(78.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            fontFamily = LcdMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 9.sp,
            color = color,
        )
        Text(
            text = sub,
            fontFamily = LcdMonoFontFamily,
            fontSize = 8.sp,
            color = LocalTronPalette.current.textMuted,
        )
    }
}

@Composable
private fun SectionCard(title: String, body: String) {
    val palette = LocalTronPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.chassisBezel,
        border = BorderStroke(1.dp, palette.chassisBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.accentPrimary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
            )
        }
    }
}
