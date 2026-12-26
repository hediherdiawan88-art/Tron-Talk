package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.AudioOutputMode
import com.example.domain.ChannelInfo
import com.example.domain.ConnectionRole
import com.example.domain.ConnectionState
import com.example.domain.RadioTxState
import com.example.domain.TronTalkUiState
import com.example.ui.components.ChannelRockerRow
import com.example.ui.components.PushToTalkButton
import com.example.ui.components.RetroLcdDisplay
import com.example.ui.components.RotaryVolumeKnob
import com.example.ui.components.SpeakerGrilleAndLed
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.LcdMonoFontFamily
import com.example.ui.theme.LocalTronPalette

@Composable
fun RadioConsoleScreen(
    state: TronTalkUiState,
    onPrevChannel: () -> Unit,
    onNextChannel: () -> Unit,
    onPressPtt: () -> Unit,
    onReleasePtt: () -> Unit,
    onCallAlert: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleOutputMode: () -> Unit,
    onOpenCallSignDialog: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onStartSimQuick: () -> Unit,
    onOpenConnectTab: () -> Unit,
    onTriggerSimBusy: () -> Unit,
    onDismissHostAlert: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTronPalette.current
    val channelInfo = ChannelInfo.byNumber(state.currentChannel)
    val channelMembers = state.members.count { it.channel == state.currentChannel }.coerceAtLeast(1)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isWide = maxWidth >= 680.dp

        if (isWide) {
            // Adaptive landscape/tablet split handheld deck
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 980.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1.1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HardwareShellCard {
                        SpeakerGrilleAndLed(
                            radioState = state.radioState,
                            connectionState = state.connectionState,
                            isSimulation = state.simulationEnabled,
                            batterySaver = state.settings.batterySaver,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        RetroLcdDisplay(
                            channel = channelInfo,
                            callSign = state.settings.callSign,
                            radioState = state.radioState,
                            activeSpeakerCallSign = state.activeSpeakerCallSign,
                            activeSpeakerIsSim = state.activeSpeakerIsSim,
                            signalBars = state.signalBars,
                            memberCount = channelMembers,
                            latencyMs = state.latencyMs,
                            connectionRole = state.connectionRole,
                            connectionState = state.connectionState,
                            waveform = state.waveform,
                            isSimulation = state.simulationEnabled,
                            batterySaver = state.settings.batterySaver,
                            onCallSignClick = onOpenCallSignDialog,
                        )
                    }
                    StatusBanners(
                        state = state,
                        onRequestMicPermission = onRequestMicPermission,
                        onDismissHostAlert = onDismissHostAlert,
                        onOpenConnectTab = onOpenConnectTab,
                        onStartSimQuick = onStartSimQuick,
                    )
                }

                Column(
                    modifier = Modifier.weight(0.9f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    ChannelRockerRow(
                        onPrev = onPrevChannel,
                        onNext = onNextChannel,
                        onCall = onCallAlert,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    PushToTalkButton(
                        radioState = state.radioState,
                        batterySaver = state.settings.batterySaver,
                        onPress = onPressPtt,
                        onRelease = onReleasePtt,
                        buttonSize = 186.dp,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    KnobAndUtilityStrip(
                        state = state,
                        onVolumeChange = onVolumeChange,
                        onToggleOutputMode = onToggleOutputMode,
                        onTriggerSimBusy = onTriggerSimBusy,
                    )
                }
            }
        } else {
            // Ergonomic one-handed portrait HT layout
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HardwareShellCard {
                    SpeakerGrilleAndLed(
                        radioState = state.radioState,
                        connectionState = state.connectionState,
                        isSimulation = state.simulationEnabled,
                        batterySaver = state.settings.batterySaver,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    RetroLcdDisplay(
                        channel = channelInfo,
                        callSign = state.settings.callSign,
                        radioState = state.radioState,
                        activeSpeakerCallSign = state.activeSpeakerCallSign,
                        activeSpeakerIsSim = state.activeSpeakerIsSim,
                        signalBars = state.signalBars,
                        memberCount = channelMembers,
                        latencyMs = state.latencyMs,
                        connectionRole = state.connectionRole,
                        connectionState = state.connectionState,
                        waveform = state.waveform,
                        isSimulation = state.simulationEnabled,
                        batterySaver = state.settings.batterySaver,
                        onCallSignClick = onOpenCallSignDialog,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    ChannelRockerRow(
                        onPrev = onPrevChannel,
                        onNext = onNextChannel,
                        onCall = onCallAlert,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                StatusBanners(
                    state = state,
                    onRequestMicPermission = onRequestMicPermission,
                    onDismissHostAlert = onDismissHostAlert,
                    onOpenConnectTab = onOpenConnectTab,
                    onStartSimQuick = onStartSimQuick,
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Lower thumb zone: huge tactile PTT + rotary volume knob
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    PushToTalkButton(
                        radioState = state.radioState,
                        batterySaver = state.settings.batterySaver,
                        onPress = onPressPtt,
                        onRelease = onReleasePtt,
                        buttonSize = 180.dp,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                KnobAndUtilityStrip(
                    state = state,
                    onVolumeChange = onVolumeChange,
                    onToggleOutputMode = onToggleOutputMode,
                    onTriggerSimBusy = onTriggerSimBusy,
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (state.radioState == RadioTxState.TX) {
                        "MIKROFON AKTIF — Tidak direkam / disimpan"
                    } else {
                        "MIKROFON MATI saat standby • Zero Cloud"
                    },
                    fontFamily = LcdMonoFontFamily,
                    fontSize = 10.sp,
                    color = if (state.radioState == RadioTxState.TX) palette.accentTx else palette.textMuted,
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun HardwareShellCard(content: @Composable () -> Unit) {
    val palette = LocalTronPalette.current
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = palette.chassisBody,
        border = BorderStroke(1.5.dp, palette.chassisBorder),
        tonalElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun KnobAndUtilityStrip(
    state: TronTalkUiState,
    onVolumeChange: (Float) -> Unit,
    onToggleOutputMode: () -> Unit,
    onTriggerSimBusy: () -> Unit,
) {
    val palette = LocalTronPalette.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.chassisBody.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, palette.chassisBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            RotaryVolumeKnob(
                volume = state.settings.volume,
                onVolumeChange = onVolumeChange,
                size = 64.dp,
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = onToggleOutputMode,
                    shape = RoundedCornerShape(10.dp),
                    color = palette.chassisRaised,
                    border = BorderStroke(1.dp, palette.chassisBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("toggle_output_mode_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        val isSpeaker = state.settings.audioOutput == AudioOutputMode.SPEAKER
                        Icon(
                            imageVector = if (isSpeaker) Icons.Rounded.VolumeUp else Icons.Rounded.Headset,
                            contentDescription = null,
                            tint = palette.accentPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isSpeaker) "MODE SPEAKER" else "MODE EARPIECE",
                            fontFamily = DisplayFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.textPrimary,
                        )
                    }
                }

                if (state.simulationEnabled) {
                    Surface(
                        onClick = onTriggerSimBusy,
                        shape = RoundedCornerShape(10.dp),
                        color = palette.accentBusy.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, palette.accentBusy),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("sim_busy_test_button"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Block,
                                contentDescription = null,
                                tint = palette.accentBusy,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "UJI BUSY (SIMULASI)",
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = palette.accentBusy,
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = palette.textMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (state.settings.noiseSuppression) "NR AKTIF • ${state.codecLabel}" else "NR MATI",
                            fontFamily = LcdMonoFontFamily,
                            fontSize = 9.sp,
                            color = palette.textMuted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBanners(
    state: TronTalkUiState,
    onRequestMicPermission: () -> Unit,
    onDismissHostAlert: () -> Unit,
    onOpenConnectTab: () -> Unit,
    onStartSimQuick: () -> Unit,
) {
    val palette = LocalTronPalette.current

    // Incoming Call Alert Banner
    AnimatedVisibility(visible = state.callAlertBanner != null) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.accentCall,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = Color(0xFF1F1400),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = state.callAlertBanner.orEmpty(),
                    fontFamily = DisplayFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = Color(0xFF1F1400),
                )
            }
        }
    }

    // Host Disconnect Warning
    AnimatedVisibility(visible = state.hostDisconnectAlert != null) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.accentError.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, palette.accentError),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = state.hostDisconnectAlert.orEmpty(),
                    fontFamily = LcdMonoFontFamily,
                    fontSize = 11.sp,
                    color = palette.accentError,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = onDismissHostAlert,
                    modifier = Modifier.height(48.dp),
                ) {
                    Text("OK", color = palette.accentError, fontSize = 11.sp)
                }
            }
        }
    }

    // Microphone permission prompt
    AnimatedVisibility(visible = !state.permissions.hasMicrophone) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.accentBusy.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, palette.accentBusy),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MicOff,
                        contentDescription = null,
                        tint = palette.accentBusy,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.mic_permission_needed),
                        fontSize = 11.sp,
                        color = palette.textPrimary,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onRequestMicPermission,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accentBusy),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("grant_mic_button"),
                ) {
                    Text("IZIN", color = Color(0xFF1F1400), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }
        }
    }

    // Prominent SIMULASI indicator pill
    if (state.simulationEnabled) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.accentCall.copy(alpha = 0.16f))
                .border(1.dp, palette.accentCall, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Science,
                    contentDescription = null,
                    tint = palette.accentCall,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "MODE SIMULASI — Bukan koneksi Wi-Fi nyata",
                    fontFamily = LcdMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.accentCall,
                )
            }
        }
    } else if (state.connectionRole == ConnectionRole.NONE || state.connectionState == ConnectionState.DISCONNECTED) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onOpenConnectTab,
                border = BorderStroke(1.dp, palette.accentPrimary),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("quick_connect_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = palette.accentPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("HOST / GABUNG", fontSize = 11.sp, color = palette.accentPrimary, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onStartSimQuick,
                border = BorderStroke(1.dp, palette.accentCall),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("quick_sim_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Science,
                    contentDescription = null,
                    tint = palette.accentCall,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("UJI SIMULASI", fontSize = 11.sp, color = palette.accentCall, fontWeight = FontWeight.Bold)
            }
        }
    }
}
