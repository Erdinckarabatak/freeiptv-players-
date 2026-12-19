package com.freeiptv.players.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.freeiptv.players.R

object GeminiColors {
    val Ink = Color(0xFF0B0D14)
    val RailBg = Color(0xFF10131D)
    val Panel = Color(0xFF131620)
    val CardBg = Color(0xFF1A1E2B)
    val Raised = Color(0xFF23293A)
    val Line = Color(0xFF30384D)
    val TextMain = Color(0xFFF0F4F9)
    val Muted = Color(0xFFA8B2C8)
    val Faint = Color(0xFF6E7891)
    val GeminiBlue = Color(0xFF5B9BFF)
    val GeminiViolet = Color(0xFF8B74FF)
    val GeminiPink = Color(0xFFC678DD)
    val AccentInk = Color(0xFF070B14)
    val LiveRose = Color(0xFFE96D9A)

    val Gradient = Brush.horizontalGradient(listOf(GeminiBlue, GeminiViolet, GeminiPink))
}

val OutfitFont = FontFamily(
    Font(R.font.outfit_regular, FontWeight.Normal),
    Font(R.font.outfit_medium, FontWeight.Medium),
    Font(R.font.outfit_semibold, FontWeight.SemiBold),
    Font(R.font.outfit_bold, FontWeight.Bold)
)

private val GeminiColorScheme = darkColorScheme(
    primary = GeminiColors.GeminiBlue,
    onPrimary = GeminiColors.AccentInk,
    secondary = GeminiColors.GeminiViolet,
    onSecondary = GeminiColors.TextMain,
    tertiary = GeminiColors.GeminiPink,
    background = GeminiColors.Ink,
    onBackground = GeminiColors.TextMain,
    surface = GeminiColors.Panel,
    onSurface = GeminiColors.TextMain,
    surfaceVariant = GeminiColors.CardBg,
    onSurfaceVariant = GeminiColors.Muted,
    outline = GeminiColors.Line,
    error = GeminiColors.LiveRose
)

@Composable
fun FreeIptvTheme(content: @Composable () -> Unit) {
    val base = Typography()
    val typo = base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = OutfitFont),
        headlineMedium = base.headlineMedium.copy(fontFamily = OutfitFont),
        titleLarge = base.titleLarge.copy(fontFamily = OutfitFont),
        titleMedium = base.titleMedium.copy(fontFamily = OutfitFont),
        bodyLarge = base.bodyLarge.copy(fontFamily = OutfitFont),
        bodyMedium = base.bodyMedium.copy(fontFamily = OutfitFont),
        labelMedium = base.labelMedium.copy(fontFamily = OutfitFont)
    )
    MaterialTheme(colorScheme = GeminiColorScheme, typography = typo, content = content)
}
