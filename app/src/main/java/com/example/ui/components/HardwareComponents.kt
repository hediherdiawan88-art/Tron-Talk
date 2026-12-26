package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.domain.ChannelInfo
import com.example.domain.ConnectionRole
import com.example.domain.ConnectionState
import com.example.domain.RadioTxState
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.LcdMonoFontFamily
import com.example.ui.theme.LocalTronPalette
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ChassisBackdrop(modifier: Modifier = Modifier) {
    val palette = LocalTronPalette.current
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_chassis_texture)
    } else {
        null
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.chassisDeep),
    ) {
        if (palette.isDark) {
            AsyncImage(
                model = R.drawable.img_chassis_texture,
                contentDescription = null,
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                alpha = 0.28f,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = if (palette.isDark) {
                            listOf(
                                palette.chassisBody.copy(alpha = 0.55f),
                                palette.chassisDeep.copy(alpha = 0.85f),
                            )
                        } else {
                            listOf(
                                palette.chassisBody.copy(alpha = 0.9f),
                                palette.chassisDeep.copy(alpha = 0.95f),
                            )
                        },
                    ),
                ),
        )
    }
}

@Composable
fun SpeakerGrilleAndLed(
    radioState: RadioTxState,
    connectionState: ConnectionState,
    isSimulation: Boolean,
    batterySaver: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTronPalette.current
    val cdSpeaker = stringResource(R.string.cd_speaker_grille)
    val cdLed = stringResource(R.string.cd_led_indicator)

    val infinite = rememberInfiniteTransition(label = "ledPulse")
    val pulse by infinite.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (radioState == RadioTxState.CHANNEL_BUSY) 260 else 650,
                easing = FastOutSlowInEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "ledAlpha",
    )

    val ledColor by animateColorAsState(
        targetValue = when (radioState) {
            RadioTxState.TX, RadioTxState.TX_REQUESTING -> palette.accentTx
            RadioTxState.RX -> palette.accentRx
            RadioTxState.CHANNEL_BUSY -> palette.accentBusy
            RadioTxState.STANDBY -> if (connectionState == ConnectionState.CONNECTED || connectionState == ConnectionState.HOST_ACTIVE) {
                palette.accentRx.copy(alpha = 0.65f)
            } else {
                palette.textMuted.copy(alpha = 0.35f)
            }
        },
        label = "ledColor",
    )

    val activePulse = if (batterySaver) 0.9f else pulse

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Left: jewel LED + brand engraving
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .semantics { contentDescription = cdLed }
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                ledColor.copy(alpha = activePulse),
                                ledColor.copy(alpha = activePulse * 0.25f),
                                Color.Transparent,
                            ),
                        ),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(ledColor)
                        .border(1.dp, Color.Black.copy(alpha = 0.55f), CircleShape),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = "TRON TALK",
                    fontFamily = DisplayFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    letterSpacing = 1.6.sp,
                    color = palette.textPrimary,
                )
                Text(
                    text = if (isSimulation) "TX-16 // SIMULASI" else "HT-16 // OFFLINE WIFI",
                    fontFamily = LcdMonoFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 9.sp,
                    letterSpacing = 0.8.sp,
                    color = if (isSimulation) palette.accentCall else palette.textMuted,
                )
            }
        }

        // Right: recessed metallic speaker grille vents
        Canvas(
            modifier = Modifier
                .width(116.dp)
                .height(26.dp)
                .semantics { contentDescription = cdSpeaker },
        ) {
            val rows = 3
            val cols = 9
            val gapX = size.width / (cols + 1)
            val gapY = size.height / (rows + 1)
            for (r in 1..rows) {
                for (c in 1..cols) {
                    val cx = c * gapX
                    val cy = r * gapY
                    drawCircle(
                        color = Color.Black.copy(alpha = if (palette.isDark) 0.72f else 0.45f),
                        radius = 2.6.dp.toPx(),
                        center = Offset(cx, cy),
                    )
                    drawCircle(
                        color = palette.metalHighlight.copy(alpha = 0.25f),
                        radius = 2.6.dp.toPx(),
                        center = Offset(cx, cy + 0.7.dp.toPx()),
                        style = Stroke(width = 0.6.dp.toPx()),
                    )
                }
            }
        }
    }
}

