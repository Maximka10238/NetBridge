package com.netbridge.tether.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SkyBlue = Color(0xFF38BDF8)
val DeepSlate = Color(0xFF0B1120)
val CardSlate = Color(0xFF131C31)
val CardSlateElevated = Color(0xFF1C2842)
val EmeraldActive = Color(0xFF10B981)
val CoralError = Color(0xFFF43F5E)

private val DarkColorScheme = darkColorScheme(
    primary = SkyBlue,
    onPrimary = Color(0xFF062033),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = EmeraldActive,
    onSecondary = Color(0xFF022C22),
    background = DeepSlate,
    onBackground = Color(0xFFF1F5F9),
    surface = CardSlate,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = CardSlateElevated,
    onSurfaceVariant = Color(0xFF94A3B8),
    error = CoralError,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
    error = Color(0xFFE11D48),
    onError = Color.White
)

@Composable
fun NetBridgeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
