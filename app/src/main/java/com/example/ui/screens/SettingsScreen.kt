package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.AudioOutputMode
import com.example.domain.LcdColorMode
import com.example.domain.TronTalkUiState
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.LcdMonoFontFamily
import com.example.ui.theme.LocalTronPalette

@Composable
fun SettingsScreen(
    state: TronTalkUiState,
    onVolumeChange: (Float) -> Unit,
    onMicSensitivityChange: (Float) -> Unit,
    onToggleNoiseSuppression: () -> Unit,
    onSetAudioOutput: (AudioOutputMode) -> Unit,
    onToggleRogerBeep: () -> Unit,
    onToggleHaptics: () -> Unit,
    onSetLcdColor: (LcdColorMode) -> Unit,
    onToggleDarkTheme: () -> Unit,
    onToggleBatterySaver: () -> Unit,
    onToggleKeepScreenOn: () -> Unit,
    onToggleAutoReconnect: () -> Unit,
    onToggleSimulation: (Boolean) -> Unit,
    onOpenGuide: () -> Unit,
    onOpenHybrid: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalTronPalette.current
    val s = state.settings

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
            SettingsCard(title = "HYBRID RADIO 2.0") {
                Text(state.hybrid.status, color = palette.textPrimary)
                OutlinedButton(onClick = onOpenHybrid, modifier = Modifier.fillMaxWidth().testTag("hybrid_radio_settings")) {
                    Text("Pengaturan Hybrid, Nearby & PTT fisik")
                }
            }
            // Audio Section
            SettingsCard(title = "AUDIO & MIKROFON") {
                SliderRow(
                    icon = Icons.Rounded.VolumeUp,
                    label = "Volume Speaker",
                    valueLabel = "${(s.volume * 100).toInt()}%",
                    value = s.volume,
                    range = 0f..1f,
                    onChange = onVolumeChange,
                    testTag = "settings_volume_slider",
                )
                SliderRow(
                    icon = Icons.Rounded.Mic,
                    label = "Sensitivitas Mikrofon",
                    valueLabel = "${(s.micSensitivity * 100).toInt()}%",
                    value = s.micSensitivity,
                    range = 0.5f..2.0f,
                    onChange = onMicSensitivityChange,
                    testTag = "settings_mic_slider",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = s.audioOutput == AudioOutputMode.SPEAKER,
                        onClick = { onSetAudioOutput(AudioOutputMode.SPEAKER) },
                        label = { Text("Speaker") },
                        leadingIcon = { Icon(Icons.Rounded.VolumeUp, null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("output_speaker_chip"),
                    )
                    FilterChip(
                        selected = s.audioOutput == AudioOutputMode.EARPIECE,
                        onClick = { onSetAudioOutput(AudioOutputMode.EARPIECE) },
                        label = { Text("Earphone/Earpiece") },
                        leadingIcon = { Icon(Icons.Rounded.Headset, null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("output_earpiece_chip"),
                    )
                }
                SwitchRow(
                    icon = Icons.Rounded.GraphicEq,
                    title = "Noise Suppression",
                    subtitle = "Redam bising latar saat PTT ditekan",
                    checked = s.noiseSuppression,
                    onToggle = onToggleNoiseSuppression,
                    testTag = "noise_suppression_switch",
                )
                SwitchRow(
                    icon = Icons.Rounded.NotificationsActive,
                    title = "Nada Roger Beep & Klik",
                    subtitle = "Bunyi radio orisinal saat mulai/selesai TX",
                    checked = s.rogerBeepEnabled,
                    onToggle = onToggleRogerBeep,
                    testTag = "roger_beep_switch",
                )
                SwitchRow(
                    icon = Icons.Rounded.Vibration,
                    title = "Umpan Balik Haptic",
                    subtitle = "Getaran taktis saat tekan PTT & channel",
                    checked = s.hapticsEnabled,
                    onToggle = onToggleHaptics,
                    testTag = "haptics_switch",
                )
            }

            // Display Section
            SettingsCard(title = "TAMPILAN HT & LCD") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = s.lcdColor == LcdColorMode.GREEN,
                        onClick = { onSetLcdColor(LcdColorMode.GREEN) },
                        label = { Text("LCD Hijau") },
                        leadingIcon = { Icon(Icons.Rounded.Palette, null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("lcd_green_chip"),
                    )
                    FilterChip(
                        selected = s.lcdColor == LcdColorMode.AMBER,
                        onClick = { onSetLcdColor(LcdColorMode.AMBER) },
                        label = { Text("LCD Amber") },
                        leadingIcon = { Icon(Icons.Rounded.Palette, null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("lcd_amber_chip"),
                    )
                }
                SwitchRow(
                    icon = if (s.isDarkTheme) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                    title = if (s.isDarkTheme) "Tema Graphite Gelap" else "Tema Lapangan Terang",
                    subtitle = "Mudah dibaca di malam hari maupun terik matahari",
                    checked = s.isDarkTheme,
                    onToggle = onToggleDarkTheme,
                    testTag = "theme_switch",
                )
            }

            // Power & Reliability Section
            SettingsCard(title = "DAYA & KONEKSI") {
                SwitchRow(
                    icon = Icons.Rounded.Sync,
                    title = "Reconnect Otomatis",
                    subtitle = "Sambung ulang otomatis jika koneksi Host goyang",
                    checked = s.autoReconnect,
                    onToggle = onToggleAutoReconnect,
                    testTag = "auto_reconnect_switch",
                )
                SwitchRow(
                    icon = Icons.Rounded.BatterySaver,
                    title = "Mode Hemat Baterai",
                    subtitle = "Kurangi animasi LED & glow terus-menerus",
                    checked = s.batterySaver,
                    onToggle = onToggleBatterySaver,
                    testTag = "battery_saver_switch",
                )
                SwitchRow(
                    icon = Icons.Rounded.ScreenLockPortrait,
                    title = "Layar Tetap Aktif",
                    subtitle = "Jaga layar menyala saat siaga HT",
                    checked = s.keepScreenOn,
                    onToggle = onToggleKeepScreenOn,
                    testTag = "keep_screen_on_switch",
                )
            }

            // Simulation & Diagnostics
            SettingsCard(title = "MODE UJI & DIAGNOSTIK") {
                SwitchRow(
                    icon = Icons.Rounded.Science,
                    title = "Mode Uji SIMULASI",
                    subtitle = "Tampilkan anggota & transmisi demo berlabel SIMULASI",
                    checked = state.simulationEnabled,
                    onToggle = { onToggleSimulation(!state.simulationEnabled) },
                    testTag = "settings_sim_switch",
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.chassisRaised,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Memory, null, tint = palette.accentPrimary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Codec Aktif: ${state.codecLabel}",
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = palette.textPrimary,
                            )
                            Text(
                                text = if (state.opusHardwareAvailable) {
                                    "Opus MediaCodec tersedia di perangkat (siap diintegrasikan)"
                                } else {
                                    "IMA-ADPCM 4:1 aktif — latensi sangat rendah"
                                },
                                fontFamily = LcdMonoFontFamily,
                                fontSize = 10.sp,
                                color = palette.textMuted,
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenGuide,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_guide_button"),
                ) {
                    Icon(Icons.Rounded.Info, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_guide))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val palette = LocalTronPalette.current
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
            Text(
                text = title,
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                letterSpacing = 0.8.sp,
                color = palette.accentPrimary,
            )
            content()
        }
    }
}

@Composable
private fun SliderRow(
    icon: ImageVector,
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    testTag: String,
) {
    val palette = LocalTronPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
            }
            Text(
                text = valueLabel,
                fontFamily = LcdMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.accentPrimary,
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun SwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    testTag: String,
) {
    val palette = LocalTronPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary, fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            modifier = Modifier.testTag(testTag),
        )
    }
}
