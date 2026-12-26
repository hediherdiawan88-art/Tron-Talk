package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.domain.LcdColorMode

@Immutable
data class TronHardwarePalette(
    val isDark: Boolean,
    val chassisDeep: Color,
    val chassisBody: Color,
    val chassisBezel: Color,
    val chassisRaised: Color,
    val chassisBorder: Color,
    val metalHighlight: Color,
    val rubberGrip: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val lcdBgTop: Color,
    val lcdBgBottom: Color,
    val lcdBezel: Color,
    val lcdInk: Color,
    val lcdInkGhost: Color,
    val lcdGlow: Color,
    val accentPrimary: Color,
    val accentTx: Color,
    val accentTxGlow: Color,
    val accentRx: Color,
    val accentRxGlow: Color,
    val accentBusy: Color,
    val accentCall: Color,
    val accentError: Color,
)

private val DarkPaletteBase = TronHardwarePalette(
    isDark = true,
    chassisDeep = GraphiteDeep,
    chassisBody = GraphiteBody,
    chassisBezel = GraphiteBezel,
    chassisRaised = GraphiteRaised,
    chassisBorder = GraphiteBorder,
    metalHighlight = GraphiteMetalLight,
    rubberGrip = GraphiteRubber,
    textPrimary = DarkOnSurface,
    textMuted = DarkOnSurfaceMuted,
    lcdBgTop = LcdGreenBgTop,
    lcdBgBottom = LcdGreenBgBottom,
    lcdBezel = LcdGreenBezel,
    lcdInk = LcdGreenInk,
    lcdInkGhost = LcdGreenInkGhost,
    lcdGlow = LcdGreenGlow,
    accentPrimary = SignalRxCore,
    accentTx = SignalTxCore,
    accentTxGlow = SignalTxGlow,
    accentRx = SignalRxCore,
    accentRxGlow = SignalRxGlow,
    accentBusy = SignalBusy,
    accentCall = CallButtonYellow,
    accentError = SignalError,
)

private val LightPaletteBase = TronHardwarePalette(
    isDark = false,
    chassisDeep = DaylightDeep,
    chassisBody = DaylightBody,
    chassisBezel = DaylightBezel,
    chassisRaised = DaylightRaised,
    chassisBorder = DaylightBorder,
    metalHighlight = DaylightMetalLight,
    rubberGrip = DaylightRubber,
    textPrimary = LightOnSurface,
    textMuted = LightOnSurfaceMuted,
    lcdBgTop = LcdGreenBgTop,
    lcdBgBottom = LcdGreenBgBottom,
    lcdBezel = LcdGreenBezel,
    lcdInk = LcdGreenInk,
    lcdInkGhost = LcdGreenInkGhost,
    lcdGlow = LcdGreenGlow,
    accentPrimary = Color(0xFF0A8A43),
    accentTx = Color(0xFFD93817),
    accentTxGlow = Color(0xFFFF6A1F),
    accentRx = Color(0xFF0FA852),
    accentRxGlow = Color(0xFF1BD66E),
    accentBusy = Color(0xFFD17D00),
    accentCall = Color(0xFFD88B00),
    accentError = Color(0xFFC62828),
)

private fun buildHardwarePalette(isDark: Boolean, lcdColor: LcdColorMode): TronHardwarePalette {
    val base = if (isDark) DarkPaletteBase else LightPaletteBase
    return when (lcdColor) {
        LcdColorMode.GREEN -> base.copy(
            lcdBgTop = LcdGreenBgTop,
            lcdBgBottom = LcdGreenBgBottom,
            lcdBezel = LcdGreenBezel,
            lcdInk = LcdGreenInk,
            lcdInkGhost = LcdGreenInkGhost,
            lcdGlow = LcdGreenGlow,
            accentPrimary = if (isDark) SignalRxCore else Color(0xFF0D8242),
        )
        LcdColorMode.AMBER -> base.copy(
            lcdBgTop = LcdAmberBgTop,
            lcdBgBottom = LcdAmberBgBottom,
            lcdBezel = LcdAmberBezel,
            lcdInk = LcdAmberInk,
            lcdInkGhost = LcdAmberInkGhost,
            lcdGlow = LcdAmberGlow,
            accentPrimary = if (isDark) LcdAmberGlow else Color(0xFFB36B00),
        )
    }
}

val LocalTronPalette = staticCompositionLocalOf { DarkPaletteBase }

val TronShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun TronTalkTheme(
    darkTheme: Boolean = true,
    lcdColor: LcdColorMode = LcdColorMode.GREEN,
    content: @Composable () -> Unit,
) {
    val hardwarePalette = buildHardwarePalette(darkTheme, lcdColor)
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = hardwarePalette.accentPrimary,
            onPrimary = Color(0xFF08140C),
            primaryContainer = hardwarePalette.chassisRaised,
            onPrimaryContainer = hardwarePalette.textPrimary,
            secondary = hardwarePalette.accentCall,
            onSecondary = CallButtonDark,
            secondaryContainer = hardwarePalette.chassisBezel,
            onSecondaryContainer = hardwarePalette.textPrimary,
            tertiary = hardwarePalette.accentTx,
            onTertiary = Color.White,
            background = hardwarePalette.chassisDeep,
            onBackground = hardwarePalette.textPrimary,
            surface = hardwarePalette.chassisBody,
            onSurface = hardwarePalette.textPrimary,
            surfaceVariant = hardwarePalette.chassisBezel,
            onSurfaceVariant = hardwarePalette.textMuted,
            outline = hardwarePalette.chassisBorder,
            error = hardwarePalette.accentError,
            onError = Color.White,
        )
    } else {
        lightColorScheme(
            primary = hardwarePalette.accentPrimary,
            onPrimary = Color.White,
            primaryContainer = hardwarePalette.chassisRaised,
            onPrimaryContainer = hardwarePalette.textPrimary,
            secondary = hardwarePalette.accentCall,
            onSecondary = Color.White,
            secondaryContainer = hardwarePalette.chassisBezel,
            onSecondaryContainer = hardwarePalette.textPrimary,
            tertiary = hardwarePalette.accentTx,
            onTertiary = Color.White,
            background = hardwarePalette.chassisDeep,
            onBackground = hardwarePalette.textPrimary,
            surface = hardwarePalette.chassisBody,
            onSurface = hardwarePalette.textPrimary,
            surfaceVariant = hardwarePalette.chassisBezel,
            onSurfaceVariant = hardwarePalette.textMuted,
            outline = hardwarePalette.chassisBorder,
            error = hardwarePalette.accentError,
            onError = Color.White,
        )
    }

    CompositionLocalProvider(LocalTronPalette provides hardwarePalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = TronShapes,
            content = content,
        )
    }
}