@Composable
fun RetroLcdDisplay(
    channel: ChannelInfo,
    callSign: String,
    radioState: RadioTxState,
    activeSpeakerCallSign: String?,
    activeSpeakerIsSim: Boolean,
    signalBars: Int,
    memberCount: Int,
    latencyMs: Int,
    connectionRole: ConnectionRole,
    connectionState: ConnectionState,
    waveform: List<Float>,
    isSimulation: Boolean,
    batterySaver: Boolean,
    onCallSignClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTronPalette.current
    var clockText by remember { mutableStateOf(formatClock()) }

    LaunchedEffect(batterySaver) {
        while (true) {
            clockText = formatClock()
            delay(if (batterySaver) 10_000L else 1000L)
        }
    }

    val cdWave = stringResource(R.string.cd_waveform)

    val statusText = when (radioState) {
        RadioTxState.STANDBY -> stringResource(R.string.status_standby)
        RadioTxState.TX_REQUESTING -> "REQ TX..."
        RadioTxState.TX -> stringResource(R.string.status_tx)
        RadioTxState.RX -> stringResource(R.string.status_rx)
        RadioTxState.CHANNEL_BUSY -> stringResource(R.string.status_busy)
    }

    val roleLabel = when (connectionRole) {
        ConnectionRole.HOST -> "HOST"
        ConnectionRole.ONLINE -> "ONLINE"
        ConnectionRole.CLIENT -> "CLIENT"
        ConnectionRole.SIMULATION -> "SIMULASI"
        ConnectionRole.NONE -> "OFFLINE"
    }

    val bezelShape = RoundedCornerShape(16.dp)
    val screenShape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(bezelShape)
            .background(palette.lcdBezel)
            .border(
                width = 2.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        palette.metalHighlight.copy(alpha = 0.65f),
                        Color.Black.copy(alpha = 0.7f),
                    ),
                ),
                shape = bezelShape,
            )
            .padding(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(screenShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(palette.lcdBgTop, palette.lcdBgBottom),
                    ),
                )
                .border(1.dp, Color.Black.copy(alpha = 0.35f), screenShape),
        ) {
            // Subtle dot-matrix scanline overlay
            Canvas(modifier = Modifier.matchParentSize()) {
                val step = 6.dp.toPx()
                var y = 0f
                while (y < size.height) {
                    drawLine(
                        color = palette.lcdInk.copy(alpha = 0.045f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f,
                    )
                    y += step
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                // Top Telemetry Bar: Signal | Role | Members | Clock
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SignalBarsGlyph(
                            bars = signalBars,
                            inkColor = palette.lcdInk,
                            ghostColor = palette.lcdInkGhost,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(palette.lcdInk)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = roleLabel,
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                color = palette.lcdBgTop,
                            )
                        }
                        if (isSimulation) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "DEMO",
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                color = palette.lcdInk,
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.People,
                            contentDescription = null,
                            tint = palette.lcdInk,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = memberCount.toString(),
                            fontFamily = LcdMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = palette.lcdInk,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = clockText,
                            fontFamily = LcdMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = palette.lcdInk,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Divider line
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(palette.lcdInk.copy(alpha = 0.25f)),
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Center Readout: Large CH number + channel metadata + Status badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column {
                            Text(
                                text = "CH",
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = palette.lcdInk.copy(alpha = 0.8f),
                            )
                            Text(
                                text = channel.number.toString().padStart(2, '0'),
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 46.sp,
                                lineHeight = 46.sp,
                                color = palette.lcdInk,
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.padding(bottom = 5.dp)) {
                            Text(
                                text = channel.name,
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = palette.lcdInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${channel.frequencyLabel} MHz",
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 11.sp,
                                color = palette.lcdInk.copy(alpha = 0.78f),
                            )
                            if (connectionState == ConnectionState.CONNECTED || connectionState == ConnectionState.HOST_ACTIVE) {
                                Text(
                                    text = if (latencyMs > 0) "RTT ${latencyMs}ms" else "HOST AP",
                                    fontFamily = LcdMonoFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 10.sp,
                                    color = palette.lcdInk.copy(alpha = 0.72f),
                                )
                            }
                        }
                    }

                    // Status Flag Box
                    Column(horizontalAlignment = Alignment.End) {
                        val invertStatus = radioState != RadioTxState.STANDBY
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    if (invertStatus) palette.lcdInk else palette.lcdInk.copy(alpha = 0.14f),
                                )
                                .border(
                                    width = 1.dp,
                                    color = palette.lcdInk,
                                    shape = RoundedCornerShape(5.dp),
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = statusText,
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = if (radioState == RadioTxState.CHANNEL_BUSY) 10.sp else 12.sp,
                                color = if (invertStatus) palette.lcdBgTop else palette.lcdInk,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { onCallSignClick() }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = callSign,
                                fontFamily = LcdMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = palette.lcdInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Active Speaker / Waveform Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val speakerLabel = when (radioState) {
                        RadioTxState.TX -> "TX: $callSign"
                        RadioTxState.TX_REQUESTING -> "MEMINTA IZIN..."
                        RadioTxState.RX -> {
                            val tag = if (activeSpeakerIsSim) " [SIM]" else ""
                            "RX: ${activeSpeakerCallSign ?: "UNIT"}$tag"
                        }
                        RadioTxState.CHANNEL_BUSY -> "SIBUK: ${activeSpeakerCallSign ?: "UNIT"}"
                        RadioTxState.STANDBY -> "SIAP • AES-GCM LOKAL"
                    }
                    Text(
                        text = speakerLabel,
                        fontFamily = LcdMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        color = palette.lcdInk.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "HDX-16",
                        fontFamily = LcdMonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 9.sp,
                        color = palette.lcdInk.copy(alpha = 0.65f),
                    )
                }

                Spacer(modifier = Modifier.height(5.dp))

                // Crisp Oscilloscope Bar Visualizer
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.lcdInk.copy(alpha = 0.08f))
                        .semantics { contentDescription = cdWave },
                ) {
                    val count = waveform.size.coerceAtLeast(1)
                    val barGap = 2.dp.toPx()
                    val totalGap = barGap * (count - 1)
                    val barWidth = ((size.width - totalGap - 8.dp.toPx()) / count).coerceAtLeast(2f)
                    val centerY = size.height / 2f

                    for (i in 0 until count) {
                        val amp = waveform[i].coerceIn(0.05f, 1f)
                        val barH = (size.height - 6.dp.toPx()) * amp
                        val x = 4.dp.toPx() + i * (barWidth + barGap)
                        drawRoundRect(
                            color = if (amp > 0.09f) palette.lcdInk else palette.lcdInk.copy(alpha = 0.35f),
                            topLeft = Offset(x, centerY - barH / 2f),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(2f, 2f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SignalBarsGlyph(
    bars: Int,
    inkColor: Color,
    ghostColor: Color,
) {
    Canvas(modifier = Modifier.size(width = 20.dp, height = 13.dp)) {
        val barW = 3.2.dp.toPx()
        val gap = 2.dp.toPx()
        for (i in 0 until 4) {
            val h = size.height * ((i + 1) / 4f)
            drawRoundRect(
                color = if (i < bars) inkColor else ghostColor,
                topLeft = Offset(i * (barW + gap), size.height - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            )
        }
    }
}

@Composable
fun RotaryVolumeKnob(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 68.dp,
) {
    val palette = LocalTronPalette.current
    val cdKnob = stringResource(R.string.cd_volume_knob)
    val clamped = volume.coerceIn(0f, 1f)
    // Angle sweep from -135 deg (0%) to +135 deg (100%)
    val sweepAngle = -135f + (clamped * 270f)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .testTag("volume_knob")
                .semantics { contentDescription = "$cdKnob ${(clamped * 100).toInt()}%" }
                .pointerInput(clamped) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val delta = (-dragAmount.y + dragAmount.x * 0.5f) / 140f
                        onVolumeChange((clamped + delta).coerceIn(0f, 1f))
                    }
                }
                .clickable {
                    // Quick tap cycles in 20% steps for accessible one-hand tapping
                    val next = if (clamped >= 0.95f) 0.2f else (clamped + 0.2f).coerceAtMost(1f)
                    onVolumeChange(next)
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(this.size.width / 2f, this.size.height / 2f)
                val outerR = this.size.minDimension / 2f - 4.dp.toPx()

                // Tick arc background
                for (i in 0..10) {
                    val deg = (-225f + i * 27f) * (PI / 180.0)
                    val p1 = Offset(
                        center.x + (outerR + 2.dp.toPx()) * cos(deg).toFloat(),
                        center.y + (outerR + 2.dp.toPx()) * sin(deg).toFloat(),
                    )
                    val p2 = Offset(
                        center.x + (outerR - 2.dp.toPx()) * cos(deg).toFloat(),
                        center.y + (outerR - 2.dp.toPx()) * sin(deg).toFloat(),
                    )
                    drawLine(
                        color = if (i / 10f <= clamped) palette.accentPrimary else palette.textMuted.copy(alpha = 0.35f),
                        start = p1,
                        end = p2,
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                val knobR = outerR - 6.dp.toPx()
                // Shadow ring
                drawCircle(
                    color = Color.Black.copy(alpha = 0.48f),
                    radius = knobR + 2.dp.toPx(),
                    center = center + Offset(0f, 2.dp.toPx()),
                )
                // Metallic cap
                drawCircle(
                    brush = Brush.verticalGradient(
                        listOf(palette.metalHighlight, palette.chassisBezel, palette.rubberGrip),
                    ),
                    radius = knobR,
                    center = center,
                )
                drawCircle(
                    color = palette.chassisBorder,
                    radius = knobR,
                    center = center,
                    style = Stroke(width = 1.4.dp.toPx()),
                )

                // Indicator notch
                val rad = (sweepAngle - 90f) * (PI / 180.0)
                val start = Offset(
                    center.x + knobR * 0.3f * cos(rad).toFloat(),
                    center.y + knobR * 0.3f * sin(rad).toFloat(),
                )
                val end = Offset(
                    center.x + knobR * 0.8f * cos(rad).toFloat(),
                    center.y + knobR * 0.8f * sin(rad).toFloat(),
                )
                drawLine(
                    color = palette.accentPrimary,
                    start = start,
                    end = end,
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.VolumeUp,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(12.dp),
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = "VOL ${(clamped * 100).toInt()}%",
                fontFamily = LcdMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                color = palette.textMuted,
            )
        }
    }
}

@Composable
fun ChannelRockerRow(
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onCall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTronPalette.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TactileKeyButton(
            label = stringResource(R.string.action_ch_down),
            onClick = onPrev,
            bgColor = palette.chassisRaised,
            fgColor = palette.textPrimary,
            borderColor = palette.chassisBorder,
            testTag = "ch_down_button",
            modifier = Modifier.weight(1f),
        )
        TactileKeyButton(
            label = stringResource(R.string.action_ch_up),
            onClick = onNext,
            bgColor = palette.chassisRaised,
            fgColor = palette.textPrimary,
            borderColor = palette.chassisBorder,
            testTag = "ch_up_button",
            modifier = Modifier.weight(1f),
        )
        Surface(
            onClick = onCall,
            shape = RoundedCornerShape(12.dp),
            color = palette.accentCall,
            border = BorderStroke(1.5.dp, Color.Black.copy(alpha = 0.25f)),
            tonalElevation = 4.dp,
            modifier = Modifier
                .weight(0.95f)
                .height(52.dp)
                .testTag("call_alert_button"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = Color(0xFF1F1400),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.action_call),
                    fontFamily = DisplayFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    letterSpacing = 1.sp,
                    color = Color(0xFF1F1400),
                )
            }
        }
    }
}

@Composable
private fun TactileKeyButton(
    label: String,
    onClick: () -> Unit,
    bgColor: Color,
    fgColor: Color,
    borderColor: Color,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = BorderStroke(1.5.dp, borderColor),
        tonalElevation = 3.dp,
        modifier = modifier
            .height(52.dp)
            .testTag(testTag),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                letterSpacing = 1.2.sp,
                color = fgColor,
            )
        }
    }
}

