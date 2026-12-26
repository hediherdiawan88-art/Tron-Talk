package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.ChannelInfo
import com.example.domain.PeerMember
import com.example.domain.TronTalkUiState
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.LcdMonoFontFamily
import com.example.ui.theme.LocalTronPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RosterScreen(
    state: TronTalkUiState,
    onSelectChannel: (Int) -> Unit,
    onOpenCallSignDialog: () -> Unit,
    onSendMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenMap: () -> Unit = {},
) {
    val palette = LocalTronPalette.current
    var draft by remember { mutableStateOf("") }
    val channelMessages = state.messages.filter { it.channel == state.currentChannel }
    val membersInChannel = state.members.filter { it.channel == state.currentChannel }
    val membersOther = state.members.filter { it.channel != state.currentChannel }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onOpenMap, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("member_maps_button")) {
                Text("PETA ANGGOTA · RADAR LOKASI", fontWeight = FontWeight.Bold)
            }
            // Self call sign header card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.chassisBody,
                border = BorderStroke(1.dp, palette.chassisBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "CALL SIGN ANDA",
                            fontFamily = LcdMonoFontFamily,
                            fontSize = 10.sp,
                            color = palette.textMuted,
                        )
                        Text(
                            text = state.settings.callSign,
                            fontFamily = DisplayFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = palette.accentPrimary,
                        )
                    }
                    IconButton(
                        onClick = onOpenCallSignDialog,
                        modifier = Modifier.testTag("edit_callsign_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.cd_edit_callsign),
                            tint = palette.textPrimary,
                        )
                    }
                }
            }

            // 16-Channel Matrix Selector
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.chassisBody,
                border = BorderStroke(1.dp, palette.chassisBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "16 CHANNEL KOMUNIKASI",
                        fontFamily = DisplayFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(232.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(2.dp),
                        userScrollEnabled = false,
                    ) {
                        items(ChannelInfo.ALL_CHANNELS, key = { it.number }) { ch ->
                            val selected = ch.number == state.currentChannel
                            val countHere = state.members.count { it.channel == ch.number }
                            Surface(
                                onClick = { onSelectChannel(ch.number) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) palette.accentPrimary else palette.chassisRaised,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) palette.accentPrimary else palette.chassisBorder,
                                ),
                                modifier = Modifier
                                    .height(50.dp)
                                    .testTag("channel_chip_${ch.number}"),
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                ) {
                                    Text(
                                        text = "CH ${ch.number.toString().padStart(2, '0')}",
                                        fontFamily = LcdMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = if (selected) Color(0xFF0A140E) else palette.textPrimary,
                                    )
                                    Text(
                                        text = if (countHere > 0) "$countHere unit" else ch.name,
                                        fontFamily = LcdMonoFontFamily,
                                        fontSize = 8.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (selected) Color(0xFF0A140E).copy(alpha = 0.8f) else palette.textMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Active Members List
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.chassisBody,
                border = BorderStroke(1.dp, palette.chassisBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.People,
                            contentDescription = null,
                            tint = palette.accentPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "ANGGOTA CH ${state.currentChannel.toString().padStart(2, '0')} (${membersInChannel.size})",
                            fontFamily = DisplayFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = palette.textPrimary,
                        )
                    }
                    membersInChannel.forEach { member ->
                        MemberRow(member = member)
                    }
                    if (membersOther.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "CHANNEL LAIN (${membersOther.size})",
                            fontFamily = LcdMonoFontFamily,
                            fontSize = 10.sp,
                            color = palette.textMuted,
                        )
                        membersOther.forEach { member ->
                            MemberRow(member = member, showChannel = true)
                        }
                    }
                }
            }

            // Ephemeral Local Text Messages (RAM only)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.chassisBody,
                border = BorderStroke(1.dp, palette.chassisBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "PESAN SINGKAT LOKAL",
                            fontFamily = DisplayFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = palette.textPrimary,
                        )
                        Text(
                            text = "RAM-only • CH ${state.currentChannel.toString().padStart(2, '0')}",
                            fontFamily = LcdMonoFontFamily,
                            fontSize = 9.sp,
                            color = palette.textMuted,
                        )
                    }

                    if (channelMessages.isEmpty()) {
                        Text(
                            text = "Belum ada pesan singkat di channel ini. Pesan tidak disimpan ke disk.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        channelMessages.takeLast(8).forEach { msg ->
                            val time = remember(msg.timestampMs) {
                                SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestampMs))
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (msg.isSelf) palette.accentPrimary.copy(alpha = 0.14f) else palette.chassisRaised,
                                border = BorderStroke(
                                    1.dp,
                                    if (msg.isSimulated) palette.accentCall.copy(alpha = 0.55f) else palette.chassisBorder,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = if (msg.isSimulated) "${msg.senderCallSign} [SIMULASI]" else msg.senderCallSign,
                                            fontFamily = LcdMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp,
                                            color = if (msg.isSimulated) palette.accentCall else palette.accentPrimary,
                                        )
                                        Text(
                                            text = time,
                                            fontFamily = LcdMonoFontFamily,
                                            fontSize = 10.sp,
                                            color = palette.textMuted,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = msg.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.textPrimary,
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it.take(160) },
                            placeholder = { Text("Tulis pesan singkat...") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("local_chat_input"),
                        )
                        Surface(
                            onClick = {
                                if (draft.isNotBlank()) {
                                    onSendMessage(draft)
                                    draft = ""
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = palette.accentPrimary,
                            modifier = Modifier
                                .size(50.dp)
                                .testTag("send_local_chat_button"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = stringResource(R.string.action_send),
                                    tint = Color(0xFF0A140E),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun MemberRow(member: PeerMember, showChannel: Boolean = false) {
    val palette = LocalTronPalette.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = palette.chassisRaised,
        border = BorderStroke(
            1.dp,
            if (member.isTalking) palette.accentRx else palette.chassisBorder,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                member.isTalking -> palette.accentRx
                                member.isSelf -> palette.accentPrimary
                                member.isSimulated -> palette.accentCall
                                else -> palette.accentRx.copy(alpha = 0.55f)
                            },
                        ),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = member.callSign,
                            fontFamily = LcdMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.textPrimary,
                        )
                        if (member.isSelf) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "(ANDA)",
                                fontFamily = LcdMonoFontFamily,
                                fontSize = 9.sp,
                                color = palette.accentPrimary,
                            )
                        }
                        if (member.isHost) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.Router,
                                contentDescription = "Host",
                                tint = palette.accentPrimary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        if (member.isSimulated) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "SIMULASI",
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                color = palette.accentCall,
                            )
                        }
                    }
                    if (showChannel) {
                        Text(
                            text = "CH ${member.channel.toString().padStart(2, '0')}",
                            fontFamily = LcdMonoFontFamily,
                            fontSize = 10.sp,
                            color = palette.textMuted,
                        )
                    }
                }
            }
            if (member.isTalking) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = "Sedang berbicara",
                    tint = palette.accentRx,
                    modifier = Modifier.size(18.dp),
                )
            } else if (!member.isSelf && member.latencyMs > 0) {
                Text(
                    text = "${member.latencyMs} ms",
                    fontFamily = LcdMonoFontFamily,
                    fontSize = 10.sp,
                    color = palette.textMuted,
                )
            }
        }
    }
}
