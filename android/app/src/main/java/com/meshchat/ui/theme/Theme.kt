package com.meshchat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Refined flagship dark theme inspired by modern WhatsApp / Signal dark mode.
 */
object MeshColors {
    val Background = Color(0xFF0B141A)
    val TopBar = Color(0xFF131E26)
    val BottomBar = Color(0xFF0E171E)
    val SecondaryBackground = Color(0xFF111B21)
    val CardSurface = Color(0xFF18252E)
    val CardBorder = Color(0xFF23333E)
    val OutgoingBubble = Color(0xFF005C4B)
    val IncomingBubble = Color(0xFF1E2B34)
    val PrimaryAccent = Color(0xFF00A884)
    val AccentSoft = Color(0x2900A884)
    val ReadTickBlue = Color(0xFF53BDEB)
    val Success = Color(0xFF00C896)
    val Warning = Color(0xFFFFB84D)
    val Error = Color(0xFFEF5350)
    val PrimaryText = Color(0xFFEDF2F4)
    val SecondaryText = Color(0xFF8A9BA8)
    val Divider = Color(0xFF1E2C35)
}

private val MeshTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.3.sp),
)

private val FlagshipDarkScheme = darkColorScheme(
    primary = MeshColors.PrimaryAccent,
    onPrimary = Color(0xFF071310),
    secondary = MeshColors.PrimaryAccent,
    onSecondary = Color(0xFF071310),
    background = MeshColors.Background,
    onBackground = MeshColors.PrimaryText,
    surface = MeshColors.TopBar,
    onSurface = MeshColors.PrimaryText,
    surfaceVariant = MeshColors.CardSurface,
    onSurfaceVariant = MeshColors.SecondaryText,
    outline = MeshColors.CardBorder,
    error = MeshColors.Error,
    onError = Color.White,
)

@Composable
fun MeshChatTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FlagshipDarkScheme,
        typography = MeshTypography,
        content = content,
    )
}
