package com.omahelfer.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val OmaColorScheme = lightColorScheme(
    primary = Color(0xFF1E5F5C),
    onPrimary = Color.White,
    secondary = Color(0xFFB3541E),
    onSecondary = Color.White,
    background = Color(0xFFF6F5F0),
    onBackground = Color(0xFF1C1C1E),
    surface = Color.White,
    onSurface = Color(0xFF1C1C1E),
    error = Color(0xFFB00020),
    onError = Color.White
)

@Composable
fun OmaHelferTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OmaColorScheme,
        content = content
    )
}
