package com.meshchat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * High-contrast black terminal theme with a restrained phosphor-green accent.
 */
object MeshColors {
    val Background = Color(0xFF000000)
    val TopBar = Color(0xFF050505)
    val BottomBar = Color(0xFF050505)
    val SecondaryBackground = Color(0xFF080808)
    val CardSurface = Color(0xFF0D0D0D)
    val CardBorder = Color(0xFF262626)
    val OutgoingBubble = Color(0xFF092010)
    val IncomingBubble = Color(0xFF101010)
    val PrimaryAccent = Color(0xFF39FF14)
    val AccentSoft = Color(0x2939FF14)
    val ReadTickBlue = Color(0xFF8BFF7A)
    val Success = Color(0xFF39FF14)
    val Warning = Color(0xFFFFC857)
    val Error = Color(0xFFFF5B5B)
    val PrimaryText = Color(0xFFF5F5F5)
    val SecondaryText = Color(0xFFA0A0A0)
    val Divider = Color(0xFF202020)
}

private val MeshTypography = Typography(
    headlineSmall = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 22.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 20.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 10.sp),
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
