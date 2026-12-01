package com.wavhop.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val WavhopCarbonBg = Color(0xFF0A0A0A)
val WavhopPanelSurface = Color(0xFF111111)
val WavhopRowHoverSurface = Color(0xFF161616)
val WavhopBorderHairline = Color(0xFF222222)
val WavhopDividerHairline = Color(0xFF1C1C1C)

val WavhopYellowPrimary = Color(0xFFEAB308)
val WavhopYellowBright = Color(0xFFFACC15)
val WavhopYellowBadgeBg = Color(0xFF2E2408)
val WavhopYellowBadgeBorder = Color(0xFF523F0E)

val WavhopAmberMutedBg = Color(0xFF1C1912)
val WavhopAmberMutedBorder = Color(0xFF332B14)
val WavhopAmberMutedText = Color(0xFFC2A86B)

val WavhopTagBg = Color(0xFF1A1A1A)
val WavhopTagBorder = Color(0xFF282828)
val WavhopTagText = Color(0xFF8E8E93)

val WavhopTextPrimary = Color(0xFFFAFAFA)
val WavhopTextSecondary = Color(0xFF888888)
val WavhopTextDim = Color(0xFF666666)
val WavhopLiveGreen = Color(0xFF22C55E)

private val WavhopDarkColorScheme = darkColorScheme(
    primary = WavhopYellowPrimary,
    onPrimary = WavhopCarbonBg,
    primaryContainer = WavhopYellowBadgeBg,
    onPrimaryContainer = WavhopYellowBright,
    secondary = WavhopYellowBright,
    background = WavhopCarbonBg,
    surface = WavhopPanelSurface,
    surfaceVariant = WavhopTagBg,
    outline = WavhopBorderHairline,
    onBackground = WavhopTextPrimary,
    onSurface = WavhopTextPrimary,
    onSurfaceVariant = WavhopTextSecondary,
    error = Color(0xFFE57373)
)

@Composable
fun WavhopTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WavhopDarkColorScheme,
        content = content
    )
}
