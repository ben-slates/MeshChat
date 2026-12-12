package com.meshchat.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

enum class AppThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System Default"),
}

@Immutable
data class MeshPalette(
    val background: Color,
    val topBar: Color,
    val bottomBar: Color,
    val cardSurface: Color,
    val cardBorder: Color,
    val outgoingBubble: Color,
    val incomingBubble: Color,
    val primaryAccent: Color,
    val accentSoft: Color,
    val readTickBlue: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val divider: Color,
    val wallpaperDot: Color,
)

val DarkMeshPalette = MeshPalette(
    background = Color(0xFF0B141A),
    topBar = Color(0xFF131E26),
    bottomBar = Color(0xFF0E171E),
    cardSurface = Color(0xFF18252E),
    cardBorder = Color(0xFF23333E),
    outgoingBubble = Color(0xFF005C4B),
    incomingBubble = Color(0xFF1E2B34),
    primaryAccent = Color(0xFF00A884),
    accentSoft = Color(0x2900A884),
    readTickBlue = Color(0xFF53BDEB),
    success = Color(0xFF00C896),
    warning = Color(0xFFFFB84D),
    error = Color(0xFFEF5350),
    primaryText = Color(0xFFEDF2F4),
    secondaryText = Color(0xFF8A9BA8),
    divider = Color(0xFF1E2C35),
    wallpaperDot = Color(0xFF18242C),
)

val LightMeshPalette = MeshPalette(
    background = Color(0xFFF3F6F8),
    topBar = Color(0xFFFFFFFF),
    bottomBar = Color(0xFFFFFFFF),
    cardSurface = Color(0xFFFFFFFF),
    cardBorder = Color(0xFFE1E8ED),
    outgoingBubble = Color(0xFFD9FDD3),
    incomingBubble = Color(0xFFFFFFFF),
    primaryAccent = Color(0xFF008F72),
    accentSoft = Color(0x1F008F72),
    readTickBlue = Color(0xFF1D9BF0),
    success = Color(0xFF00A884),
    warning = Color(0xFFE69500),
    error = Color(0xFFD32F2F),
    primaryText = Color(0xFF111B21),
    secondaryText = Color(0xFF54656F),
    divider = Color(0xFFE5EBEF),
    wallpaperDot = Color(0xFFDDE5EA),
)

val LocalMeshPalette = staticCompositionLocalOf { DarkMeshPalette }

/** Convenience accessor matching the active Dark or Light theme. */
object MeshColors {
    val current: MeshPalette
        @Composable get() = LocalMeshPalette.current

    val Background @Composable get() = current.background
    val TopBar @Composable get() = current.topBar
    val BottomBar @Composable get() = current.bottomBar
    val CardSurface @Composable get() = current.cardSurface
    val CardBorder @Composable get() = current.cardBorder
    val OutgoingBubble @Composable get() = current.outgoingBubble
    val IncomingBubble @Composable get() = current.incomingBubble
    val PrimaryAccent @Composable get() = current.primaryAccent
    val AccentSoft @Composable get() = current.accentSoft
    val ReadTickBlue @Composable get() = current.readTickBlue
    val Success @Composable get() = current.success
    val Warning @Composable get() = current.warning
    val Error @Composable get() = current.error
    val PrimaryText @Composable get() = current.primaryText
    val SecondaryText @Composable get() = current.secondaryText
    val Divider @Composable get() = current.divider
    val WallpaperDot @Composable get() = current.wallpaperDot
}

private val MeshTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.3.sp),
)

@Composable
fun MeshChatTheme(
    mode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val useDark = when (mode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (useDark) DarkMeshPalette else LightMeshPalette
    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.primaryAccent,
            onPrimary = Color(0xFF071310),
            secondary = palette.primaryAccent,
            background = palette.background,
            onBackground = palette.primaryText,
            surface = palette.topBar,
            onSurface = palette.primaryText,
            surfaceVariant = palette.cardSurface,
            onSurfaceVariant = palette.secondaryText,
            outline = palette.cardBorder,
            error = palette.error,
        )
    } else {
        lightColorScheme(
            primary = palette.primaryAccent,
            onPrimary = Color.White,
            secondary = palette.primaryAccent,
            background = palette.background,
            onBackground = palette.primaryText,
            surface = palette.topBar,
            onSurface = palette.primaryText,
            surfaceVariant = palette.cardSurface,
            onSurfaceVariant = palette.secondaryText,
            outline = palette.cardBorder,
            error = palette.error,
        )
    }

    CompositionLocalProvider(LocalMeshPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MeshTypography,
            content = content,
        )
    }
}