@Composable
fun PushToTalkButton(
    radioState: RadioTxState,
    batterySaver: Boolean,
    onPress: () -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 176.dp,
) {
    val palette = LocalTronPalette.current
    var pressed by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (pressed || radioState == RadioTxState.TX) 0.94f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pttScale",
    )

    val infinite = rememberInfiniteTransition(label = "pttGlow")
    val glowPulse by infinite.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 520, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pttGlowAlpha",
    )

    val ringColor by animateColorAsState(
        targetValue = when (radioState) {
            RadioTxState.TX, RadioTxState.TX_REQUESTING -> palette.accentTx
            RadioTxState.RX -> palette.accentRx
            RadioTxState.CHANNEL_BUSY -> palette.accentBusy
            RadioTxState.STANDBY -> palette.metalHighlight
        },
        label = "pttRingColor",
    )

    val subHint = when (radioState) {
        RadioTxState.TX, RadioTxState.TX_REQUESTING -> stringResource(R.string.ptt_hint_tx)
        RadioTxState.RX -> stringResource(R.string.ptt_hint_rx)
        RadioTxState.CHANNEL_BUSY -> stringResource(R.string.ptt_hint_busy)
        RadioTxState.STANDBY -> stringResource(R.string.ptt_hint_standby)
    }

    val isGlowing = radioState == RadioTxState.TX || radioState == RadioTxState.RX || radioState == RadioTxState.CHANNEL_BUSY
    val glowStrength = if (!isGlowing) 0.14f else if (batterySaver) 0.65f else glowPulse

    Box(
        modifier = modifier
            .size(buttonSize + 36.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Outer hardware halo glow
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = glowStrength * 0.58f),
                        ringColor.copy(alpha = glowStrength * 0.18f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = maxR,
                ),
                radius = maxR,
                center = center,
            )
            // Outer machined bezel groove
            drawCircle(
                color = palette.chassisBorder.copy(alpha = 0.7f),
                radius = (buttonSize / 2f).toPx() + 6.dp.toPx(),
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        // Physical PTT Button
        Box(
            modifier = Modifier
                .size(buttonSize)
                .scale(scale)
                .clip(CircleShape)
                .testTag("ptt_button")
                .background(
                    Brush.radialGradient(
                        colors = when (radioState) {
                            RadioTxState.TX, RadioTxState.TX_REQUESTING -> listOf(
                                palette.accentTxGlow,
                                palette.accentTx,
                                Color(0xFF5A1609),
                            )
                            RadioTxState.RX -> listOf(
                                palette.accentRxGlow,
                                palette.accentRx,
                                Color(0xFF0A3D21),
                            )
                            RadioTxState.CHANNEL_BUSY -> listOf(
                                palette.accentBusy,
                                Color(0xFF8C5300),
                            )
                            RadioTxState.STANDBY -> listOf(
                                palette.chassisRaised,
                                palette.chassisBezel,
                                palette.rubberGrip,
                            )
                        },
                    ),
                )
                .border(
                    width = 4.dp,
                    color = ringColor.copy(alpha = if (isGlowing) 0.95f else 0.7f),
                    shape = CircleShape,
                )
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        pressed = true
                        onPress()
                        waitForUpOrCancellation()
                        pressed = false
                        onRelease()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // Subtle inner rubberized grip ring
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f - 14.dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = if (isGlowing) 0.22f else 0.08f),
                    radius = r,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = stringResource(R.string.ptt_label),
                    tint = if (isGlowing) Color.White else palette.textPrimary,
                    modifier = Modifier.size(38.dp),
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.ptt_label),
                    fontFamily = DisplayFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    letterSpacing = 1.4.sp,
                    color = if (isGlowing) Color.White else palette.textPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subHint,
                    fontFamily = LcdMonoFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp,
                    color = if (isGlowing) Color.White.copy(alpha = 0.9f) else palette.textMuted,
                )
            }
        }
    }
}

private fun formatClock(): String {
    return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
}
