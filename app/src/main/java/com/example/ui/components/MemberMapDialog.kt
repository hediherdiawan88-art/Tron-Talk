package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.core.location.MemberMapsController
import com.example.core.location.MemberMarker
import com.example.core.location.relativePosition
import kotlin.math.abs
import java.util.Locale

@Composable
fun MemberMapDialog(controller: MemberMapsController, onDismiss: () -> Unit) {
    val state by controller.state.collectAsState()
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) controller.startSharing()
    }
    LaunchedEffect(controller) { controller.open() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("RADAR LOKASI · CH " + state.channel.toString().padStart(2,'0')) },
        text = {
            Column(Modifier.heightIn(max=530.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(state.status, style=MaterialTheme.typography.bodySmall)
                Text("Peta relatif offline dari koordinat asli yang dibulatkan. Bukan peta jalan; posisi dan jarak hanya perkiraan.", style=MaterialTheme.typography.bodySmall)
                MemberRadar(state.markers)
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween, verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Bagikan lokasi saya", style=MaterialTheme.typography.titleSmall)
                        Text("Hanya anggota channel ini saat aplikasi terbuka.", style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked=state.sharing, enabled=state.connected || state.sharing, onCheckedChange={ enabled ->
                        if (enabled) confirm=true else controller.stopSharing()
                    })
                }
                if (state.markers.isEmpty()) Text("Belum ada anggota yang berbagi lokasi.", style=MaterialTheme.typography.bodySmall)
                val origin = state.markers.firstOrNull { it.isSelf }?.point ?: state.markers.firstOrNull()?.point
                state.markers.forEachIndexed { index, marker ->
                    val distance = origin?.let { relativePosition(it, marker.point).distanceKm } ?: 0.0
                    Surface(shape=RoundedCornerShape(8.dp), color=MaterialTheme.colorScheme.surfaceVariant, modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp)) {
                            Text("${index+1}. ${marker.callSign}" + if (marker.isSelf) " (Anda)" else "",
                                style=MaterialTheme.typography.titleSmall)
                            Text(String.format(Locale.US, "%.2f, %.2f · %.1f km", marker.point.latitude, marker.point.longitude, distance),
                                style=MaterialTheme.typography.bodySmall)
                            TextButton(onClick={
                                val lat=marker.point.latitude; val lon=marker.point.longitude
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,
                                    Uri.parse("geo:$lat,$lon?q=$lat,$lon(" + Uri.encode(marker.callSign) + ")"))) }
                            }) { Text("Buka di aplikasi peta") }
                        }
                    }
                }
                Text("Marker hilang setelah 90 detik tanpa pembaruan, anggota keluar, ganti channel atau saat meninggalkan ruangan. Tidak ada riwayat lokasi. Membuka peta luar menyerahkan koordinat ke aplikasi pilihan.", style=MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick=onDismiss) { Text("Tutup") } }
    )
    if (confirm) AlertDialog(onDismissRequest={confirm=false},
        title={Text("Bagikan lokasi perkiraan?")},
        text={Text("Lokasi dibulatkan sekitar 1 km. Anggota aktif channel ini dapat melihatnya; berbagi berhenti saat Anda menonaktifkan atau aplikasi tidak di depan layar. Gunakan hanya ruangan tepercaya.")},
        confirmButton={TextButton(onClick={confirm=false; if (controller.hasPermission()) controller.startSharing() else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)}){Text("Izinkan berbagi")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Batal")}})
}

@Composable private fun MemberRadar(markers: List<MemberMarker>) {
    val origin = markers.firstOrNull { it.isSelf }?.point ?: markers.firstOrNull()?.point
    val points = origin?.let { p -> markers.map { relativePosition(p, it.point) } }.orEmpty()
    val radiusKm = maxOf(1.0, points.maxOfOrNull { maxOf(abs(it.eastKm),abs(it.northKm)) } ?: 1.0)
    Box(Modifier.fillMaxWidth().height(235.dp).background(Color(0xFF101A21),RoundedCornerShape(16.dp))) {
        Canvas(Modifier.fillMaxSize().padding(16.dp)) {
            val middle=center; val radius=minOf(size.width,size.height)*0.43f
            val grid=Color(0xFF294C41); val neon=Color(0xFF54E88F)
            for (n in 1..4) drawCircle(grid,radius*n/4f,middle,style=Stroke(1.dp.toPx()))
            drawLine(grid, Offset(middle.x-radius,middle.y),Offset(middle.x+radius,middle.y))
            drawLine(grid,Offset(middle.x,middle.y-radius),Offset(middle.x,middle.y+radius))
            points.forEachIndexed { index, p ->
                val x=middle.x+(p.eastKm/radiusKm).toFloat()*radius
                val y=middle.y-(p.northKm/radiusKm).toFloat()*radius
                val color=if(markers[index].isSelf) neon else Color(0xFF82D7FF)
                drawCircle(color.copy(alpha=.3f),12.dp.toPx(),Offset(x,y))
                drawCircle(color,7.dp.toPx(),Offset(x,y))
                drawIntoCanvas { canvas ->
                    val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        textSize=11.dp.toPx(); textAlign=android.graphics.Paint.Align.CENTER; this.color=android.graphics.Color.BLACK
                    }
                    canvas.nativeCanvas.drawText((index+1).toString(),x,y+4.dp.toPx(),paint)
                }
            }
        }
        Text("N ↑",Modifier.align(Alignment.TopCenter).padding(top=4.dp),color=Color(0xFF9DEEB7),style=MaterialTheme.typography.labelSmall)
        Text(String.format(Locale.US,"± %.1f km · perkiraan",radiusKm),Modifier.align(Alignment.BottomCenter).padding(bottom=4.dp),color=Color(0xFF9DEEB7),style=MaterialTheme.typography.labelSmall)
    }
}
