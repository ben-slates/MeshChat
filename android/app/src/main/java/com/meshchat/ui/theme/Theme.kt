package com.meshchat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * WhatsApp-inspired dark color system for MeshChat.
 */
object MeshColors {
    val Background = Color(0xFF0B141A)
    val TopBar = Color(0xFF1F2C34)
    val SecondaryBackground = Color(0xFF111B21)
    val CardSurface = Color(0xFF1F2C34)
    val OutgoingBubble = Color(0xFF005C4B)
    val IncomingBubble = Color(0xFF202C33)
    val PrimaryAccent = Color(0xFF00A884)
    val ReadTickBlue = Color(0xFF53BDEB)
    val Success = Color(0xFF00A884)
    val Warning = Color(0xFFFFB84D)
    val Error = Color(0xFFEF5350)
    val PrimaryText = Color(0xFFE9EDEF)
    val SecondaryText = Color(0xFF8696A0)
    val Divider = Color(0xFF222E35)
}

private val WhatsAppDarkScheme = darkColorScheme(
    primary = MeshColors.PrimaryAccent,
    onPrimary = Color(0xFF0B141A),
    secondary = MeshColors.PrimaryAccent,
    onSecondary = Color(0xFF0B141A),
    background = MeshColors.Background,
    onBackground = MeshColors.PrimaryText,
    surface = MeshColors.TopBar,
    onSurface = MeshColors.PrimaryText,
    surfaceVariant = MeshColors.IncomingBubble,
    onSurfaceVariant = MeshColors.SecondaryText,
    error = MeshColors.Error,
    onError = Color.White,
)

@Composable
fun MeshChatTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WhatsAppDarkScheme,
        content = content,
    )
}
